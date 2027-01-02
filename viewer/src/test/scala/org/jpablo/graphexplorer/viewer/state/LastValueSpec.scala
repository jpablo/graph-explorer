package org.jpablo.graphexplorer.viewer.state

import com.raquo.airstream.ownership.ManualOwner
import munit.FunSuite
import org.jpablo.graphexplorer.gxcore.model.LayoutPoint
import org.jpablo.graphexplorer.layoutworker.{LayoutOutputs, LayoutRequest}
import org.jpablo.graphexplorer.viewer.backends.graphviz.{Graphviz, LayoutService, LayoutTurn}
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.VizJS
import org.jpablo.graphexplorer.viewer.models.{ElementIds, GroupId, NodeId}
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** [[LastValue]], and the two values of the viewer that it keeps. A kept value that does not follow one of its inputs
  * is a wrong value on the canvas, so there is one test for each input.
  */
class LastValueSpec extends FunSuite with TestHelpers:

  override def munitFixtures = List(mockStorageFixture())

  private def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[LastValueSpec] $clue")

  // ------------------------------------------------------------------ the helper

  test("the value is computed again only when an input is a different object"):
    var computed = 0
    val last = LastValue[(List[Int], List[Int]), Int]: (a, b) =>
      computed += 1
      a.sum * 10 + b.sum
    val (one, two) = (List(1), List(2))
    check(last((one, two)) == 12 && last((one, two)) == 12 && computed == 1, s"the same inputs: $computed computations")
    check(last((two, two)) == 22 && computed == 2, "a new first input")
    check(last((two, one)) == 21 && computed == 3, "a new second input")
    check(last((one, two)) == 12 && computed == 4, "the class keeps only the last value")
    check(last((List(1), two)) == 12 && computed == 5, "an equal copy is a different object")

  // ------------------------------------------------------------------ the kept values of the viewer

  private val dot =
    """digraph G {
      |  subgraph cluster_x { a; b }
      |  a -> c;
      |  c -> d;
      |}""".stripMargin

  private val (a, c, d) = (NodeId("a"), NodeId("c"), NodeId("d"))
  private val group     = GroupId("x")
  // The box of the collapsed group has the id of the group.
  private val box = NodeId("x")

  /** Five overrides of one method draw as one node (see `StackOpsSpec`). */
  private val stacked =
    (1 to 5)
      .map(i => s"""subgraph cluster_T$i { kind="type"; label="class T$i"; o$i [kind="function"]; } base -> o$i [kind="dispatch"]; o$i -> f [kind="call"];""")
      .mkString("""digraph G { notation="call-graph"; f [kind="function" focus="true"]; base [kind="function"]; """, "\n", "\n}")

  private var owners = List.empty[ManualOwner]

  override def afterEach(context: AfterEach): Unit =
    owners.foreach(_.killSubscriptions())
    owners = Nil

  private def onDiagram(source: String, graphviz: Future[Graphviz] = TestHelpers.sharedGraphviz)(
      body: ViewerState => Future[Unit]
  ): Future[Unit] =
    val owner = ManualOwner()
    owners = owner :: owners
    graphviz.flatMap: graphviz =>
      val state = ViewerState(ViewTarget.diagram("last-value"), graphviz, initialSource = Some(source))(using owner)
      afterMicrotasks(()).flatMap(_ => body(state))

  /** Read the collapsed view, then make `change`, and read it again. */
  private def viewAfter(source: String)(change: ViewerState => Unit)(test: ViewerState => Unit): Future[Unit] =
    onDiagram(source): state =>
      Future:
        check(state.collapsedViewNow() eq state.collapsedViewNow(), "precondition: the viewer does not keep the view")
        change(state)
        test(state)

  test("the collapsed view follows the graph"):
    viewAfter(dot)(s => s.phases.fullGraphV.update(_.addNodeWithId(NodeId("new")))): state =>
      check(state.collapsedViewNow().graph.nodeIds.contains(NodeId("new")), s"${state.collapsedViewNow().graph.nodeIds}")

  test("the collapsed view follows the collapsed groups"):
    viewAfter(dot)(_.metadata.collapsedGroups.set(Set(group))): state =>
      val nodes = state.collapsedViewNow().graph.nodeIds
      check(nodes.contains(box) && !nodes.contains(a), s"$nodes")

  test("the collapsed view and the count of one node follow the hidden elements"):
    viewAfter(dot)(_.hiddenElements.add(Set(d))): state =>
      check(state.collapsedViewNow().hidden.contains(d), s"${state.collapsedViewNow().hidden}")
      check(state.concealedCountNow(c) == (1, 0), s"${state.concealedCountNow(c)}")
      check(state.concealedCountsNow() == Map(c -> (1, 0)), s"${state.concealedCountsNow()}")
      state.hiddenElements.remove(Set(d))
      check(state.concealedCountNow(c) == (0, 0), s"after the node shows again: ${state.concealedCountNow(c)}")

  test("the collapsed view follows the open stacks"):
    viewAfter(stacked)(_.metadata.openStacks.set(Set(NodeId("base")))): state =>
      val nodes = state.collapsedViewNow().graph.nodeIds
      check((1 to 5).forall(i => nodes.contains(NodeId(s"o$i"))), s"$nodes")

  /** Wait for a drawing that is not `before`. */
  private def newDrawing(state: ViewerState, before: Option[AnyRef]): Future[Unit] =
    Waits
      .settle(state.drawingNow().isDefined && !state.drawingNow().zip(before).exists((now, old) => now eq old), timeoutMs = 10000)
      .map(_ => check(!state.drawingNow().zip(before).exists((now, old) => now eq old), "no new drawing"))

  test("the centers of the drawn nodes follow the drawing"):
    onDiagram(dot): state =>
      newDrawing(state, None).flatMap: _ =>
        val before  = state.drawingNow()
        val centers = state.drawnCentersNow()
        check(centers.keySet == Set("a", "b", "c", "d").map(NodeId(_)), s"${centers.keySet}")
        check(state.drawnCentersNow() eq centers, "precondition: the viewer does not keep the centers")
        state.history.markGesture()
        state.placeNodes(Map(c -> LayoutPoint(900, 900)))
        newDrawing(state, before).map: _ =>
          val (from, to) = (centers(c), state.drawnCentersNow()(c))
          check(from != to, s"the center of c is still $from")
          val drawn = state.drawingNow().get.nodePositions("c")
          check(to == LayoutPoint(drawn.x, drawn.y), s"$to is not the place in the drawing: $drawn")

  /** The layouts complete later, as with the worker of the app. Thus the graph can change with no new drawing. */
  private final class LateLayouts(onPage: LayoutService) extends LayoutService:
    def synchronous = false
    def render(request: LayoutRequest, turn: Option[LayoutTurn]): Future[LayoutOutputs] =
      Waits.after(50).flatMap(_ => onPage.render(request, None))

  test("the centers of the drawn nodes follow the graph and the visible graph, also before the next drawing"):
    onDiagram(dot, VizJS.instance().toFuture.map(Graphviz(_, LateLayouts(_)))): state =>
      newDrawing(state, None).flatMap: _ =>
        val before = state.drawingNow()
        state.metadata.collapsedGroups.set(Set(group))
        newDrawing(state, before).map: _ =>
          val drawing = state.drawingNow()
          check(state.drawnCentersNow().keySet == Set(box, c, d), s"collapsed: ${state.drawnCentersNow().keySet}")
          state.metadata.collapsedGroups.set(Set.empty)
          check(state.drawnCentersNow().keySet == Set(c, d), s"the box is gone: ${state.drawnCentersNow().keySet}")
          state.phases.fullGraphV.update(_.removeElements(ElementIds.from(d)))
          check(state.drawnCentersNow().keySet == Set(c), s"the node d is gone: ${state.drawnCentersNow().keySet}")
          check(state.drawingNow().zip(drawing).exists((now, old) => now eq old), "precondition: the drawing is the same")

end LastValueSpec
