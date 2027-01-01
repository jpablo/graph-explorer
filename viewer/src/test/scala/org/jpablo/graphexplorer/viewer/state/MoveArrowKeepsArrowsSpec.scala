package org.jpablo.graphexplorer.viewer.state

import com.raquo.airstream.ownership.{ManualOwner, Owner}
import munit.FunSuite
import org.jpablo.graphexplorer.gxcore.model.LayoutPoint
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.models.{Arrow, ArrowEndpointId, ArrowId, NodeId}
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** A move of an arrow end to the ends of a different arrow keeps the two arrows, in the graph, in the text, in the
  * selection and in the layout (`ViewerGraph.moveArrowEndpoint`).
  */
class MoveArrowKeepsArrowsSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "MoveArrowKeepsArrowsSpec"

  // A munit failure arrives with no message through the Scala.js test bridge. An AssertionError keeps its message, and the
  // bridge can drop the line of a test. Thus the check also prints the message.
  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then
      println(s"[$checkPrefix] $clue")
      throw AssertionError(s"[$checkPrefix] $clue")

  override def munitFixtures = List(mockStorageFixture())

  private val a = NodeId("a")
  private val b = NodeId("b")
  private val c = NodeId("c")

  private def withState(name: String, source: String)(body: ViewerState => Future[Unit]): Future[Unit] =
    val owner = ManualOwner()
    TestHelpers.sharedGraphviz
      .flatMap: graphviz =>
        given Owner = owner
        val state   = ViewerState(ViewTarget.diagram(name), graphviz, initialSource = Some(source))
        val drawing = state.svgWithPositions.observe
        def isReady =
          state.loadStatus.now() == DiagramLoadStatus.Ready && state.fullGraphNow().nodeIds.contains(c) && drawing.now().nonEmpty
        Waits.settle(isReady, timeoutMs = 10000).flatMap: _ =>
          check(isReady, s"precondition: the diagram did not load. The status is ${state.loadStatus.now()}")
          body(state)
      .transform: outcome =>
        owner.killSubscriptions()
        outcome

  private def arrowIds(state: ViewerState): Set[String] = state.fullGraphNow().arrows.keySet.map(_.value).toSet

  private def onlyArrow(state: ViewerState, source: NodeId, target: NodeId): Arrow =
    val found = state.fullGraphNow().arrows.values.filter(x => x.source == source && x.target == target).toVector
    check(found.size == 1, s"precondition: one arrow ${source.value} -> ${target.value}: ${arrowIds(state)}")
    found.head

  /** The count of the lines of the text with an arrow from `source` to `target`. */
  private def linesWith(state: ViewerState, source: String, target: String): Int =
    state.sourceText.now().linesIterator.count(_.replace("\"", "").matches(s"\\s*$source\\s*--?>\\s*$target\\b.*"))

  // A Mermaid load numbers the arrows for each pair of nodes. Thus the first move after the load can give an id that is
  // not free.
  test("a move of an end in a Mermaid diagram keeps the two arrows in the graph and in the text"):
    withState("move-keeps-mermaid", "flowchart LR\n  a --> c\n  b --> c\n"): state =>
      same(arrowIds(state), Set("a->c/1", "b->c/1"), "precondition: the numbers of the arrows")
      state.moveArrowEndpoint(ArrowId("a->c/1"), ArrowEndpointId.SourceId(b))
      same(arrowIds(state), Set("b->c/1", "b->c/2"), "the arrows after the move")
      same(state.selection.now().ids.map(_.toString), Set("b->c/2"), "the selection is the moved arrow")
      Waits.settle(linesWith(state, "b", "c") == 2, timeoutMs = 2000).map: _ =>
        same(linesWith(state, "b", "c"), 2, s"the text has the two arrows:\n${state.sourceText.now()}")

  test("a move of an end to the ends of a new arrow keeps the two arrows in the graph and in the text"):
    withState("move-keeps-dot", "digraph G { x -> y; a -> c; b }"): state =>
      state.addArrow(b, c)
      same(arrowIds(state), Set("a->c/1", "b->c/1", "x->y/0"), "precondition: the numbers of the arrows")
      state.moveArrowEndpoint(ArrowId("a->c/1"), ArrowEndpointId.SourceId(b))
      same(arrowIds(state), Set("b->c/1", "b->c/2", "x->y/0"), "the arrows after the move")
      same(state.selection.now().ids.map(_.toString), Set("b->c/2"), "the selection is the moved arrow")
      Waits.settle(linesWith(state, "b", "c") == 2, timeoutMs = 2000).map: _ =>
        same(linesWith(state, "b", "c"), 2, s"the text has the two arrows:\n${state.sourceText.now()}")

  test("a move of an end to the ends of a new arrow keeps the bends of the two arrows, and one undo gives them back"):
    withState("move-keeps-bends", "digraph G { x -> y; a -> c; b }"): state =>
      state.history.markGesture()
      state.addArrow(b, c)
      state.history.markGesture()
      state.placeNodes(Map(a -> LayoutPoint(0, 0), b -> LayoutPoint(100, 0), c -> LayoutPoint(200, 90)))
      val moved = Vector(LayoutPoint(20, 40), LayoutPoint(60, 50))
      val other = Vector(LayoutPoint(150, -30))
      state.history.markGesture()
      state.setArrowBends(onlyArrow(state, a, c).id, moved)
      state.setArrowBends(onlyArrow(state, b, c).id, other)
      val before = state.layout.now()
      state.history.markGesture()
      state.moveArrowEndpoint(onlyArrow(state, a, c).id, ArrowEndpointId.SourceId(b))
      val after = state.layout.now()
      same(Set(after.bends("b->c#1"), after.bends("b->c#2")), Set(moved, other), s"the bends after the move: ${after.arrows}")
      check(!after.arrows.contains("a->c#1"), s"an old key stayed: ${after.arrows}")
      state.history.undo()
      same(state.layout.now(), before, "one undo gives back the layout of before the move")
      Waits.settle(state.fullGraphNow().arrows.values.exists(_.source == a), timeoutMs = 5000).map: _ =>
        same(state.fullGraphNow().arrows.size, 3, s"one undo gives back the three arrows: ${arrowIds(state)}")
        val _ = onlyArrow(state, a, c)
