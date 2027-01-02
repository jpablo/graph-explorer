package org.jpablo.graphexplorer.viewer.state

import com.raquo.airstream.eventbus.EventBus
import com.raquo.airstream.ownership.{ManualOwner, Owner}
import munit.FunSuite
import org.jpablo.graphexplorer.gxcore.model.{DiagramLayout, LayoutPoint}
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.models.{Arrow, ArrowEndpointId, ElementIds, NodeId}
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The edge cases E1 to E8 of the review of the manual mode (ADR 0004), in the state of the viewer.
  *
  *   - E3: a stored browser layout that this build cannot read stays, until the person changes the layout.
  *   - E4: the offset from the drawing to the layout comes from the layout of the drawing.
  *   - E6: a move of an end of an arrow and a reverse of an arrow keep the bends under the new key.
  */
class ManualReviewESpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "ManualReviewESpec"

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  override def munitFixtures = List(mockStorageFixture())

  private val a = NodeId("a")
  private val b = NodeId("b")
  private val c = NodeId("c")

  private final class View(val state: ViewerState)(using Owner):
    val drawing = state.svgWithPositions.observe
    def layout: DiagramLayout = state.layout.now()
    def gesture(): Unit       = state.history.markGesture()

    /** The arrows from `from` to `to`, in the order of the source. */
    def arrows(from: NodeId, to: NodeId): Vector[Arrow] =
      state.fullGraphNow().arrows.values.toVector.filter(x => x.source == from && x.target == to).sortBy(_.seq)

  private def withView(name: String, source: String)(body: Owner ?=> View => Future[Unit]): Future[Unit] =
    val owner = ManualOwner()
    TestHelpers.sharedGraphviz
      .flatMap: graphviz =>
        given Owner = owner
        val view = View(ViewerState(ViewTarget.diagram(name), graphviz, initialSource = Some(source)))
        Waits
          .settle(view.state.fullGraphNow().nodeIds.nonEmpty && view.drawing.now().nonEmpty, timeoutMs = 10000)
          .flatMap: _ =>
            check(view.state.fullGraphNow().nodeIds.nonEmpty, "precondition: the diagram did not load")
            body(view)
      .transform: outcome =>
        owner.killSubscriptions()
        outcome

  /** A manual layout with a place for each of a, b and c. */
  private def placeAll(view: View): Unit =
    view.gesture()
    view.state.placeNodes(Map(a -> LayoutPoint(0, 0), b -> LayoutPoint(100, 0), c -> LayoutPoint(200, 90)))

  private val bends = Vector(LayoutPoint(20, 40), LayoutPoint(60, 50))

  // ------------------------------------------------------------ E6: the keys of the bends after an edit of an arrow

  test("E6: a move of the end of an arrow keeps its bends under the new key, in the step of the move"):
    withView("e6-move-end", "digraph G {\n  a -> b\n  a -> b\n  b -> c\n}"): view =>
      placeAll(view)
      val Vector(first, second) = view.arrows(a, b): @unchecked
      view.gesture()
      view.state.setArrowBends(first.id, bends)
      view.state.setArrowBends(second.id, Vector(LayoutPoint(50, -30)))
      val before = view.layout
      same(before.bends("a->b#1"), bends, "precondition: the bends of the first arrow")
      view.gesture()
      view.state.moveArrowEndpoint(first.id, ArrowEndpointId.TargetId(c))
      check(view.arrows(a, c).size == 1, s"precondition: the move did not happen: ${view.state.fullGraphNow().arrows.keySet}")
      same(view.layout.bends("a->c#1"), bends, s"the moved arrow lost its bends: ${view.layout.arrows}")
      same(view.layout.bends("a->b#1"), Vector(LayoutPoint(50, -30)), s"the parallel arrow did not get its new key: ${view.layout.arrows}")
      check(!view.layout.arrows.contains("a->b#2"), s"an old key stayed as an orphan: ${view.layout.arrows}")
      view.state.history.undo()
      same(view.layout, before, "one undo did not give back the layout of before the move")
      // The graph of an undo comes with the paced parse of the text.
      Waits.settle(view.arrows(a, b).size == 2, timeoutMs = 5000).map: _ =>
        check(view.arrows(a, b).size == 2, "one undo did not give back the arrow")

  test("E6: a reverse of an arrow keeps its bends in the reverse order, in the step of the reverse"):
    withView("e6-reverse", "digraph G {\n  a -> b\n  b -> c\n}"): view =>
      placeAll(view)
      val Vector(arrow) = view.arrows(a, b): @unchecked
      view.gesture()
      view.state.setArrowBends(arrow.id, bends)
      val before = view.layout
      view.gesture()
      view.state.selection.set(ElementIds.from(arrow.id))
      view.state.selection.reverseArrows()
      check(view.arrows(b, a).size == 1, "precondition: the reverse did not happen")
      same(view.layout.bends("b->a#1"), bends.reverse, s"the reversed arrow lost its bends: ${view.layout.arrows}")
      check(!view.layout.arrows.contains("a->b#1"), s"the old key stayed as an orphan: ${view.layout.arrows}")
      view.state.history.undo()
      same(view.layout, before, "one undo did not give back the layout of before the reverse")
      Future.unit

  // The id of an arrow has its ports, and the key of its bends has them too (`FreeLayout.arrowKeys`).
  test("E6: a reverse of an arrow with ports keeps the bends and the port of each node"):
    withView("e6-reverse-ports", "digraph G {\n  a:w -> b:e\n  b -> c\n}"): view =>
      placeAll(view)
      val Vector(arrow) = view.arrows(a, b): @unchecked
      same((arrow.drawnSourcePort, arrow.drawnTargetPort), (Some("w"), Some("e")), "precondition: the ports of the text")
      view.gesture()
      view.state.setArrowBends(arrow.id, bends)
      view.gesture()
      view.state.selection.set(ElementIds.from(arrow.id))
      view.state.selection.reverseArrows()
      val Vector(reversed) = view.arrows(b, a): @unchecked
      same((reversed.drawnSourcePort, reversed.drawnTargetPort), (Some("e"), Some("w")), s"the ports of ${reversed.id}")
      same(view.state.bendsNow(reversed.id), bends.reverse, s"the reversed arrow lost its bends: ${view.layout.arrows}")
      same(view.layout.arrows.keySet, Set("b:e->a:w#1"), "the keys of the bends")
      same(view.state.selection.now().classify.arrows, Set(reversed.id), "the selection does not follow the arrow")
      Future.unit

  // ------------------------------------------------------------ E4: the offset of a drawing

  test("E4: while the drawing of a move is not there yet, the offset comes from the layout of the drawing"):
    withView("e4-offset", "digraph G {\n  a -> b\n  b -> c\n}"): view =>
      view.gesture()
      view.state.freezeLayout()
      Waits.settle(view.layout.hasPositions, timeoutMs = 5000).flatMap: _ =>
        val settled = view.state.layoutOffsetNow()
        check(view.layout.hasPositions, "precondition: Freeze stored no position")
        // A reader of the layout that comes before the new drawing: the state has the new layout, and the drawing is
        // still the drawing of the old layout.
        val seen  = scala.collection.mutable.Buffer.empty[((Double, Double), Boolean)]
        val owner = ManualOwner()
        val old   = view.drawing.now()
        view.state.drawnLayout.changes.foreach(_ => seen += (view.state.layoutOffsetNow() -> (view.drawing.now() eq old)))(using owner)
        view.gesture()
        view.state.moveNodesBy(view.state.fullGraphNow().nodeIds, 90, 45)
        owner.killSubscriptions()
        check(seen.nonEmpty, "precondition: the layout did not change")
        check(seen.exists(_._2), s"precondition: the reader came after the new drawing: $seen")
        seen.filter(_._2).foreach: (offset, _) =>
          check(
            math.abs(offset._1 - settled._1) < 0.01 && math.abs(offset._2 - settled._2) < 0.01,
            s"the offset of the old drawing came from the new layout: $offset, the drawing has $settled"
          )
        Future.unit

  // ------------------------------------------------------------ E5: the precision of a drawn place

  test("E5: the drawing gives the place of a node with two decimals, also far from the origin"):
    withView("e5-precision", "digraph G {\n  a -> b\n  b -> c\n}"): view =>
      view.gesture()
      view.state.placeNodes(Map(a -> LayoutPoint(0, 0), b -> LayoutPoint(12345.68, 10), c -> LayoutPoint(23456.79, -7654.32)))
      Waits.settle(view.drawing.now().exists(_.nodePositions.get("b").exists(_.x > 10000)), timeoutMs = 5000).flatMap: _ =>
        val drawn = view.drawing.now().get.nodePositions
        val pa    = drawn("a")
        for (id, want) <- Seq("b" -> LayoutPoint(12345.68, 10), "c" -> LayoutPoint(23456.79, -7654.32)) do
          val p = drawn(id)
          check(
            math.abs(p.x - pa.x - want.x) <= 0.011 && math.abs(p.y - pa.y - want.y) <= 0.011,
            s"the drawn place of $id is not exact: ${LayoutPoint(p.x - pa.x, p.y - pa.y)}, the pin is $want"
          )
        val (dx, dy) = view.state.layoutOffsetNow()
        val placeOfC = LayoutPoint(drawn("c").x + dx, drawn("c").y + dy)
        check(math.abs(placeOfC.x - 23456.79) <= 0.011 && math.abs(placeOfC.y + 7654.32) <= 0.011, s"the place of c from the offset: $placeOfC")
        Future.unit

  // ------------------------------------------------------------ E3: a stored layout that this build cannot read

  /** The key of the payload of the browser diagram `id` in `localStorage` (see `BrowserLibrary.diagramKey`). */
  private def payloadKey(id: String): String = s"[StoredString]graph-explorer.project.$id"

  /** The text of the layout in the stored payload of the browser diagram `id`. */
  private def storedLayoutText(id: String): String =
    Option(dom.window.localStorage.getItem(payloadKey(id))).fold(""): json =>
      ujson.read(json).obj.get("layout").fold("")(_.str)

  private val newerLayout = """{"version": 2, "manual": true, "nodes": {"a": {"x": 1, "y": 2}}, "shapes": {}}"""

  test("E3: a stored layout of a newer version stays after an edit, the view tells the person once, and a change of the layout replaces it"):
    val id = "e3-newer-layout"
    val payload = ujson.Obj(
      "projectName" -> "E3",
      "source"      -> "digraph G {\n  a -> b\n}",
      "layout"      -> newerLayout
    )
    dom.window.localStorage.setItem(payloadKey(id), ujson.write(payload))
    val owner  = ManualOwner()
    val errors = EventBus[String]()
    val infos  = EventBus[String]()
    val seen   = scala.collection.mutable.Buffer.empty[String]
    errors.events.foreach(seen += _)(using owner)
    infos.events.foreach(seen += _)(using owner)
    TestHelpers.sharedGraphviz
      .flatMap: graphviz =>
        given Owner = owner
        val view = View(ViewerState(ViewTarget.diagram(id), graphviz, errorBus = errors, infoBus = infos))
        Waits
          .settle(view.state.fullGraphNow().nodeIds.nonEmpty && view.drawing.now().nonEmpty, timeoutMs = 10000)
          .flatMap(_ => Waits.after(50))
          .flatMap: _ =>
            check(view.layout == DiagramLayout.empty, s"precondition: this build read the newer layout: ${view.layout}")
            // An edit of the source saves the diagram. The stored layout stays.
            view.gesture()
            view.state.sourceText.set("digraph G {\n  a -> b\n  b -> c\n}")
            Waits.after(50).flatMap: _ =>
              same(storedLayoutText(id), newerLayout, "the autosave of an edit wrote over the stored layout")
              val notices = seen.filter(_.contains("newer"))
              check(notices.size == 1, s"the view did not tell the person one time about the newer layout: $seen")
              // A change of the layout by the person replaces the stored text.
              view.gesture()
              view.state.freezeLayout()
              Waits.after(50).map: _ =>
                val stored = storedLayoutText(id)
                check(stored != newerLayout && DiagramLayout.parse(stored).exists(_.isManual), s"the change of the layout did not replace the stored text: $stored")
                check(seen.count(_.contains("newer")) == 1, s"the view told the person again: $seen")
      .transform: outcome =>
        owner.killSubscriptions()
        dom.window.localStorage.removeItem(payloadKey(id))
        outcome
