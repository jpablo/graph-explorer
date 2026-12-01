package org.jpablo.graphexplorer.viewer.components.svgCanvas

import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.models.{ElementIds, NodeId}
import org.jpablo.graphexplorer.viewer.utils.{ForcedReads, TestHelpers, Waits}

import scala.concurrent.ExecutionContext.Implicits.global

/** An edit of the diagram does not make the browser compute the style and the layout of the drawing again and again.
  *
  * An edit (here: Combine into Record) draws the diagram again in one synchronous task: the layout, the new svg, the
  * colors, the scale of the controls, the fit of the view, the selection, the controls, and the layout transition. A
  * read of the geometry after a change of the DOM makes the browser compute the style of the whole new drawing. On a
  * big diagram (238 nodes) one click did this about 8 times, at 25 to 30 ms each. The layout transition also sampled
  * each arrow with `getPointAtLength`, 24 times for each arrow, for the old and the new drawing: about 210 ms.
  *
  * The svg is new, so the browser must compute its style once. More than that is waste.
  */
class RenderPathFlushSpec extends FunSuite with TestHelpers with LoggedChecks with CanvasFixture:

  def checkPrefix     = "RenderPathFlushSpec"
  def canvasDiagramId = "render-path-flush"

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  override def munitFixtures = List(mockStorageFixture())

  /** Eight groups of six nodes, and arrows between the groups. */
  private val dot: String =
    val groups = (0 until 8).map: g =>
      val nodes = (0 until 6).map(i => s"""    "n${g}_$i" [label="method $i"];""").mkString("\n")
      s"""  subgraph cluster_$g {\n    label="Type $g";\n$nodes\n  }"""
    val arrows =
      for g <- 0 until 8; i <- 0 until 6 yield s"""  "n${g}_$i" -> "n${(g * 3 + i + 1) % 8}_${(i * 5 + g) % 6}";"""
    s"digraph G {\n  rankdir=LR;\n${groups.mkString("\n")}\n${arrows.mkString("\n")}\n}"

  private val picked = Seq(NodeId("n2_0"), NodeId("n2_1"), NodeId("n2_2"))

  /** Select three nodes of one group, then run Combine into Record and count the reads during the synchronous task. */
  private def combineReport(canvas: TestCanvas): ForcedReads.Report =
    canvas.state.selection.set(ElementIds(picked.toSet))
    ForcedReads.count(canvas.state.selection.combineIntoRecord())

  test("Combine into Record makes the browser compute the style of the new drawing at most twice"):
    withCanvas(dot, NodeId("n0_0")): canvas =>
      Waits.after(50).map: _ =>
        val r = combineReport(canvas)
        check(canvas.nodeGroup(NodeId("n2_0")).isEmpty, "precondition: the combine did not draw the diagram again")
        check(r.forced <= 2, s"${r.forced} forced recalculations: ${r.forcedBy}; calls: ${r.calls}")

  test("the layout transition of an edit does not sample the arrows through the DOM"):
    withCanvas(dot, NodeId("n0_0")): canvas =>
      Waits.after(50).map: _ =>
        val r = combineReport(canvas)
        check(canvas.nodeGroup(NodeId("n2_0")).isEmpty, "precondition: the combine did not draw the diagram again")
        check(
          r.calls.getOrElse("getPointAtLength", 0) == 0 && r.calls.getOrElse("getTotalLength", 0) == 0,
          s"the transition sampled the arrows through the DOM: ${r.calls}"
        )
