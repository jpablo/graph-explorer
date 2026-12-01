package org.jpablo.graphexplorer.layoutworker

import org.jpablo.graphexplorer.graphviz.EngineRouting
import org.jpablo.graphexplorer.graphviz.html.ImageDim

import scala.scalajs.js
import scala.util.Try

/** The engine that lays out a DOT text. */
enum LayoutEngineChoice(val wire: String) derives CanEqual:
  /** The Scala port of `dot`. */
  case Dot extends LayoutEngineChoice("dot")

  /** viz-js, for each other engine (`neato`, `fdp`, `circo` and the others). The port does not have them. */
  case Viz extends LayoutEngineChoice("viz")

object LayoutEngineChoice:

  /** The engine of `dot`: the port for `dot` and for no `layout` attribute, else viz-js (see [[EngineRouting]]). */
  def of(dot: String): LayoutEngineChoice =
    if EngineRouting.usesDotEngine(dot) then Dot else Viz

  def fromWire(wire: String): Option[LayoutEngineChoice] =
    values.find(_.wire == wire)

/** One layout: a DOT text, the formats of the output, the size of each image, and the engine.
  *
  * @param images the size of each image that the text refers to, in points. Graphviz cannot read an image file.
  */
final case class LayoutRequest(dot: String, formats: Seq[String], images: ImageDim.Table, engine: LayoutEngineChoice)
    derives CanEqual

object LayoutRequest:

  /** The request for `dot`, with the engine of its `layout` attribute. */
  def of(dot: String, formats: Seq[String], images: ImageDim.Table): LayoutRequest =
    LayoutRequest(dot, formats, images, LayoutEngineChoice.of(dot))

/** The result of a layout: the slice that both engines give.
  *
  * @param status "success" or "failure".
  * @param output the text of each format, by the name of the format.
  * @param errors the messages of the engine, in one line. A success can have warnings here.
  */
final case class LayoutOutputs(status: String, output: Map[String, String], errors: String) derives CanEqual

/** The messages between the page and the layout worker.
  *
  * The page sends a request: `{id, dot, formats, images: [{name, w, h}], engine}`. The engine is "dot" or "viz".
  *
  * The worker sends one answer for each request: `{id, status, output: {format: text}, errors}`. When the layout
  * threw an exception, the answer has `failure` with the message, and no output. The `id` of the answer is the `id`
  * of its request.
  */
object LayoutProtocol:

  /** A request with its id, as a message for `postMessage`. */
  def encodeRequest(id: Int, request: LayoutRequest): js.Object =
    val images = request.images.toSeq.map((name, dim) => js.Dynamic.literal(name = name, w = dim.w, h = dim.h))
    js.Dynamic.literal(
      id = id,
      dot = request.dot,
      formats = js.Array(request.formats*),
      images = js.Array(images*),
      engine = request.engine.wire
    )

  /** The id and the request of a message from the page. A message that is not a request gives a failure. */
  def decodeRequest(message: js.Any): Try[(Int, LayoutRequest)] =
    Try:
      val m       = message.asInstanceOf[js.Dynamic]
      val id      = m.id.asInstanceOf[Int]
      val formats = m.formats.asInstanceOf[js.Array[String]].toSeq
      val images = m.images
        .asInstanceOf[js.Array[js.Dynamic]]
        .map(i => i.name.asInstanceOf[String] -> ImageDim(i.w.asInstanceOf[Double], i.h.asInstanceOf[Double]))
        .toMap
      val wire = m.engine.asInstanceOf[String]
      val engine = LayoutEngineChoice.fromWire(wire).getOrElse(throw IllegalArgumentException(s"unknown engine: $wire"))
      id -> LayoutRequest(m.dot.asInstanceOf[String], formats, images, engine)

  /** The answer for the request `id`: the outputs, or the message of the exception of the layout. */
  def encodeResponse(id: Int, result: Either[String, LayoutOutputs]): js.Object =
    result match
      case Right(out) =>
        js.Dynamic.literal(id = id, status = out.status, output = js.Dictionary(out.output.toSeq*), errors = out.errors)
      case Left(failure) =>
        js.Dynamic.literal(id = id, status = "failure", output = js.Dictionary[String](), errors = failure, failure = failure)

  /** The id and the result of an answer from the worker. A message that is not an answer gives a failure. */
  def decodeResponse(message: js.Any): Try[(Int, Either[String, LayoutOutputs])] =
    Try:
      val m  = message.asInstanceOf[js.Dynamic]
      val id = m.id.asInstanceOf[Int]
      val result =
        if !js.isUndefined(m.failure) then Left(m.failure.asInstanceOf[String])
        else
          val output = m.output.asInstanceOf[js.Dictionary[String]].toMap
          Right(LayoutOutputs(m.status.asInstanceOf[String], output, m.errors.asInstanceOf[String]))
      id -> result

end LayoutProtocol
