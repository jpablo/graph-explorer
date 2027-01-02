package org.jpablo.graphexplorer.layoutworker

import org.jpablo.graphexplorer.graphviz.html.ImageDim

import scala.scalajs.js
import scala.scalajs.js.annotation.JSImport
import scala.util.{Failure, Success}

/** The program of the layout worker. The page loads it with `layout-worker.js`.
  *
  * The worker gives one answer for each request (see [[LayoutProtocol]]). The `dot` engine answers at once. The other
  * engines run in viz-js, and they answer in the order of the requests. Each layout gets a viz-js instance of its own
  * (see [[serve]]).
  */
object LayoutWorkerMain:

  def main(args: Array[String]): Unit =
    serve(js.Dynamic.global.self, () => VizStandalone.instance())

  /** Answer the requests that come to `scope.onmessage`, with `scope.postMessage`. In the app, `scope` is the global
    * object of the worker. `load` gives a new viz-js instance. A test gives a scope and a `load` of its own.
    *
    * Invariant: a viz-js instance makes one layout at most. A layout leaves state in the memory of its instance, and
    * `fdp` and `sfdp` read that state. In a used instance, the same text gives different places (see
    * `RepeatedLayoutSpec`). The rule applies to each engine of viz-js, because a new instance costs only some
    * milliseconds.
    *
    * `spare` is the instance for the next layout, loaded before its request comes. Each request takes the spare and puts
    * the next load after its own answer. Thus two requests never share an instance, and a load does not delay the layout
    * before it. Nothing keeps a used instance, so the garbage collector can free it.
    *
    * A failed load fails only the request that takes it, and the next request takes a new load.
    */
  private[layoutworker] def serve(scope: js.Dynamic, load: () => js.Promise[js.Dynamic]): Unit =
    // In the executor of a promise, an exception of `load` is a rejection, as a failed load is.
    def newInstance(): js.Promise[VizLayout] =
      js.Promise[js.Dynamic]((resolve, _) => resolve(load())).`then`[VizLayout](viz => VizInstance.layout(viz))
    var spare = newInstance()
    val handler: js.Function1[js.Dynamic, Unit] = event =>
      val message = event.data.asInstanceOf[js.Any]
      val needsViz = LayoutProtocol.decodeRequest(message).toOption.exists(_._2.engine == LayoutEngineChoice.Viz)
      if !needsViz then scope.postMessage(answer(message, None))
      else
        spare = spare
          .`then`[Unit](
            (viz: VizLayout) => { scope.postMessage(answer(message, Some(viz))); () },
            (error: Any) => { scope.postMessage(answer(message, Left(s"viz-js did not load: $error"))); () }
          )
          .`then`[VizLayout](_ => newInstance())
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
