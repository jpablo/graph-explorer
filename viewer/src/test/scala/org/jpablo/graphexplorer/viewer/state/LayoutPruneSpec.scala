package org.jpablo.graphexplorer.viewer.state

import com.raquo.airstream.ownership.{ManualOwner, Owner}
import munit.FunSuite
import org.jpablo.graphexplorer.gxcore.model.{DiagramLayout, LayoutPoint}
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.models.{Arrow, ArrowId, ElementIds, NodeId}
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** A canvas edit that deletes nodes or arrows removes their places and their bends from the layout (ADR 0004, B6).
  *
  * Before, the layout kept the place of a deleted node and the bends of a deleted arrow. A new node with the same id
  * then went to the old place, a new arrow with the same ends took the old bends, and the next parallel arrow took
  * the bends of the deleted arrow. The removal is in the same step of the history as the edit of the graph, so one
  * undo puts back the two.
  */
class LayoutPruneSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "LayoutPruneSpec"

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  override def munitFixtures = List(mockStorageFixture())

  private val a = NodeId("a")
  private val b = NodeId("b")
  private val c = NodeId("c")

  private val bendsOne = Vector(LayoutPoint(10, 10))
  private val bendsTwo = Vector(LayoutPoint(20, -20), LayoutPoint(30, -30))

  private final class View(val state: ViewerState):
    def layout: DiagramLayout = state.layout.now()
    def gesture(): Unit       = state.history.markGesture()

    /** The arrows from `from` to `to`, in the order of the source. */
    def arrows(from: NodeId, to: NodeId): Vector[Arrow] =
      state.fullGraphNow().arrows.values.toVector.filter(x => x.source == from && x.target == to).sortBy(_.seq)

    def delete(ids: ArrowId | NodeId*): Unit =
      gesture()
      state.selection.set(ElementIds(ids.toSet))
      state.selection.deleteSelection()

  private def withView(name: String, source: String)(body: Owner ?=> View => Future[Unit]): Future[Unit] =
    val owner = ManualOwner()
    TestHelpers.sharedGraphviz
      .flatMap: graphviz =>
        given Owner = owner
        val view = View(ViewerState(ViewTarget.diagram(name), graphviz, initialSource = Some(source)))
        Waits
          .settle(view.state.fullGraphNow().nodeIds.nonEmpty, timeoutMs = 10000)
          .flatMap: _ =>
            check(view.state.fullGraphNow().nodeIds.nonEmpty, "precondition: the diagram did not load")
            body(view)
      .transform: outcome =>
        owner.killSubscriptions()
        outcome

  /** A manual layout with a place for each of a, b and c. */
  private def placeAll(view: View): Unit =
    view.gesture()
    view.state.placeNodes(Map(a -> LayoutPoint(0, 0), b -> LayoutPoint(100, 0), c -> LayoutPoint(200, 0)))

  test("(a) a deleted node loses its place, and a new node with the same id gets an automatic place"):
    withView("prune-node", "digraph G {\n  a -> b\n  b -> c\n}"): view =>
      placeAll(view)
      val placed = view.layout
      view.delete(c)
      check(!view.state.fullGraphNow().nodeIds.contains(c), "precondition: the delete did not remove c")
      same(view.layout.point("c"), None, "the layout kept the place of the deleted node")
      check(view.layout.isManual, s"the delete took the diagram out of the manual mode: ${view.layout}")
      // The new node of the new-arrow control of a: no place, and the first free id, `c`.
      view.gesture()
      view.state.selection.set(ElementIds.from(a))
      view.state.addNodeWithSmartConnection(at = None)
      check(view.state.fullGraphNow().nodeIds.contains(c), s"precondition: the new node is not c: ${view.state.fullGraphNow().nodeIds}")
      // The new node gets a place that the render computes (ADR 0004), in the step of the new node: not the place
      // of the deleted node.
      check(view.layout.point("c") != placed.point("c"), s"the new node c got the place of the deleted node c: ${view.layout.point("c")}")
      // One undo of the new node, and one undo of the delete.
      view.state.history.undo()
      view.state.history.undo()
      same(view.layout, placed, "one undo of the delete did not put back the place of c")
      for _ <- Waits.settle(view.state.sourceText.now().contains("b -> c"), timeoutMs = 5000)
      yield check(view.state.sourceText.now().contains("b -> c"), s"the undo did not put back the node c: ${view.state.sourceText.now()}")

  test("(b) a deleted arrow loses its bends, and a new arrow with the same ends has no bends"):
    withView("prune-arrow", "digraph G {\n  a -> b\n}"): view =>
      placeAll(view)
      val arrow = view.arrows(a, b).head
      view.gesture()
      view.state.setArrowBends(arrow.id, bendsOne)
      val withBends = view.layout
      check(withBends.bends("a->b#1") == bendsOne, s"precondition: the bends of a->b: $withBends")
      view.delete(arrow.id)
      same(view.arrows(a, b).size, 0, "precondition: the delete did not remove a->b")
      same(view.layout.arrows, Map.empty, "the layout kept the bends of the deleted arrow")
      view.state.history.undo()
      same(view.layout, withBends, "one undo of the delete did not put back the bends")
      for
        // The undo puts back the text, and the parse of the text gives the graph.
        _ <- Waits.settle(view.arrows(a, b).size == 1, timeoutMs = 5000)
        _ = same(view.arrows(a, b).size, 1, "one undo of the delete did not put back the arrow")
        _ = view.state.history.redo()
        _ <- Waits.settle(view.arrows(a, b).isEmpty, timeoutMs = 5000)
        _ = same(view.layout.arrows, Map.empty, "the redo of the delete put back the bends")
        _ = view.gesture()
        _ = view.state.addArrow(a, b)
      yield
        val drawn = view.arrows(a, b)
        same(drawn.size, 1, "precondition: the new arrow a->b")
        same(view.state.bendsNow(drawn.head.id), Vector.empty, "the new arrow took the bends of the deleted arrow")

  test("(c) after the delete of one of two parallel arrows, the other arrow keeps its own bends"):
    withView("prune-parallel", "digraph G {\n  a -> b\n  a -> b\n}"): view =>
      placeAll(view)
      val Vector(first, second) = view.arrows(a, b): @unchecked
      view.gesture()
      view.state.setArrowBends(first.id, bendsOne)
      view.state.setArrowBends(second.id, bendsTwo)
      val withBends = view.layout
      check(
        withBends.bends("a->b#1") == bendsOne && withBends.bends("a->b#2") == bendsTwo,
        s"precondition: the bends of the two arrows: ${withBends.arrows}"
      )
      view.delete(first.id)
      val left = view.arrows(a, b)
      same(left.size, 1, "precondition: the delete did not remove one arrow")
      same(view.state.bendsNow(left.head.id), bendsTwo, "the arrow that stays did not keep its own bends")
      same(view.layout.arrows.keySet, Set("a->b#1"), "the layout kept a stale key")
      view.state.history.undo()
      same(view.layout, withBends, "one undo of the delete did not put back the bends of the two arrows")
      for _ <- Waits.settle(view.arrows(a, b).size == 2, timeoutMs = 5000)
      yield
        same(view.arrows(a, b).size, 2, "one undo of the delete did not put back the arrow")
        same(view.state.bendsNow(view.arrows(a, b).head.id), bendsOne, "the first arrow after the undo")

  test("an edit of the source keeps the place of a node that the edit removes"):
    withView("prune-source", "digraph G {\n  a -> b\n  b -> c\n}"): view =>
      placeAll(view)
      val placed = view.layout
      view.gesture()
      view.state.sourceText.set("digraph G {\n  a -> b\n}")
      for _ <- Waits.settle(!view.state.fullGraphNow().nodeIds.contains(c), timeoutMs = 5000)
      yield
        check(!view.state.fullGraphNow().nodeIds.contains(c), "precondition: the edit did not remove c")
        same(view.layout, placed, "an edit of the source removed the place of c")
