package org.jpablo.graphexplorer.viewer.components.svgCanvas

import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.models.NodeId
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global

/** A press of `s` (select direct successors) or `p` (select direct predecessors) on the canvas.
  *
  * Found on 2026-12-02: the user selected `Closed` and pressed `s`. The canvas selected the arrow `Closed -> NoTurn`
  * and `NoTurn`, but also the arrow `NoTurn -> Closed` and the loop on `NoTurn`. A press adds only the arrows that
  * leave the selected nodes (enter them, for `p`), and the nodes at their other end.
  */
class DirectStepArrowsSpec extends FunSuite with TestHelpers with LoggedChecks with CanvasFixture:

  def checkPrefix     = "DirectStepArrowsSpec"
  def canvasDiagramId = "direct-step-arrows"

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  override def munitFixtures = List(mockStorageFixture())

  private val closed = NodeId("closed")
  private val noTurn = NodeId("noTurn")

  private val dot =
    """digraph G {
      |  closed -> noTurn;
      |  noTurn -> closed;
      |  noTurn -> noTurn;
      |}""".stripMargin

  private def edgeGroup(canvas: TestCanvas, title: String): dom.Element =
    canvas.svg.querySelectorAll("g.edge").toSeq
      .find(_.querySelector("title").textContent == title)
      .getOrElse(throw AssertionError(s"[$checkPrefix] no arrow $title"))

  private def arrowSelected(canvas: TestCanvas, title: String): Boolean =
    edgeGroup(canvas, title).classList.contains("selected")

  private def nodeSelected(canvas: TestCanvas, id: NodeId): Boolean =
    canvas.nodeGroup(id).exists(_.classList.contains("selected"))

  test("a press of s selects the arrow that leaves the node and its target, and not the arrows back or the loop"):
    withCanvas(dot, closed): canvas =>
      canvas.state.selection.set2(closed)
      canvas.state.selection.selectDirectSuccessors()
      Waits.after(50).map: _ =>
        check(arrowSelected(canvas, "closed->noTurn"), "the arrow closed->noTurn is not selected")
        check(nodeSelected(canvas, noTurn), "the node noTurn is not selected")
        check(!arrowSelected(canvas, "noTurn->closed"), "the arrow noTurn->closed is selected, but it does not leave closed")
        check(!arrowSelected(canvas, "noTurn->noTurn"), "the loop on noTurn is selected, but it does not leave closed")
        check(canvas.state.selection.now().size == 3, s"the selection has ${canvas.state.selection.now().size} objects, not 3")

  test("a press of p selects the arrow that enters the node and its source, and not the arrow out or the loop"):
    withCanvas(dot, closed): canvas =>
      canvas.state.selection.set2(closed)
      canvas.state.selection.selectDirectPredecessors()
      Waits.after(50).map: _ =>
        check(arrowSelected(canvas, "noTurn->closed"), "the arrow noTurn->closed is not selected")
        check(nodeSelected(canvas, noTurn), "the node noTurn is not selected")
        check(!arrowSelected(canvas, "closed->noTurn"), "the arrow closed->noTurn is selected, but it does not enter closed")
        check(!arrowSelected(canvas, "noTurn->noTurn"), "the loop on noTurn is selected, but it does not enter closed")

  test("the second press of s selects the arrows that leave noTurn, the arrow back and the loop"):
    withCanvas(dot, closed): canvas =>
      canvas.state.selection.set2(closed)
      canvas.state.selection.selectDirectSuccessors()
      canvas.state.selection.selectDirectSuccessors()
      Waits.after(50).map: _ =>
        check(arrowSelected(canvas, "noTurn->closed"), "the second press did not select the arrow noTurn->closed")
        check(arrowSelected(canvas, "noTurn->noTurn"), "the second press did not select the loop on noTurn")
