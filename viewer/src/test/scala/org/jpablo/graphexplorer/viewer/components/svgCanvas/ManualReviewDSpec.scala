package org.jpablo.graphexplorer.viewer.components.svgCanvas

import com.raquo.airstream.ownership.ManualOwner
import munit.FunSuite
import org.jpablo.graphexplorer.gxcore.layout.{BendPath, FreeLayout}
import org.jpablo.graphexplorer.gxcore.model.{DiagramLayout, LayoutPoint}
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.components.selection.{MermaidSelectionStrategy, SelectableElement}
import org.jpablo.graphexplorer.viewer.components.svgCanvas.CanvasDropSpec.{filesTransfer, otherFile}
import org.jpablo.graphexplorer.viewer.domUtils.elementsFromPoint
import org.jpablo.graphexplorer.viewer.models.{Arrow, ArrowId, ElementIds, GroupId, NodeId}
import org.jpablo.graphexplorer.viewer.state.mouseActions.MouseAction
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}
import org.scalajs.dom

import scala.collection.mutable
import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js

/** The interaction bugs D1 to D8 of the review of the manual mode (ADR 0004).
  *
  *   - D1: a collapsed group box in a free layout is a press of its group. A drag moves the stored places of all its
  *     members.
  *   - D2: a drag and a nudge of a group move the same nodes, also the hidden members and the members of a collapsed
  *     nested group.
  *   - D3: a drag that starts during a layout transition ends the transition first.
  *   - D4: a nudge with a renderer that does not use the positions moves nothing. A key hold is one undo step.
  *   - D5: a new node inside a group box joins the innermost group under the point.
  *   - D6: the Freeze offer goes away when it goes stale.
  *   - D7: an undo of Freeze puts back the selected renderer.
  *   - D8: the details of a bend drag.
  *
  * The tests send real events to the rendered canvas.
  */
class ManualReviewDSpec extends FunSuite with TestHelpers with LoggedChecks with CanvasFixture:

  def checkPrefix = "ManualReviewDSpec"

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  def canvasDiagramId = "manual-review-d-spec"

  private given CanEqual[ElementIds, ElementIds] = CanEqual.derived

  override def munitFixtures = List(mockStorageFixture())

  private val groupDot =
    """digraph G {
      |  subgraph cluster_g { label="Group"; a; b }
      |  a -> b
      |  b -> c
      |  a -> c
      |  c -> d
      |}""".stripMargin

  private val nestedDot =
    """digraph G {
      |  subgraph cluster_outer { label="Outer"; x; subgraph cluster_inner { label="Inner"; y; z } }
      |  x -> y
      |  z -> w
      |}""".stripMargin

  private val plainDot =
    """digraph G {
      |  a -> b
      |  b -> c
      |  a -> c
      |}""".stripMargin

  private val mermaid =
    """flowchart LR
      |  A[Start] --> B[End]
      |  B --> C
      |""".stripMargin

  private val a = NodeId("a")
  private val b = NodeId("b")
  private val c = NodeId("c")
  private val d = NodeId("d")

  /** The spacing of the snap grid, in layout points. */
  private val grid = 9.0

  // ------------------------------------------------------------ events

  private def mouse(kind: String, x: Double, y: Double, alt: Boolean = false, buttons: Int = 1, detail: Int = 1): dom.MouseEvent =
    val init = new dom.MouseEventInit {}
    init.clientX = x
    init.clientY = y
    init.button = 0
    init.buttons = buttons
    init.altKey = alt
    init.detail = detail
    init.bubbles = true
    init.cancelable = true
    dom.MouseEvent(kind, init)

  /** A press as a browser sends it: `pointerdown` (the history marks a gesture), then `mousedown`. */
  private def press(target: dom.Element, x: Double, y: Double): Unit =
    val init = new dom.PointerEventInit {}
    init.clientX = x
    init.clientY = y
    init.button = 0
    init.buttons = 1
    init.bubbles = true
    target.dispatchEvent(new dom.PointerEvent("pointerdown", init))
    target.dispatchEvent(mouse("mousedown", x, y))

  private def pressAt(x: Double, y: Double): Unit = press(dom.document.elementFromPoint(x, y), x, y)

  private def moveTo(canvas: TestCanvas, x: Double, y: Double, alt: Boolean = false): Unit =
    canvas.svg.dispatchEvent(mouse("mousemove", x, y, alt = alt))

  private def release(canvas: TestCanvas, x: Double, y: Double, alt: Boolean = false): Unit =
    canvas.svg.dispatchEvent(mouse("mouseup", x, y, alt = alt, buttons = 0))

  private def container(canvas: TestCanvas): dom.html.Element =
    canvas.box.querySelector("#canvas-container").asInstanceOf[dom.html.Element]

  /** A key as a browser sends it to the focused canvas. `repeat` marks an auto-repeat of a held key. */
  private def key(canvas: TestCanvas, name: String, shift: Boolean = false, repeat: Boolean = false): dom.KeyboardEvent =
    val target = container(canvas)
    target.focus()
    val init = js.Dynamic.literal(key = name, shiftKey = shift, repeat = repeat, bubbles = true, cancelable = true)
    val ev   = new dom.KeyboardEvent("keydown", init.asInstanceOf[dom.KeyboardEventInit])
    dom.document.activeElement.dispatchEvent(ev)
    ev

  /** The pointer goes to the client point `p` over the canvas, with no button down. */
  private def pointerTo(p: (Double, Double)): Unit =
    dom.document.elementFromPoint(p._1, p._2).dispatchEvent(mouse("mousemove", p._1, p._2, buttons = 0))

  private def paste(canvas: TestCanvas, text: String): Unit =
    val init = js.Dynamic.literal(clipboardData = CanvasPasteSpec.textTransfer(text), bubbles = true, cancelable = true)
    val ev   = js.Dynamic.newInstance(js.Dynamic.global.ClipboardEvent)("paste", init).asInstanceOf[dom.Event]
    container(canvas).dispatchEvent(ev)

  /** A drag of `transfer` that the person drops at the client point `p`. */
  private def dropAt(transfer: js.Dynamic, p: (Double, Double)): Unit =
    def send(kind: String): Unit =
      val init = js.Dynamic.literal(dataTransfer = transfer, bubbles = true, cancelable = true, clientX = p._1, clientY = p._2)
      val ev   = js.Dynamic.newInstance(js.Dynamic.global.DragEvent)(kind, init).asInstanceOf[dom.Event]
      dom.document.elementFromPoint(p._1, p._2).dispatchEvent(ev)
    send("dragenter")
    send("dragover")
    send("drop")

  /** A double-click at the client point `p`, as a browser sends it. */
  private def doubleClickAt(p: (Double, Double)): Unit =
    val target = dom.document.elementFromPoint(p._1, p._2)
    for detail <- 1 to 2 do
      press(target, p._1, p._2)
      target.dispatchEvent(mouse("mouseup", p._1, p._2, buttons = 0, detail = detail))
      target.dispatchEvent(mouse("click", p._1, p._2, buttons = 0, detail = detail))
    target.dispatchEvent(mouse("dblclick", p._1, p._2, buttons = 0, detail = 2))

  // ------------------------------------------------------------ the drawing

  private def centerOf(e: dom.Element): (Double, Double) =
    val r = e.getBoundingClientRect()
    (r.left + r.width / 2, r.top + r.height / 2)

  /** The shape of a node group: the element that a press hits. */
  private def shapeOf(g: dom.Element): dom.Element =
    Option(g.querySelector("ellipse")).orElse(Option(g.querySelector("polygon"))).orElse(Option(g.querySelector("rect"))).get

  private def nodeShape(canvas: TestCanvas, id: NodeId): dom.Element =
    val g = canvas.nodeGroup(id)
    check(g.isDefined, s"the canvas does not show the node $id")
    shapeOf(g.get)

  /** Client px for one layout point: the scale of the drawing group. */
  private def pxPerPoint(canvas: TestCanvas): Double = CanvasRoot.mainGroup(canvas.svg).getScreenCTM().a

  /** The layout point under the client point `(x, y)`, with the screen matrix of the drawing group of now. */
  private def layoutUnder(canvas: TestCanvas, x: Double, y: Double): LayoutPoint =
    val m  = CanvasRoot.mainGroup(canvas.svg).getScreenCTM()
    val pt = canvas.svg.createSVGPoint()
    pt.x = x
    pt.y = y
    val local    = pt.matrixTransform(m.inverse())
    val (ox, oy) = canvas.state.layoutOffsetNow()
    LayoutPoint(local.x + ox, -local.y + oy)

  private def layoutOf(canvas: TestCanvas): DiagramLayout = canvas.state.layout.now()

  private def point(canvas: TestCanvas, id: NodeId): LayoutPoint =
    val p = layoutOf(canvas).point(id.value)
    check(p.isDefined, s"the layout has no position for $id: ${layoutOf(canvas)}")
    p.get

  private def near(obtained: Double, expected: Double, what: String, tolerance: Double = 0.6): Unit =
    check(math.abs(obtained - expected) <= tolerance, s"$what: obtained $obtained, expected $expected")

  /** Give the svg the size of the canvas, as the app stylesheet does (see `NodeDragSpec.sizeLikeApp`). */
  private def sizeLikeApp(canvas: TestCanvas): Unit =
    val rules = dom.document.createElement("style")
    rules.textContent =
      ".floating-toolbar { position: absolute; } " +
        "#canvas-container { width: 100%; height: 100%; } " +
        "#canvas-container > svg { display: block; width: 100%; height: 100%; }"
    canvas.box.appendChild(rules)

  /** Wait for a new svg that shows the node `first`, and for the frame after it. */
  private def redrawn(canvas: TestCanvas, before: dom.svg.SVG, first: NodeId): Future[Unit] =
    Waits
      .settle(!(canvas.svg eq before) && canvas.nodeGroup(first).isDefined, timeoutMs = 5000)
      .flatMap(_ => Waits.after(30))
      .map(_ => check(!(canvas.svg eq before), "the canvas did not draw the diagram again"))

  /** Change the drawing with `change`, as one gesture, and wait for the new drawing that shows `first`. */
  private def relayout(canvas: TestCanvas, first: NodeId)(change: => Unit): Future[Unit] =
    val before = canvas.svg
    canvas.state.history.markGesture()
    change
    redrawn(canvas, before, first)

  /** A canvas of a free layout (Freeze), with no layout animation, so that each measure is at the final place. */
  private def withFreeCanvas(source: String, first: NodeId)(body: TestCanvas => Future[Unit]): Future[Unit] =
    withCanvas(source, first): canvas =>
      sizeLikeApp(canvas)
      canvas.state.animateLayoutChanges.set(false)
      canvas.state.promptLabelBeforeNewNode.set(false)
      relayout(canvas, first)(canvas.state.freezeLayout()).flatMap: _ =>
        check(layoutOf(canvas).hasPositions, "precondition: Freeze stored no position")
        body(canvas)

  private def groupOf(canvas: TestCanvas, member: NodeId): GroupId =
    val g = canvas.state.fullGraphNow().membership(member)
    check(g.isDefined, s"precondition: $member is not in a group")
    g.get

  /** The box of a collapsed group on the canvas: the proxy node, with the id of the group. */
  private def boxOf(group: GroupId): NodeId = NodeId(group.value)

  /** Fold or unfold the group `group`, and wait for the drawing that shows `first`. */
  private def toggleFold(canvas: TestCanvas, group: GroupId, first: NodeId): Future[Unit] =
    relayout(canvas, first)(canvas.state.toggleGroupCollapsed(group))

  /** The drawn box of the group `group` (a Graphviz cluster). */
  private def clusterOf(canvas: TestCanvas, group: GroupId): dom.Element =
    val box = canvas.box.querySelectorAll("g.cluster").toSeq.collectFirst:
      case e: dom.Element if e.id == group.toSvg => e
    check(box.isDefined, s"precondition: the canvas shows no box for the group $group")
    box.get

  private def clusterRects(canvas: TestCanvas): Seq[dom.DOMRect] =
    canvas.box.querySelectorAll("g.cluster").toSeq.collect { case e: dom.Element => e }
      .flatMap(g => Option(g.querySelector("polygon, path")).map(_.getBoundingClientRect()))

  /** A client point well inside the group box `box`, on no node, no arrow and no label, and not in the box of another
    * group inside `box` (see `NodeDragSpec.onBackgroundOf`).
    */
  private def onBackgroundOf(canvas: TestCanvas, box: dom.Element): (Double, Double) =
    val margin = 8.0
    val r      = Option(box.querySelector("polygon, path")).get.getBoundingClientRect()
    def within(x: Double, y: Double, q: dom.DOMRect, pad: Double) =
      x >= q.left - pad && x <= q.right + pad && y >= q.top - pad && y <= q.bottom + pad
    val clusters   = canvas.box.querySelectorAll("g.cluster").toSeq.collect { case e: dom.Element => e }
    val innerBoxes = clusters.filterNot(_ eq box).flatMap(c => Option(c.querySelector("polygon, path")).map(_.getBoundingClientRect()))
      .filter(q => q.left >= r.left && q.right <= r.right && q.top >= r.top && q.bottom <= r.bottom)
    val labels = clusters.flatMap(_.querySelectorAll("text").toSeq.collect { case t: dom.Element => t.getBoundingClientRect() })
    val fine   = (1 to 19).map(_ * 0.05).toVector
    val candidates =
      (for
        fx <- Vector(0.1, 0.9, 0.5, 0.2, 0.8)
        fy <- Vector(0.9, 0.1, 0.5, 0.2, 0.8)
      yield (fx, fy)) ++ (for fx <- fine; fy <- fine yield (fx, fy))
    val free = candidates.map((fx, fy) => (r.left + r.width * fx, r.top + r.height * fy)).find: (x, y) =>
      val under = dom.document.elementsFromPoint(x, y)
      x >= r.left + margin && x <= r.right - margin && y >= r.top + margin && y <= r.bottom - margin &&
      !labels.exists(within(x, y, _, 2)) && !innerBoxes.exists(within(x, y, _, 2)) &&
      under.exists(_ eq canvas.svg) &&
      under.forall(e => e.closest("g.node, g.edge") == null && !(e.tagName.equalsIgnoreCase("text") && e.closest("g.cluster") != null))
    check(free.isDefined, s"precondition: no point well inside the group box (${r.left}, ${r.top}, ${r.width}, ${r.height})")
    free.get

  /** A client point on the svg near the node `id`, on no node, no arrow, and outside each group box. */
  private def outsideBoxes(canvas: TestCanvas, id: NodeId): (Double, Double) =
    val (x0, y0) = centerOf(nodeShape(canvas, id))
    val boxes    = clusterRects(canvas)
    val candidates =
      for
        k        <- (60 to 240 by 20).toVector
        (dx, dy) <- Vector((k, 0), (-k, 0), (0, k), (0, -k), (k, k), (-k, -k), (k, -k), (-k, k))
      yield (x0 + dx, y0 + dy)
    val free = candidates.find: (x, y) =>
      val under = dom.document.elementsFromPoint(x, y)
      under.exists(_ eq canvas.svg) && under.forall(e => e.closest("g.node, g.edge, g.cluster") == null) &&
      !boxes.exists(r => x >= r.left - 30 && x <= r.right + 30 && y >= r.top - 30 && y <= r.bottom + 30)
    check(free.isDefined, s"precondition: no free point outside the group boxes near the node $id")
    free.get

  private def isMoveNodes(action: MouseAction): Boolean =
    action match
      case _: MouseAction.MoveNodesAction => true
      case _                              => false

  private def isMoveBend(action: MouseAction): Boolean =
    action match
      case _: MouseAction.MoveBendAction => true
      case _                             => false

  /** Stop `requestAnimationFrame`, with the page still visible: a transition starts and stays at frame 0 (see
    * `TransitionFrameZeroSpec`). The returned function puts the function back.
    */
  private def freezeFrames(): () => Unit =
    val win = dom.window.asInstanceOf[js.Dynamic]
    val raf = win.requestAnimationFrame
    win.requestAnimationFrame = ((_: js.Function1[Double, Unit]) => 0): js.Function1[js.Function1[Double, Unit], Int]
    () => win.requestAnimationFrame = raf

  /** The messages of the info bus of the canvas, from now until `stop`. */
  private def infosOf(canvas: TestCanvas): (mutable.Buffer[String], () => Unit) =
    val owner = ManualOwner()
    val infos = mutable.Buffer.empty[String]
    canvas.state.infoBus.events.foreach(infos += _)(using owner)
    (infos, () => owner.killSubscriptions())

  // ------------------------------------------------------------ D1: a collapsed group box

  test("D1: a click on a collapsed group box in a free layout is a press of the group: it selects the box and moves nothing"):
    withFreeCanvas(groupDot, a): canvas =>
      val group = groupOf(canvas, a)
      val box   = boxOf(group)
      toggleFold(canvas, group, box).map: _ =>
        val layout0  = layoutOf(canvas)
        canvas.state.selection.set(ElementIds.from(c))
        val (x0, y0) = centerOf(nodeShape(canvas, box))
        pressAt(x0, y0)
        val action = canvas.state.mouseAction.now()
        check(isMoveNodes(action), s"a press on the collapsed group box is $action")
        release(canvas, x0, y0)
        same(canvas.state.selection.now(), ElementIds.from(box), "a click on the collapsed group box did not select it")
        same(layoutOf(canvas), layout0, "a click on the collapsed group box changed the layout")

  test("D1: a drag of a collapsed group box moves the stored places of its members, and expand shows them at the moved places"):
    withFreeCanvas(groupDot, a): canvas =>
      val group = groupOf(canvas, a)
      val box   = boxOf(group)
      toggleFold(canvas, group, box).flatMap: _ =>
        val folded           = layoutOf(canvas)
        val (a0, b0, c0, d0) = (point(canvas, a), point(canvas, b), point(canvas, c), point(canvas, d))
        val scale            = pxPerPoint(canvas)
        val box0             = nodeShape(canvas, box).getBoundingClientRect()
        val (x0, y0)         = centerOf(nodeShape(canvas, box))
        val (dx, dy)         = (45.0, 36.0)
        pressAt(x0, y0)
        for i <- 1 to 4 do moveTo(canvas, x0 + dx * i / 4, y0 + dy * i / 4, alt = true)
        val box1   = nodeShape(canvas, box).getBoundingClientRect()
        val during = (box1.left - box0.left, box1.top - box0.top)
        release(canvas, x0 + dx, y0 + dy, alt = true)
        check(
          math.abs(during._1 - dx) <= 1 && math.abs(during._2 - dy) <= 1,
          f"during the drag the collapsed group box moved by (${during._1}%.1f, ${during._2}%.1f), and the pointer by ($dx, $dy)"
        )
        val (a1, b1) = (point(canvas, a), point(canvas, b))
        near(a1.x - a0.x, dx / scale, "the x move of the member a")
        near(a1.y - a0.y, -dy / scale, "the y move of the member a (the layout y goes up)")
        near(b1.x - b0.x, dx / scale, "the x move of the member b")
        near(b1.y - b0.y, -dy / scale, "the y move of the member b")
        same(point(canvas, c), c0, "a node outside the group moved")
        same(point(canvas, d), d0, "a node outside the group moved")
        same(canvas.state.selection.now(), ElementIds.from(box), "the drag of the box did not select the box")
        val moved = layoutOf(canvas)
        canvas.state.history.undo()
        same(layoutOf(canvas), folded, "one undo did not revert the drag of the collapsed group box")
        canvas.state.history.redo()
        same(layoutOf(canvas), moved, "redo did not put the drag of the collapsed group box back")
        Waits.after(50).flatMap(_ => toggleFold(canvas, group, a)).map: _ =>
          val k        = pxPerPoint(canvas)
          val (ax, ay) = centerOf(nodeShape(canvas, a))
          val (cx, cy) = centerOf(nodeShape(canvas, c))
          near((ax - cx) / k, a1.x - c0.x, "after expand, the drawn x place of a relative to c", 1.0)
          near(-(ay - cy) / k, a1.y - c0.y, "after expand, the drawn y place of a relative to c", 1.0)

  test("D1: a drag of a node of a selection with a collapsed group box moves the members of the box too"):
    withFreeCanvas(groupDot, a): canvas =>
      val group = groupOf(canvas, a)
      val box   = boxOf(group)
      toggleFold(canvas, group, box).map: _ =>
        canvas.state.selection.set(ElementIds.from(box, c))
        val (a0, b0, c0, d0) = (point(canvas, a), point(canvas, b), point(canvas, c), point(canvas, d))
        val (x0, y0)         = centerOf(nodeShape(canvas, c))
        pressAt(x0, y0)
        for i <- 1 to 4 do moveTo(canvas, x0 + 40.0 * i / 4, y0 + 30.0 * i / 4, alt = true)
        release(canvas, x0 + 40, y0 + 30, alt = true)
        val c1 = point(canvas, c)
        check(c1 != c0, "the pressed node did not move")
        for (id, p0) <- Seq(a -> a0, b -> b0) do
          val p1 = point(canvas, id)
          near(p1.x - p0.x, c1.x - c0.x, s"the x move of the member $id of the selected box")
          near(p1.y - p0.y, c1.y - c0.y, s"the y move of the member $id of the selected box")
        same(point(canvas, d), d0, "a node that is not selected moved")

  // ------------------------------------------------------------ D2: a drag and a nudge move the same nodes

  test("D2: a drag of a group box moves the members of a collapsed nested group, and its box follows the pointer"):
    val (x, y, z, w) = (NodeId("x"), NodeId("y"), NodeId("z"), NodeId("w"))
    withFreeCanvas(nestedDot, x): canvas =>
      val outer = groupOf(canvas, x)
      val inner = groupOf(canvas, y)
      toggleFold(canvas, inner, boxOf(inner)).flatMap: _ =>
        val (x0, y0, z0, w0) = (point(canvas, x), point(canvas, y), point(canvas, z), point(canvas, w))
        val scale            = pxPerPoint(canvas)
        val innerBox0        = nodeShape(canvas, boxOf(inner)).getBoundingClientRect()
        val (px, py)         = onBackgroundOf(canvas, clusterOf(canvas, outer))
        val (dx, dy)         = (36.0, 27.0)
        pressAt(px, py)
        for i <- 1 to 4 do moveTo(canvas, px + dx * i / 4, py + dy * i / 4, alt = true)
        val innerBox1 = nodeShape(canvas, boxOf(inner)).getBoundingClientRect()
        release(canvas, px + dx, py + dy, alt = true)
        check(
          math.abs(innerBox1.left - innerBox0.left - dx) <= 1 && math.abs(innerBox1.top - innerBox0.top - dy) <= 1,
          s"during the drag the box of the collapsed nested group moved by (${innerBox1.left - innerBox0.left}, ${innerBox1.top - innerBox0.top}), and the pointer by ($dx, $dy)"
        )
        for (id, p0) <- Seq(x -> x0, y -> y0, z -> z0) do
          val p1 = point(canvas, id)
          near(p1.x - p0.x, dx / scale, s"the x move of $id")
          near(p1.y - p0.y, -dy / scale, s"the y move of $id")
        same(point(canvas, w), w0, "a node outside the group moved")
        Future.unit

  test("D2: a drag and a nudge of a group with a hidden member move the same nodes"):
    withFreeCanvas(groupDot, a): canvas =>
      val group = groupOf(canvas, a)
      relayout(canvas, a)(canvas.state.hideNodes(Set(b))).flatMap: _ =>
        def movedSince(before: DiagramLayout): Set[String] =
          layoutOf(canvas).nodes.keySet.filter(id => layoutOf(canvas).point(id) != before.point(id))
        val beforeDrag = layoutOf(canvas)
        val (px, py)   = onBackgroundOf(canvas, clusterOf(canvas, group))
        pressAt(px, py)
        for i <- 1 to 4 do moveTo(canvas, px + 36.0 * i / 4, py + 27.0 * i / 4)
        release(canvas, px + 36, py + 27)
        val byDrag = movedSince(beforeDrag)
        Waits.after(50).map: _ =>
          canvas.state.selection.set(ElementIds.from(group))
          val beforeNudge = layoutOf(canvas)
          key(canvas, "ArrowRight", shift = true)
          val byNudge = movedSince(beforeNudge)
          same(byNudge, Set("a", "b"), "the nudge of the group did not move the visible and the hidden member")
          same(byDrag, byNudge, "the drag of the group did not move the nodes that the nudge moves")

  // ------------------------------------------------------------ D3: a drag during a layout transition

  test("D3: a node drag that starts during the transition after Freeze ends the transition first"):
    withCanvas(groupDot, a): canvas =>
      sizeLikeApp(canvas)
      Waits.after(600).flatMap: _ =>
        check(canvas.state.animateLayoutChanges.now(), "precondition: the layout animation is off")
        check(!LayoutTransition.reducedMotion, "precondition: the test browser asks for reduced motion")
        val before = canvas.svg
        val thaw   = freezeFrames()
        canvas.state.history.markGesture()
        canvas.state.freezeLayout()
        Waits
          .settle(!(canvas.svg eq before) && canvas.nodeGroup(c).isDefined, timeoutMs = 5000)
          .flatMap(_ => Waits.after(30))
          .map: _ =>
            check(canvas.svg.classList.contains(LayoutTransition.transitioningClass), "precondition: no layout transition started")
            val c0       = point(canvas, c)
            val node     = canvas.nodeGroup(c).get
            val (x0, y0) = centerOf(shapeOf(node))
            // The press goes to the shape of the node. At frame 0 the old drawing is small, and the hit area of an
            // arrow can cover the center of the node.
            press(shapeOf(node), x0, y0)
            check(isMoveNodes(canvas.state.mouseAction.now()), s"precondition: the press on the node is ${canvas.state.mouseAction.now()}")
            moveTo(canvas, x0 + 20, y0 + 15, alt = true)
            moveTo(canvas, x0 + 40, y0 + 30, alt = true)
            val running   = canvas.svg.classList.contains(LayoutTransition.transitioningClass)
            val actionNow = canvas.state.mouseAction.now()
            val transform = Option(node.getAttribute("transform")).getOrElse("")
            val scale     = pxPerPoint(canvas)
            release(canvas, x0 + 40, y0 + 30, alt = true)
            check(!running, s"the drag started, and the layout transition still runs: $actionNow")
            check(!transform.contains("scale"), s"the dragged node keeps the transform of the transition: $transform")
            val c1 = point(canvas, c)
            near(c1.x - c0.x, 40 / scale, "the x move of c")
            near(c1.y - c0.y, -30 / scale, "the y move of c")
          .transform: outcome =>
            thaw()
            outcome

  test("D3: a bend drag that starts during the transition after Freeze ends the transition first"):
    withCanvas(groupDot, a): canvas =>
      sizeLikeApp(canvas)
      val arrow = canvas.state.fullGraphNow().arrows.values.find(x => x.source == c && x.target == d).get.id
      canvas.state.selection.set2(arrow)
      Waits.after(600).flatMap: _ =>
        val before = canvas.svg
        val thaw   = freezeFrames()
        canvas.state.history.markGesture()
        canvas.state.freezeLayout()
        Waits
          .settle(!(canvas.svg eq before) && canvas.nodeGroup(c).isDefined, timeoutMs = 5000)
          .flatMap(_ => Waits.after(30))
          .map: _ =>
            check(canvas.svg.classList.contains(LayoutTransition.transitioningClass), "precondition: no layout transition started")
            val edge     = edgeGroup(canvas, arrow)
            val (x0, y0) = pointOnPath(edge, 0.5)
            pressAt(x0, y0)
            check(isMoveBend(canvas.state.mouseAction.now()), s"precondition: the press on the selected arrow is ${canvas.state.mouseAction.now()}")
            moveTo(canvas, x0 + 30, y0 + 10, alt = true)
            val running = canvas.svg.classList.contains(LayoutTransition.transitioningClass)
            canvas.state.mouseAction.inactive()
            check(!running, "the bend drag started, and the layout transition still runs")
          .transform: outcome =>
            thaw()
            outcome

  // ------------------------------------------------------------ D4: a nudge

  /** The node `id` of the Mermaid drawing. During a change of the renderer, the canvas can show no svg. */
  private def mermaidNode(canvas: TestCanvas, id: NodeId): Option[dom.Element] =
    Option(canvas.box.querySelector("svg")).flatMap: svg =>
      svg.querySelectorAll(MermaidSelectionStrategy.nodeSelector).toSeq.find(e => MermaidSelectionStrategy.extractNodeId(e) == id)

  test("D4: a nudge with a renderer that does not use the positions moves nothing, and tells why as a drag does"):
    withCanvasWhen(mermaid, "the Mermaid drawing shows the node B")(cv => mermaidNode(cv, NodeId("B")).isDefined): canvas =>
      sizeLikeApp(canvas)
      canvas.state.animateLayoutChanges.set(false)
      relayout(canvas, NodeId("B")):
        canvas.state.placeNodes(Map(NodeId("A") -> LayoutPoint(0, 0), NodeId("B") -> LayoutPoint(180, 0), NodeId("C") -> LayoutPoint(360, 0)))
      .flatMap: _ =>
        canvas.state.metadata.renderer.set(Some("mermaid"))
        Waits.settle(mermaidNode(canvas, NodeId("A")).isDefined && canvas.nodeGroup(NodeId("A")).isEmpty, timeoutMs = 5000)
      .flatMap(_ => Waits.after(50))
      .map: _ =>
        check(mermaidNode(canvas, NodeId("A")).isDefined, "precondition: Mermaid does not draw the diagram")
        val (infos, stop) = infosOf(canvas)
        val layout0       = layoutOf(canvas)
        val (x0, y0)      = centerOf(mermaidNode(canvas, NodeId("A")).get)
        pressAt(x0, y0)
        moveTo(canvas, x0 + 30, y0 + 20)
        release(canvas, x0 + 30, y0 + 20)
        val byDrag = infos.toVector
        canvas.state.selection.set(ElementIds.from(NodeId("A")))
        key(canvas, "ArrowRight", shift = true)
        val byNudge = infos.toVector.drop(byDrag.size)
        stop()
        check(byDrag.exists(_.contains("does not use the positions")), s"precondition: the drag gave no message: $byDrag")
        same(layoutOf(canvas), layout0, "a nudge with the Mermaid renderer changed the layout")
        same(byNudge, byDrag.takeRight(1), "a nudge with the Mermaid renderer did not give the message of a drag")

  test("D4: an auto-repeated Shift and arrow key is one undo step for one key hold"):
    withFreeCanvas(plainDot, a): canvas =>
      canvas.state.selection.set(ElementIds.from(a))
      val start = point(canvas, a)
      key(canvas, "ArrowRight", shift = true)
      for _ <- 1 to 3 do key(canvas, "ArrowRight", shift = true, repeat = true)
      near(point(canvas, a).x - start.x, 4 * grid, "the move of one key hold")
      canvas.state.history.undo()
      near(point(canvas, a).x - start.x, 0, "one undo of one key hold")
      same(canvas.state.selection.now(), ElementIds.from(a), "the nudge changed the selection")
      Future.unit

  // ------------------------------------------------------------ D5: a new node inside a group box

  private def nodeIds(canvas: TestCanvas): Set[NodeId] = canvas.state.fullGraphNow().nodeIds

  /** The one new node of the canvas, after a change that added one node. */
  private def oneNew(canvas: TestCanvas, before: Set[NodeId]): Future[NodeId] =
    Waits.settle(nodeIds(canvas).size == before.size + 1).map: _ =>
      val added = nodeIds(canvas) -- before
      check(added.size == 1, s"the change did not add one node: $added")
      added.head

  private def groupOfNew(canvas: TestCanvas, id: NodeId): Option[GroupId] = canvas.state.fullGraphNow().membership(id)

  /** Make a new node with `gesture` at the client point `p`, and check its group. */
  private def newNodeAt(canvas: TestCanvas, p: (Double, Double), expected: Option[GroupId], what: String)(gesture: ((Double, Double)) => Unit): Future[NodeId] =
    val before = nodeIds(canvas)
    gesture(p)
    oneNew(canvas, before).flatMap: id =>
      same(groupOfNew(canvas, id), expected, s"$what: the group of the new node $id")
      Waits.settle(canvas.nodeGroup(id).isDefined).flatMap(_ => Waits.after(30)).map(_ => id)

  private def nKey(canvas: TestCanvas)(p: (Double, Double)): Unit =
    pointerTo(p)
    key(canvas, "n")

  private def pasteAt(canvas: TestCanvas, text: String)(p: (Double, Double)): Unit =
    pointerTo(p)
    canvas.state.history.markGesture()
    paste(canvas, text)

  private def dropTextAt(text: String)(p: (Double, Double)): Unit =
    dropAt(CanvasPasteSpec.textTransfer(text), p)

  /** Check `gesture` inside the box of the group of `a`, and outside each box. Nothing is selected. */
  private def checkJoin(what: String)(gesture: TestCanvas => Int => ((Double, Double)) => Unit): Future[Unit] =
    withFreeCanvas(groupDot, a): canvas =>
      val group = groupOf(canvas, a)
      canvas.state.selection.set(ElementIds())
      newNodeAt(canvas, onBackgroundOf(canvas, clusterOf(canvas, group)), Some(group), s"$what inside the group box")(gesture(canvas)(1))
        .flatMap: _ =>
          canvas.state.selection.set(ElementIds())
          newNodeAt(canvas, outsideBoxes(canvas, d), None, s"$what outside each group box")(gesture(canvas)(2))
        .map(_ => ())

  test("D5: a new node from n inside a group box joins the group, and outside each box joins no group"):
    checkJoin("n")(canvas => _ => nKey(canvas))

  test("D5: a new node from a paste inside a group box joins the group, and outside each box joins no group"):
    checkJoin("a paste")(canvas => i => pasteAt(canvas, s"Pasted $i"))

  test("D5: a new node from a drop inside a group box joins the group, and outside each box joins no group"):
    checkJoin("a drop")(_ => i => dropTextAt(s"Dropped $i"))

  test("D5: a new node from a double-click inside a group box joins the group, and outside each box joins no group"):
    checkJoin("a double-click")(_ => _ => doubleClickAt)

  test("D5: n with a selected node outside the box links the new node, and the new node joins the group under the pointer"):
    withFreeCanvas(groupDot, a): canvas =>
      val group = groupOf(canvas, a)
      canvas.state.selection.set(ElementIds.from(d))
      newNodeAt(canvas, onBackgroundOf(canvas, clusterOf(canvas, group)), Some(group), "n with d selected")(nKey(canvas)).map: id =>
        val linked = canvas.state.fullGraphNow().arrows.values.exists(x => x.source == d && x.target == id)
        check(linked, s"n with the node d selected did not add an arrow from d to the new node $id")

  test("D5: n with a selected group and the pointer outside each box gives a node in no group"):
    withFreeCanvas(groupDot, a): canvas =>
      val group = groupOf(canvas, a)
      canvas.state.selection.set(ElementIds.from(group))
      newNodeAt(canvas, outsideBoxes(canvas, d), None, "n with the group selected")(nKey(canvas)).map(_ => ())

  test("D5: a drop of several items inside a group box puts each new node in the group"):
    withFreeCanvas(groupDot, a): canvas =>
      val group  = groupOf(canvas, a)
      val before = nodeIds(canvas)
      val p      = onBackgroundOf(canvas, clusterOf(canvas, group))
      dropAt(filesTransfer(otherFile("one.pdf", "application/pdf"), otherFile("two.pdf", "application/pdf")), p)
      Waits.settle(nodeIds(canvas).size == before.size + 2).map: _ =>
        val added = nodeIds(canvas) -- before
        check(added.size == 2, s"the drop did not add two nodes: $added")
        for id <- added do same(groupOfNew(canvas, id), Some(group), s"the group of the dropped node $id")

  test("D5: a new node inside nested group boxes joins the innermost group under the point"):
    val (x, y) = (NodeId("x"), NodeId("y"))
    withFreeCanvas(nestedDot, x): canvas =>
      val outer = groupOf(canvas, x)
      val inner = groupOf(canvas, y)
      canvas.state.selection.set(ElementIds())
      newNodeAt(canvas, onBackgroundOf(canvas, clusterOf(canvas, inner)), Some(inner), "a drop inside the inner box")(dropTextAt("Inner one"))
        .flatMap: _ =>
          canvas.state.selection.set(ElementIds())
          newNodeAt(canvas, onBackgroundOf(canvas, clusterOf(canvas, outer)), Some(outer), "a drop inside the outer box only")(dropTextAt("Outer one"))
        .map(_ => ())

  // ------------------------------------------------------------ D6: the Freeze offer

  private def freezeOffer(canvas: TestCanvas): Option[dom.Element] = Option(canvas.box.querySelector("#gx-freeze-offer"))

  /** A drag on the node `id` of an automatic diagram, and the offer of Freeze after it. */
  private def offerFreeze(canvas: TestCanvas, target: dom.Element): Future[Unit] =
    val (x0, y0) = centerOf(target)
    press(target, x0, y0)
    moveTo(canvas, x0 + 30, y0 + 20)
    release(canvas, x0 + 30, y0 + 20)
    Waits.settle(freezeOffer(canvas).isDefined, timeoutMs = 1000).map(_ => check(freezeOffer(canvas).isDefined, "precondition: the drag did not offer Freeze"))

  private def offerGoes(canvas: TestCanvas, what: String): Future[Unit] =
    Waits.settle(freezeOffer(canvas).isEmpty, timeoutMs = 1000).map(_ => check(freezeOffer(canvas).isEmpty, s"the Freeze offer stays after $what"))

  test("D6: the Freeze offer goes away when the source changes"):
    withCanvas(groupDot, a): canvas =>
      sizeLikeApp(canvas)
      offerFreeze(canvas, nodeShape(canvas, a)).flatMap: _ =>
        canvas.state.history.markGesture()
        canvas.state.replaceSourceDetectingFormat("digraph G {\n  p -> q\n}")
        offerGoes(canvas, "a paste of a new diagram")

  test("D6: the Freeze offer goes away when the graph changes"):
    withCanvas(groupDot, a): canvas =>
      sizeLikeApp(canvas)
      offerFreeze(canvas, nodeShape(canvas, a)).flatMap: _ =>
        canvas.state.history.markGesture()
        canvas.state.addNodeWithSmartConnection()
        offerGoes(canvas, "a new node")

  test("D6: the Freeze offer goes away when the renderer changes"):
    withCanvasWhen(mermaid, "the Mermaid drawing shows the node B")(cv => mermaidNode(cv, NodeId("B")).isDefined): canvas =>
      sizeLikeApp(canvas)
      offerFreeze(canvas, mermaidNode(canvas, NodeId("A")).get).flatMap: _ =>
        canvas.state.metadata.renderer.set(Some("graphviz"))
        offerGoes(canvas, "a change of the renderer")

  test("D6: the Freeze offer goes away on the next press on the canvas"):
    withCanvas(groupDot, a): canvas =>
      sizeLikeApp(canvas)
      offerFreeze(canvas, nodeShape(canvas, a)).flatMap: _ =>
        val (x, y) = outsideBoxes(canvas, d)
        pressAt(x, y)
        release(canvas, x, y)
        offerGoes(canvas, "a press on the canvas")

  test("D6: Escape with the canvas focused closes the Freeze offer, and the selection stays"):
    withCanvas(groupDot, a): canvas =>
      sizeLikeApp(canvas)
      offerFreeze(canvas, nodeShape(canvas, a)).flatMap: _ =>
        val selected = canvas.state.selection.now()
        check(selected.nonEmpty, "precondition: the drag selected nothing")
        key(canvas, "Escape")
        offerGoes(canvas, "Escape").map: _ =>
          same(canvas.state.selection.now(), selected, "the Escape that closed the offer also changed the selection")

  // ------------------------------------------------------------ D7: undo of Freeze and the renderer

  test("D7: one undo of Freeze puts back the selected renderer, and redo sets Auto again"):
    withCanvasWhen(mermaid, "the Mermaid drawing shows the node B")(cv => mermaidNode(cv, NodeId("B")).isDefined): canvas =>
      canvas.state.metadata.renderer.set(Some("mermaid"))
      Waits.after(50).map: _ =>
        canvas.state.history.markGesture()
        canvas.state.freezeLayout()
        check(layoutOf(canvas).isManual, "precondition: Freeze did not set the manual mode")
        same(canvas.state.metadata.renderer.now(), None, "precondition: Freeze did not select Auto")
        canvas.state.history.undo()
        check(!layoutOf(canvas).isManual, "one undo did not revert Freeze")
        same(canvas.state.metadata.renderer.now(), Some("mermaid"), "one undo of Freeze did not put back the renderer")
        canvas.state.history.redo()
        check(layoutOf(canvas).isManual, "redo did not apply Freeze again")
        same(canvas.state.metadata.renderer.now(), None, "redo of Freeze did not select Auto again")

  test("D7: an undo of a step that did not change the renderer keeps the renderer of now"):
    withFreeCanvas(plainDot, a): canvas =>
      canvas.state.selection.set(ElementIds.from(a))
      val start = point(canvas, a)
      key(canvas, "ArrowRight", shift = true)
      check(point(canvas, a) != start, "precondition: the nudge did not move a")
      canvas.state.metadata.renderer.set(Some("graphviz"))
      canvas.state.history.undo()
      same(point(canvas, a), start, "one undo did not revert the nudge")
      same(canvas.state.metadata.renderer.now(), Some("graphviz"), "an undo of a nudge changed the renderer")
      Future.unit

  // ------------------------------------------------------------ D8: the details of a bend drag

  /** `a` on the left, `b` on the right, `c` below `b`. */
  private val places = Map(a -> LayoutPoint(0, 0), b -> LayoutPoint(270, 0), c -> LayoutPoint(270, -180))

  private def arrowOf(canvas: TestCanvas, s: NodeId, t: NodeId): Arrow =
    val arrow = canvas.state.fullGraphNow().arrows.values.find(x => x.source == s && x.target == t)
    check(arrow.isDefined, s"precondition: the diagram has no arrow $s -> $t")
    arrow.get

  private def keyOf(canvas: TestCanvas, id: ArrowId): String = FreeLayout.arrowKeys(canvas.state.fullGraphNow())(id)

  private def bendsOf(canvas: TestCanvas, id: ArrowId): Vector[LayoutPoint] = canvas.state.layout.now().bends(keyOf(canvas, id))

  private def edgeGroup(canvas: TestCanvas, id: ArrowId): dom.Element =
    val copies = canvas.box.querySelectorAll("g.edge").toSeq.collect { case g: dom.Element if g.id == id.toSvg => g }
    check(copies.nonEmpty, s"the canvas does not show the arrow $id")
    copies.head

  private def splineOf(edge: dom.Element): dom.svg.Path =
    edge.querySelector(SelectableElement.splineSelector).asInstanceOf[dom.svg.Path]

  /** The client point at the fraction `f` of the length of the drawn spline of `edge`. */
  private def pointOnPath(edge: dom.Element, f: Double): (Double, Double) =
    val path = splineOf(edge)
    val q    = path.getPointAtLength(path.getTotalLength() * f)
    val pt   = path.ownerSVGElement.createSVGPoint()
    pt.x = q.x
    pt.y = q.y
    val client = pt.matrixTransform(path.getScreenCTM())
    (client.x, client.y)

  private def handles(canvas: TestCanvas): Seq[dom.Element] =
    canvas.box.querySelectorAll("g.gx-bend-handle").toSeq.collect { case e: dom.Element => e }

  /** A free canvas of `plainDot` with the nodes at [[places]], with no layout animation. */
  private def withPlacedCanvas(body: TestCanvas => Future[Unit]): Future[Unit] =
    withCanvas(plainDot, a): canvas =>
      sizeLikeApp(canvas)
      canvas.state.animateLayoutChanges.set(false)
      relayout(canvas, a)(canvas.state.placeNodes(places)).flatMap(_ => body(canvas))

  /** A free canvas with the bends `bends` on the arrow `a -> b`, and that arrow selected with its handles. */
  private def withBentArrow(bends: Vector[LayoutPoint])(body: (TestCanvas, ArrowId) => Future[Unit]): Future[Unit] =
    withPlacedCanvas: canvas =>
      val ab = arrowOf(canvas, a, b).id
      relayout(canvas, a)(canvas.state.setArrowBends(ab, bends)).flatMap: _ =>
        canvas.state.selection.set2(ab)
        Waits
          .settle(handles(canvas).size == bends.size && canvas.box.querySelector("g.edge-endpoint-disk") != null, timeoutMs = 3000)
          .flatMap(_ => Waits.after(30))
          .flatMap: _ =>
            check(handles(canvas).size == bends.size, s"precondition: the selected arrow shows ${handles(canvas).size} bend handles")
            body(canvas, ab)

  test("D8: a zoom during the drag of a bend keeps the bend under the pointer"):
    withBentArrow(Vector(LayoutPoint(135, 90))): (canvas, ab) =>
      val (x0, y0) = centerOf(handles(canvas).head)
      press(handles(canvas).head, x0, y0)
      moveTo(canvas, x0 + 10, y0 + 10, alt = true)
      check(isMoveBend(canvas.state.mouseAction.now()), s"precondition: the press on the handle is ${canvas.state.mouseAction.now()}")
      canvas.state.zoomIn()
      canvas.state.zoomIn()
      Waits.after(30).map: _ =>
        val (x1, y1) = (x0 + 40, y0 + 25)
        moveTo(canvas, x1, y1, alt = true)
        val expected = layoutUnder(canvas, x1, y1)
        release(canvas, x1, y1, alt = true)
        val bend = bendsOf(canvas, ab)
        check(bend.size == 1, s"the drag did not store one bend: $bend")
        near(bend.head.x, expected.x, "the x place of the bend after a zoom during the drag", 1.0)
        near(bend.head.y, expected.y, "the y place of the bend after a zoom during the drag", 1.0)

  test("D8: a zoom during the drag of a node keeps the node under the pointer"):
    withPlacedCanvas: canvas =>
      val (x0, y0) = centerOf(nodeShape(canvas, a))
      pressAt(x0, y0)
      moveTo(canvas, x0 + 10, y0 + 10, alt = true)
      check(isMoveNodes(canvas.state.mouseAction.now()), s"precondition: the press on the node is ${canvas.state.mouseAction.now()}")
      canvas.state.zoomIn()
      canvas.state.zoomIn()
      Waits.after(30).map: _ =>
        val (x1, y1) = (x0 + 40, y0 + 25)
        moveTo(canvas, x1, y1, alt = true)
        val expected = layoutUnder(canvas, x1, y1)
        release(canvas, x1, y1, alt = true)
        val moved = point(canvas, a)
        near(moved.x, expected.x, "the x place of the node after a zoom during the drag", 1.0)
        near(moved.y, expected.y, "the y place of the node after a zoom during the drag", 1.0)

  /** The distance from the end of the drawn spline of `edge` to the center of its arrowhead, in SVG units. The head
    * keeps its shape, so the distance changes only with the length that the path leaves for the head.
    */
  private def headGap(edge: dom.Element): Double =
    val end  = BendPath.parsePath(splineOf(edge).getAttribute("d")).last.p1
    val head = edge.querySelector("polygon")
    check(head != null, "precondition: the arrow has no arrowhead polygon")
    val ps = BendPath.pathPoints(head.getAttribute("points"))
    val center = BendPath.Vec(ps.map(_.x).sum / ps.size, ps.map(_.y).sum / ps.size)
    (center - end).length

  test("D8: a bend drag near the target and away again keeps the length of the arrowhead"):
    withBentArrow(Vector(LayoutPoint(135, 90))): (canvas, ab) =>
      val gap0     = headGap(edgeGroup(canvas, ab))
      val (x0, y0) = centerOf(handles(canvas).head)
      press(handles(canvas).head, x0, y0)
      moveTo(canvas, x0 + 10, y0 + 10, alt = true)
      val (tx, ty) = centerOf(nodeShape(canvas, b))
      moveTo(canvas, tx, ty, alt = true)
      moveTo(canvas, x0, y0 + 20, alt = true)
      val gap1 = headGap(edgeGroup(canvas, ab))
      canvas.state.mouseAction.inactive()
      near(gap1, gap0, "the gap between the end of the line and the arrowhead after a drag near the target", 0.5)
      Future.unit

  test("D8: a drag on a box arrow of a collapsed group starts no bend drag, and the arrow keeps its route"):
    withFreeCanvas(groupDot, a): canvas =>
      val group = groupOf(canvas, a)
      val box   = boxOf(group)
      toggleFold(canvas, group, box).flatMap: _ =>
        val arrow = canvas.state.visibleGraphNow().arrows.values.find(x => x.source == box)
        check(arrow.isDefined, "precondition: no arrow from the collapsed group box")
        check(!canvas.state.fullGraphNow().arrows.contains(arrow.get.id), "precondition: the full graph has the box arrow")
        canvas.state.selection.set2(arrow.get.id)
        Waits.after(50).map: _ =>
          val layout0  = layoutOf(canvas)
          val edge     = edgeGroup(canvas, arrow.get.id)
          val d0       = splineOf(edge).getAttribute("d")
          def onArrow(p: (Double, Double)) =
            Option(dom.document.elementFromPoint(p._1, p._2)).flatMap(e => Option(e.closest("g.edge"))).exists(_.id == arrow.get.id.toSvg)
          val onPath = (2 to 8).map(i => pointOnPath(edge, i / 10.0)).find(onArrow)
          check(onPath.isDefined, s"precondition: no point of the path is on the box arrow: ${(2 to 8).map(i => pointOnPath(edge, i / 10.0))}")
          val (x0, y0) = onPath.get
          same(canvas.state.selection.now(), ElementIds.from(arrow.get.id), "precondition: the box arrow is not selected")
          pressAt(x0, y0)
          moveTo(canvas, x0 + 30, y0 + 30)
          val action = canvas.state.mouseAction.now()
          val d1     = splineOf(edgeGroup(canvas, arrow.get.id)).getAttribute("d")
          release(canvas, x0 + 30, y0 + 30)
          check(!isMoveBend(action), s"a drag on the box arrow is a bend drag: $action")
          same(d1, d0, "a drag on the box arrow changed its route")
          same(layoutOf(canvas), layout0, "a drag on the box arrow changed the layout")

  test("D8: at frame 0 of a layout transition, the casing of a selected arrow has the old route of the arrow"):
    val small = "digraph G {\n  a -> b\n  b -> c\n}"
    val large = "digraph G {\n  a -> b\n  b -> c\n  c -> d\n  d -> e\n  c -> f\n  c -> g\n  c -> h\n}"
    withCanvas(small, a): canvas =>
      sizeLikeApp(canvas)
      Waits.after(600).flatMap: _ =>
        val ab = arrowOf(canvas, a, b).id
        canvas.state.selection.set2(ab)
        Waits.after(50).flatMap: _ =>
          val before = canvas.svg
          val thaw   = freezeFrames()
          canvas.state.history.markGesture()
          canvas.state.replaceSourceDetectingFormat(large)
          Waits
            .settle(!(canvas.svg eq before) && canvas.nodeGroup(NodeId("h")).isDefined, timeoutMs = 10000)
            .flatMap(_ => Waits.after(50))
            .map: _ =>
              check(canvas.svg.classList.contains(LayoutTransition.transitioningClass), "precondition: no layout transition started")
              val edge   = edgeGroup(canvas, ab)
              val spline = splineOf(edge).getAttribute("d")
              val halo   = Option(edge.querySelector(s"path.${SelectableElement.hitAreaClass}")).map(_.getAttribute("d"))
              check(halo.isDefined, "precondition: the selected arrow has no casing")
              same(halo.get, spline, "at frame 0, the casing of the selected arrow does not have the route of the arrow")
            .transform: outcome =>
              thaw()
              outcome

end ManualReviewDSpec
