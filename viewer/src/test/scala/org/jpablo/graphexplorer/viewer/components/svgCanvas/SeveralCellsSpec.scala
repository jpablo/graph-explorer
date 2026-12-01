package org.jpablo.graphexplorer.viewer.components.svgCanvas

import com.raquo.airstream.eventbus.EventBus
import com.raquo.airstream.ownership.ManualOwner
import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.models.{ArrowId, NodeId}
import org.jpablo.graphexplorer.viewer.state.SelectedCell
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}

import scala.concurrent.ExecutionContext.Implicits.global

/** A selection of several cells: what "select successors" and "select predecessors" from a cell give, and how the
  * other cell features act on it. CellSuccessorsSpec has the first cases.
  */
class SeveralCellsSpec extends FunSuite with TestHelpers with LoggedChecks with CanvasFixture:

  def checkPrefix     = "SeveralCellsSpec"
  def canvasDiagramId = "several-cells"

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  override def munitFixtures = List(mockStorageFixture())

  private val a = NodeId("a")
  private val b = NodeId("b")
  private val c = NodeId("c")
  private val d = NodeId("d")

  private val dot =
    """digraph G {
      |  rankdir=LR;
      |  a [shape=record, label="<x> X|<y> Y"];
      |  b [shape=record, label="<p> P|<q> Q"];
      |  a:x -> b:p;
      |  a:y -> b:q;
      |  b:p -> c;
      |  b:q -> d;
      |}""".stripMargin

  private def arrow(canvas: TestCanvas, from: NodeId, to: NodeId): ArrowId =
    canvas.state.fullGraphNow().arrows.values
      .find(arr => arr.source == from && arr.target == to)
      .map(_.id)
      .getOrElse(throw AssertionError(s"[$checkPrefix] no arrow from $from to $to"))

  private def outlinedCells(canvas: TestCanvas): Int =
    canvas.box.querySelectorAll("rect.record-cell-selected").length

  private def cells(canvas: TestCanvas): Vector[SelectedCell] =
    canvas.state.cellSelectionV.now().cells

  /** Select the cell `path` of `node`, as a click on the cell does. */
  private def clickCell(canvas: TestCanvas, node: NodeId, path: List[Int]): Unit =
    canvas.state.selection.set2(node)
    canvas.state.recordCells.selectCell(node, path)

  test("an arrow end with no port selects the whole node, and the cell stays"):
    withCanvas(dot, a): canvas =>
      clickCell(canvas, b, List(0))
      canvas.state.selection.selectDirectSuccessors()
      Waits.after(100).map: _ =>
        val sel = canvas.state.selection.now()
        check(sel.contains(c), s"the node c (after b:p, with no port) is not selected: $sel")
        check(sel.contains(arrow(canvas, b, c)), s"the arrow b:p -> c is not selected: $sel")
        check(!sel.contains(d), s"the node d (after b:q) is selected: $sel")
        check(!sel.contains(b), s"the node b of the cell is selected as a whole node: $sel")
        check(cells(canvas) == Vector(SelectedCell(b, List(0))), s"the cells are not only b:p: ${cells(canvas)}")
        check(outlinedCells(canvas) == 1, s"the canvas outlines ${outlinedCells(canvas)} cells, not 1")

  test("the cell of the click stays the primary cell"):
    withCanvas(dot, a): canvas =>
      clickCell(canvas, a, List(0))
      canvas.state.selection.selectDirectSuccessors()
      Waits.after(100).map: _ =>
        val got = cells(canvas)
        check(got == Vector(SelectedCell(a, List(0)), SelectedCell(b, List(0))), s"the cells are not a:x and b:p: $got")
        check(canvas.state.selectedCellV.now().contains(SelectedCell(a, List(0))), "the primary cell is not a:x")

  test("a second press goes on from the cells that the first press reached"):
    withCanvas(dot, a): canvas =>
      clickCell(canvas, a, List(0))
      canvas.state.selection.selectDirectSuccessors()
      canvas.state.selection.selectDirectSuccessors()
      Waits.after(100).map: _ =>
        val sel = canvas.state.selection.now()
        check(sel.contains(c), s"c (after b:p) is not selected: $sel")
        check(!sel.contains(d), s"d (after b:q) is selected: $sel")
        check(sel.contains(arrow(canvas, b, c)), s"the arrow b:p -> c is not selected: $sel")
        check(cells(canvas).size == 2, s"the cells are not a:x and b:p: ${cells(canvas)}")

  test("all predecessors of a cell go back only through the cells"):
    withCanvas(dot, a): canvas =>
      clickCell(canvas, b, List(1))
      canvas.state.selection.selectPredecessors()
      Waits.after(100).map: _ =>
        val sel = canvas.state.selection.now()
        check(!sel.contains(a), s"the whole node a is selected: $sel")
        check(!sel.contains(b), s"the whole node b is selected: $sel")
        val got = cells(canvas).toSet
        check(got == Set(SelectedCell(b, List(1)), SelectedCell(a, List(1))), s"the cells are not b:q and a:y: $got")

  test("Escape with several cells selects the node of the primary cell"):
    withCanvas(dot, a): canvas =>
      clickCell(canvas, a, List(0))
      canvas.state.selection.selectDirectSuccessors()
      Waits
        .after(100)
        .flatMap: _ =>
          check(cells(canvas).size == 2, s"precondition: the cells are not 2: ${cells(canvas)}")
          check(canvas.state.recordCells.escapeCell(), "Escape did not act on the cells")
          Waits.after(100)
        .map: _ =>
          val sel = canvas.state.selection.now()
          check(cells(canvas).isEmpty, s"cells stay selected: ${cells(canvas)}")
          check(sel.size == 1 && sel.contains(a), s"the selection is not the node a alone: $sel")
          check(outlinedCells(canvas) == 0, s"the canvas outlines ${outlinedCells(canvas)} cells, not 0")

  test("a different selection clears the cells"):
    withCanvas(dot, a): canvas =>
      clickCell(canvas, a, List(0))
      canvas.state.selection.selectDirectSuccessors()
      Waits
        .after(100)
        .flatMap: _ =>
          check(cells(canvas).size == 2, s"precondition: the cells are not 2: ${cells(canvas)}")
          canvas.state.selection.set2(d)
          Waits.after(100)
        .map: _ =>
          check(cells(canvas).isEmpty, s"cells stay selected: ${cells(canvas)}")
          check(outlinedCells(canvas) == 0, s"the canvas outlines ${outlinedCells(canvas)} cells, not 0")

  test("the command keeps the cells when it runs in an Airstream transaction"):
    withCanvas(dot, a): canvas =>
      val owner = ManualOwner()
      val bus   = EventBus[Unit]()
      bus.events.foreach(_ => canvas.state.selection.selectDirectSuccessors())(using owner)
      clickCell(canvas, a, List(0))
      bus.emit(())
      Waits.after(100).map: _ =>
        owner.killSubscriptions()
        check(cells(canvas).size == 2, s"the cells are not a:x and b:p: ${cells(canvas)}")
        check(outlinedCells(canvas) == 2, s"the canvas outlines ${outlinedCells(canvas)} cells, not 2")

  test("with no selected cell, successors select whole nodes as before"):
    withCanvas(dot, a): canvas =>
      canvas.state.selection.set2(a)
      canvas.state.selection.selectDirectSuccessors()
      Waits.after(100).map: _ =>
        val sel = canvas.state.selection.now()
        check(sel.contains(a) && sel.contains(b), s"the nodes a and b are not selected: $sel")
        check(cells(canvas).isEmpty, s"cells are selected: ${cells(canvas)}")
        check(!sel.contains(c) && !sel.contains(d), s"c or d is selected: $sel")
