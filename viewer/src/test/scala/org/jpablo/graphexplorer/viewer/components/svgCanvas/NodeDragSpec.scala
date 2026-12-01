package org.jpablo.graphexplorer.viewer.components.svgCanvas

import com.raquo.airstream.ownership.ManualOwner
import munit.FunSuite
import org.jpablo.graphexplorer.gxcore.model.{DiagramLayout, LayoutPoint}
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.components.selection.MermaidSelectionStrategy
import org.jpablo.graphexplorer.viewer.domUtils.elementsFromPoint
import org.jpablo.graphexplorer.viewer.models.{ElementIds, NodeId}
import org.jpablo.graphexplorer.viewer.state.ManualLayoutSpec
import org.jpablo.graphexplorer.viewer.state.mouseActions.MouseAction
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}
import org.scalajs.dom

import scala.collection.mutable
import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** Manual layout, part 2: a drag of nodes on the canvas (ADR 0004).
  *
  * The tests send real mouse events to the rendered canvas. In a free layout, a press on a node and a drag moves the
  * node, and the release stores one move. The move is in layout points: the test measures the points of a node shape
  * against its client box, so that the zoom is in the expected value. The y axis of the layout goes up, and the y
  * axis of the screen goes down.
  */
class NodeDragSpec extends FunSuite with TestHelpers with LoggedChecks with CanvasFixture:

  def checkPrefix = "NodeDragSpec"

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  def canvasDiagramId = "node-drag-spec"

  // `ElementIds` is a case class: its equality compares the ids.
  private given CanEqual[ElementIds, ElementIds] = CanEqual.derived

  override def munitFixtures = List(mockStorageFixture())

  private val dot =
    """digraph G {
      |  subgraph cluster_g { label="Group"; a; b }
      |  a -> b
      |  b -> c
      |  a -> c
      |  c -> d
      |}""".stripMargin

  private val mermaid =
    """flowchart LR
      |  A[Start] --> B[End]
      |  B --> C
      |""".stripMargin

  /** The spacing of the snap grid, in layout points. */
  private val grid = 9.0

  /** The tolerance of a layout value, in points. */
  private val tolerance = 0.6

  private val a = NodeId("a")
  private val b = NodeId("b")
  private val c = NodeId("c")
  private val d = NodeId("d")

  // ------------------------------------------------------------ events

  private def mouse(kind: String, x: Double, y: Double, alt: Boolean = false, shift: Boolean = false, buttons: Int = 1): dom.MouseEvent =
    val init = new dom.MouseEventInit {}
    init.clientX = x
    init.clientY = y
    init.button = 0
    init.buttons = buttons
    init.altKey = alt
    init.shiftKey = shift
    init.bubbles = true
    init.cancelable = true
    dom.MouseEvent(kind, init)

  /** A press as a browser sends it: `pointerdown` (the history marks a gesture), then `mousedown`. */
  private def press(target: dom.Element, x: Double, y: Double, shift: Boolean = false): Unit =
    val init = new dom.PointerEventInit {}
    init.clientX = x
    init.clientY = y
    init.button = 0
    init.buttons = 1
    init.bubbles = true
    init.shiftKey = shift
    target.dispatchEvent(new dom.PointerEvent("pointerdown", init))
    target.dispatchEvent(mouse("mousedown", x, y, shift = shift))

  private def moveTo(canvas: TestCanvas, x: Double, y: Double, alt: Boolean = false): Unit =
    canvas.svg.dispatchEvent(mouse("mousemove", x, y, alt = alt))

  private def release(canvas: TestCanvas, x: Double, y: Double, alt: Boolean = false): Unit =
    canvas.svg.dispatchEvent(mouse("mouseup", x, y, alt = alt, buttons = 0))

  private def centerOf(e: dom.Element): (Double, Double) =
    val r = e.getBoundingClientRect()
    (r.left + r.width / 2, r.top + r.height / 2)

  /** The shape of a node group: the element that a press hits. */
  private def shapeOf(g: dom.Element): dom.Element =
    Option(g.querySelector("ellipse")).orElse(Option(g.querySelector("polygon"))).orElse(Option(g.querySelector("rect"))).get

  /** Client pixels for one layout point, from the shape of a Graphviz node: its width in points and its client width. */
  private def pxPerPoint(g: dom.Element): Double =
    val shape = shapeOf(g)
    val points =
      if shape.tagName.equalsIgnoreCase("ellipse") then 2 * shape.getAttribute("rx").toDouble
      else
        val xs = shape.getAttribute("points").trim.split("\\s+").toVector.filter(_.contains(',')).map(_.split(',')(0).toDouble)
        xs.max - xs.min
    shape.getBoundingClientRect().width / points

  /** Drag the node `id`: press at the center of its shape, move in `steps` steps by `(dx, dy)` client pixels in all,
    * and release. `beforeRelease` runs after the last move.
    */
  private def drag(canvas: TestCanvas, id: NodeId, dx: Double, dy: Double, alt: Boolean = false, steps: Int = 4)(
      beforeRelease: => Unit = ()
  ): Unit =
    val g = canvas.nodeGroup(id)
    check(g.isDefined, s"precondition: the canvas does not show the node $id")
    val shape    = shapeOf(g.get)
    val (x0, y0) = centerOf(shape)
    press(shape, x0, y0)
    for i <- 1 to steps do moveTo(canvas, x0 + dx * i / steps, y0 + dy * i / steps, alt)
    beforeRelease
    release(canvas, x0 + dx, y0 + dy, alt)

  private def layoutOf(canvas: TestCanvas): DiagramLayout = canvas.state.layout.now()

  private def point(canvas: TestCanvas, id: NodeId): LayoutPoint =
    val p = layoutOf(canvas).point(id.value)
    check(p.isDefined, s"the layout has no position for $id: ${layoutOf(canvas)}")
    p.get

  private def near(obtained: Double, expected: Double, what: String): Unit =
    check(math.abs(obtained - expected) <= tolerance, s"$what: obtained $obtained, expected $expected")

  /** Freeze the layout of the canvas, and wait for the free layout drawing. */
  private def freeze(canvas: TestCanvas, first: NodeId): Future[Unit] =
    val before = canvas.svg
    canvas.state.history.markGesture()
    canvas.state.freezeLayout()
    check(layoutOf(canvas).hasPositions, "precondition: Freeze stored no position")
    redrawn(canvas, before, first)

  /** Wait for a new svg that shows the node `first`, and for the frame after it. */
  private def redrawn(canvas: TestCanvas, before: dom.svg.SVG, first: NodeId): Future[Unit] =
    Waits
      .settle(!(canvas.svg eq before) && canvas.nodeGroup(first).isDefined, timeoutMs = 5000)
      .flatMap(_ => Waits.after(30))
      .map(_ => check(!(canvas.svg eq before), "the canvas did not draw the diagram again"))

  /** Give the svg the size of the canvas, as the app stylesheet does. The test page has no app stylesheet: the svg
    * then gets the height of its viewBox at the width of the box, and it overflows the box. (See `FitTestCanvas`.)
    */
  private def sizeLikeApp(canvas: TestCanvas): Unit =
    val rules = dom.document.createElement("style")
    rules.textContent =
      ".floating-toolbar { position: absolute; } " +
        "#canvas-container { width: 100%; height: 100%; } " +
        "#canvas-container > svg { display: block; width: 100%; height: 100%; }"
    canvas.box.appendChild(rules)

  /** A canvas of a free layout, with no layout animation, so that each measure is at the final place. */
  private def withFreeCanvas(source: String, first: NodeId)(body: TestCanvas => Future[Unit]): Future[Unit] =
    withCanvas(source, first): canvas =>
      sizeLikeApp(canvas)
      canvas.state.animateLayoutChanges.set(false)
      freeze(canvas, first).flatMap(_ => body(canvas))

  // ------------------------------------------------------------ the drag in a free layout

  test("a drag of a node in a free layout moves it by the client delta in layout points, with the y axis up"):
    withFreeCanvas(dot, a): canvas =>
      // A zoom that is not 1 must be in the conversion.
      canvas.state.zoomIn()
      canvas.state.zoomIn()
      Waits.after(50).flatMap: _ =>
        val start = point(canvas, a)
        val other = point(canvas, c)
        val scale = pxPerPoint(canvas.nodeGroup(a).get)
        val (dx, dy) = (60.0, 40.0)
        canvas.state.history.markGesture()
        drag(canvas, a, dx, dy, alt = true)()
        val moved = point(canvas, a)
        near(moved.x - start.x, dx / scale, "the x move of a")
        near(moved.y - start.y, -dy / scale, "the y move of a (the layout y goes up)")
        same(point(canvas, c), other, "a node that the drag did not move moved")
        Future.unit

  test("during a drag the node follows the pointer with no new render, and the release draws it at its new place"):
    withFreeCanvas(dot, a): canvas =>
      val before   = canvas.svg
      val layout0  = layoutOf(canvas)
      val center0  = ManualLayoutSpec.centerOf(canvas.nodeGroup(a).get)
      val other0   = ManualLayoutSpec.centerOf(canvas.nodeGroup(d).get)
      val oldA     = canvas.nodeGroup(a).get
      var duringOk = Option.empty[String]
      var dropAt   = (0.0, 0.0)
      drag(canvas, a, 50, 30, alt = true):
        val g = canvas.nodeGroup(a).get
        dropAt = centerOf(shapeOf(g))
        duringOk =
          if !(canvas.svg eq before) then Some("the canvas drew a new svg during the drag")
          else if layoutOf(canvas) != layout0 then Some("the layout changed during the drag")
          else if !Option(g.getAttribute("transform")).exists(_.contains("translate")) then
            Some(s"the node does not follow the pointer: transform=${g.getAttribute("transform")}")
          else None
      check(duringOk.isEmpty, duringOk.getOrElse(""))
      // The old node stays at the drop place until the new svg replaces it, so that the screen never shows it at its
      // old place. The release must not put the node back first: the layout changes after the event handler.
      val dropped = Option(oldA.getAttribute("transform"))
      check(dropped.exists(_.contains("translate")), s"the release put the node back before the new render: $dropped")
      redrawn(canvas, before, a).map: _ =>
        val moved = point(canvas, a)
        val delta = (moved.x - layout0.point("a").get.x, moved.y - layout0.point("a").get.y)
        // Right and down on the screen: the layout y goes up, so the y move is negative.
        check(delta._1 > 0 && delta._2 < 0, s"the move is not right and down: $delta")
        // The new drawing has the node at its new place, relative to a node that did not move.
        val center1 = ManualLayoutSpec.centerOf(canvas.nodeGroup(a).get)
        val other1  = ManualLayoutSpec.centerOf(canvas.nodeGroup(d).get)
        near((center1.x - other1.x) - (center0.x - other0.x), delta._1, "the drawn x move")
        near((center1.y - other1.y) - (center0.y - other0.y), delta._2, "the drawn y move")
        // The drag sets Auto to off, so the view does not fit again: the node stays where the person dropped it.
        check(!canvas.state.autoFit.now(), "Auto is still on after a drag")
        val landed = centerOf(shapeOf(canvas.nodeGroup(a).get))
        check(
          math.abs(landed._1 - dropAt._1) <= 1.5 && math.abs(landed._2 - dropAt._2) <= 1.5,
          s"the node did not land where it was dropped: dropped at $dropAt, drawn at $landed"
        )

  test("a drag snaps the center of the node to the grid, and Alt drags with no snap"):
    withFreeCanvas(dot, a): canvas =>
      val scale  = pxPerPoint(canvas.nodeGroup(a).get)
      val start  = point(canvas, a)
      val (dx, dy) = (23.0, 17.0)
      // During the drag, the canvas draws the grid, and the center of the node is on a dot of the grid.
      var onDrawnGrid = Option.empty[String]
      drag(canvas, a, dx, dy):
        val g       = canvas.nodeGroup(a).get
        val pattern = Option(canvas.svg.querySelector(".gx-snap-grid pattern"))
        onDrawnGrid = pattern match
          case None => Some("the canvas does not draw the grid during a drag")
          case Some(p) =>
            val center  = ManualLayoutSpec.centerOf(g)
            val shift   = """translate\(([-0-9.e]+) ([-0-9.e]+)\)""".r.findFirstMatchIn(Option(g.getAttribute("transform")).getOrElse(""))
            val (tx, ty) = shift.fold((0.0, 0.0))(m => (m.group(1).toDouble, m.group(2).toDouble))
            // The svg y axis goes down: `centerOf` gives -cy.
            val (sx, sy) = (center.x + tx, -center.y + ty)
            val kx = (sx - p.getAttribute("x").toDouble - grid / 2) / grid
            val ky = (sy - p.getAttribute("y").toDouble - grid / 2) / grid
            if math.abs(kx - math.round(kx)) < 0.01 && math.abs(ky - math.round(ky)) < 0.01 then None
            else Some(s"the node is not on a dot of the drawn grid: steps ($kx, $ky)")
      check(onDrawnGrid.isEmpty, onDrawnGrid.getOrElse(""))
      check(canvas.svg.querySelector(".gx-snap-grid") == null, "the grid stays after the drag")
      val snapped = point(canvas, a)
      val rawX    = start.x + dx / scale
      val rawY    = start.y - dy / scale
      near(snapped.x, math.round(rawX / grid) * grid, "the snapped x")
      near(snapped.y, math.round(rawY / grid) * grid, "the snapped y")
      check(math.abs(snapped.x / grid - math.round(snapped.x / grid)) < 1e-6, s"x is not on the grid: $snapped")
      check(math.abs(snapped.y / grid - math.round(snapped.y / grid)) < 1e-6, s"y is not on the grid: $snapped")
      // With Alt, the node goes exactly with the pointer.
      val startB = point(canvas, b)
      val scaleB = pxPerPoint(canvas.nodeGroup(b).get)
      drag(canvas, b, dx, dy, alt = true)()
      val freeB = point(canvas, b)
      near(freeB.x - startB.x, dx / scaleB, "the x move with Alt")
      near(freeB.y - startB.y, -dy / scaleB, "the y move with Alt")
      Future.unit

  test("a press and a release with a small move is a click: it selects the node and moves nothing"):
    withFreeCanvas(dot, a): canvas =>
      canvas.state.selection.set(ElementIds.from(b, c))
      val layout0 = layoutOf(canvas)
      drag(canvas, a, 2, 1)()
      same(layoutOf(canvas), layout0, "a small move changed the layout")
      same(canvas.state.selection.now(), ElementIds.from(a), "a click did not select the node")
      // A click on a node of a multi-selection selects that node alone.
      canvas.state.selection.set(ElementIds.from(a, b))
      drag(canvas, b, 1, 0)()
      same(canvas.state.selection.now(), ElementIds.from(b), "a click on a selected node did not select it alone")
      same(layoutOf(canvas), layout0, "a click changed the layout")
      Future.unit

  test("a drag of a node of a multi-selection moves all the selected nodes by the same delta"):
    withFreeCanvas(dot, a): canvas =>
      canvas.state.selection.set(ElementIds.from(a, c))
      val (a0, b0, c0, d0) = (point(canvas, a), point(canvas, b), point(canvas, c), point(canvas, d))
      drag(canvas, a, 40, 30, alt = true)()
      val (a1, c1) = (point(canvas, a), point(canvas, c))
      check(a1 != a0, "the pressed node did not move")
      near(c1.x - c0.x, a1.x - a0.x, "the x move of the other selected node")
      near(c1.y - c0.y, a1.y - a0.y, "the y move of the other selected node")
      same(point(canvas, b), b0, "a node that is not selected moved")
      same(point(canvas, d), d0, "a node that is not selected moved")
      same(canvas.state.selection.now(), ElementIds.from(a, c), "the drag changed the selection")
      Future.unit

  test("a drag of a member of a selected group moves all the nodes of the group"):
    withFreeCanvas(dot, a): canvas =>
      val group = canvas.state.fullGraphNow().membership(a)
      check(group.isDefined, "precondition: a is not in a group")
      canvas.state.selection.set(ElementIds.from(group.get))
      val (a0, b0, c0) = (point(canvas, a), point(canvas, b), point(canvas, c))
      drag(canvas, a, -30, 20, alt = true)()
      val (a1, b1) = (point(canvas, a), point(canvas, b))
      check(a1 != a0, "the pressed node did not move")
      near(b1.x - b0.x, a1.x - a0.x, "the x move of the other member")
      near(b1.y - b0.y, a1.y - a0.y, "the y move of the other member")
      same(point(canvas, c), c0, "a node outside the group moved")
      Future.unit

  // ------------------------------------------------------------ a drag of a group box
  // Found on 2026-11-28. In a free layout, a press on the box of a group (its background or its label) started a
  // selection rectangle. Only a press on a member node of a selected group moved the group. A drag of the box of a
  // group now moves all the nodes of the group, as a drag of a node moves the node.

  /** The box of the group of `a` (the Graphviz cluster) on the canvas. */
  private def groupBox(canvas: TestCanvas): dom.Element =
    val box = Option(canvas.box.querySelector("g.cluster"))
    check(box.isDefined, "precondition: the canvas shows no group box")
    box.get

  /** A client point on the background of the group box: in the box, on no node and on no arrow. */
  private def onGroupBackground(canvas: TestCanvas): (Double, Double) = onBackgroundOf(groupBox(canvas))

  /** A client point well inside the group box `box`, where a person presses: at least 8 px from each side of the
    * border shape, not on a label of a group, not on a node and not on an arrow, and not in the box of another group
    * inside `box`.
    *
    * The test does not ask for an element of `box` under the point. Graphviz draws the border of a group with
    * `fill="none"`, and an svg shape with no fill takes no pointer events inside it. Thus only the border line and
    * the label are elements of the group under the pointer. Before the fix, a press inside the box went to the
    * background of the graph.
    */
  private def onBackgroundOf(box: dom.Element): (Double, Double) =
    val margin = 8.0
    val shape  = Option(box.querySelector("polygon, path")).get
    val r      = shape.getBoundingClientRect()
    def within(x: Double, y: Double, q: dom.DOMRect, pad: Double) =
      x >= q.left - pad && x <= q.right + pad && y >= q.top - pad && y <= q.bottom + pad
    val svgRoot = box.ownerDocument.documentElement
    val clusters = Option(box.parentNode).toSeq.flatMap:
      case parent: dom.Element => parent.querySelectorAll("g.cluster").toSeq.collect { case e: dom.Element => e }
      case _                   => Nil
    val innerBoxes = clusters
      .filterNot(_ eq box)
      .flatMap(c => Option(c.querySelector("polygon, path")).map(_.getBoundingClientRect()))
      .filter(q => q.left >= r.left && q.right <= r.right && q.top >= r.top && q.bottom <= r.bottom)
    val labels = clusters.flatMap(_.querySelectorAll("text").toSeq.collect { case t: dom.Element => t.getBoundingClientRect() })
    val fine   = (1 to 19).map(_ * 0.05).toVector
    val candidates =
      (for
        fx <- Vector(0.1, 0.9, 0.5, 0.2, 0.8)
        fy <- Vector(0.9, 0.1, 0.5, 0.2, 0.8)
      yield (fx, fy)) ++ (for fx <- fine; fy <- fine yield (fx, fy))
    val free = candidates.map((fx, fy) => (r.left + r.width * fx, r.top + r.height * fy)).find: (x, y) =>
      val inside = x >= r.left + margin && x <= r.right - margin && y >= r.top + margin && y <= r.bottom - margin
      val under  = dom.document.elementsFromPoint(x, y)
      inside &&
      !labels.exists(within(x, y, _, 2)) &&
      !innerBoxes.exists(within(x, y, _, 2)) &&
      under.forall(e => e.closest("g.node, g.edge") == null && !(e.tagName.equalsIgnoreCase("text") && e.closest("g.cluster") != null))
    check(free.isDefined, s"precondition: no point well inside the group box (${r.left}, ${r.top}, ${r.width}, ${r.height})")
    free.get

  /** Drag the group box: press at `p` on it, move in `steps` steps by `(dx, dy)` client pixels in all, and release. */
  private def dragGroup(canvas: TestCanvas, p: (Double, Double), dx: Double, dy: Double, steps: Int = 4)(
      beforeRelease: => Unit = ()
  ): Unit =
    val (x0, y0) = p
    press(dom.document.elementFromPoint(x0, y0), x0, y0)
    for i <- 1 to steps do moveTo(canvas, x0 + dx * i / steps, y0 + dy * i / steps, alt = true)
    beforeRelease
    release(canvas, x0 + dx, y0 + dy, alt = true)

  test("a drag of the background of a group box in a free layout moves all the nodes of the group"):
    withFreeCanvas(dot, a): canvas =>
      val group = canvas.state.fullGraphNow().membership(a)
      check(group.isDefined, "precondition: a is not in a group")
      canvas.state.selection.set(ElementIds.from(c))
      val (a0, b0, c0, d0) = (point(canvas, a), point(canvas, b), point(canvas, c), point(canvas, d))
      val scale    = pxPerPoint(canvas.nodeGroup(a).get)
      val (dx, dy) = (-30.0, 20.0)
      canvas.state.history.markGesture()
      dragGroup(canvas, onGroupBackground(canvas), dx, dy)()
      val (a1, b1) = (point(canvas, a), point(canvas, b))
      near(a1.x - a0.x, dx / scale, "the x move of the member a")
      near(a1.y - a0.y, -dy / scale, "the y move of the member a (the layout y goes up)")
      near(b1.x - b0.x, dx / scale, "the x move of the member b")
      near(b1.y - b0.y, -dy / scale, "the y move of the member b")
      same(point(canvas, c), c0, "a node outside the group moved")
      same(point(canvas, d), d0, "a node outside the group moved")
      same(canvas.state.selection.now(), ElementIds.from(group.get), "the drag of the group box did not select the group")
      Future.unit

  // A graph with a URL or a tooltip puts its sheet in a link (emit_page in Graphviz). A press on the sheet is still a
  // press on the background, and the snap grid goes above the sheet.
  test("a drag of the background of a group box moves the group also when the graph has a URL and a tooltip"):
    val linked = dot.replace("digraph G {", """digraph G { tooltip="About"; URL="https://example.com";""")
    withFreeCanvas(linked, a): canvas =>
      val sheetLink = Option(canvas.box.querySelector("g.graph > g > a > polygon")).map(_.parentNode.parentNode)
      check(sheetLink.isDefined, s"precondition: the sheet is not in the link of the graph: ${canvas.svg.outerHTML.take(600)}")
      val (a0, b0) = (point(canvas, a), point(canvas, b))
      dragGroup(canvas, onGroupBackground(canvas), -30, 20)()
      val (a1, b1) = (point(canvas, a), point(canvas, b))
      check(a1 != a0, "a drag of the background of the group box did not move the member a")
      near(b1.x - b0.x, a1.x - a0.x, "the x move of the member b")
      near(b1.y - b0.y, a1.y - a0.y, "the y move of the member b")
      Future.unit

  test("the snap grid of a drag is above the sheet also when the graph has a URL and a tooltip"):
    val linked = dot.replace("digraph G {", """digraph G { tooltip="About"; URL="https://example.com";""")
    withFreeCanvas(linked, a): canvas =>
      val sheetLink = Option(canvas.box.querySelector("g.graph > g > a > polygon")).map(_.parentNode.parentNode)
      check(sheetLink.isDefined, s"precondition: the sheet is not in the link of the graph: ${canvas.svg.outerHTML.take(600)}")
      var gridAfterSheet = Option.empty[Boolean]
      drag(canvas, c, 30, 20):
        val grid = Option(canvas.box.querySelector(s"g.${NodeDrag.GridClass}"))
        check(grid.isDefined, "precondition: the drag shows no snap grid")
        gridAfterSheet = Some(grid.get.previousElementSibling eq sheetLink.get)
      check(gridAfterSheet.contains(true), "the snap grid is not just after the link of the sheet: the sheet hides it")
      Future.unit

  test("a drag of the label of a group box in a free layout moves all the nodes of the group"):
    withFreeCanvas(dot, a): canvas =>
      val label = Option(groupBox(canvas).querySelector("text"))
      check(label.isDefined, "precondition: the group box has no label")
      val (a0, b0) = (point(canvas, a), point(canvas, b))
      dragGroup(canvas, centerOf(label.get), 40, -10)()
      val (a1, b1) = (point(canvas, a), point(canvas, b))
      check(a1 != a0, "a drag of the label of the group did not move the member a")
      near(b1.x - b0.x, a1.x - a0.x, "the x move of the member b")
      near(b1.y - b0.y, a1.y - a0.y, "the y move of the member b")
      Future.unit

  /** The shape of the group box: its border polygon or path. The client box of the whole group is not a good measure:
    * the selection ring of a selected group is in the group, outside its border, and the press selects the group.
    */
  private def groupShape(canvas: TestCanvas): dom.Element =
    Option(groupBox(canvas).querySelector("polygon, path")).get

  test("during a drag of a group box, the box and its nodes follow the pointer"):
    withFreeCanvas(dot, a): canvas =>
      val box0  = groupShape(canvas).getBoundingClientRect()
      val node0 = centerOf(shapeOf(canvas.nodeGroup(a).get))
      val (dx, dy) = (50.0, 30.0)
      var during = Option.empty[(Double, Double, Double, Double)]
      dragGroup(canvas, onGroupBackground(canvas), dx, dy) {
        val box  = groupShape(canvas).getBoundingClientRect()
        val node = centerOf(shapeOf(canvas.nodeGroup(a).get))
        during = Some((box.left - box0.left, box.top - box0.top, node._1 - node0._1, node._2 - node0._2))
      }
      val (bx, by, nx, ny) = during.get
      check(math.abs(bx - dx) <= 1 && math.abs(by - dy) <= 1, f"during the drag the group box moved by ($bx%.1f, $by%.1f), and the pointer by ($dx, $dy)")
      check(math.abs(nx - dx) <= 1 && math.abs(ny - dy) <= 1, f"during the drag the member a moved by ($nx%.1f, $ny%.1f), and the pointer by ($dx, $dy)")
      Future.unit

  test("a click on the background of a group box selects the group and moves nothing"):
    withFreeCanvas(dot, a): canvas =>
      val group   = canvas.state.fullGraphNow().membership(a).get
      val layout0 = layoutOf(canvas)
      dragGroup(canvas, onGroupBackground(canvas), 1, 1, steps = 1)()
      same(layoutOf(canvas), layout0, "a click on the group box changed the layout")
      same(canvas.state.selection.now(), ElementIds.from(group), "a click on the group box did not select the group")
      // A click with no move. A selection rectangle with no size selects the element under the pointer, and inside
      // the box that is the background: so only a press of the group selects the group here.
      canvas.state.selection.set(ElementIds.from(c))
      val (x0, y0) = onGroupBackground(canvas)
      press(dom.document.elementFromPoint(x0, y0), x0, y0)
      val action = canvas.state.mouseAction.now()
      check(action match { case _: MouseAction.MoveNodesAction => true; case _ => false }, s"a press inside the group box is $action")
      release(canvas, x0, y0)
      same(canvas.state.selection.now(), ElementIds.from(group), "a click with no move inside the group box did not select the group")
      same(layoutOf(canvas), layout0, "a click with no move changed the layout")
      Future.unit

  test("a drag of a group box is one undo step, and redo puts the drag back"):
    withFreeCanvas(dot, a): canvas =>
      val frozen = layoutOf(canvas)
      dragGroup(canvas, onGroupBackground(canvas), 30, 30, steps = 8)()
      val moved = layoutOf(canvas)
      check(moved != frozen, "precondition: the drag of the group box did not move the group")
      check(canvas.state.history.canUndoNow, "the drag of the group box is not a step of the history")
      canvas.state.history.undo()
      same(layoutOf(canvas), frozen, "one undo did not revert the whole drag of the group box")
      canvas.state.history.redo()
      same(layoutOf(canvas), moved, "redo did not put the drag of the group box back")
      Future.unit

  test("a drag of a group box in a larger selection moves the whole selection"):
    withFreeCanvas(dot, a): canvas =>
      val group = canvas.state.fullGraphNow().membership(a).get
      canvas.state.selection.set(ElementIds.from(group, c))
      val (a0, b0, c0, d0) = (point(canvas, a), point(canvas, b), point(canvas, c), point(canvas, d))
      dragGroup(canvas, onGroupBackground(canvas), 40, 30)()
      val a1 = point(canvas, a)
      check(a1 != a0, "the drag of the group box did not move the member a")
      for (id, p0) <- Seq(b -> b0, c -> c0) do
        val p1 = point(canvas, id)
        near(p1.x - p0.x, a1.x - a0.x, s"the x move of the selected node $id")
        near(p1.y - p0.y, a1.y - a0.y, s"the y move of the selected node $id")
      same(point(canvas, d), d0, "a node that is not selected moved")
      same(canvas.state.selection.now(), ElementIds.from(group, c), "the drag changed the selection")
      Future.unit

  private val nested =
    """digraph G {
      |  subgraph cluster_outer { label="Outer"; x; subgraph cluster_inner { label="Inner"; y; z } }
      |  x -> y
      |  z -> w
      |}""".stripMargin

  /** The box of the group that holds the node `member` directly. */
  private def boxOfGroupOf(canvas: TestCanvas, member: NodeId): dom.Element =
    val group = canvas.state.fullGraphNow().membership(member)
    check(group.isDefined, s"precondition: $member is not in a group")
    val box = canvas.box.querySelectorAll("g.cluster").toSeq.collectFirst:
      case e: dom.Element if e.id == group.get.toSvg => e
    check(
      box.isDefined,
      s"precondition: the canvas shows no box for the group ${group.get}: " +
        canvas.box.querySelectorAll("g.cluster").toSeq.collect { case e: dom.Element => e.id }.mkString(", ")
    )
    box.get

  test("a drag of a group box moves the nodes of its nested groups, and the nested box follows the pointer"):
    val (x, y, z, w) = (NodeId("x"), NodeId("y"), NodeId("z"), NodeId("w"))
    withFreeCanvas(nested, x): canvas =>
      val graph = canvas.state.fullGraphNow()
      val outer = graph.membership(x)
      val inner = graph.membership(y)
      check(outer.isDefined && inner.isDefined && graph.membership(inner.get) == outer, "precondition: y is not in a nested group")
      val (x0, y0, z0, w0) = (point(canvas, x), point(canvas, y), point(canvas, z), point(canvas, w))
      val scale    = pxPerPoint(canvas.nodeGroup(x).get)
      val inner0   = boxOfGroupOf(canvas, y).querySelector("polygon, path").getBoundingClientRect()
      val (dx, dy) = (30.0, 24.0)
      var innerMove = Option.empty[(Double, Double)]
      dragGroup(canvas, onBackgroundOf(boxOfGroupOf(canvas, x)), dx, dy) {
        val r = boxOfGroupOf(canvas, y).querySelector("polygon, path").getBoundingClientRect()
        innerMove = Some((r.left - inner0.left, r.top - inner0.top))
      }
      for (id, p0) <- Seq(x -> x0, y -> y0, z -> z0) do
        val p1 = point(canvas, id)
        near(p1.x - p0.x, dx / scale, s"the x move of $id")
        near(p1.y - p0.y, -dy / scale, s"the y move of $id")
      same(point(canvas, w), w0, "a node outside the group moved")
      val (ix, iy) = innerMove.get
      check(math.abs(ix - dx) <= 1 && math.abs(iy - dy) <= 1, f"during the drag the nested box moved by ($ix%.1f, $iy%.1f), and the pointer by ($dx, $dy)")
      Future.unit

  test("a drag inside the box of a nested group moves only the nodes of the nested group"):
    val (x, y, z, w) = (NodeId("x"), NodeId("y"), NodeId("z"), NodeId("w"))
    withFreeCanvas(nested, x): canvas =>
      val inner = canvas.state.fullGraphNow().membership(y).get
      val (x0, y0, z0, w0) = (point(canvas, x), point(canvas, y), point(canvas, z), point(canvas, w))
      val scale    = pxPerPoint(canvas.nodeGroup(y).get)
      val (dx, dy) = (-20.0, 30.0)
      dragGroup(canvas, onBackgroundOf(boxOfGroupOf(canvas, y)), dx, dy)()
      for (id, p0) <- Seq(y -> y0, z -> z0) do
        val p1 = point(canvas, id)
        near(p1.x - p0.x, dx / scale, s"the x move of $id")
        near(p1.y - p0.y, -dy / scale, s"the y move of $id")
      same(point(canvas, x), x0, "a node of the parent group moved")
      same(point(canvas, w), w0, "a node outside the groups moved")
      same(canvas.state.selection.now(), ElementIds.from(inner), "the drag did not select the nested group")
      Future.unit

  test("one drag is one undo step, and redo puts the drag back"):
    withFreeCanvas(dot, a): canvas =>
      val frozen = layoutOf(canvas)
      drag(canvas, a, 30, 30, alt = true, steps = 8)()
      val moved = layoutOf(canvas)
      check(moved != frozen, "precondition: the drag did not move the node")
      check(canvas.state.history.canUndoNow, "the drag is not a step of the history")
      canvas.state.history.undo()
      same(layoutOf(canvas), frozen, "one undo did not revert the whole drag")
      canvas.state.history.redo()
      same(layoutOf(canvas), moved, "redo did not put the drag back")
      Future.unit

  // A lock protects the source. The layout is not the source: the person arranges a locked, generated file by hand
  // (ADR 0004). So a locked diagram takes a drag.
  test("a locked diagram takes a drag, because the layout is not the source"):
    withFreeCanvas(dot, a): canvas =>
      val owner  = ManualOwner()
      val errors = mutable.Buffer.empty[String]
      canvas.state.errorBus.events.foreach(errors += _)(using owner)
      canvas.state.metadata.locked.set(true)
      val layout0 = layoutOf(canvas)
      val text0   = canvas.state.sourceText.now()
      drag(canvas, a, 40, 40, alt = true)()
      owner.killSubscriptions()
      check(layoutOf(canvas) != layout0, "a locked diagram refused the drag")
      same(canvas.state.sourceText.now(), text0, "the drag changed the source of a locked diagram")
      check(!errors.exists(_.contains("locked")), s"the drag of a locked diagram gave a lock error: $errors")
      Future.unit

  // ------------------------------------------------------------ the other gestures

  test("in a free layout, a drag on the empty canvas still draws a selection rectangle"):
    withFreeCanvas(dot, a): canvas =>
      canvas.state.selection.set(ElementIds())
      val layout0 = layoutOf(canvas)
      // A start point beside the node a, on the svg and on no node, no arrow and no group box: in a free layout, a
      // press on a group box drags the group. The border of a group box has no fill, so the inside of the box is not
      // under the pointer: the test reads the client box of each border. The end point is at the opposite corner of
      // a, so that the rectangle covers a.
      val ra = canvas.nodeGroup(a).get.getBoundingClientRect()
      val groupBoxes = canvas.box.querySelectorAll("g.cluster").toSeq.collect { case e: dom.Element => e }
        .flatMap(g => Option(g.querySelector("polygon, path")).map(_.getBoundingClientRect()))
      def free(x: Double, y: Double): Boolean =
        val under = dom.document.elementsFromPoint(x, y)
        under.exists(_ eq canvas.svg) && under.forall(e => e.closest("g.node, g.edge, g.cluster") == null) &&
          !groupBoxes.exists(r => x >= r.left - 2 && x <= r.right + 2 && y >= r.top - 2 && y <= r.bottom + 2)
      val corners = for
        k      <- (6 to 60 by 3).toVector
        (x, y) <- Vector((ra.left - k, ra.top - k), (ra.right + k, ra.top - k), (ra.left - k, ra.bottom + k), (ra.right + k, ra.bottom + k))
      yield (x.toDouble, y.toDouble)
      val start = corners.find(free(_, _))
      check(start.isDefined, s"precondition: no free point beside the node a: $ra")
      val (x0, y0) = start.get
      val (x1, y1) = (if x0 < ra.left then ra.right + 2 else ra.left - 2, if y0 < ra.top then ra.bottom + 2 else ra.top - 2)
      val target   = dom.document.elementFromPoint(x0, y0)
      press(target, x0, y0)
      moveTo(canvas, x1, y1)
      val action = canvas.state.mouseAction.now()
      check(action match { case _: MouseAction.ExtendSelectionAction => true; case _ => false }, s"the action is $action")
      release(canvas, x1, y1)
      check(canvas.state.selection.now().contains(a), s"the rectangle did not select a: ${canvas.state.selection.now()}")
      same(layoutOf(canvas), layout0, "the selection rectangle changed the layout")
      Future.unit

  test("in a free layout, a drag of an arrow endpoint is still an endpoint drag"):
    withFreeCanvas(dot, a): canvas =>
      val arrow = canvas.state.fullGraphNow().arrows.values.find(x => x.source == a && x.target == b)
      check(arrow.isDefined, "precondition: the diagram has no arrow a -> b")
      canvas.state.selection.set2(arrow.get.id)
      def disk = Option(canvas.box.querySelector("g.edge-endpoint-disk-target"))
      Waits.settle(disk.isDefined, timeoutMs = 3000).map: _ =>
        check(disk.isDefined, "precondition: the selected arrow has no endpoint disk")
        val layout0  = layoutOf(canvas)
        val (x0, y0) = centerOf(disk.get)
        press(disk.get, x0, y0)
        moveTo(canvas, x0 + 30, y0 + 30)
        val action = canvas.state.mouseAction.now()
        check(action match { case _: MouseAction.MoveArrowEndpointAction => true; case _ => false }, s"the action is $action")
        canvas.state.mouseAction.inactive()
        same(layoutOf(canvas), layout0, "an endpoint drag changed the layout")

  // ------------------------------------------------------------ an automatic layout

  private def freezeOffer(canvas: TestCanvas): Option[dom.Element] =
    Option(canvas.box.querySelector("#gx-freeze-offer"))

  test("a drag on a node of an automatic diagram moves nothing and offers Freeze; the offer freezes in one step"):
    withCanvas(dot, a): canvas =>
      val before = canvas.svg
      check(freezeOffer(canvas).isEmpty, "precondition: the canvas offers Freeze before a drag")
      drag(canvas, a, 40, 30)()
      check(!layoutOf(canvas).hasPositions, s"a drag of an automatic diagram stored positions: ${layoutOf(canvas)}")
      check(canvas.svg eq before, "a drag of an automatic diagram drew the diagram again")
      Waits.settle(freezeOffer(canvas).isDefined, timeoutMs = 1000).flatMap: _ =>
        check(freezeOffer(canvas).isDefined, "the drag did not offer Freeze")
        val accept = Option(freezeOffer(canvas).get.querySelector("button.gx-freeze-accept"))
        check(accept.isDefined, s"the offer has no Freeze button: ${freezeOffer(canvas).get.outerHTML}")
        val (x, y) = centerOf(accept.get)
        press(accept.get, x, y)
        accept.get.asInstanceOf[dom.html.Element].click()
        check(layoutOf(canvas).nodes.keySet == Set("a", "b", "c", "d"), s"the offer did not freeze: ${layoutOf(canvas)}")
        Waits.settle(freezeOffer(canvas).isEmpty, timeoutMs = 1000).map: _ =>
          check(freezeOffer(canvas).isEmpty, "the offer stays after Freeze")
          canvas.state.history.undo()
          check(!layoutOf(canvas).hasPositions, s"one undo did not revert Freeze: ${layoutOf(canvas)}")

  // In an automatic diagram, a press on the empty inside of a group box keeps its old meaning: a drag there draws a
  // selection rectangle, and it offers no Freeze. A group box covers a large part of a drawing, and a rectangle from
  // inside a group selects a part of the group. A drag from the label or the border offers Freeze (the tests below).
  test("a drag on a group box of an automatic diagram moves nothing, draws a selection rectangle, and offers no Freeze"):
    withCanvas(dot, a): canvas =>
      sizeLikeApp(canvas)
      val before   = canvas.svg
      val (x0, y0) = onGroupBackground(canvas)
      press(dom.document.elementFromPoint(x0, y0), x0, y0)
      moveTo(canvas, x0 + 40, y0 + 30)
      val action = canvas.state.mouseAction.now()
      check(action match { case _: MouseAction.ExtendSelectionAction => true; case _ => false }, s"the action is $action")
      release(canvas, x0 + 40, y0 + 30)
      check(!layoutOf(canvas).hasPositions, s"a drag of an automatic diagram stored positions: ${layoutOf(canvas)}")
      check(canvas.svg eq before, "a drag of an automatic diagram drew the diagram again")
      Waits.after(100).map: _ =>
        check(freezeOffer(canvas).isEmpty, "a drag on a group box of an automatic diagram offered Freeze")

  // Found on 2026-11-28. A drag on a node of an automatic diagram offered Freeze, and a drag on a group box did not.
  // The person chose the rule: a drag from the label or the border of a group box offers Freeze, as a drag on a node
  // does. A drag from the empty inside of the box still draws a selection rectangle (the test above).
  test("a drag from the label of a group box of an automatic diagram moves nothing and offers Freeze"):
    withCanvas(dot, a): canvas =>
      sizeLikeApp(canvas)
      val before = canvas.svg
      val label  = Option(groupBox(canvas).querySelector("text"))
      check(label.isDefined, "precondition: the group box has no label")
      check(freezeOffer(canvas).isEmpty, "precondition: the canvas offers Freeze before a drag")
      dragGroup(canvas, centerOf(label.get), 40, 30)()
      check(!layoutOf(canvas).hasPositions, s"a drag of an automatic diagram stored positions: ${layoutOf(canvas)}")
      check(canvas.svg eq before, "a drag of an automatic diagram drew the diagram again")
      Waits.settle(freezeOffer(canvas).isDefined, timeoutMs = 1000).map: _ =>
        check(freezeOffer(canvas).isDefined, "a drag from the label of a group box did not offer Freeze")

  test("a click on the label of a group box of an automatic diagram selects the group and offers no Freeze"):
    withCanvas(dot, a): canvas =>
      sizeLikeApp(canvas)
      val group  = canvas.state.fullGraphNow().membership(a).get
      val label  = Option(groupBox(canvas).querySelector("text"))
      check(label.isDefined, "precondition: the group box has no label")
      canvas.state.selection.set(ElementIds.from(c))
      val (x0, y0) = centerOf(label.get)
      press(dom.document.elementFromPoint(x0, y0), x0, y0)
      release(canvas, x0, y0)
      same(canvas.state.selection.now(), ElementIds.from(group), "a click on the label did not select the group")
      check(!layoutOf(canvas).hasPositions, s"a click stored positions: ${layoutOf(canvas)}")
      Waits.after(100).map: _ =>
        check(freezeOffer(canvas).isEmpty, "a click on the label of a group box offered Freeze")

  test("a drag from the border of a group box of an automatic diagram offers Freeze"):
    withCanvas(dot, a): canvas =>
      sizeLikeApp(canvas)
      val r = groupShape(canvas).getBoundingClientRect()
      // The left border, at the middle of its height: a point on the 1 px line of the box.
      val candidates = (-2 to 2).map(d => (r.left + d * 0.5, r.top + r.height / 2))
      val onBorder = candidates.find: (x, y) =>
        Option(dom.document.elementFromPoint(x, y)).exists(_.closest("g.cluster") != null)
      check(onBorder.isDefined, s"precondition: no point on the left border of the group box at ${r.left}")
      dragGroup(canvas, onBorder.get, 40, 30)()
      check(!layoutOf(canvas).hasPositions, s"a drag of an automatic diagram stored positions: ${layoutOf(canvas)}")
      Waits.settle(freezeOffer(canvas).isDefined, timeoutMs = 1000).map: _ =>
        check(freezeOffer(canvas).isDefined, "a drag from the border of a group box did not offer Freeze")

  // A graph with a URL or a tooltip puts its sheet in a link (emit_page in Graphviz). The box of a nested group, that
  // the app adds to the free layout, must go after that link: before it, the sheet hides the box.
  test("in a free layout of a graph with a URL and a tooltip, each group box is above the sheet"):
    val linked = nested.replace("digraph G {", """digraph G { tooltip="About"; URL="https://example.com";""")
    withFreeCanvas(linked, NodeId("x")): canvas =>
      val main      = canvas.svg.querySelector("g.graph")
      val sheetLink = Option(main.querySelector(":scope > g > a > polygon")).map(_.parentNode.parentNode)
      check(sheetLink.isDefined, s"precondition: the sheet is not in the link of the graph: ${main.outerHTML.take(600)}")
      val children = main.children.toSeq
      val sheetAt  = children.indexWhere(_ eq sheetLink.get)
      val boxes    = children.zipWithIndex.filter((e, _) => e.classList.contains("cluster"))
      check(boxes.size == 2, s"precondition: the free layout has not 2 group boxes: ${boxes.map(_._1.id)}")
      boxes.foreach: (box, at) =>
        check(at > sheetAt, s"the group box ${box.id} is before the link of the sheet: the sheet hides it")
      Future.unit

  // Found on 2026-11-28. `neato` draws the free layout, and it draws only the top-level group boxes. After Freeze, a
  // group in a group had no box. Each group box shows in a free layout, and the box of a parent holds the box of
  // each child with the margin of `dot`.
  test("Freeze keeps the box of a group in a group, inside the box of its parent"):
    withFreeCanvas(nested, NodeId("x")): canvas =>
      val graph = canvas.state.fullGraphNow()
      val outer = graph.membership(NodeId("x")).get
      val inner = graph.membership(NodeId("y")).get
      val boxes = canvas.box.querySelectorAll("g.cluster").toSeq.collect { case e: dom.Element => e.id -> e }.toMap
      check(boxes.contains(outer.toSvg), s"the free layout has no box for the group outer: ${boxes.keys.mkString(", ")}")
      check(boxes.contains(inner.toSvg), s"the free layout has no box for the group inner: ${boxes.keys.mkString(", ")}")
      def shape(e: dom.Element) = e.querySelector("polygon, path").getBoundingClientRect()
      val (o, i) = (shape(boxes(outer.toSvg)), shape(boxes(inner.toSvg)))
      check(
        i.left > o.left && i.top > o.top && i.right < o.right && i.bottom < o.bottom,
        s"the inner box (${i.left}, ${i.top}, ${i.right}, ${i.bottom}) is not inside the outer box (${o.left}, ${o.top}, ${o.right}, ${o.bottom})"
      )
      for id <- Seq(NodeId("y"), NodeId("z")) do
        val n = shapeOf(canvas.nodeGroup(id).get).getBoundingClientRect()
        check(
          n.left >= i.left && n.top >= i.top && n.right <= i.right && n.bottom <= i.bottom,
          s"the node $id is not inside the inner box"
        )
      val xr = shapeOf(canvas.nodeGroup(NodeId("x")).get).getBoundingClientRect()
      check(!(xr.left >= i.left && xr.right <= i.right && xr.top >= i.top && xr.bottom <= i.bottom), "the node x is inside the inner box")
      val label = Option(boxes(inner.toSvg).querySelector("text")).map(_.textContent)
      same(label, Some("Inner"), "the label of the inner box")
      Future.unit

  // ------------------------------------------------------------ Mermaid

  private def mermaidNode(canvas: TestCanvas, id: NodeId): Option[dom.Element] =
    canvas.svg.querySelectorAll(MermaidSelectionStrategy.nodeSelector).toSeq.find(e => MermaidSelectionStrategy.extractNodeId(e) == id)

  // Before the fix in `ViewerState.finalSVG`, the canvas kept the Mermaid drawing of a flowchart with positions: the
  // new strategy came with the old drawing for a moment, and the canvas did not show the Graphviz drawing after it.
  test("a drag of a node of a Mermaid flowchart in a free layout moves the node"):
    withCanvasWhen(mermaid, "the Mermaid drawing shows the node B")(cv => mermaidNode(cv, NodeId("B")).isDefined): canvas =>
      canvas.state.animateLayoutChanges.set(false)
      val before = canvas.svg
      canvas.state.history.markGesture()
      canvas.state.placeNodes(Map(NodeId("A") -> LayoutPoint(0, 0), NodeId("B") -> LayoutPoint(200, 0), NodeId("C") -> LayoutPoint(400, 0)))
      redrawn(canvas, before, NodeId("B")).map: _ =>
        val start = point(canvas, NodeId("B"))
        val scale = pxPerPoint(canvas.nodeGroup(NodeId("B")).get)
        drag(canvas, NodeId("B"), 40, -30, alt = true)()
        val moved = point(canvas, NodeId("B"))
        near(moved.x - start.x, 40 / scale, "the x move of B")
        near(moved.y - start.y, 30 / scale, "the y move of B")
        same(point(canvas, NodeId("A")), LayoutPoint(0, 0), "A moved")

  private val mermaidSubgraph =
    """flowchart LR
      |  subgraph S [Group]
      |    A --> B
      |  end
      |  B --> C
      |""".stripMargin

  test("a drag of the box of a Mermaid flowchart subgraph in a free layout moves all the nodes of the subgraph"):
    withCanvasWhen(mermaidSubgraph, "the Mermaid drawing shows the node B")(cv => mermaidNode(cv, NodeId("B")).isDefined): canvas =>
      canvas.state.animateLayoutChanges.set(false)
      sizeLikeApp(canvas)
      val before = canvas.svg
      canvas.state.history.markGesture()
      canvas.state.placeNodes(Map(NodeId("A") -> LayoutPoint(0, 0), NodeId("B") -> LayoutPoint(200, 0), NodeId("C") -> LayoutPoint(400, 0)))
      redrawn(canvas, before, NodeId("B")).map: _ =>
        val group = canvas.state.fullGraphNow().membership(NodeId("A"))
        check(group.isDefined, "precondition: A is not in a group")
        val (a0, b0) = (point(canvas, NodeId("A")), point(canvas, NodeId("B")))
        val scale    = pxPerPoint(canvas.nodeGroup(NodeId("A")).get)
        dragGroup(canvas, onGroupBackground(canvas), 40, -30)()
        for (id, p0) <- Seq(NodeId("A") -> a0, NodeId("B") -> b0) do
          val p1 = point(canvas, id)
          near(p1.x - p0.x, 40 / scale, s"the x move of $id")
          near(p1.y - p0.y, 30 / scale, s"the y move of $id")
        same(point(canvas, NodeId("C")), LayoutPoint(400, 0), "C moved")
        same(canvas.state.selection.now(), ElementIds.from(group.get), "the drag of the subgraph box did not select the subgraph")

  test("a drag on a node of an automatic Mermaid flowchart offers Freeze"):
    withCanvasWhen(mermaid, "the Mermaid drawing shows the node A")(cv => mermaidNode(cv, NodeId("A")).isDefined): canvas =>
      val node     = mermaidNode(canvas, NodeId("A")).get
      val (x0, y0) = centerOf(node)
      val target   = dom.document.elementFromPoint(x0, y0)
      press(target, x0, y0)
      moveTo(canvas, x0 + 30, y0 + 30)
      release(canvas, x0 + 30, y0 + 30)
      check(!layoutOf(canvas).hasPositions, s"a drag of an automatic flowchart stored positions: ${layoutOf(canvas)}")
      Waits.settle(freezeOffer(canvas).isDefined, timeoutMs = 1000).map: _ =>
        check(freezeOffer(canvas).isDefined, "the drag did not offer Freeze")

  // ------------------------------------------------------------ the keyboard

  test("Shift and an arrow key move the selected nodes of a free layout by one grid step"):
    withFreeCanvas(dot, a): canvas =>
      canvas.state.selection.set(ElementIds.from(a))
      val start     = point(canvas, a)
      val container = canvas.box.querySelector("#canvas-container")
      def key(name: String): Unit =
        val init = new dom.KeyboardEventInit {}
        init.key = name
        init.shiftKey = true
        init.bubbles = true
        init.cancelable = true
        container.dispatchEvent(new dom.KeyboardEvent("keydown", init))
      key("ArrowRight")
      near(point(canvas, a).x - start.x, grid, "Shift+Right")
      key("ArrowUp")
      near(point(canvas, a).y - start.y, grid, "Shift+Up (the layout y goes up)")
      same(canvas.state.selection.now(), ElementIds.from(a), "a nudge changed the selection")
      canvas.state.history.undo()
      near(point(canvas, a).y - start.y, 0, "undo of one nudge")
      Future.unit

  // Before the fix, the view kept the nudged node still on the screen: the anchor of the new layout was the selected
  // node, and the rest of the drawing moved by one step in the other direction.
  test("a nudge moves the node on the screen, and the other nodes stay where they are"):
    withFreeCanvas(dot, a): canvas =>
      canvas.state.selection.set(ElementIds.from(a))
      val container = canvas.box.querySelector("#canvas-container")
      def key(name: String): Unit =
        val init = new dom.KeyboardEventInit {}
        init.key = name
        init.shiftKey = true
        init.bubbles = true
        init.cancelable = true
        container.dispatchEvent(new dom.KeyboardEvent("keydown", init))
      Waits.after(30).flatMap: _ =>
        val scale  = pxPerPoint(canvas.nodeGroup(a).get)
        val a0     = centerOf(shapeOf(canvas.nodeGroup(a).get))
        val d0     = centerOf(shapeOf(canvas.nodeGroup(d).get))
        val before = canvas.svg
        key("ArrowRight")
        redrawn(canvas, before, a).flatMap: _ =>
          val a1 = centerOf(shapeOf(canvas.nodeGroup(a).get))
          val d1 = centerOf(shapeOf(canvas.nodeGroup(d).get))
          check(math.abs(d1._1 - d0._1) <= 1 && math.abs(d1._2 - d0._2) <= 1, s"a node that the nudge did not move moved on the screen: $d0 -> $d1")
          check(math.abs(a1._1 - a0._1 - grid * scale) <= 1.5, s"the nudged node did not move right by one grid step on the screen: ${a0._1} -> ${a1._1}, step ${grid * scale}")
          check(math.abs(a1._2 - a0._2) <= 1, s"the nudged node moved up or down: $a0 -> $a1")
          // A nudge up moves the node up on the screen.
          val before2 = canvas.svg
          key("ArrowUp")
          redrawn(canvas, before2, a).map: _ =>
            val a2 = centerOf(shapeOf(canvas.nodeGroup(a).get))
            check(math.abs(a2._2 - (a1._2 - grid * scale)) <= 1.5, s"Shift+Up did not move the node up on the screen: ${a1._2} -> ${a2._2}")

  // ------------------------------------------------------------ the release, with the layout animation on (as the app)

  /** The route of each arrow: its id, the `d` of its drawn path, and the `d` of its hit area. */
  private def routes(canvas: TestCanvas): Seq[(String, String, String)] =
    canvas.box
      .querySelectorAll("g.edge")
      .toSeq
      .collect { case g: dom.Element => g }
      .map: g =>
        val drawn = Option(g.querySelector("path:not(.edge-hit-area)")).map(_.getAttribute("d")).getOrElse("")
        val hit   = Option(g.querySelector("path.edge-hit-area")).map(_.getAttribute("d")).getOrElse("")
        (g.id, drawn, hit)

  /** A canvas of a free layout with the layout animation on, as the app has it. The body starts after the
    * animation of Freeze ends.
    */
  private def withAnimatedFreeCanvas(source: String, first: NodeId)(body: TestCanvas => Future[Unit]): Future[Unit] =
    withCanvas(source, first): canvas =>
      sizeLikeApp(canvas)
      check(canvas.state.animateLayoutChanges.now(), "precondition: the layout animation is off")
      check(!LayoutTransition.reducedMotion, "precondition: the test browser asks for reduced motion")
      freeze(canvas, first).flatMap(_ => Waits.after(600)).flatMap(_ => body(canvas))

  // Found in the desktop app on 2026-11-27 (a screen recording). During a drag, dotted lines follow the node, and
  // the arrows of the old drawing stay at their old routes. The release drew each arrow first at its OLD route, to
  // the place of the node before the drag, and then animated it to the new route. In the manual mode the person
  // puts each node, so the release must show the new drawing at once.
  test("the release of a drag in a free layout draws each arrow at its new route at once, with no animation"):
    withAnimatedFreeCanvas(dot, a): canvas =>
      val before = canvas.svg
      drag(canvas, d, 80, 40)()
      redrawn(canvas, before, a).map: _ =>
        // `redrawn` waits 30 ms after the new svg: the animation (300 ms) of a layout change runs at that time.
        val transitioning = canvas.svg.classList.contains(LayoutTransition.transitioningClass)
        val stale         = routes(canvas).filter((_, drawn, hit) => drawn != hit)
        check(
          !transitioning && stale.isEmpty,
          s"after the release, the arrows animate from their old routes: transitioning=$transitioning; arrows not at " +
            s"their new route: ${stale.map((id, drawn, hit) => s"$id drawn=${drawn.take(40)} hit=${hit.take(40)}").mkString("; ")}"
        )

  // Found in the same recording: after a drop near the top edge of the visible area, the whole drawing jumped up and
  // grew, and then it came back to the old view. In the manual mode the view must not change after a drop, not even
  // for a moment: the person zooms or pans when they want.
  test("a drop beyond the edge of the drawing keeps the view: each other node keeps its place and size on the screen"):
    withAnimatedFreeCanvas(dot, d): canvas =>
      val others = Seq(b, c, d)
      def boxes: Map[NodeId, (Double, Double, Double, Double)] =
        others
          .map: id =>
            val r = shapeOf(canvas.nodeGroup(id).get).getBoundingClientRect()
            id -> (r.left, r.top, r.width, r.height)
          .toMap
      def moved(boxes0: Map[NodeId, (Double, Double, Double, Double)], boxes1: Map[NodeId, (Double, Double, Double, Double)]) =
        others.filter: id =>
          val (l0, t0, w0, h0) = boxes0(id)
          val (l1, t1, w1, h1) = boxes1(id)
          math.abs(l1 - l0) > 1 || math.abs(t1 - t0) > 1 || math.abs(w1 - w0) > 1 || math.abs(h1 - h0) > 1
      def report(at: String, boxes0: Map[NodeId, (Double, Double, Double, Double)], boxes1: Map[NodeId, (Double, Double, Double, Double)]) =
        s"the view changed $at the drop: these nodes moved or changed size on the screen: " +
          moved(boxes0, boxes1).map(id => s"$id ${boxes0(id)} -> ${boxes1(id)}").mkString("; ")
      val boxes0 = boxes
      val before = canvas.svg
      // Up, past the top edge of the drawing and of the canvas: the drawing grows at the top.
      val top = shapeOf(canvas.nodeGroup(a).get).getBoundingClientRect().top - canvas.box.getBoundingClientRect().top
      drag(canvas, a, 40, -(top + 40))()
      redrawn(canvas, before, d)
        .flatMap: _ =>
          // Right after the new svg (`redrawn` waits 30 ms): the time of the jump in the recording.
          val early = boxes
          check(moved(boxes0, early).isEmpty, report("right after", boxes0, early))
          Waits.after(600)
        .map: _ =>
          val late = boxes
          check(moved(boxes0, late).isEmpty, report("after", boxes0, late))

  // ------------------------------------------------------------ the stand-in of an arrow during a drag

  /** A client point. */
  private type Pt = (Double, Double)

  /** The distance from `p` to the border of the client rect `r`, inside or outside it. */
  private def toBorder(p: Pt, r: dom.DOMRect): Double =
    val (x, y)  = p
    val inside  = x >= r.left && x <= r.right && y >= r.top && y <= r.bottom
    if inside then Seq(x - r.left, r.right - x, y - r.top, r.bottom - y).min
    else
      val dx = (r.left - x) max 0.0 max (x - r.right)
      val dy = (r.top - y) max 0.0 max (y - r.bottom)
      math.hypot(dx, dy)

  private def toClient(e: dom.Element, x: Double, y: Double): Pt =
    val m = e.asInstanceOf[scala.scalajs.js.Dynamic].getScreenCTM()
    val a = m.a.asInstanceOf[Double]; val b2 = m.b.asInstanceOf[Double]; val c2 = m.c.asInstanceOf[Double]
    val d2 = m.d.asInstanceOf[Double]; val e2 = m.e.asInstanceOf[Double]; val f = m.f.asInstanceOf[Double]
    (a * x + c2 * y + e2, b2 * x + d2 * y + f)

  /** The stand-in of an arrow: where its stroke starts, and the tip of its head (None with no head), in client
    * points. The stroke is a `path` or a `line`, in the stand-in or the stand-in itself. The head is a `polygon` in
    * the stand-in, or the marker at the end of the stroke.
    */
  private def standIn(link: dom.Element): (Pt, Option[Pt]) =
    val stroke =
      if link.tagName.equalsIgnoreCase("path") || link.tagName.equalsIgnoreCase("line") then link
      else Option(link.querySelector("path")).orElse(Option(link.querySelector("line"))).get
    def pointAt(length: Double): Pt =
      if stroke.tagName.equalsIgnoreCase("line") then
        val (x1, y1, x2, y2) = Seq("x1", "y1", "x2", "y2").map(stroke.getAttribute(_).toDouble) match
          case Seq(a1, b1, a2, b2) => (a1, b1, a2, b2)
          case _                   => (0.0, 0.0, 0.0, 0.0)
        if length == 0 then toClient(stroke, x1, y1) else toClient(stroke, x2, y2)
      else
        val p = stroke.asInstanceOf[scala.scalajs.js.Dynamic].getPointAtLength(length)
        toClient(stroke, p.x.asInstanceOf[Double], p.y.asInstanceOf[Double])
    val total =
      if stroke.tagName.equalsIgnoreCase("line") then 1.0
      else stroke.asInstanceOf[scala.scalajs.js.Dynamic].getTotalLength().asInstanceOf[Double]
    val start = pointAt(0)
    val polygonTip = Option(link.querySelector("polygon")).map: head =>
      val pts = head.getAttribute("points").trim.split("\\s+").toVector.filter(_.contains(',')).map: s =>
        val xy = s.split(',')
        toClient(head, xy(0).toDouble, xy(1).toDouble)
      pts.maxBy(p => math.hypot(p._1 - start._1, p._2 - start._2))
    val markerTip = Option(stroke.getAttribute("marker-end")).filter(_.nonEmpty).map(_ => pointAt(total))
    (start, polygonTip.orElse(markerTip))

  // Found in the same recording: during a drag, an arrow with one moved end became a dashed straight line between the
  // CENTERS of its two nodes, with no head. The person could not see it as the arrow. The stand-in must look like the
  // arrow: it goes from the border of the source to the border of the target, and it has its head at the target.
  test("during a drag, each arrow with one moved end shows as an arrow from border to border, with its head at the target"):
    val boxes = "digraph G {\n  node [shape=box]\n  a -> c\n  c -> d\n}"
    withFreeCanvas(boxes, a): canvas =>
      val problems = mutable.ArrayBuffer.empty[String]
      var count    = 0
      drag(canvas, c, 140, 30):
        val links = canvas.svg.querySelectorAll(s".${NodeDrag.LinkClass}").toSeq.collect { case e: dom.Element => e }
        count = links.length
        val rect = (id: NodeId) => shapeOf(canvas.nodeGroup(id).get).getBoundingClientRect()
        def box(r: dom.DOMRect) = f"${r.left}%.1f,${r.top}%.1f,${r.right}%.1f,${r.bottom}%.1f"
        // The arrow a -> c has the moved node at its target, and c -> d has it at its source.
        val expected = Seq((a, c), (c, d))
        val found = links.map(standIn)
        expected.foreach: (s, t) =>
          val matches = found.exists:
            case (start, Some(tip)) => toBorder(start, rect(s)) <= 2.5 && toBorder(tip, rect(t)) <= 2.5
            case _                  => false
          if !matches then
            val seen = found.map((st, tip) => s"start=$st tip=$tip").mkString("; ")
            problems += s"no stand-in of $s -> $t starts on the border of $s (${box(rect(s))}) and has its head " +
              s"tip on the border of $t (${box(rect(t))}): $seen"
      check(count == 2, s"the drag shows $count stand-ins, not one for each of the 2 arrows with one moved end")
      check(problems.isEmpty, problems.mkString("\n"))
      Future.unit

  // Found on 2026-12-01: with the two arrows `a -> d` and `a -> d:w`, a drag of d showed one stand-in only, and the
  // other arrow seemed to go away until the release. The two stand-ins had the same route from border to border: the
  // stand-in of `a -> d:w` did not go to the west side of d, and it covered the other one.
  test("during a drag, the stand-in of an arrow to a port of the moved node ends at that port"):
    val ports =
      """digraph "G" {
        |  graph [splines="spline", layout="sfdp", overlap="portho", pad="0.2", bgcolor="#fff085"];
        |  "a" [label="a", style="rounded"];
        |  "b" [label="b"];
        |  "c" [label="c"];
        |  "d" [label="d"];
        |  "a" -> "d";
        |  "a" -> "d":"w";
        |  "c":"e" -> "b":"w";
        |  "a" -> "c";
        |}""".stripMargin
    withFreeCanvas(ports, a): canvas =>
      var count  = 0
      var hidden = Seq.empty[String]
      val wrong  = mutable.ArrayBuffer.empty[String]
      drag(canvas, d, 60, 30):
        val links = canvas.svg.querySelectorAll(s".${NodeDrag.LinkClass}").toSeq.collect { case e: dom.Element => e }
        count = links.length
        // The node a is rounded: Graphviz draws it as a path. The client box of the shape is the box of the node.
        val rect = (id: NodeId) =>
          val g = canvas.nodeGroup(id).get
          Option(g.querySelector("ellipse, polygon, path")).getOrElse(g).getBoundingClientRect()
        // Each stand-in goes from the border of a to the border of the moved node d.
        val tips = links.map(standIn).flatMap:
          case (start, Some(tip)) if toBorder(start, rect(a)) <= 2.5 && toBorder(tip, rect(d)) <= 2.5 => Some(tip)
          case found =>
            wrong += s"a stand-in is not an arrow from a to d: start and tip $found"
            None
        // The port `w` of d is the middle of its west side.
        val r    = rect(d)
        val west = (r.left, (r.top + r.bottom) / 2)
        def far(p: Pt, q: Pt) = math.hypot(p._1 - q._1, p._2 - q._2)
        if !tips.exists(far(_, west) <= 3.0) then
          wrong += f"no stand-in ends at the port w of d (${west._1}%.1f,${west._2}%.1f): the tips are ${tips.mkString(", ")}"
        if tips.size == 2 && far(tips(0), tips(1)) <= 3.0 then
          wrong += s"the two stand-ins end at the same point ${tips(0)}: one covers the other"
        // The arrow that the drag hides: its group, or an element in it.
        hidden = canvas.svg.querySelectorAll("g.edge").toSeq
          .filter(g => (g +: g.querySelectorAll("*").toSeq).exists(_.getAttribute("style") match
            case null  => false
            case style => style.contains("visibility: hidden")))
          .map(e => Option(e.querySelector("title")).fold("?")(_.textContent))
      check(hidden.size == 2, s"the drag hides the arrows [${hidden.mkString(", ")}] and shows $count stand-ins, not the 2 arrows into d")
      check(count == 2, s"the drag shows $count stand-ins for the hidden arrows ${hidden.mkString(", ")}, not 2")
      check(wrong.isEmpty, wrong.mkString("\n"))
      Future.unit

end NodeDragSpec
