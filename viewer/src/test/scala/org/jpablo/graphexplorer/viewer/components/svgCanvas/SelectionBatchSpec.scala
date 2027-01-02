package org.jpablo.graphexplorer.viewer.components.svgCanvas

import munit.FunSuite
import org.jpablo.graphexplorer.gxcore.model.LayoutPoint
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.models.*
import org.jpablo.graphexplorer.viewer.state.CanvasTransform
import org.jpablo.graphexplorer.viewer.utils.{ForcedReads, SvgPoint, TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The batch of reads at a change of the selection (see [[MountMeasure.takeSelected]]).
  *
  *   - It has all that the marks and the controls need, also for the less usual selections. `SelectOneCostSpec` has the
  *     usual ones.
  *   - The controls that the canvas builds from the batch are where a live measure puts them.
  */
class SelectionBatchSpec extends FunSuite with TestHelpers with LoggedChecks with CanvasFixture:

  def checkPrefix     = "SelectionBatchSpec"
  def canvasDiagramId = "selection-batch"

  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  override def munitFixtures = List(mockStorageFixture())

  private val dot     = """digraph G { subgraph cluster_x { a [penwidth=5]; b } a -> b [label="ab"]; b -> c; c -> a }"""
  private val mermaid = "flowchart LR\n  subgraph x\n    a -->|first| b\n  end\n  b --> c\n  c -->|second| a"

  private def withDrawing(source: String)(body: TestCanvas => Future[Unit]): Future[Unit] =
    withCanvasWhen(source, "the canvas shows three nodes")(_.box.querySelectorAll("svg g.node").length == 3): canvas =>
      Waits.after(60).flatMap: _ =>
        // A zoom that is not 1 shows a mix of the frames.
        canvas.state.resetView(Some(CanvasTransform(1.7, SvgPoint(31.5, -12.25))))
        Waits.after(60).flatMap(_ => body(canvas))

  private def arrow(canvas: TestCanvas, source: String): ArrowId =
    canvas.state.fullGraphNow().arrows.values.find(_.source == NodeId(source)).map(_.id)
      .getOrElse(throw AssertionError(s"[$checkPrefix] no arrow from $source"))

  /** The forced reads of the change from `before` to `after`. */
  private def forced(canvas: TestCanvas, before: Set[ElementId], after: Set[ElementId]): ForcedReads.Report =
    canvas.state.selection.set(ElementIds(before))
    canvas.svg.getBoundingClientRect()
    ForcedReads.count(canvas.state.selection.set(ElementIds(after)))

  private val (a, b) = (NodeId("a"), NodeId("b"))

  for (language, source) <- List("DOT" -> dot, "Mermaid" -> mermaid) do

    test(s"$language: a selection with a kept element, or with an arrow that has a label, forces no layout"):
      withDrawing(source): canvas =>
        Future:
          val changes = List[(String, Set[ElementId], Set[ElementId])](
            ("two nodes, then one of them", Set(a, b), Set(a)),
            ("one node, then two", Set(a), Set(a, b)),
            ("an arrow with a label", Set(b), Set(arrow(canvas, "a"))),
            ("an arrow, and its node too", Set(arrow(canvas, "c")), Set(arrow(canvas, "c"), b))
          )
          for (what, before, after) <- changes do
            val report = forced(canvas, before, after)
            check(report.forced == 0, s"$what: ${report.forced} forced reads: ${report.forcedBy}; calls: ${report.calls}")

    test(s"$language: the controls of a selected element are where a live measure puts them"):
      withDrawing(source): canvas =>
        List[(String, ElementId, String)](
          ("a node", a, "g.new-arrow-control"),
          ("an arrow", arrow(canvas, "b"), "g.edge-endpoint-disk")
        ).foldLeft(Future.unit): (done, next) =>
          val (what, id, selector) = next
          done.flatMap: _ =>
            canvas.state.selection.clear()
            canvas.state.selection.set(ElementIds(Set(id)))
            compareWithLive(canvas, what, selector)

  test("the handles of the bends are where a live measure puts them, and the selection of the arrow forces no layout"):
    withCanvas("digraph G { a -> b; b -> c; a -> c }", a): canvas =>
      val s      = canvas.state
      val before = canvas.svg
      s.animateLayoutChanges.set(false)
      s.history.markGesture()
      s.placeNodes(Map(a -> LayoutPoint(0, 0), b -> LayoutPoint(270, 0), NodeId("c") -> LayoutPoint(270, -180)))
      s.setArrowBends(arrow(canvas, "b"), Vector(LayoutPoint(200, -60), LayoutPoint(230, -120)))
      Waits.settle(!(canvas.svg eq before)).flatMap(_ => Waits.after(100)).flatMap: _ =>
        val report = forced(canvas, Set(a), Set(arrow(canvas, "b")))
        check(canvas.svg.querySelectorAll(s"g.${BendControls.HandleClass}").length == 2, "precondition: two handles")
        check(report.forced == 0, s"${report.forced} forced reads: ${report.forcedBy}; calls: ${report.calls}")
        compareWithLive(canvas, "the bends", s"g.${BendControls.HandleClass}")

  /** Compare the controls of now with the controls that the canvas builds again in a later task, with no batch. */
  private def compareWithLive(canvas: TestCanvas, what: String, selector: String): Future[Unit] =
    def controls: List[dom.Element] = canvas.svg.querySelectorAll(selector).toList
    def numbers(all: List[dom.Element]): List[Double] =
      all.flatMap(g => List("data-ax", "data-ay", "data-ox", "data-oy", "data-size-px").map(g.getAttribute(_).toDouble))
    val built   = controls
    val fromNow = numbers(built)
    check(built.nonEmpty, s"$what: no controls")
    Waits.after(20).map: _ =>
      // The end of a layout transition makes the canvas build the controls again.
      canvas.svg.dispatchEvent(new dom.Event(LayoutTransition.transitionEndEvent))
      check(controls.forall(c => !built.exists(_ eq c)), s"$what: the canvas did not build the controls again")
      val live = numbers(controls)
      check(
        live.size == fromNow.size && live.zip(fromNow).forall((x, y) => (x - y).abs < 0.001),
        s"$what: $fromNow from the batch, and $live from a live measure"
      )

end SelectionBatchSpec
