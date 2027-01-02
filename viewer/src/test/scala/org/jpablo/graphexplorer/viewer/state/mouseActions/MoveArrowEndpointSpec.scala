package org.jpablo.graphexplorer.viewer.state.mouseActions

import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.components.svgCanvas.{CanvasFixture, TestCanvas}
import org.jpablo.graphexplorer.viewer.models.{Arrow, ElementId, GroupId, NodeId}
import org.jpablo.graphexplorer.viewer.state.mouseActions.MouseAction.MoveArrowEndpointAction
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}
import org.jpablo.graphexplorer.viewer.domUtils.elementsFromPoint
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The endpoint controls of a selected arrow, on a real canvas.
  *
  * `MoveArrowEndpointOps` got the two end nodes of the arrow from the text of
  * the arrow id (`Arrow.fromArrowId`). The id holds more than the two node ids:
  * a port (`a:f0->b/1`), and the text of a node id, which can hold `->` or
  * outer spaces. Thus the parse gave a wrong end node, or no arrow. Now the
  * canvas finds the arrow by its id in the visible graph.
  */
class MoveArrowEndpointSpec extends FunSuite with TestHelpers with LoggedChecks with CanvasFixture:

  def checkPrefix = "MoveArrowEndpointSpec"

  def canvasDiagramId = "move-arrow-endpoint-spec"

  override def munitFixtures = List(mockStorageFixture())

  extension (canvas: TestCanvas)

    /** The endpoint disk of the selected arrow, for one end. */
    private def disk(endpoint: ArrowEndpoint): Option[dom.svg.G] =
      Option(canvas.box.querySelector(s"g.edge-endpoint-disk-$endpoint")).collect:
        case g: dom.svg.G => g

    /** The arrow of the diagram from `source` to `target`. */
    private def arrow(source: NodeId, target: NodeId): Option[Arrow] =
      canvas.state.fullGraphNow().arrows.values.find(a => a.source == source && a.target == target)

  /** Wait until the canvas shows the two endpoint disks of the selected arrow. */
  private def waitForDisks(canvas: TestCanvas): Future[Unit] =
    Waits.settle(canvas.disk(ArrowEndpoint.source).isDefined && canvas.disk(ArrowEndpoint.target).isDefined, timeoutMs = 3000)

  /** Press the button on the `endpoint` disk of the selected arrow `arrow`. */
  private def startDrag(canvas: TestCanvas, arrow: Arrow, endpoint: ArrowEndpoint): Unit =
    val disk = canvas.disk(endpoint)
    check(disk.isDefined, s"precondition: the selected arrow ${arrow.id} has no $endpoint endpoint disk")
    val (dx, dy) = center(disk.get)
    disk.get.dispatchEvent(mouse("mousedown", dx, dy))

  /** A real mouse event at the client point `(x, y)`, with the left button
    * down.
    */
  private def mouse(kind: String, x: Double, y: Double): dom.MouseEvent =
    val init = new dom.MouseEventInit {}
    init.clientX = x
    init.clientY = y
    init.button = 0
    init.buttons = 1
    init.bubbles = true
    init.cancelable = true
    dom.MouseEvent(kind, init)

  private def center(e: dom.Element): (Double, Double) =
    val r = e.getBoundingClientRect()
    (r.left + r.width / 2, r.top + r.height / 2)

  /** True when the point `p` is in the client box of `e`, with a margin of
    * `margin` pixels on each side.
    */
  private def near(p: (Double, Double), e: dom.Element, margin: Double = 8): Boolean =
    val r = e.getBoundingClientRect()
    p._1 >= r.left - margin && p._1 <= r.right + margin && p._2 >= r.top - margin && p._2 <= r.bottom + margin

  /** One diagram with one arrow, and the end of that arrow that the test
    * moves.
    *
    *  - `dot`: the diagram.
    *  - `source`, `target`: the node ids of the two ends of the arrow.
    *  - `endpoint`: the end that the test moves.
    *  - `grip`: the client point in the end node where the pointer goes, as
    *    fractions of the width and the height of the node box.
    */
  private final case class Case(
      what:     String,
      dot:      String,
      source:   NodeId,
      target:   NodeId,
      endpoint: ArrowEndpoint,
      grip:     (Double, Double) = (0.5, 0.5)
  ):
    def endNode: NodeId = if endpoint.isSource then source else target

  // A record node `a` with the cells `f0` and `f1`. The arrow starts at the
  // cell `f0`, and its id is `a:f0->b/<seq>`. The parse of the id gave the
  // source `a:f0`, and not `a`. The grip is in the left cell (`f0`): that is
  // the cell where the arrow starts now.
  private val fromRecordPort = Case(
    "an arrow from a record port",
    """digraph { a [shape=record, label="<f0> left|<f1> right"]; a:f0 -> b }""",
    source = NodeId("a"),
    target = NodeId("b"),
    endpoint = ArrowEndpoint.source,
    grip = (0.25, 0.5)
  )

  // The id is `a->x->y/<seq>`. The regex `(.+)->(.+)/(\d+)` of the parse split
  // it at the last `->`, and gave the source `a->x` and the target `y`. The layout
  // goes from left to right. With the default layout (top to bottom), the
  // target node is below the window, and the browser finds no element there.
  private val toIdWithArrowText = Case(
    "an arrow to a node whose id holds '->'",
    """digraph { rankdir=LR; a -> "x->y" }""",
    source = NodeId("a"),
    target = NodeId("x->y"),
    endpoint = ArrowEndpoint.target
  )

  // The id is ` a->b/<seq>`. The parse trimmed the source, and gave `a`.
  private val fromIdWithOuterSpace = Case(
    "an arrow from a node whose id starts with a space",
    """digraph { " a" -> b }""",
    source = NodeId(" a"),
    target = NodeId("b"),
    endpoint = ArrowEndpoint.source
  )

  // The id is ` ->b/<seq>`. The parse trimmed the source to "", and then gave
  // no arrow.
  private val fromBlankId = Case(
    "an arrow from a node whose id is one space",
    """digraph { " " -> b }""",
    source = NodeId(" "),
    target = NodeId("b"),
    endpoint = ArrowEndpoint.source
  )

  /** Select the arrow of `c`, and wait for its two endpoint disks. */
  private def selectArrow(canvas: TestCanvas, c: Case): Future[Arrow] =
    val arrow = canvas.arrow(c.source, c.target)
    check(arrow.isDefined, s"precondition: the diagram has no arrow ${c.source} -> ${c.target}: ${canvas.state.fullGraphNow().arrows.keys}")
    canvas.state.selection.set2(arrow.get.id)
    waitForDisks(canvas).map(_ => arrow.get)

  // ---------------------------------------------------------------------------
  // The endpoint controls of a selected arrow
  // (`MoveArrowEndpointOps.handleArrowEndpointControl`).
  // ---------------------------------------------------------------------------

  // A selected arrow shows one disk at each end. The canvas makes the disks
  // only when it finds the arrow of the edge.
  // Failure (with the parse of the id): for the blank id, the parse gave no
  // arrow, and the canvas showed no disk.
  // The other three cases passed with the parse too. The parse gave an arrow
  // with a wrong end node, but `ArrowEndpointControl` does not use the node
  // element: the disk gets its position from the layout of the arrow
  // (`edgePositions`). These cases make sure that the disks stay at the ends.
  for c <- Seq(fromRecordPort, toIdWithArrowText, fromIdWithOuterSpace, fromBlankId) do
    test(s"a selected arrow shows an endpoint disk at each end: ${c.what}"):
      withCanvas(c.dot, c.source): canvas =>
        selectArrow(canvas, c).map: arrow =>
          check(canvas.state.selection.now().contains(arrow.id), s"precondition: the arrow ${arrow.id} is not selected")
          for (endpoint, node) <- Seq(ArrowEndpoint.source -> c.source, ArrowEndpoint.target -> c.target) do
            val disk = canvas.disk(endpoint)
            check(disk.isDefined, s"the selected arrow ${arrow.id} has no $endpoint endpoint disk")
            val group = canvas.nodeGroup(node)
            check(group.isDefined, s"precondition: the canvas does not show the node $node")
            check(
              near(center(disk.get), group.get),
              s"the $endpoint disk of ${arrow.id} is not at the node $node: disk=${center(disk.get)}"
            )

  // ---------------------------------------------------------------------------
  // The drag of an endpoint over its own end node
  // (`MoveArrowEndpointOps.onMoveArrowSourceAction`).
  // ---------------------------------------------------------------------------

  // A person drags an endpoint disk, and the pointer is over the node where
  // that end of the arrow is now (for a port, over the cell of that port).
  // That is not a new end, so the canvas keeps only the arrow in the
  // selection.
  // Failure (with the parse of the id): the parse gave a different node, and
  // the canvas also selected the node under the pointer as a new end.
  for c <- Seq(fromRecordPort, toIdWithArrowText, fromIdWithOuterSpace) do
    test(s"a drag of an endpoint over its own end node selects no new end: ${c.what}"):
      withCanvas(c.dot, c.source): canvas =>
        selectArrow(canvas, c).flatMap: arrow =>
          startDrag(canvas, arrow, c.endpoint)
          val group = canvas.nodeGroup(c.endNode)
          check(group.isDefined, s"precondition: the canvas does not show the node ${c.endNode}")
          val r = group.get.getBoundingClientRect()
          val (px, py) = (r.left + r.width * c.grip._1, r.top + r.height * c.grip._2)
          check(
            dom.document.elementsFromPoint(px, py).exists(e => group.get.contains(e)),
            s"precondition: the client point ($px, $py) is not over the node ${c.endNode}"
          )
          canvas.svg.dispatchEvent(mouse("mousemove", px, py))
          afterMicrotasks:
            check(
              canvas.state.mouseAction.now() match
                case a: MoveArrowEndpointAction => a.endpoint == c.endpoint && !a.rect.isEmpty
                case _                          => false
              ,
              s"precondition: the drag of the ${c.endpoint} disk did not start: ${canvas.state.mouseAction.now().name}"
            )
            same(
              canvas.state.selection.now().ids.toSet[ElementId],
              Set[ElementId](arrow.id),
              s"the pointer is over the ${c.endpoint} node ${c.endNode} of ${arrow.id}, but the canvas selects a new end"
            )

  // ---------------------------------------------------------------------------
  // The drop of an endpoint on a different cell of the same record
  // (`onMoveArrowSourceAction` and `handleMoveArrowStartMouseUp`).
  // ---------------------------------------------------------------------------

  // The arrow starts at the cell `f0` of the record `a`. A person drags the
  // source disk to the cell `f1` of `a`, and releases the button there. That
  // is the same node, but a different cell, thus a new end: the arrow must
  // start at `f1` after the drop.
  // This test passed with the parse of the id too.
  // Failure: the "same node" check ignores the pointer over `a`, and the drop
  // does not move the port.
  test("a drop of an endpoint on a different cell of the same record moves the port"):
    val c = fromRecordPort.copy(grip = (0.75, 0.5))
    withCanvas(c.dot, c.source): canvas =>
      selectArrow(canvas, c).flatMap: arrow =>
        check(arrow.sourcePort.contains("f0"), s"precondition: the arrow ${arrow.id} does not start at the cell f0")
        startDrag(canvas, arrow, ArrowEndpoint.source)
        val group = canvas.nodeGroup(c.source)
        check(group.isDefined, s"precondition: the canvas does not show the node ${c.source}")
        val r        = group.get.getBoundingClientRect()
        val (px, py) = (r.left + r.width * c.grip._1, r.top + r.height * c.grip._2)
        check(
          canvas.state.recordCells.cellPathAtClientPoint(c.source, px, py).contains(List(1)),
          s"precondition: the client point ($px, $py) is not over the cell f1 of ${c.source}"
        )
        canvas.svg.dispatchEvent(mouse("mousemove", px, py))
        afterMicrotasks:
          same(
            canvas.state.selection.now().ids.toSet[ElementId],
            Set[ElementId](arrow.id, c.source),
            s"the pointer is over the cell f1 of ${c.source}, but the canvas does not select ${c.source} as the new end"
          )
          canvas.svg.dispatchEvent(mouse("mouseup", px, py))
        .flatMap: _ =>
          afterMicrotasks:
            val fromA = canvas.state.fullGraphNow().arrows.values.filter(a => a.source == c.source && a.target == c.target)
            same(
              fromA.map(_.sourcePort).toList,
              List(Some("f1")),
              s"after the drop on the cell f1, the arrows ${c.source} -> ${c.target} do not start at f1: ${fromA.map(_.id)}"
            )

  // ---------------------------------------------------------------------------
  // The compass point from the drop position (`CompassZone`)
  // ---------------------------------------------------------------------------

  /** Drag the `endpoint` of the arrow of `c` to the client point at the
    * fractions `grip` of the box of the node `to`. Then release it, and give
    * the arrows of the full graph after the drop.
    */
  private def dragAndDrop(canvas: TestCanvas, c: Case, to: NodeId, grip: (Double, Double))(
      whileOver: () => Unit = () => ()
  ): Future[Vector[Arrow]] =
    selectArrow(canvas, c).flatMap: arrow =>
      startDrag(canvas, arrow, c.endpoint)
      val group = canvas.nodeGroup(to)
      check(group.isDefined, s"precondition: the canvas does not show the node $to")
      val r        = group.get.getBoundingClientRect()
      val (px, py) = (r.left + r.width * grip._1, r.top + r.height * grip._2)
      canvas.svg.dispatchEvent(mouse("mousemove", px, py))
      afterMicrotasks:
        whileOver()
        canvas.svg.dispatchEvent(mouse("mouseup", px, py))
      .flatMap: _ =>
        afterMicrotasks:
          canvas.state.fullGraphNow().arrows.values.toVector

  test("a drop near the top of a record cell attaches the end at the top of that cell"):
    val c = fromRecordPort
    withCanvas(c.dot, c.source): canvas =>
      dragAndDrop(canvas, c, c.source, (0.75, 0.05))().map: arrows =>
        val fromA = arrows.filter(a => a.source == c.source && a.target == c.target)
        same(fromA.map(_.drawnSourcePort), Vector(Some("f1:n")), s"the drop near the top of f1 gives ${fromA.map(_.id)}")

  // The tail disk is at the bottom of f0 (Graphviz draws the arrow down). The
  // drop is near the top of f0: the same cell, a different side, and far
  // from the disk, thus a move.
  test("a drop near the top of the same cell is a move, and attaches the end at the top"):
    val c = fromRecordPort
    withCanvas(c.dot, c.source): canvas =>
      dragAndDrop(canvas, c, c.source, (0.25, 0.05))().map: arrows =>
        val fromA = arrows.filter(a => a.source == c.source && a.target == c.target)
        same(fromA.map(_.drawnSourcePort), Vector(Some("f0:n")), s"the drop near the top of f0 gives ${fromA.map(_.id)}")

  test("a drop in the middle of a different cell attaches the end at the cell with no compass point"):
    val c = fromRecordPort
    withCanvas(c.dot, c.source): canvas =>
      dragAndDrop(canvas, c, c.source, (0.75, 0.5))().map: arrows =>
        val fromA = arrows.filter(a => a.source == c.source && a.target == c.target)
        same(fromA.map(_.drawnSourcePort), Vector(Some("f1")), s"the drop in the middle of f1 gives ${fromA.map(_.id)}")

  // A plain node also has sides. The arrow `a -> b` moves its head to `c`.
  private val toPlainBox = Case(
    "an arrow between plain boxes",
    """digraph { node [shape=box]; a -> b; c }""",
    source = NodeId("a"),
    target = NodeId("b"),
    endpoint = ArrowEndpoint.target
  )

  test("a drop near the right side of a plain node attaches the end at that side"):
    val c = toPlainBox
    withCanvas(c.dot, c.source): canvas =>
      dragAndDrop(canvas, c, NodeId("c"), (0.96, 0.5))().map: arrows =>
        val toC = arrows.filter(a => a.source == c.source && a.target == NodeId("c"))
        same(toC.map(_.drawnTargetPort), Vector(Some("e")), s"the drop near the right of c gives ${toC.map(_.id)}")

  test("a drop near the top left corner of a plain node attaches the end at that corner"):
    val c = toPlainBox
    withCanvas(c.dot, c.source): canvas =>
      dragAndDrop(canvas, c, NodeId("c"), (0.04, 0.05))().map: arrows =>
        val toC = arrows.filter(a => a.source == c.source && a.target == NodeId("c"))
        same(toC.map(_.drawnTargetPort), Vector(Some("nw")), s"the drop near the top left of c gives ${toC.map(_.id)}")

  test("a drop in the middle of a plain node attaches the end with no port"):
    val c = toPlainBox
    withCanvas(c.dot, c.source): canvas =>
      dragAndDrop(canvas, c, NodeId("c"), (0.5, 0.5))().map: arrows =>
        val toC = arrows.filter(a => a.source == c.source && a.target == NodeId("c"))
        same(toC.map(_.drawnTargetPort), Vector(None), s"the drop in the middle of c gives ${toC.map(_.id)}")

  test("while the pointer is near a side, the canvas marks that side"):
    val c = toPlainBox
    withCanvas(c.dot, c.source): canvas =>
      var marks = Vector.empty[String]
      dragAndDrop(canvas, c, NodeId("c"), (0.5, 0.05)): () =>
        marks = canvas.box.querySelectorAll(".drop-compass").toVector.map(_.getAttribute("data-compass"))
      .map: _ =>
        same(marks, Vector("n"), "the canvas does not mark the top side of c while the pointer is near it")
        same(canvas.box.querySelectorAll(".drop-compass").length, 0, "the mark stays after the drop")

  // The mark must show against the outline of the target node. A dot marks
  // the compass point itself: for `n`, the middle of the top side. (The test
  // browser loads no stylesheet, so the color of the mark is checked in the
  // app, not here.)
  test("the side mark has a dot at the compass point"):
    val c = toPlainBox
    withCanvas(c.dot, c.source): canvas =>
      var dot = Option.empty[(Double, Double)]
      // The box of `c` before the drag: during the drag, `c` is selected, and
      // its selection casing makes its box larger.
      val r   = canvas.nodeGroup(NodeId("c")).get.getBoundingClientRect()
      val top = (r.left + r.width / 2, r.top)
      dragAndDrop(canvas, c, NodeId("c"), (0.5, 0.05)): () =>
        dot = Option(canvas.box.querySelector(".drop-compass-point")).map(center)
      .map: _ =>
        check(dot.isDefined, "the canvas shows no dot at the compass point")
        val (dx, dy) = dot.get
        check(
          math.abs(dx - top._1) <= 4 && math.abs(dy - top._2) <= 4,
          s"the dot at ($dx, $dy) is not at the middle of the top side of c, at $top"
        )
        same(canvas.box.querySelectorAll(".drop-compass-point").length, 0, "the dot stays after the drop")

  // A person presses the button on the head disk and moves the pointer a few
  // pixels. The disk is on a side of the end node, thus the pointer is in the
  // band of that side. That is not a move: the release must not add a compass
  // point to the arrow, and the canvas must not select the node as a new end.
  test("a short drag of an endpoint on its own node changes nothing"):
    val c = toPlainBox
    withCanvas(c.dot, c.source): canvas =>
      selectArrow(canvas, c).flatMap: arrow =>
        val disk = canvas.disk(c.endpoint)
        check(disk.isDefined, s"precondition: the selected arrow ${arrow.id} has no ${c.endpoint} disk")
        val (dx, dy) = center(disk.get)
        startDrag(canvas, arrow, c.endpoint)
        val (px, py) = (dx, dy + 4)
        val group    = canvas.nodeGroup(c.target)
        check(group.isDefined && near((px, py), group.get, margin = 0), s"precondition: ($px, $py) is not over the node ${c.target}")
        canvas.svg.dispatchEvent(mouse("mousemove", px, py))
        afterMicrotasks:
          same(
            canvas.state.selection.now().ids.toSet[ElementId],
            Set[ElementId](arrow.id),
            "a short drag on the end node selects the node as a new end"
          )
          canvas.svg.dispatchEvent(mouse("mouseup", px, py))
        .flatMap: _ =>
          afterMicrotasks:
            val after = canvas.state.fullGraphNow().arrows.get(arrow.id)
            check(after.isDefined, s"the short drag changed the id of ${arrow.id}: ${canvas.state.fullGraphNow().arrows.keys}")
            same(after.get.drawnTargetPort, None, "the short drag added a port to the head")

  // A NEW arrow also gets the compass point of its drop. The person selects
  // the node `a`, and drags its forward new-arrow control (the first control)
  // to the left side of the node `c`. The new arrow `a -> c` must end at the
  // west side of `c`.
  test("a drop of a new arrow near the left side of a plain node attaches the head at that side"):
    val (a, target) = (NodeId("a"), NodeId("c"))
    withCanvas("""digraph { node [shape=box]; a -> b; c }""", a): canvas =>
      canvas.state.selection.set2(a)
      Waits
        .settle(canvas.box.querySelector("g.new-arrow-control") != null, timeoutMs = 3000)
        .flatMap: _ =>
          val control = Option(canvas.box.querySelector("g.new-arrow-control"))
          check(control.isDefined, s"precondition: the selected node $a has no new-arrow control")
          val (cx, cy) = center(control.get)
          control.get.dispatchEvent(mouse("mousedown", cx, cy))
          val group = canvas.nodeGroup(target)
          check(group.isDefined, s"precondition: the canvas does not show the node $target")
          val r        = group.get.getBoundingClientRect()
          val (px, py) = (r.left + r.width * 0.04, r.top + r.height * 0.5)
          canvas.svg.dispatchEvent(mouse("mousemove", px, py))
          afterMicrotasks:
            canvas.svg.dispatchEvent(mouse("mouseup", px, py))
          .flatMap: _ =>
            afterMicrotasks:
              val toC = canvas.state.fullGraphNow().arrows.values.toVector.filter(x => x.source == a && x.target == target)
              same(toC.map(_.drawnTargetPort), Vector(Some("w")), s"the new arrow dropped near the left of $target gives ${toC.map(_.id)}")

  // A person starts a new arrow near a side of the node, and moves the pointer
  // a few pixels onto the node. That is not a drop: the release must not add a
  // self-loop (and must not add a compass point). The control now stands about
  // 12 px from the node, outside of the ring of the selection, and the limit
  // is 8 px. Thus the press of this test is between the node and the control.
  test("a short drag of a new-arrow control onto its own node adds no arrow"):
    val a = NodeId("a")
    withCanvas("""digraph { node [shape=box]; a -> b; c }""", a): canvas =>
      canvas.state.selection.set2(a)
      Waits
        .settle(canvas.box.querySelector("g.new-arrow-control") != null, timeoutMs = 3000)
        .flatMap: _ =>
          val group = canvas.nodeGroup(a)
          check(group.isDefined, s"precondition: the canvas does not show the node $a")
          val node = group.get.getBoundingClientRect()
          // The control below the node: the forward control of a layout from top to bottom.
          val control = canvas.box.querySelectorAll("g.new-arrow-control").toVector.find(e => center(e)._2 > node.bottom)
          check(control.isDefined, s"precondition: the selected node $a has no new-arrow control below it")
          val (px, py) = (center(control.get)._1, node.bottom + 4)
          val (qx, qy) = (px, node.bottom - 2)
          check(
            math.hypot(qx - px, qy - py) < 8 && near((qx, qy), group.get, margin = 0),
            s"precondition: the press at ($px, $py) is not a short move from the point ($qx, $qy) over the node $a ($node)"
          )
          val before = canvas.state.fullGraphNow().arrows.keySet
          control.get.dispatchEvent(mouse("mousedown", px, py))
          canvas.svg.dispatchEvent(mouse("mousemove", qx, qy))
          afterMicrotasks:
            same(canvas.box.querySelectorAll(".drop-compass").length, 0, "a short drag of the control marks a side of its node")
            canvas.svg.dispatchEvent(mouse("mouseup", qx, qy))
          .flatMap: _ =>
            afterMicrotasks:
              val added = canvas.state.fullGraphNow().arrows.keySet -- before
              same(added, Set.empty, s"a short drag of the control onto $a adds the arrows $added")

  // ---------------------------------------------------------------------------
  // An arrow to a collapsed box
  // ---------------------------------------------------------------------------

  // The group `x` is collapsed, and the canvas shows it as the box `x`. The
  // arrow `a -> c` shows as the arrow `x -> c`. That arrow is only in the
  // visible graph, not in the full graph. A selected box arrow shows its
  // disks. A move of its end then gets the message of `moveArrowEndpoint`.
  // Failure: a lookup in the full graph finds no arrow, and the canvas shows
  // no disk.
  test("a selected arrow to a collapsed box shows an endpoint disk at each end"):
    val group = GroupId("x")
    val box   = NodeId("x")
    val c     = NodeId("c")
    withCanvas("digraph { subgraph cluster_x { a } a -> c }", NodeId("a")): canvas =>
      val state = canvas.state
      state.selection.set2(group)
      state.selection.toggleCollapse()
      Waits
        .settle(canvas.nodeGroup(box).isDefined, timeoutMs = 10000)
        .flatMap: _ =>
          check(canvas.nodeGroup(box).isDefined, s"precondition: the canvas does not show the box $box")
          val boxArrow = state.visibleGraphNow().arrows.values.find(a => a.source == box && a.target == c)
          check(boxArrow.isDefined, s"precondition: the visible graph has no arrow $box -> $c: ${state.visibleGraphNow().arrows.keys}")
          check(
            !state.fullGraphNow().arrows.contains(boxArrow.get.id),
            s"precondition: the full graph has the box arrow ${boxArrow.get.id}"
          )
          state.selection.set2(boxArrow.get.id)
          waitForDisks(canvas).map: _ =>
            check(canvas.disk(ArrowEndpoint.source).isDefined, s"the selected box arrow ${boxArrow.get.id} has no source endpoint disk")
            check(canvas.disk(ArrowEndpoint.target).isDefined, s"the selected box arrow ${boxArrow.get.id} has no target endpoint disk")

end MoveArrowEndpointSpec
