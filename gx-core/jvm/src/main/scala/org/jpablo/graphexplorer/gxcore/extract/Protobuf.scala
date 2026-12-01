package org.jpablo.graphexplorer.gxcore.extract

import java.nio.charset.StandardCharsets.UTF_8
import scala.annotation.tailrec

/** A part of a byte array: a whole file, or one length-delimited value in it. No byte is copied. */
final class Slice(val array: Array[Byte], val from: Int, val until: Int):
  def utf8: String              = String(array, from, until - from, UTF_8)
  override def toString: String = s"Slice(${until - from} bytes)"

object Slice:
  def apply(array: Array[Byte]): Slice = new Slice(array, 0, array.length)

/** The value of one protobuf field, by its wire type. */
enum WireValue derives CanEqual:
  case Varint(value: Long)
  /** A 32-bit or a 64-bit value. The extractors read none, so the reader only steps over it. */
  case Fixed(value: Long)
  case Bytes(slice: Slice)

final case class ProtoField(number: Int, value: WireValue)

/** A reader of the protobuf wire format, for the few messages that the extractors read.
  *
  * `gx` is a native image, and a protobuf library adds about 5 MB of jars and much reflection to its build. The
  * SemanticDB schema is stable, so a reader of the wire format and the field numbers is enough.
  */
object Protobuf:

  /** The fields of the message in `slice`, in their order. A message that ends inside a value is an error, and so is
    * a group (wire types 3 and 4, which protobuf 3 does not use).
    */
  def fields(slice: Slice): Either[String, Vector[ProtoField]] =
    val a     = slice.array
    val until = slice.until

    @tailrec def loop(pos: Int, acc: Vector[ProtoField]): Either[String, Vector[ProtoField]] =
      if pos == until then Right(acc)
      else
        varint(a, pos, until) match
          case Left(e) => Left(e)
          case Right((key, start)) =>
            val number = (key >>> 3).toInt
            val value: Either[String, (WireValue, Int)] = (key & 7).toInt match
              case 0 => varint(a, start, until).map((v, end) => (WireValue.Varint(v), end))
              case 1 => fixed(a, start, until, 8)
              case 5 => fixed(a, start, until, 4)
              case 2 =>
                varint(a, start, until).flatMap: (length, dataStart) =>
                  // Compare the length with the bytes that stay, before the addition: a length near Long.MaxValue
                  // makes `dataStart + length` overflow, and the reader then goes back and loops for ever.
                  if length < 0 || length > (until - dataStart).toLong then
                    Left(s"a value of field $number ends after the message")
                  else
                    val end = dataStart + length.toInt
                    Right((WireValue.Bytes(new Slice(a, dataStart, end)), end))
              case t => Left(s"wire type $t of field $number is not supported")
            value match
              case Left(e)            => Left(e)
              case Right((v, endPos)) => loop(endPos, acc :+ ProtoField(number, v))

    loop(slice.from, Vector.empty)

  private def varint(a: Array[Byte], pos: Int, until: Int): Either[String, (Long, Int)] =
    @tailrec def go(p: Int, shift: Int, acc: Long): Either[String, (Long, Int)] =
      if p >= until then Left("the message ends inside a varint")
      else if shift > 63 then Left("a varint is longer than ten bytes")
      else
        val b     = a(p)
        val value = acc | ((b & 0x7fL) << shift)
        if (b & 0x80) == 0 then Right((value, p + 1)) else go(p + 1, shift + 7, value)
    go(pos, 0, 0L)

  private def fixed(a: Array[Byte], pos: Int, until: Int, size: Int): Either[String, (WireValue, Int)] =
    if pos + size > until then Left("the message ends inside a fixed-size value")
    else
      val value = (0 until size).foldLeft(0L)((acc, i) => acc | ((a(pos + i) & 0xffL) << (8 * i)))
      Right((WireValue.Fixed(value), pos + size))

/** The fields of one message. For a field that is not repeated, the last value wins, as protobuf says. A missing
  * field has the default value of protobuf: 0, the empty string, or no message.
  */
private[extract] final class Message(fields: Vector[ProtoField]):

  def long(number: Int): Long =
    fields.reverseIterator.collectFirst { case ProtoField(`number`, WireValue.Varint(v)) => v }.getOrElse(0L)

  def int(number: Int): Int = long(number).toInt

  def bytes(number: Int): Option[Slice] =
    fields.reverseIterator.collectFirst { case ProtoField(`number`, WireValue.Bytes(s)) => s }

  def string(number: Int): String = bytes(number).fold("")(_.utf8)

  def all(number: Int): Vector[Slice] = fields.collect { case ProtoField(`number`, WireValue.Bytes(s)) => s }

private[extract] object Message:

  /** A malformed message. [[SemanticDb.parse]] turns it into an error of the file. */
  final class Malformed(message: String) extends Exception(message)

  def apply(slice: Slice): Message =
    Protobuf.fields(slice).fold(e => throw Malformed(e), new Message(_))
