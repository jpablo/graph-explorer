package org.jpablo.graphexplorer.viewer.backends.graphviz

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.airstream.state.Var
import com.raquo.laminar.api.L.Val
import munit.FunSuite
import org.jpablo.graphexplorer.layoutworker.{LayoutOutputs, LayoutRequest, LayoutWorkerMain}
import org.jpablo.graphexplorer.viewer.backends.{DiagramRenderInputs, RenderState}
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.{VizJS, simplegraph}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.utils.TimerHelpers

import scala.collection.mutable
import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.{Future, Promise}
import scala.scalajs.js

/** The render of [[GraphvizRenderer]] with a layout service that completes later (the worker), and with the inline
  * service.
  */
class AsyncGraphvizRenderSpec extends FunSuite with TimerHelpers:

  private lazy val viz = VizJS.instance().toFuture

  /** A service that runs each layout on the page after a delay. It does not drop superseded layouts: the renderer
    * itself must drop an old result.
    */
  private final class DelayedService(onPage: LayoutService, delays: Iterator[Int]) extends LayoutService:
    def synchronous = false
    def render(request: LayoutRequest, turn: Option[LayoutTurn]): Future[LayoutOutputs] =
      val p = Promise[LayoutOutputs]()
      js.timers.setTimeout(delays.next().toDouble)(p.completeWith(onPage.render(request, None)))
      p.future

  /** A Graphviz with a fake worker: the code of the real worker in this page, with an answer after `delayMs`. */
  private def withFakeWorker(delayMs: Int): Future[Graphviz] =
    viz.map: v =>
      Graphviz(
        v,
        onPage =>
          lazy val service: WorkerLayoutService = WorkerLayoutService(
            message => js.timers.setTimeout(delayMs.toDouble)(service.receive(LayoutWorkerMain.answer(message, None))),
            onPage
          )
          service
      )

  private def graphOf(graphviz: Graphviz, dot: String): ViewerGraph =
    simplegraph.toViewerGraph(graphviz.textToSimpleGraph(dot).get).toVisibleGraph()

  /** The names of the nodes of a drawing. */
  private def nodesOf(state: RenderState): Set[String] =
    state.drawing.fold(Set.empty[String])(_.nodePositions.keySet)

  private final class Rendered(graphviz: Graphviz, first: ViewerGraph):
    val graph       = Var(first)
    var beforeDraws = 0
    val owner       = ManualOwner()
    val states      = mutable.ArrayBuffer.empty[RenderState]
    private val inputs = DiagramRenderInputs(
      visibleGraph = graph.signal,
      sourceText = Val(""),
      viewDiffersFromSource = Val(true),
      beforeDraw = _ => beforeDraws += 1
    )
    private val signal   = GraphvizRenderer(graphviz).render(inputs)
    private val observed = signal.observe(using owner)
    signal.foreach(states += _)(using owner)
    def now: RenderState = observed.now()

  test("with the inline service, the new drawing comes in the call that changed the graph"):
    viz.map: v =>
      val graphviz = Graphviz(v)
      val view     = Rendered(graphviz, graphOf(graphviz, "digraph { a -> b }"))
      assertEquals(nodesOf(view.now), Set("a", "b"))
      view.graph.set(graphOf(graphviz, "digraph { c -> d }"))
      assertEquals(nodesOf(view.now), Set("c", "d"))
      assert(view.states.forall(!_.isPending), s"a state was pending: ${view.states}")
      assertEquals(view.beforeDraws, 2)
      view.owner.killSubscriptions()

  test("with the worker, the render is Pending with the old drawing, and then Drawn"):
    withFakeWorker(30).flatMap: graphviz =>
      val first = graphOf(graphviz, "digraph { a -> b }")
      val view  = Rendered(graphviz, first)
      assert(view.now.isPending)
      waitFor("the first drawing")(view.now.drawing.isDefined).flatMap: _ =>
        assertEquals(nodesOf(view.now), Set("a", "b"))
        view.graph.set(graphOf(graphviz, "digraph { c -> d }"))
        view.now match
          case RenderState.Pending(Some(old)) => assertEquals(old.nodePositions.keySet, Set("a", "b"))
          case other                          => fail(s"not Pending with the old drawing: $other")
        waitFor("the new drawing")(nodesOf(view.now) == Set("c", "d")).map: _ =>
          assert(!view.now.isPending)
          assertEquals(view.beforeDraws, 0, "an async render does not call beforeDraw")
          view.owner.killSubscriptions()

  test("with the worker, only the latest edit is drawn"):
    withFakeWorker(30).flatMap: graphviz =>
      val view = Rendered(graphviz, graphOf(graphviz, "digraph { a -> b }"))
      waitFor("the first drawing")(view.now.drawing.isDefined).flatMap: _ =>
        view.graph.set(graphOf(graphviz, "digraph { c -> d }"))
        view.graph.set(graphOf(graphviz, "digraph { e -> f }"))
        waitFor("the newest drawing")(nodesOf(view.now) == Set("e", "f")).flatMap: _ =>
          after(100):
            val drawn = view.states.collect { case RenderState.Drawn(d) => d.nodePositions.keySet }
            assertEquals(drawn.toSeq, Seq(Set("a", "b"), Set("e", "f")))
            assertEquals(nodesOf(view.now), Set("e", "f"))
            view.owner.killSubscriptions()

  test("a result that comes after the result of a newer edit does not replace the newer drawing"):
    viz.flatMap: v =>
      // The first edit waits 150 ms, and the second edit 10 ms: the old result comes last.
      val graphviz = Graphviz(v, onPage => DelayedService(onPage, Iterator(0, 150, 10)))
      val view     = Rendered(graphviz, graphOf(graphviz, "digraph { a -> b }"))
      waitFor("the first drawing")(view.now.drawing.isDefined).flatMap: _ =>
        view.graph.set(graphOf(graphviz, "digraph { c -> d }"))
        view.graph.set(graphOf(graphviz, "digraph { e -> f }"))
        after(300):
          assertEquals(nodesOf(view.now), Set("e", "f"))
          val drawn = view.states.collect { case RenderState.Drawn(d) => d.nodePositions.keySet }
          assert(!drawn.contains(Set("c", "d")), s"the old result was drawn: $drawn")
          view.owner.killSubscriptions()

  test("after a failure of the worker, the render is inline again"):
    withFakeWorker(10).flatMap: graphviz =>
      val view = Rendered(graphviz, graphOf(graphviz, "digraph { a -> b }"))
      waitFor("the first drawing")(view.now.drawing.isDefined).map: _ =>
        graphviz.layouts match
          case w: WorkerLayoutService => w.fail("test")
          case other                  => fail(s"not the worker service: $other")
        view.graph.set(graphOf(graphviz, "digraph { g -> h }"))
        assertEquals(nodesOf(view.now), Set("g", "h"), "after a failure of the worker the render is inline")
        view.owner.killSubscriptions()

  test("the library draws a thumbnail with the worker"):
    withFakeWorker(10).flatMap: graphviz =>
      graphviz
        .textToSvgOnlyAsync(org.jpablo.graphexplorer.viewer.formats.dot.DotText("digraph { x -> y }"))
        .map: svg =>
          assert(svg.querySelectorAll("g.node").length == 2)

end AsyncGraphvizRenderSpec
