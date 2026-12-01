package org.jpablo.graphexplorer.gxcore.extract

import java.nio.file.{Files, Path}
import scala.annotation.tailrec
import scala.jdk.CollectionConverters.*
import scala.util.Using
import scala.util.control.NonFatal

/** A type in SemanticDB, as far as the extractors read it. */
enum SdbType derives CanEqual:
  /** A reference to a type by its symbol, for example `scala/Option#`, with its type arguments. */
  case Ref(symbol: String, args: Vector[SdbType])
  /** `A & B` or `A with B`. */
  case And(types: Vector[SdbType])
  /** A type that the extractors do not read, for example a singleton type or a structural type. */
  case Other
  /** No type, for example the self type of an object. */
  case Empty

/** The signature of a symbol, as far as the extractors read it. */
enum SdbSignature derives CanEqual:
  case Class(parents: Vector[SdbType], self: SdbType)
  /** A type member: an alias has two equal bounds. */
  case Alias(lower: SdbType, upper: SdbType)
  case Value(tpe: SdbType)
  case Method(returnType: SdbType)
  case Other

/** One symbol of a source file: its SemanticDB symbol, kind, properties and signature. */
final case class SdbSymbol(symbol: String, kind: Int, properties: Int, signature: SdbSignature) derives CanEqual:
  def has(property: Int): Boolean = (properties & property) != 0

/** One source file in SemanticDB.
  *
  * @param uri         the path of the source, relative to the source root of the compiler
  * @param definitions the symbols that the text of the file defines. A symbol that the compiler made, for example
  *   the companion object of a case class, has no definition in the text.
  */
final case class SdbDocument(uri: String, symbols: Vector[SdbSymbol], definitions: Set[String]) derives CanEqual

/** A reader of SemanticDB files (the `semanticdb.proto` schema of scalameta). A Scala compiler writes them with
  * `-Xsemanticdb`, and sbt with `semanticdbEnabled := true`. The reader reads only the fields that the extractors
  * use.
  */
object SemanticDb:

  /** The values of `SymbolInformation.Kind` that the extractors use. */
  object Kind:
    val Method        = 3
    val Type          = 7
    val Object        = 10
    val PackageObject = 12
    val Class         = 13
    val Trait         = 14
    val Interface     = 18

  /** The bits of `SymbolInformation.Property` that the extractors use. */
  object Property:
    val Abstract  = 0x4
    val Final     = 0x8
    val Sealed    = 0x10
    val Implicit  = 0x20
    val Case      = 0x80
    val Enum      = 0x4000
    val Given     = 0x10000
    val Opaque    = 0x200000
    val Synthetic = 0x800000

  private val DefinitionRole = 2

  /** The documents of a folder, and each file that is not SemanticDB, with the reason. */
  final case class Read(documents: Vector[SdbDocument], unreadable: Vector[(Path, String)])

  /** Each `.semanticdb` file under `dir`, in the order of their paths. */
  def read(dir: Path): Read =
    val files = Using.resource(Files.walk(dir)): stream =>
      stream.iterator.asScala.filter(p => Files.isRegularFile(p) && p.getFileName.toString.endsWith(".semanticdb")).toVector
    val results = files.sortBy(_.toString).map: file =>
      val parsed =
        try parse(Files.readAllBytes(file))
        catch case NonFatal(e) => Left(s"cannot read it: ${e.getMessage}")
      file -> parsed
    Read(
      results.flatMap((_, r) => r.toOption.toVector.flatten),
      results.collect { case (file, Left(why)) => file -> why }
    )

  /** The documents of one `.semanticdb` file (a `TextDocuments` message). */
  def parse(bytes: Array[Byte]): Either[String, Vector[SdbDocument]] =
    try Right(Message(Slice(bytes)).all(1).map(document))
    catch case e: Message.Malformed => Left(s"it is not a SemanticDB file: ${e.getMessage}")

  // TextDocument: uri = 2, symbols = 5, occurrences = 6.
  private def document(slice: Slice): SdbDocument =
    val m = Message(slice)
    val definitions = m.all(6).map(Message(_)).collect:
      // SymbolOccurrence: symbol = 2, role = 3.
      case o if o.int(3) == DefinitionRole => o.string(2)
    SdbDocument(m.string(2), m.all(5).map(symbol), definitions.toSet)

  // SymbolInformation: symbol = 1, kind = 3, properties = 4, signature = 17.
  private def symbol(slice: Slice): SdbSymbol =
    val m = Message(slice)
    SdbSymbol(m.string(1), m.int(3), m.int(4), m.bytes(17).fold(SdbSignature.Other)(signature))

  // Signature: class = 1, method = 2, type = 3, value = 4.
  private def signature(slice: Slice): SdbSignature =
    val m = Message(slice)
    def tpe(s: Option[Slice]) = s.fold(SdbType.Empty)(typeOf)
    m.bytes(1).map(Message(_)) match
      // ClassSignature: parents = 2, self = 3.
      case Some(c) => SdbSignature.Class(c.all(2).map(typeOf), tpe(c.bytes(3)))
      case None =>
        m.bytes(3).map(Message(_)) match
          // TypeSignature: lower_bound = 2, upper_bound = 3.
          case Some(t) => SdbSignature.Alias(tpe(t.bytes(2)), tpe(t.bytes(3)))
          case None =>
            m.bytes(4).map(Message(_)) match
              // ValueSignature: tpe = 1.
              case Some(v) => SdbSignature.Value(tpe(v.bytes(1)))
              // MethodSignature: return_type = 3.
              case None => m.bytes(2).fold(SdbSignature.Other)(s => SdbSignature.Method(tpe(Message(s).bytes(3))))

  // Type: type_ref = 2, annotated_type = 8, intersection_type = 17, with_type = 19, lambda_type = 26.
  private def typeOf(slice: Slice): SdbType =
    val m = Message(slice)
    def oneOf(number: Int) = m.bytes(number).map(Message(_))
    oneOf(2) match
      // TypeRef: symbol = 2, type_arguments = 3.
      case Some(r) => SdbType.Ref(r.string(2), r.all(3).map(typeOf))
      case None =>
        // IntersectionType and WithType: types = 1.
        oneOf(17).orElse(oneOf(19)) match
          case Some(i) => SdbType.And(i.all(1).map(typeOf))
          case None =>
            // AnnotatedType: tpe = 1. LambdaType: return_type = 2.
            oneOf(8).flatMap(_.bytes(1)).orElse(oneOf(26).flatMap(_.bytes(2))) match
              case Some(inner) => typeOf(inner)
              case None        => if slice.until == slice.from then SdbType.Empty else SdbType.Other

  // ------------------------------------------------------------ names

  /** The full name of a global symbol, with dots: `a/b/Outer#Inner#` is `a.b.Outer.Inner`. A package object
    * (`package.`, or `File$package.` for the top-level definitions of a file) adds nothing to the name.
    */
  def fullName(symbol: String): String =
    parts(symbol).filterNot(isPackageObject).filterNot(isEmptyPackage).map(_._1).mkString(".")

  /** The package of a global symbol, with dots. The empty package is the empty string. */
  def packageOf(symbol: String): String =
    parts(symbol).takeWhile(_._2 == '/').filterNot(isEmptyPackage).map(_._1).mkString(".")

  /** True for a symbol that no source outside its definition can name: a local symbol or a type parameter.
    *
    * A local symbol is `local` and digits, such as `local12`. A global symbol in a package such as `localization/`
    * also starts with `local`, so the prefix alone is not enough.
    */
  def isLocal(symbol: String): Boolean =
    val isLocalSymbol =
      symbol.length > "local".length && symbol.startsWith("local") && symbol.drop("local".length).forall(_.isDigit)
    isLocalSymbol || symbol.contains("[")

  private def isPackageObject(part: (String, Char)): Boolean =
    part._2 == '.' && (part._1 == "package" || part._1.endsWith("$package"))

  private def isEmptyPackage(part: (String, Char)): Boolean = part._1 == "_empty_" && part._2 == '/'

  /** The (name, descriptor) parts of a global symbol. The descriptor is `/` for a package, `.` for a term and `#` for
    * a type. A method, a type parameter or a parameter (`(...)`, `[...]`) adds no part.
    */
  private def parts(symbol: String): Vector[(String, Char)] =
    @tailrec def loop(i: Int, name: String, acc: Vector[(String, Char)]): Vector[(String, Char)] =
      if i >= symbol.length then if name.isEmpty then acc else acc :+ (name -> '#')
      else
        symbol.charAt(i) match
          case '`' =>
            val end = symbol.indexOf('`', i + 1)
            if end < 0 then loop(symbol.length, name + symbol.substring(i + 1), acc)
            else loop(end + 1, name + symbol.substring(i + 1, end), acc)
          case c @ ('/' | '.' | '#') => loop(i + 1, "", acc :+ (name -> c))
          case open @ ('(' | '[') =>
            val end = symbol.indexOf(if open == '(' then ')' else ']', i)
            loop(if end < 0 then symbol.length else end + 1, name, acc)
          case c => loop(i + 1, name + c, acc)
    loop(0, "", Vector.empty)
