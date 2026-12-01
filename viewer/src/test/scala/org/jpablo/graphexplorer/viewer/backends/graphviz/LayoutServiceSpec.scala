package org.jpablo.graphexplorer.viewer.backends.graphviz

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.html.ImageDim
import org.jpablo.graphexplorer.layoutworker.*

import scala.collection.mutable
import scala.concurrent.Future
import scala.scalajs.js
import scala.util.{Failure, Success}

/** The protocol of the layout worker and the queue of [[WorkerLayoutService]], with a fake worker in this page.
  *
  * The fake worker is the code of the real worker ([[LayoutWorkerMain.answer]]): only the transport is fake. The
  * test decides when the worker answers.
  */
class LayoutServiceSpec extends FunSuite:

  private def request(dot: String): LayoutRequest = LayoutRequest.of(dot, Seq("svg", "json0"), ImageDim.empty)

  private val inline = LayoutService.Inline(request => LayoutEngine.render(request, sys.error("no viz-js in this test")))

  /** A fake worker: it keeps each message, and it answers the oldest message when the test calls [[answer]]. */
  private final class FakeWorker:
    val received                     = mutable.ArrayBuffer.empty[js.Any]
    private val open                 = mutable.Queue.empty[js.Any]
    lazy val service: WorkerLayoutService = WorkerLayoutService(message => { received += message; open.enqueue(message) }, inline)

    /** The ids of the requests that the worker got, in order. */
    def ids: Seq[Int] = received.toSeq.map(m => LayoutProtocol.decodeRequest(m).get._1)

    /** The worker answers its oldest request. */
    def answer(): Unit = service.receive(LayoutWorkerMain.answer(open.dequeue(), None))

    def hasOpen: Boolean = open.nonEmpty

  private def isSuperseded(f: Future[LayoutOutputs]): Boolean =
    f.value match
      case Some(Failure(_: LayoutService.Superseded)) => true
      case _                                          => false

  private def succeeded(f: Future[LayoutOutputs]): Boolean = f.value.exists(_.isSuccess)

  test("a request and an answer keep each field over the protocol"):
    val req = LayoutRequest("digraph { a -> b }", Seq("svg", "json0"), Map("x.png" -> ImageDim(10, 20)), LayoutEngineChoice.Viz)
    assertEquals(LayoutProtocol.decodeRequest(LayoutProtocol.encodeRequest(7, req)).get, 7 -> req)
    val out = LayoutOutputs("success", Map("svg" -> "<svg/>", "json0" -> "{}"), "a warning")
    assertEquals(LayoutProtocol.decodeResponse(LayoutProtocol.encodeResponse(8, Right(out))).get, 8 -> Right(out))
    assertEquals(LayoutProtocol.decodeResponse(LayoutProtocol.encodeResponse(9, Left("boom"))).get, 9 -> Left("boom"))

  test("the engine of a request comes from the `layout` attribute, as on the page"):
    assertEquals(request("digraph { a -> b }").engine, LayoutEngineChoice.Dot)
    assertEquals(request("digraph { layout=dot; a -> b }").engine, LayoutEngineChoice.Dot)
    assertEquals(request("""digraph { layout="neato"; a -> b }""").engine, LayoutEngineChoice.Viz)

  test("the answer of the worker is the layout of the page, byte for byte"):
    val req = request("digraph { subgraph cluster_g { label=G; a } a -> b [label=x] }")
    val fromWorker = LayoutProtocol.decodeResponse(LayoutWorkerMain.answer(LayoutProtocol.encodeRequest(1, req), None)).get
    assertEquals(fromWorker, 1 -> Right(LayoutEngine.render(req, sys.error("no viz-js"))))

  test("an exception of the layout is a failure answer, and the page gets an exception"):
    val req = LayoutRequest("digraph { a }", Seq("svg"), ImageDim.empty, LayoutEngineChoice.Viz)
    val answer = LayoutProtocol.decodeResponse(LayoutWorkerMain.answer(LayoutProtocol.encodeRequest(3, req), None)).get
    assert(answer._2.isLeft, s"answer: $answer")
    val worker = FakeWorker()
    val f      = worker.service.render(req, None)
    worker.answer()
    f.value match
      case Some(Failure(e)) => assert(e.getMessage.contains("viz-js"), e.getMessage)
      case other            => fail(s"not a failure: $other")

  test("the worker gets one request at a time, and each answer goes to its request"):
    val worker = FakeWorker()
    val a      = worker.service.render(request("digraph { a }"), None)
    val b      = worker.service.render(request("digraph { b }"), None)
    assertEquals(worker.ids, Seq(1))
    worker.answer()
    assertEquals(worker.ids, Seq(1, 2))
    assert(succeeded(a) && b.value.isEmpty)
    assert(a.value.get.get.output("svg").contains(">a</text>"))
    worker.answer()
    assert(b.value.get.get.output("svg").contains(">b</text>"))
    assertEquals(worker.service.pending, 0)

  test("a newer render of the same consumer drops the older layouts that wait and the answer of the one in work"):
    val worker   = FakeWorker()
    val consumer = LayoutConsumer()
    val first    = worker.service.render(request("digraph { a }"), Some(consumer.next()))
    val second   = worker.service.render(request("digraph { b }"), Some(consumer.next()))
    val third    = worker.service.render(request("digraph { c }"), Some(consumer.next()))
    assertEquals(worker.ids, Seq(1))
    worker.answer() // the answer for `first` comes after the newer renders
    assert(isSuperseded(first), s"first: ${first.value}")
    assert(isSuperseded(second), s"second: ${second.value}")
    // The worker did not spend time on `second`.
    assertEquals(worker.ids, Seq(1, 3))
    worker.answer()
    assert(third.value.get.get.output("svg").contains(">c</text>"))

  test("a request of a superseded turn fails at once, and it does not supersede the newer turn"):
    val worker   = FakeWorker()
    val consumer = LayoutConsumer()
    val old      = consumer.next()
    val current  = consumer.next()
    val late     = worker.service.render(request("digraph { a }"), Some(old))
    assert(isSuperseded(late))
    val now = worker.service.render(request("digraph { b }"), Some(current))
    worker.answer()
    assert(succeeded(now))

  test("the passes of one turn, other consumers and thumbnails do not supersede each other"):
    val worker = FakeWorker()
    val one    = LayoutConsumer()
    val two    = LayoutConsumer()
    val turn   = one.next()
    val all = Seq(
      worker.service.render(request("digraph { a }"), Some(turn)),
      worker.service.render(request("digraph { b }"), Some(turn)),
      worker.service.render(request("digraph { c }"), Some(two.next())),
      worker.service.render(request("digraph { d }"), None)
    )
    while worker.hasOpen do worker.answer()
    assert(all.forall(succeeded), all.map(_.value).toString)

  test("a request of a view goes before a request of a thumbnail"):
    val worker   = FakeWorker()
    val consumer = LayoutConsumer()
    worker.service.render(request("digraph { a }"), None)
    worker.service.render(request("digraph { b }"), None)
    worker.service.render(request("digraph { c }"), Some(consumer.next()))
    while worker.hasOpen do worker.answer()
    assertEquals(worker.ids, Seq(1, 3, 2))

  test("when the worker fails, each request runs on the page"):
    val worker = FakeWorker()
    val inWork = worker.service.render(request("digraph { a }"), None)
    val waits  = worker.service.render(request("digraph { b }"), None)
    assert(!worker.service.synchronous)
    worker.service.fail("test")
    assert(succeeded(inWork) && succeeded(waits))
    assert(worker.service.synchronous)
    val later = worker.service.render(request("digraph { c }"), None)
    assert(succeeded(later), "a request after the failure is complete in the call")
    // A late answer of the failed worker changes nothing.
    worker.answer()
    assertEquals(worker.ids, Seq(1))

  test("the inline service is complete in the call"):
    val f = inline.render(request("digraph { a -> b }"), None)
    f.value match
      case Some(Success(out)) => assertEquals(out.status, "success")
      case other              => fail(s"not complete: $other")

end LayoutServiceSpec
