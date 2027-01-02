package org.jpablo.graphexplorer.viewer.components.svgCanvas

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.{div, render}
import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.Point
import org.jpablo.graphexplorer.viewer.components.attributes.rows.AttributeRow
import org.jpablo.graphexplorer.viewer.components.attributes.rows.AttributeRow.InputElement
import org.jpablo.graphexplorer.viewer.components.attributes.views.KindRows
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Rankdir
import org.jpablo.graphexplorer.viewer.models.*
import org.jpablo.graphexplorer.viewer.state.ViewerState
import org.jpablo.graphexplorer.viewer.utils.{ForcedReads, TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The columns of a call graph on the canvas (`docs/plan-notations.md`, "Columns"): the switch, the arrows that the
  * columns hide, and the curves of the hidden arrows of a selected function.
  */
class DetourArrowsSpec extends FunSuite with TestHelpers with LoggedChecks with CanvasFixture:

  def checkPrefix     = "DetourArrowsSpec"
  def canvasDiagramId = "detour-arrows"

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  override def munitFixtures = List(mockStorageFixture())

  private val List(focus, a, b, far) = List("focus", "a", "b", "far").map(NodeId(_)): @unchecked

  /** `a` and `b` call the focus. `a -> b`, `b -> far` and `focus -> far` are on no shortest way, or they go back. */
  private val dot =
    """digraph G {
      |  notation="call-graph";
      |  focus [kind="function" focus="true"]; a [kind="function"]; b [kind="function"]; far [kind="function"];
      |  far -> a [kind="call"];
      |  a -> focus [kind="call"];
      |  b -> focus [kind="call"];
      |  a -> b [kind="call"];
      |  b -> far [kind="dispatch"];
      |}""".stripMargin

  private def curves(canvas: TestCanvas): Int = canvas.svg.querySelectorAll(".gx-detours .gx-detour").length
  private def edges(canvas: TestCanvas): Int  = canvas.svg.querySelectorAll("g.edge").length

  private def arrow(state: ViewerState, from: NodeId, to: NodeId): ArrowId =
    state.fullGraphNow().arrows.collectFirst { case (id, x) if x.source == from && x.target == to => id }
      .getOrElse(throw AssertionError(s"[$checkPrefix] no arrow $from -> $to"))

  /** The canvas with the columns on, after the new layout. */
  private def withColumns(source: String = dot)(body: TestCanvas => Future[Unit]): Future[Unit] =
    withCanvas(source, focus): canvas =>
      check(edges(canvas) == 5, s"precondition: ${edges(canvas)} arrows with the columns off")
      canvas.state.metadata.columns.set(true)
      Waits.settle(edges(canvas) == 3, timeoutMs = 10000).flatMap: _ =>
        check(edges(canvas) == 3, s"${edges(canvas)} arrows with the columns on")
        body(canvas)

  test("the switch hides the arrows on no shortest way, and it draws them again"):
    withColumns(): canvas =>
      check(curves(canvas) == 0, "curves with no selection")
      check(canvas.state.visibleGraphNow().arrows.size == 5, "the view of the commands lost the hidden arrows")
      canvas.state.metadata.columns.set(false)
      Waits.settle(edges(canvas) == 5, timeoutMs = 10000).map: _ =>
        check(edges(canvas) == 5, s"${edges(canvas)} arrows after the switch is off")

  test("a selected function shows its hidden arrows, and nothing moves"):
    withColumns(): canvas =>
      // The places of the labels: a selection adds handles to a node, so the group itself changes.
      def places = canvas.svg.querySelectorAll("g.node text").toSeq.map(t => (t.textContent, t.getAttribute("x"), t.getAttribute("y")))
      val (svg, before) = (canvas.svg, places)
      check(before.size >= 4, s"precondition: the nodes have ${before.size} labels")
      canvas.state.selection.set2(a)
      Waits.after(50).flatMap: _ =>
        check(curves(canvas) == 1, s"a has one hidden call, and ${curves(canvas)} curves")
        canvas.state.selection.set2(b)
        Waits.after(50).flatMap: _ =>
          check(curves(canvas) == 2, s"b has two hidden calls, and ${curves(canvas)} curves")
          check(canvas.svg eq svg, "the selection made a new drawing")
          check(edges(canvas) == 3, "the curves are elements of the drawing")
          check(places == before, s"a node moved: $places")
          canvas.state.selection.clear()
          Waits.after(50).map: _ =>
            check(curves(canvas) == 0, "curves with no selection")
            check(svg.querySelector(".gx-detours") == null, "an empty layer")

  // The canvas reads the geometry of a new selection before its first write (see `MountMeasure`). The curves are also a
  // write, so they must come after these reads.
  test("the curves of a new selection force no layout of the drawing"):
    withColumns(): canvas =>
      // The work after a render (the fit, the badges) is not a part of the cost.
      Waits.after(60).map: _ =>
        canvas.state.selection.set2(a)
        canvas.svg.getBoundingClientRect()
        val report = ForcedReads.count(canvas.state.selection.set2(b))
        check(curves(canvas) == 2, s"precondition: ${curves(canvas)} curves")
        check(report.forced == 0, s"${report.forced} forced reads: ${report.forcedBy}; calls: ${report.calls}")

  test("a selected hidden arrow shows its curve, for example from the list of the elements"):
    withColumns(): canvas =>
      canvas.state.selection.set2(arrow(canvas.state, a, b))
      Waits.after(50).map: _ =>
        check(curves(canvas) == 1, s"${curves(canvas)} curves")

  test("Select direct predecessors finds a caller behind a hidden arrow"):
    withColumns(): canvas =>
      canvas.state.selection.set2(b)
      canvas.state.selection.selectDirectPredecessors()
      Waits.after(50).map: _ =>
        check(canvas.state.selection.now().nodeIds == Set(a, b), s"selected: ${canvas.state.selection.now().nodeIds}")
        check(curves(canvas) == 2, s"${curves(canvas)} curves")

  test("the count tells the hidden arrows of the drawing, and it is zero with no columns"):
    withColumns(): canvas =>
      val owner = ManualOwner()
      val count = canvas.state.detourCount.observe(using owner)
      check(count.now() == 2, s"the count is ${count.now()}")
      canvas.state.hiddenElements.add(Set(far))
      Waits.settle(count.now() == 1).map: _ =>
        check(count.now() == 1, s"the count after a hide is ${count.now()}")
        canvas.state.metadata.columns.set(false)
        check(count.now() == 0, s"the count with the columns off is ${count.now()}")
        owner.killSubscriptions()

  /** The row of the columns in the Diagram panel, and its switch. */
  private def switchRow(state: ViewerState): (InputElement, dom.html.Input) =
    AttributeRow
      .inline(KindRows.diagram(state))
      .collectFirst:
        case r: InputElement if r.element.ref.asInstanceOf[dom.Element].getAttribute("data-gx-attr") == "columns" =>
          (r, r.element.ref.asInstanceOf[dom.Element].querySelector("input").asInstanceOf[dom.html.Input])
      .getOrElse(throw AssertionError(s"[$checkPrefix] the panel has no row of the columns"))

  private def rowShows(state: ViewerState): Boolean =
    val owner = ManualOwner()
    try !switchRow(state)._1.concealed.observe(using owner).now()
    finally owner.killSubscriptions()

  test("a click on the switch changes the columns, also in a locked diagram"):
    withCanvas(dot, focus): canvas =>
      val (row, switch) = switchRow(canvas.state)
      val box           = dom.document.createElement("div")
      dom.document.body.appendChild(box)
      val root = render(box, div(row.element))
      canvas.state.metadata.locked.set(true)
      check(!switch.checked, "the switch starts on")
      switch.click()
      check(switch.checked && canvas.state.metadata.columns.now(), "a click did not turn the columns on")
      canvas.state.metadata.columns.set(false)
      check(!switch.checked, "the switch does not follow the choice")
      root.unmount()
      box.remove()
      Future.unit

  test("the panel has the switch only when it has an effect: with a focus in the view and the dot engine"):
    withCanvas(dot, focus): canvas =>
      val state = canvas.state
      check(rowShows(state), "no switch in a call graph with a focus")
      state.hiddenElements.add(Set(focus))
      check(!rowShows(state), "a switch with the focus hidden")
      state.showAll()
      check(rowShows(state), "no switch after the focus is back")
      state.freezeLayout()
      Waits.settle(!rowShows(state)).map(_ => check(!rowShows(state), "a switch in the Manual mode"))

  // ------------------------------------------------------------ the curves

  /** The places of a drawing, as Graphviz gives them: `far` in the first column, `a` above `b`, and then the focus. */
  private val positions = Map("far" -> Point(0, 0), "a" -> Point(100, 50), "b" -> Point(100, -50), "focus" -> Point(200, 0))
  private val sizes     = positions.map((id, _) => id -> (40.0, 20.0))

  /** The start, the tip of the head, and the dashes of the curve of `from -> to`. */
  private def curveOf(state: ViewerState, from: NodeId, to: NodeId, direction: Rankdir): (String, String, Option[String]) =
    val owner   = ManualOwner()
    val columns = state.columns.observe(using owner).now().getOrElse(throw AssertionError(s"[$checkPrefix] no columns"))
    owner.killSubscriptions()
    val view  = state.visibleGraphNow()
    val shown = DetourArrows.shown(view, columns, ElementIds.from(arrow(state, from, to)))
    val List(c) = DetourArrows.plan(shown, view, columns, positions, sizes, direction).toList: @unchecked
    (c.line.drop(1).takeWhile(_ != ' '), c.head.takeWhile(_ != ' '), c.dash)

  test("a curve leaves its caller, and its head is at the callee, in each direction of the layout"):
    withColumns(): canvas =>
      val state = canvas.state
      def expect[A](found: A, wanted: A, what: String)(using CanEqual[A, A]): Unit =
        check(found == wanted, s"$what: $found, not $wanted")
      // In one column: both ends are on the side of the callees.
      expect(curveOf(state, a, b, Rankdir.LR), ("120.00,-50.00", "120.00,50.00", None), "a -> b")
      // Back to an earlier column: out of the side of the callers, and dashed, because it is a dispatch.
      expect(curveOf(state, b, far, Rankdir.LR), ("80.00,50.00", "20.00,0.00", Some("7 4")), "b -> far")
      expect(curveOf(state, a, b, Rankdir.RL)._1, "80.00,-50.00", "a -> b, from right to left")
      expect(curveOf(state, a, b, Rankdir.TB)._1, "100.00,-40.00", "a -> b, from top to bottom")
      expect(curveOf(state, a, b, Rankdir.BT)._1, "100.00,-60.00", "a -> b, from bottom to top")
      Future.unit

  test("a full SVG export has no curve"):
    withColumns(): canvas =>
      canvas.state.selection.set2(b)
      Waits.after(50).map: _ =>
        check(curves(canvas) == 2, "precondition: no curve on the canvas")
        val text = canvas.state.fullDiagramSVGText(canvas.svg)
        check(!text.contains(DetourArrows.layerClass), "the export has the layer")
