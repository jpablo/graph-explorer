package org.jpablo.graphexplorer.viewer.components.svgCanvas

import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.models.{GroupId, NodeId}
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** Select predecessors, Select successors, and Select paths between across a collapsed group.
  *
  * Found on 2026-12-01: the user selected the predecessors of `run`. The collapsed group "class JobShell" has an arrow
  * to `run` (from its member `stopJob`), but the canvas did not select that arrow or the box of the group. The walk went
  * through the full graph, where the arrow goes from `stopJob`, and `stopJob` is not on the canvas.
  *
  * The rule: the walk goes through the graph of the canvas. A collapsed group is its box: an arrow to or from a member
  * of the group is an arrow to or from the box, and the walk goes on from the box. The selection holds the ids of the
  * canvas, so each selected node has a node on the canvas, and the drawn arrow of the box is selected.
  */
class CollapsedGroupWalkSpec extends FunSuite with TestHelpers with LoggedChecks with CanvasFixture:

  def checkPrefix     = "CollapsedGroupWalkSpec"
  def canvasDiagramId = "collapsed-group-walk"

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  override def munitFixtures = List(mockStorageFixture())

  private val job   = GroupId("job") // the parser drops the prefix "cluster_"
  private val box   = NodeId(job.value) // the box of the collapsed group (CollapseOps.proxyIdFor)
  private val run   = NodeId("run")
  private val shell = NodeId("shell")

  // shell -> stopJob -> run, and commit -> run. stopJob and spawn are in the group "class JobShell".
  private val dot =
    """digraph G {
      |  rankdir=LR;
      |  subgraph cluster_job {
      |    label="class JobShell";
      |    stopJob;
      |    spawn;
      |  }
      |  shell -> stopJob;
      |  stopJob -> run;
      |  spawn -> state;
      |  commit -> run;
      |}""".stripMargin

  private def edgeGroup(canvas: TestCanvas, title: String): Option[dom.Element] =
    canvas.svg.querySelectorAll("g.edge").toSeq.find(_.querySelector("title").textContent == title)

  private def drawnArrowSelected(canvas: TestCanvas, title: String): Boolean =
    edgeGroup(canvas, title).exists(_.classList.contains("selected"))

  private def drawnNodeSelected(canvas: TestCanvas, id: NodeId): Boolean =
    canvas.nodeGroup(id).exists(_.classList.contains("selected"))

  /** Show the diagram, collapse the group, and run `body` when the canvas shows the box of the group. */
  private def withCollapsed(body: TestCanvas => Future[Unit]): Future[Unit] =
    withCanvas(dot, run): canvas =>
      canvas.state.metadata.collapsedGroups.set(Set(job))
      Waits
        .settle(canvas.nodeGroup(box).isDefined && canvas.nodeGroup(NodeId("stopJob")).isEmpty, timeoutMs = 10000)
        .flatMap: _ =>
          def drawnIds = canvas.box.querySelectorAll("g.node").toSeq.map(_.id)
          check(
            canvas.nodeGroup(box).isDefined,
            s"precondition: the canvas shows no box for the collapsed group. The groups are " +
              s"${canvas.state.fullGraphNow().groups.keys}, and the canvas has the nodes $drawnIds"
          )
          check(canvas.nodeGroup(NodeId("stopJob")).isEmpty, "precondition: the canvas shows stopJob in the collapsed group")
          check(edgeGroup(canvas, s"${box.value}->run").isDefined, "precondition: the canvas shows no arrow from the box to run")
          body(canvas)

  /** Each selected node is on the canvas. */
  private def checkOnCanvas(canvas: TestCanvas): Unit =
    val missing = canvas.state.selection.now().nodeIds.filter(n => canvas.nodeGroup(n).isEmpty)
    check(missing.isEmpty, s"the selection has nodes that are not on the canvas: $missing")

  test("Select predecessors of a node selects the box of a collapsed group with an arrow to the node, and its arrow"):
    withCollapsed: canvas =>
      canvas.state.selection.set2(run)
      canvas.state.selection.selectPredecessors()
      Waits.after(50).map: _ =>
        check(drawnNodeSelected(canvas, NodeId("commit")), "precondition: the node commit is not selected")
        check(drawnArrowSelected(canvas, "commit->run"), "precondition: the arrow commit->run is not selected")
        check(drawnNodeSelected(canvas, box), "the box of the collapsed group is not selected")
        check(drawnArrowSelected(canvas, s"${box.value}->run"), "the arrow from the box to run is not selected")
        check(drawnNodeSelected(canvas, shell), "the walk did not go on from the box to shell")
        check(drawnArrowSelected(canvas, s"shell->${box.value}"), "the arrow from shell to the box is not selected")
        check(!drawnNodeSelected(canvas, NodeId("state")), "the node state is selected, but it is not a predecessor of run")
        checkOnCanvas(canvas)

  test("one press of p selects the box, and the next press selects the predecessor of the box"):
    withCollapsed: canvas =>
      canvas.state.selection.set2(run)
      canvas.state.selection.selectDirectPredecessors()
      Waits.after(50).flatMap: _ =>
        check(drawnNodeSelected(canvas, box), "the first press did not select the box of the collapsed group")
        check(drawnArrowSelected(canvas, s"${box.value}->run"), "the first press did not select the arrow from the box to run")
        check(!drawnNodeSelected(canvas, shell), "the first press selected shell, two steps from run")
        checkOnCanvas(canvas)
        canvas.state.selection.selectDirectPredecessors()
        Waits.after(50).map: _ =>
          check(drawnNodeSelected(canvas, shell), "the second press did not select shell")
          check(drawnArrowSelected(canvas, s"shell->${box.value}"), "the second press did not select the arrow from shell to the box")
          checkOnCanvas(canvas)

  test("Select successors of a node goes through the box of a collapsed group"):
    withCollapsed: canvas =>
      canvas.state.selection.set2(shell)
      canvas.state.selection.selectSuccessors()
      Waits.after(50).map: _ =>
        check(drawnNodeSelected(canvas, box), "the box of the collapsed group is not selected")
        check(drawnArrowSelected(canvas, s"shell->${box.value}"), "the arrow from shell to the box is not selected")
        check(drawnNodeSelected(canvas, run), "the walk did not go on from the box to run")
        check(drawnArrowSelected(canvas, s"${box.value}->run"), "the arrow from the box to run is not selected")
        check(drawnNodeSelected(canvas, NodeId("state")), "the walk did not go on from the box to state")
        check(!drawnNodeSelected(canvas, NodeId("commit")), "the node commit is selected, but it is not a successor of shell")
        checkOnCanvas(canvas)

  test("Select predecessors of the box of a collapsed group selects the predecessors of its members"):
    withCollapsed: canvas =>
      canvas.state.selection.set2(box)
      canvas.state.selection.selectPredecessors()
      Waits.after(50).map: _ =>
        check(drawnNodeSelected(canvas, shell), "the predecessor shell of the member stopJob is not selected")
        check(drawnArrowSelected(canvas, s"shell->${box.value}"), "the arrow from shell to the box is not selected")
        checkOnCanvas(canvas)

  // Found on 2026-12-02: Select paths between had the same defect. It walked the full graph, so a path through the
  // member stopJob did not select the box or its drawn arrows.
  test("Select paths between two nodes selects the box of a collapsed group on the path, and its arrows"):
    withCollapsed: canvas =>
      canvas.state.selection.set2(shell, run)
      canvas.state.selection.selectPathsBetween()
      Waits.after(50).map: _ =>
        check(drawnNodeSelected(canvas, box), "the box of the collapsed group on the path is not selected")
        check(drawnArrowSelected(canvas, s"shell->${box.value}"), "the arrow from shell to the box is not selected")
        check(drawnArrowSelected(canvas, s"${box.value}->run"), "the arrow from the box to run is not selected")
        check(!drawnNodeSelected(canvas, NodeId("state")), "the node state is selected, but it is not on a path")
        check(!drawnNodeSelected(canvas, NodeId("commit")), "the node commit is selected, but it is not on a path")
        checkOnCanvas(canvas)

  test("Select paths between the box of a collapsed group and a node selects the drawn arrow between them"):
    withCollapsed: canvas =>
      canvas.state.selection.set2(box, run)
      canvas.state.selection.selectPathsBetween()
      Waits.after(50).map: _ =>
        check(drawnArrowSelected(canvas, s"${box.value}->run"), "the arrow from the box to run is not selected")
        check(!drawnNodeSelected(canvas, shell), "the node shell is selected, but it is not on a path")
        checkOnCanvas(canvas)
