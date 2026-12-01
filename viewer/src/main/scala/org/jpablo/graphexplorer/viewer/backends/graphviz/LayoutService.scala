package org.jpablo.graphexplorer.viewer.backends.graphviz

import org.jpablo.graphexplorer.layoutworker.{LayoutOutputs, LayoutProtocol, LayoutRequest}
import org.scalajs.dom

import scala.collection.mutable
import scala.concurrent.{Future, Promise}
import scala.scalajs.js
import scala.util.Try
import scala.util.control.NoStackTrace

/** A consumer of layouts that needs only its latest render, for example the view of one diagram.
  *
  * Each render of the consumer takes a new [[LayoutTurn]]. A layout of an older turn is superseded: the service
  * drops it, and its future fails with [[LayoutService.Superseded]]. The layouts of one turn (the passes of one
  * drawing) do not supersede each other. Two consumers do not supersede each other.
  */
final class LayoutConsumer:
  private var latest = 0

  /** The turn of a new render. Each turn of this consumer before it becomes superseded. */
  def next(): LayoutTurn =
    latest += 1
    LayoutTurn(this, latest)

  private[graphviz] def isLatest(generation: Int): Boolean = generation == latest

/** One render of a [[LayoutConsumer]]. */
final class LayoutTurn private[graphviz] (consumer: LayoutConsumer, generation: Int):
  /** False when the consumer started a newer render. */
  def isCurrent: Boolean = consumer.isLatest(generation)

/** The service that lays out DOT text: in a Web Worker ([[WorkerLayoutService]]) or on the page
  * ([[LayoutService.Inline]]). The parse of the SVG stays on the page, because it needs the DOM.
  */
trait LayoutService:

  /** The layout of `request`. With a turn, the layout is dropped when the turn becomes superseded. */
  def render(request: LayoutRequest, turn: Option[LayoutTurn]): Future[LayoutOutputs]

  /** True when [[render]] gives a complete future: the layout ran in the call. */
  def synchronous: Boolean

object LayoutService:

  /** The failure of a layout that a newer render of its consumer superseded. */
  final class Superseded extends Exception("A newer layout request of the same view replaced this one") with NoStackTrace

  /** The layout on the page, in the call: the code of the app before the worker. The tests use it, and the worker
    * service uses it when the worker does not start or stops.
    */
  final class Inline(layout: LayoutRequest => LayoutOutputs) extends LayoutService:
    def synchronous: Boolean = true

    def render(request: LayoutRequest, turn: Option[LayoutTurn]): Future[LayoutOutputs] =
      if turn.exists(!_.isCurrent) then Future.failed(Superseded())
      else Future.fromTry(Try(layout(request)))

/** The layouts in a Web Worker. The worker stays loaded, and it lays out one request at a time.
  *
  * The service sends a request to the worker only when the worker has no other request. Thus it can drop a request
  * that became superseded (see [[LayoutConsumer]]) before the worker spends time on it. A request with a turn (the
  * view of a diagram) goes before a request with no turn (a thumbnail of the library). The answer of a superseded
  * request is dropped.
  *
  * When the worker fails, the service warns on the console, and from then on it lays out each request with
  * `fallback`: the requests that wait, the request in the worker, and each later request.
  *
  * @param post sends a message to the worker. A test gives a fake worker here.
  */
final class WorkerLayoutService(post: js.Any => Unit, fallback: LayoutService) extends LayoutService:

  private final case class Job(id: Int, request: LayoutRequest, turn: Option[LayoutTurn], promise: Promise[LayoutOutputs]):
    def superseded: Boolean = turn.exists(!_.isCurrent)

  private var nextId                 = 0
  private val waiting                = mutable.ArrayBuffer.empty[Job]
  private var inWorker: Option[Job]  = None
  private var failed: Option[String] = None

  /** True after the worker failed: then each layout runs with the fallback. */
  def synchronous: Boolean = failed.isDefined && fallback.synchronous

  /** The number of requests that wait or that the worker lays out now. */
  def pending: Int = waiting.size + inWorker.size

  def render(request: LayoutRequest, turn: Option[LayoutTurn]): Future[LayoutOutputs] =
    if failed.isDefined then fallback.render(request, turn)
    else if turn.exists(!_.isCurrent) then Future.failed(LayoutService.Superseded())
    else
      nextId += 1
      val job = Job(nextId, request, turn, Promise())
      waiting += job
      sendNext()
      job.promise.future

  /** An answer of the worker. An answer with an unknown id (the answer of a request before a failure) is ignored. */
  def receive(message: js.Any): Unit =
    LayoutProtocol.decodeResponse(message).toOption.foreach: (id, result) =>
      inWorker.filter(_.id == id).foreach: job =>
        inWorker = None
        if job.superseded then job.promise.failure(LayoutService.Superseded())
        else
          result match
            case Right(outputs) => job.promise.success(outputs)
            case Left(failure)  => job.promise.failure(Exception(s"Graphviz layout failed: $failure"))
        sendNext()

  /** The worker failed to start, or it stopped. Each request goes to the fallback. */
  def fail(reason: String): Unit =
    if failed.isEmpty then
      failed = Some(reason)
      dom.console.warn(s"[layout] The layout worker failed ($reason). The layouts run on the page now.")
      val jobs = inWorker.toSeq ++ waiting
      inWorker = None
      waiting.clear()
      jobs.foreach(job => job.promise.completeWith(fallback.render(job.request, job.turn)))

  /** Send the next request that is not superseded, when the worker has no request. */
  private def sendNext(): Unit =
    if inWorker.isEmpty && failed.isEmpty then
      val (dropped, kept) = waiting.partition(_.superseded)
      dropped.foreach(_.promise.failure(LayoutService.Superseded()))
      waiting.clear()
      waiting ++= kept
      val index = waiting.indexWhere(_.turn.isDefined) match
        case -1 => 0
        case i  => i
      if waiting.nonEmpty then
        val job = waiting.remove(index)
        inWorker = Some(job)
        try post(LayoutProtocol.encodeRequest(job.id, job.request))
        catch case e: Throwable => fail(Option(e.getMessage).getOrElse(e.toString))

object WorkerLayoutService:

  /** The name of the global function that makes the worker. `layout-worker-client.js` defines it, and Vite builds
    * the worker as its own bundle. A page with no such function (the tests) has no worker.
    */
  val FactoryName = "graphExplorerLayoutWorker"

  /** The global function [[FactoryName]]. Scala.js reads a global only by a fixed name. */
  private def factory: js.Dynamic = js.Dynamic.global.globalThis.graphExplorerLayoutWorker

  /** Start the layout worker of the page, with `fallback` for a failure. None when the page cannot make the worker.
    */
  def start(fallback: LayoutService): Option[WorkerLayoutService] =
    if js.typeOf(factory) != "function" then
      dom.console.warn(s"[layout] The page has no layout worker ($FactoryName). The layouts run on the page.")
      None
    else
      try
        val worker  = factory().asInstanceOf[dom.Worker]
        val service = WorkerLayoutService(message => worker.postMessage(message), fallback)
        worker.onmessage = (e: dom.MessageEvent) => service.receive(e.data.asInstanceOf[js.Any])
        worker.onerror = (e: dom.ErrorEvent) =>
          e.preventDefault()
          service.fail(Option(e.message).filter(_.nonEmpty).getOrElse("the worker did not load"))
          worker.terminate()
        val messageError: js.Function1[dom.MessageEvent, Unit] = _ => service.fail("a message did not arrive")
        worker.asInstanceOf[js.Dynamic].onmessageerror = messageError
        Some(service)
      catch
        case e: Throwable =>
          dom.console.warn(s"[layout] The layout worker did not start (${e.getMessage}). The layouts run on the page.")
          None
