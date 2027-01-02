package org.jpablo.graphexplorer.layoutworker

import org.jpablo.graphexplorer.graphviz.html.ImageDim

import scala.scalajs.js
import scala.scalajs.js.annotation.JSImport
import scala.util.{Failure, Success}

/** The program of the layout worker. The page loads it with `layout-worker.js`.
  *
  * The worker lays out each request in the order it comes (see [[LayoutProtocol]]). The `dot` engine runs at once.
  * The other engines wait for viz-js, which the worker loads when it starts.
  */
object LayoutWorkerMain:

  def main(args: Array[String]): Unit =
    val scope = js.Dynamic.global.self
    val viz   = VizStandalone.instance().`then`[VizLayout](viz => VizInstance.layout(viz))
    val handler: js.Function1[js.Dynamic, Unit] = event =>
      val message = event.data.asInstanceOf[js.Any]
      val needsViz = LayoutProtocol.decodeRequest(message).toOption.exists(_._2.engine == LayoutEngineChoice.Viz)
      if !needsViz then scope.postMessage(answer(message, None))
      else
        viz.`then`[Unit](
          (loaded: VizLayout) => { scope.postMessage(answer(message, Some(loaded))); () },
          (error: Any) => { scope.postMessage(answer(message, Left(s"viz-js did not load: $error"))); () }
        )
    scope.onmessage = handler

  /** The answer to `message`, with `viz` for the engines other than `dot`. An exception of the layout is a `failure`
    * answer, so the page gets an answer for each request.
    */
  def answer(message: js.Any, viz: Option[VizLayout]): js.Object =
    answer(message, viz.toRight("viz-js is not loaded"))

  private def answer(message: js.Any, viz: Either[String, VizLayout]): js.Object =
    LayoutProtocol.decodeRequest(message) match
      case Failure(error) =>
        val id = js.Dynamic.global.Number(message.asInstanceOf[js.Dynamic].id).asInstanceOf[Double]
        LayoutProtocol.encodeResponse(if id.isNaN then -1 else id.toInt, Left(s"not a layout request: ${error.getMessage}"))
      case Success((id, request)) =>
        val result =
          try Right(LayoutEngine.render(request, viz.fold(e => throw IllegalStateException(e), identity)))
          catch case e: Throwable => Left(Option(e.getMessage).getOrElse(e.toString))
        LayoutProtocol.encodeResponse(id, result)

/** The part of the viz-js module that the worker uses. */
@js.native
@JSImport("@viz-js/viz", JSImport.Namespace)
private object VizStandalone extends js.Object:
  def instance(): js.Promise[js.Dynamic] = js.native

/** The page and the worker call viz-js through this one object. */
object VizInstance:

  /** The layouts of a loaded viz-js instance. viz-js reads a size with a unit, and the table has points. */
  def layout(viz: js.Dynamic): VizLayout =
    (dot: String, formats: Seq[String], images: ImageDim.Table) =>
      val sizes = images.toSeq.map((name, dim) => js.Dynamic.literal(name = name, width = s"${dim.w}pt", height = s"${dim.h}pt"))
      val options = if sizes.isEmpty then js.undefined else js.Dynamic.literal(images = js.Array(sizes*))
      val r = viz.renderFormats(dot, js.Array(formats*), options)
      val status = r.status.asInstanceOf[String]
      val errors = r.errors.asInstanceOf[js.Array[js.Dynamic]].toSeq.map(_.message.asInstanceOf[String]).mkString("; ")
      // viz-js gives no `output` for a failure. For another status, no output is a defect, so the layout stops.
      val output =
        if status == "failure" then Map.empty[String, String]
        else
          r.output
            .asInstanceOf[js.UndefOr[js.Dictionary[String]]]
            .getOrElse(throw IllegalStateException(s"viz-js gave the status $status with no output: $errors"))
            .toMap
      LayoutOutputs(status, output, errors)
