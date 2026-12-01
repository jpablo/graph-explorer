package org.jpablo.graphexplorer.viewer.components.svgCanvas

import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.models.{ArrowId, NodeId}
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}

import scala.concurrent.ExecutionContext.Implicits.global

/** Select successors (and predecessors) from a cell of a record or a table: the far end of each arrow is the CELL of
  * its port, not the whole node.
  *
  * Found on 2026-12-01: an arrow from the cell `wiz` of one table to a row of another table. Select direct successors
  * from the cell selected the arrow and the WHOLE second table. A record often comes from Combine into Record, so each
  * cell stands for a node: the selection must hold the target row, and "all successors" goes on only from the cells it
  * reached, as if each cell were a node.
  */
class CellSuccessorsSpec extends FunSuite with TestHelpers with LoggedChecks with CanvasFixture:

  def checkPrefix     = "CellSuccessorsSpec"
  def canvasDiagramId = "cell-successors"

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

  private def arrowFrom(canvas: TestCanvas, sourcePort: String): ArrowId =
    canvas.state.fullGraphNow().arrows.values
      .find(arr => arr.source == a && arr.drawnSourceArrowPort.cell.contains(sourcePort))
      .map(_.id)
      .getOrElse(throw AssertionError(s"[$checkPrefix] no arrow from a:$sourcePort"))

  /** The cell outlines that the canvas draws for the selection. */
  private def outlinedCells(canvas: TestCanvas): Int =
    canvas.box.querySelectorAll("rect.record-cell-selected").length

  test("direct successors of a cell select the target CELL of the arrow, not the whole node"):
    withCanvas(dot, a): canvas =>
      val toP = arrowFrom(canvas, "x")
      val toQ = arrowFrom(canvas, "y")
      canvas.state.selection.set2(a)
      canvas.state.recordCells.selectCell(a, List(0))
      canvas.state.selection.selectDirectSuccessors()
      Waits.after(100).map: _ =>
        val sel = canvas.state.selection.now()
        check(sel.contains(toP), s"the arrow of the cell is not selected: $sel")
        check(!sel.contains(toQ), s"the arrow of another cell is selected: $sel")
        check(!sel.contains(b), s"the whole target node b is selected: $sel")
        check(outlinedCells(canvas) == 2, s"the canvas outlines ${outlinedCells(canvas)} cells, not the source and the target cell")

  test("all successors of a cell go on only from the cells that they reached"):
    withCanvas(dot, a): canvas =>
      canvas.state.selection.set2(a)
      canvas.state.recordCells.selectCell(a, List(0))
      canvas.state.selection.selectSuccessors()
      Waits.after(100).map: _ =>
        val sel = canvas.state.selection.now()
        check(sel.contains(c), s"c (after the cell P) is not selected: $sel")
        check(!sel.contains(d), s"d (after the cell Q, not reached) is selected: $sel")
        check(!sel.contains(b), s"the whole node b is selected: $sel")

  test("direct predecessors of a cell select the source CELL of the arrow"):
    withCanvas(dot, a): canvas =>
      canvas.state.selection.set2(b)
      canvas.state.recordCells.selectCell(b, List(0))
      canvas.state.selection.selectDirectPredecessors()
      Waits.after(100).map: _ =>
        val sel = canvas.state.selection.now()
        check(!sel.contains(a), s"the whole source node a is selected: $sel")
        check(outlinedCells(canvas) == 2, s"the canvas outlines ${outlinedCells(canvas)} cells, not the two cells")
