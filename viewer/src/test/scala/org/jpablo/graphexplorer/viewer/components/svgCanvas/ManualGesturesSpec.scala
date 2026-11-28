package org.jpablo.graphexplorer.viewer.components.svgCanvas

import munit.FunSuite
import org.jpablo.graphexplorer.gxcore.layout.FreeLayout
import org.jpablo.graphexplorer.gxcore.model.LayoutPoint
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.components.selection.SelectableElement
import org.jpablo.graphexplorer.viewer.models.{Arrow, ArrowId, ElementIds, NodeId}
import org.jpablo.graphexplorer.viewer.state.mouseActions.MouseAction
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The gestures of a free layout (ADR 0004) that a person can stop or that a render can interrupt.
  *
  *   - A new render with a selected arrow keeps one copy of the arrow (the selection paints it last).
  *   - Escape during a drag of a node or a bend stops the drag, and the selection stays.
  *   - A new render during a drag keeps the drag. A lost release (a move with no button, a blur) ends the drag as a
  *     release.
  *   - A click on a bend handle selects the bend point. Delete or Backspace removes it, and Escape clears it.
  *
  * The tests send real mouse and key events to the rendered canvas.
  */
class ManualGesturesSpec extends FunSuite with TestHelpers with LoggedChecks with CanvasFixture:

  def checkPrefix = "ManualGesturesSpec"

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  def canvasDiagramId = "manual-gestures-spec"

  private given CanEqual[ElementIds, ElementIds] = CanEqual.derived

  override def munitFixtures = List(mockStorageFixture())

  private val dot =
    """digraph G {
      |  a -> b
      |  b -> c
      |  a -> c
      |}""".stripMargin

  private val a = NodeId("a")
  private val b = NodeId("b")
  private val c = NodeId("c")

  /** `a` on the left, `b` on the right, `c` below `b`. */
  private val places = Map(a -> LayoutPoint(0, 0), b -> LayoutPoint(270, 0), c -> LayoutPoint(270, -180))

  // ------------------------------------------------------------ events

  private def mouse(kind: String, x: Double, y: Double, alt: Boolean = false, buttons: Int = 1): dom.MouseEvent =
    val init = new dom.MouseEventInit {}
    init.clientX = x
    init.clientY = y
    init.button = 0
    init.buttons = buttons
    init.altKey = alt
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

  private def moveTo(canvas: TestCanvas, x: Double, y: Double, alt: Boolean = false, buttons: Int = 1): Unit =
    canvas.svg.dispatchEvent(mouse("mousemove", x, y, alt = alt, buttons = buttons))

  private def release(canvas: TestCanvas, x: Double, y: Double, alt: Boolean = false): Unit =
    canvas.svg.dispatchEvent(mouse("mouseup", x, y, alt = alt, buttons = 0))

  /** A click as a browser sends it: the press on `target`, and the release on the element under the point. A press
    * on a bend handle builds the handles again, so the release goes to a new element.
    */
  private def click(target: dom.Element, x: Double, y: Double): Unit =
    press(target, x, y)
    val under = Option(dom.document.elementFromPoint(x, y)).getOrElse(target)
    under.dispatchEvent(mouse("mouseup", x, y, buttons = 0))
    under.dispatchEvent(mouse("click", x, y, buttons = 0))

  /** A key as a browser sends it: the canvas has the focus, and the key goes to the focused element. */
  private def key(canvas: TestCanvas, name: String): dom.KeyboardEvent =
    val container = canvas.box.querySelector("#canvas-container").asInstanceOf[dom.html.Element]
    container.focus()
    check(dom.document.activeElement eq container, s"precondition: the canvas does not have the focus: ${dom.document.activeElement}")
    val init = new dom.KeyboardEventInit {}
    init.key = name
    init.bubbles = true
    init.cancelable = true
    val ev = new dom.KeyboardEvent("keydown", init)
    dom.document.activeElement.dispatchEvent(ev)
    ev

  private def centerOf(e: dom.Element): (Double, Double) =
    val r = e.getBoundingClientRect()
    (r.left + r.width / 2, r.top + r.height / 2)

  // ------------------------------------------------------------ the drawing

  private def arrowOf(canvas: TestCanvas, s: NodeId, t: NodeId): Arrow =
    val arrow = canvas.state.fullGraphNow().arrows.values.find(x => x.source == s && x.target == t)
    check(arrow.isDefined, s"precondition: the diagram has no arrow $s -> $t")
    arrow.get

  private def keyOf(canvas: TestCanvas, id: ArrowId): String = FreeLayout.arrowKeys(canvas.state.fullGraphNow())(id)

  private def bendsOf(canvas: TestCanvas, id: ArrowId): Vector[LayoutPoint] = canvas.state.layout.now().bends(keyOf(canvas, id))

  /** Each element in the document with the id of the arrow `id`. */
  private def edgeCopies(canvas: TestCanvas, id: ArrowId): Seq[dom.Element] =
    canvas.box.querySelectorAll("g.edge").toSeq.collect { case g: dom.Element if g.id == id.toSvg => g }

  private def edgeGroup(canvas: TestCanvas, id: ArrowId): dom.Element =
    val copies = edgeCopies(canvas, id)
    check(copies.nonEmpty, s"the canvas does not show the arrow $id")
    copies.head

  private def splineOf(edge: dom.Element): dom.svg.Path =
    edge.querySelector(SelectableElement.splineSelector).asInstanceOf[dom.svg.Path]

  private def mainGroup(canvas: TestCanvas): dom.svg.G = CanvasRoot.mainGroup(canvas.svg)

  /** Client px for one layout point. */
  private def pxPerPoint(canvas: TestCanvas): Double = mainGroup(canvas).getScreenCTM().a

  /** The nearest distance, in layout points, from the layout point `p` to the drawn spline of `edge`. */
  private def distanceToPath(canvas: TestCanvas, edge: dom.Element, p: LayoutPoint): Double =
    val path     = splineOf(edge)
    val total    = path.getTotalLength()
    val (ox, oy) = canvas.state.layoutOffsetNow()
    val (px, py) = (p.x - ox, -(p.y - oy))
    (0 to 400).iterator
      .map: i =>
        val q = path.getPointAtLength(total * i / 400)
        math.hypot(q.x - px, q.y - py)
      .min

  /** The client point at the fraction `f` of the length of the drawn spline of `edge`. */
  private def pointOnPath(edge: dom.Element, f: Double): (Double, Double) =
    val path = splineOf(edge)
    val q    = path.getPointAtLength(path.getTotalLength() * f)
    val pt   = path.ownerSVGElement.createSVGPoint()
    pt.x = q.x
    pt.y = q.y
    val client = pt.matrixTransform(path.getScreenCTM())
    (client.x, client.y)

  /** The shape of the node `id`: the element that a press hits. */
  private def shapeOf(canvas: TestCanvas, id: NodeId): dom.Element =
    val g = canvas.nodeGroup(id)
    check(g.isDefined, s"the canvas does not show the node $id")
    Option(g.get.querySelector("ellipse")).orElse(Option(g.get.querySelector("polygon"))).get

  private def handles(canvas: TestCanvas): Seq[dom.Element] =
    canvas.box.querySelectorAll("g.gx-bend-handle").toSeq.collect { case e: dom.Element => e }

  /** The indexes of the handles that show a selected bend point. */
  private def selectedHandles(canvas: TestCanvas): Seq[String] =
    handles(canvas).filter(_.classList.contains("gx-bend-handle-selected")).map(_.getAttribute("data-bend-index"))

  private def near(obtained: Double, expected: Double, tolerance: Double, what: String): Unit =
    check(math.abs(obtained - expected) <= tolerance, s"$what: obtained $obtained, expected $expected")

  private def isInactive(canvas: TestCanvas): Boolean =
    canvas.state.mouseAction.now() match
      case MouseAction.Inactive => true
      case _                    => false

  /** Give the svg the size of the canvas, as the app stylesheet does. */
  private def sizeLikeApp(canvas: TestCanvas): Unit =
    val rules = dom.document.createElement("style")
    rules.textContent =
      ".floating-toolbar { position: absolute; } " +
        "#canvas-container { width: 100%; height: 100%; } " +
        "#canvas-container > svg { display: block; width: 100%; height: 100%; }"
    canvas.box.appendChild(rules)

  /** Wait for a new svg that shows the node `first`, and for the frame after it. */
  private def redrawn(canvas: TestCanvas, before: dom.svg.SVG, first: NodeId = a): Future[Unit] =
    Waits
      .settle(!(canvas.svg eq before) && canvas.nodeGroup(first).isDefined, timeoutMs = 5000)
      .flatMap(_ => Waits.after(30))
      .map(_ => check(!(canvas.svg eq before), "the canvas did not draw the diagram again"))

  /** Change the layout with `change`, as one gesture, and wait for the new drawing. */
  private def relayout(canvas: TestCanvas)(change: => Unit): Future[Unit] =
    val before = canvas.svg
    canvas.state.history.markGesture()
    change
    redrawn(canvas, before)

  /** A canvas of a free layout with the nodes at [[places]], with no layout animation. */
  private def withFreeCanvas(body: TestCanvas => Future[Unit]): Future[Unit] =
    withCanvas(dot, a): canvas =>
      sizeLikeApp(canvas)
      canvas.state.animateLayoutChanges.set(false)
      relayout(canvas)(canvas.state.placeNodes(places)).flatMap(_ => body(canvas))

  /** Select the arrow `id`, and wait for the canvas to show its controls. */
  private def selectArrow(canvas: TestCanvas, id: ArrowId, handleCount: Int): Future[Unit] =
    canvas.state.selection.set2(id)
    Waits
      .settle(handles(canvas).size == handleCount && canvas.box.querySelector("g.edge-endpoint-disk") != null, timeoutMs = 3000)
      .flatMap(_ => Waits.after(30))
      .map(_ => check(handles(canvas).size == handleCount, s"the selected arrow shows ${handles(canvas).size} bend handles, expected $handleCount"))

  /** A free canvas with the bends `bends` on the arrow `a -> b`, and that arrow selected. */
  private def withBentArrow(bends: Vector[LayoutPoint])(body: (TestCanvas, ArrowId) => Future[Unit]): Future[Unit] =
    withFreeCanvas: canvas =>
      val ab = arrowOf(canvas, a, b).id
      relayout(canvas)(canvas.state.setArrowBends(ab, bends))
        .flatMap(_ => selectArrow(canvas, ab, bends.size))
        .flatMap(_ => body(canvas, ab))

  /** Click the handle `i` and wait for the canvas to build the handles again. */
  private def clickHandle(canvas: TestCanvas, i: Int): Future[Unit] =
    val h      = handles(canvas)(i)
    val (x, y) = centerOf(h)
    click(h, x, y)
    Waits.after(30)

  private val two = Vector(LayoutPoint(90, 90), LayoutPoint(180, 90))

  // ------------------------------------------------------------ A1: a selected arrow and a new render

  test("a new render with a selected arrow keeps one copy of the arrow, and it is the live arrow with the new route"):
    withBentArrow(Vector(LayoutPoint(135, 90))): (canvas, ab) =>
      check(edgeCopies(canvas, ab).size == 1, s"precondition: ${edgeCopies(canvas, ab).size} copies of the arrow")
      // Straighten: the new render routes the arrow with no bend.
      relayout(canvas)(canvas.state.resetArrowRoutes(Set(ab)))
        .flatMap: _ =>
          val copies = edgeCopies(canvas, ab)
          check(copies.size == 1, s"after a new render, the canvas shows ${copies.size} copies of the selected arrow")
          check(canvas.svg.contains(copies.head), "the arrow is not in the svg of the canvas")
          val miss = distanceToPath(canvas, copies.head, LayoutPoint(135, 90))
          check(miss > 20, s"the arrow still goes through the removed bend: $miss points away")
          // More changes of the selection and more renders add no copy.
          canvas.state.selection.set2(arrowOf(canvas, b, c).id)
          canvas.state.selection.set2(ab)
          relayout(canvas)(canvas.state.setArrowBends(ab, Vector(LayoutPoint(135, -45))))
        .flatMap(_ => relayout(canvas)(canvas.state.history.undo()))
        .map: _ =>
          val copies = edgeCopies(canvas, ab)
          check(copies.size == 1, s"after more renders, the canvas shows ${copies.size} copies of the selected arrow")
          val ids = canvas.svg.querySelectorAll("[id]").toSeq.collect { case e: dom.Element => e.id }.filter(_.nonEmpty)
          check(ids.distinct.size == ids.size, s"the svg has duplicate ids: ${ids.diff(ids.distinct).distinct}")

  // ------------------------------------------------------------ A2: Escape during a drag

  test("Escape during a node drag stops the drag, keeps the selection, and stores no move"):
    withFreeCanvas: canvas =>
      canvas.state.selection.set(ElementIds.from(a))
      Waits.after(30).map: _ =>
        val layout0  = canvas.state.layout.now()
        val g        = canvas.nodeGroup(a).get
        val (x0, y0) = centerOf(shapeOf(canvas, a))
        press(shapeOf(canvas, a), x0, y0)
        for i <- 1 to 4 do moveTo(canvas, x0 + 10 * i, y0 + 8 * i, alt = true)
        check(Option(g.getAttribute("transform")).exists(_.contains("translate")), "precondition: the node does not follow the pointer")
        val ev = key(canvas, "Escape")
        check(isInactive(canvas), s"Escape did not stop the node drag: the action is ${canvas.state.mouseAction.now()}")
        check(ev.defaultPrevented, "Escape during a drag is not consumed")
        same(canvas.state.selection.now(), ElementIds.from(a), "Escape during a drag changed the selection")
        check(!Option(g.getAttribute("transform")).exists(_.contains("translate")), s"the node did not go back: ${g.getAttribute("transform")}")
        check(!canvas.svg.classList.contains("gx-node-dragging"), "the svg keeps the class of a drag")
        check(canvas.svg.querySelector(".gx-drag-link, .gx-snap-grid") == null, "the svg keeps a stand-in or the grid")
        moveTo(canvas, x0 + 60, y0 + 50, alt = true)
        release(canvas, x0 + 60, y0 + 50, alt = true)
        same(canvas.state.layout.now(), layout0, "the release after Escape stored a move")
        // Escape with no drag keeps its meaning: it clears the selection.
        key(canvas, "Escape")
        same(canvas.state.selection.now(), ElementIds(), "Escape with no drag did not clear the selection")

  test("Escape during a bend drag stops the drag, keeps the selection, and stores no change"):
    withBentArrow(Vector(LayoutPoint(135, 90))): (canvas, ab) =>
      val edge     = edgeGroup(canvas, ab)
      val d0       = splineOf(edge).getAttribute("d")
      val h        = handles(canvas).head
      val (x0, y0) = centerOf(h)
      press(h, x0, y0)
      for i <- 1 to 4 do moveTo(canvas, x0 + 9 * i, y0 + 11 * i, alt = true)
      check(splineOf(edge).getAttribute("d") != d0, "precondition: the path does not follow the pointer")
      val ev = key(canvas, "Escape")
      check(isInactive(canvas), s"Escape did not stop the bend drag: the action is ${canvas.state.mouseAction.now()}")
      check(ev.defaultPrevented, "Escape during a bend drag is not consumed")
      same(canvas.state.selection.now(), ElementIds.from(ab), "Escape during a bend drag changed the selection")
      same(splineOf(edge).getAttribute("d"), d0, "the path did not go back")
      release(canvas, x0 + 50, y0 + 50, alt = true)
      same(bendsOf(canvas, ab), Vector(LayoutPoint(135, 90)), "the release after Escape stored the bend")
      Future.unit

  // ------------------------------------------------------------ A3: a render during a drag, a lost release

  test("a new render during a node drag keeps the drag, and the release stores the whole move"):
    withFreeCanvas: canvas =>
      val bc       = arrowOf(canvas, b, c).id
      val a0       = canvas.state.layout.now().point("a").get
      val scale    = pxPerPoint(canvas)
      val (x0, y0) = centerOf(shapeOf(canvas, a))
      press(shapeOf(canvas, a), x0, y0)
      moveTo(canvas, x0 + 15, y0 + 10, alt = true)
      moveTo(canvas, x0 + 30, y0 + 20, alt = true)
      // A change that is not part of the drag draws the diagram again (a source edit, a `gx` command, a reload).
      val before = canvas.svg
      canvas.state.setArrowBends(bc, Vector(LayoutPoint(360, -90)))
      redrawn(canvas, before).map: _ =>
        moveTo(canvas, x0 + 45, y0 + 30, alt = true)
        moveTo(canvas, x0 + 60, y0 + 40, alt = true)
        val g      = canvas.nodeGroup(a).get
        val follow = Option(g.getAttribute("transform")).exists(_.contains("translate"))
        release(canvas, x0 + 60, y0 + 40, alt = true)
        val a1 = canvas.state.layout.now().point("a").get
        near(a1.x - a0.x, 60 / scale, 0.6, "the x move of a drag with a render in it")
        near(a1.y - a0.y, -40 / scale, 0.6, "the y move of a drag with a render in it")
        check(follow, "after the new render, the node does not follow the pointer")
        check(isInactive(canvas), s"the release did not end the drag: ${canvas.state.mouseAction.now()}")
        check(!canvas.svg.classList.contains("gx-node-dragging"), "the svg keeps the class of a drag")
        check(canvas.svg.querySelector(".gx-drag-link, .gx-snap-grid") == null, "the svg keeps a stand-in or the grid")

  test("a mouse move with no button during a node drag ends the drag as a release, and stores the move"):
    withFreeCanvas: canvas =>
      val a0       = canvas.state.layout.now().point("a").get
      val scale    = pxPerPoint(canvas)
      val (x0, y0) = centerOf(shapeOf(canvas, a))
      press(shapeOf(canvas, a), x0, y0)
      for i <- 1 to 4 do moveTo(canvas, x0 + 10 * i, y0 + 5 * i, alt = true)
      // The release went to a different window: the next move has no button.
      moveTo(canvas, x0 + 90, y0 + 90, alt = true, buttons = 0)
      check(isInactive(canvas), s"a move with no button did not end the drag: ${canvas.state.mouseAction.now()}")
      val a1 = canvas.state.layout.now().point("a").get
      near(a1.x - a0.x, 40 / scale, 0.6, "the x move of the lost release")
      near(a1.y - a0.y, -20 / scale, 0.6, "the y move of the lost release")
      check(!canvas.svg.classList.contains("gx-node-dragging"), "the svg keeps the class of a drag")
      Future.unit

  test("a window blur during a node drag ends the drag as a release, and stores the move"):
    withFreeCanvas: canvas =>
      val a0       = canvas.state.layout.now().point("a").get
      val scale    = pxPerPoint(canvas)
      val (x0, y0) = centerOf(shapeOf(canvas, a))
      press(shapeOf(canvas, a), x0, y0)
      for i <- 1 to 4 do moveTo(canvas, x0 + 5 * i, y0 + 10 * i, alt = true)
      dom.window.dispatchEvent(new dom.Event("blur"))
      check(isInactive(canvas), s"a blur did not end the drag: ${canvas.state.mouseAction.now()}")
      val a1 = canvas.state.layout.now().point("a").get
      near(a1.x - a0.x, 20 / scale, 0.6, "the x move at the blur")
      near(a1.y - a0.y, -40 / scale, 0.6, "the y move at the blur")
      Future.unit

  test("a new render during a bend drag keeps the drag, and the release stores the bend"):
    withBentArrow(Vector(LayoutPoint(135, 90))): (canvas, ab) =>
      val bc       = arrowOf(canvas, b, c).id
      val scale    = pxPerPoint(canvas)
      val h        = handles(canvas).head
      val (x0, y0) = centerOf(h)
      press(h, x0, y0)
      moveTo(canvas, x0 + 10, y0 + 15, alt = true)
      moveTo(canvas, x0 + 20, y0 + 30, alt = true)
      val before = canvas.svg
      canvas.state.setArrowBends(bc, Vector(LayoutPoint(360, -90)))
      redrawn(canvas, before).map: _ =>
        val edge = edgeGroup(canvas, ab)
        val d1   = splineOf(edge).getAttribute("d")
        moveTo(canvas, x0 + 30, y0 + 45, alt = true)
        moveTo(canvas, x0 + 40, y0 + 60, alt = true)
        val follow = splineOf(edge).getAttribute("d") != d1
        release(canvas, x0 + 40, y0 + 60, alt = true)
        val bends = bendsOf(canvas, ab)
        check(bends.size == 1, s"the arrow has the bends $bends")
        near(bends.head.x, 135 + 40 / scale, 0.6, "the x of the bend after a drag with a render in it")
        near(bends.head.y, 90 - 60 / scale, 0.6, "the y of the bend after a drag with a render in it")
        check(follow, "after the new render, the path does not follow the pointer")
        check(isInactive(canvas), s"the release did not end the bend drag: ${canvas.state.mouseAction.now()}")
        check(!canvas.svg.classList.contains("gx-bend-dragging"), "the svg keeps the class of a bend drag")

  test("a mouse move with no button during a bend drag ends the drag as a release, and stores the bend"):
    withBentArrow(Vector(LayoutPoint(135, 90))): (canvas, ab) =>
      val scale    = pxPerPoint(canvas)
      val h        = handles(canvas).head
      val (x0, y0) = centerOf(h)
      press(h, x0, y0)
      for i <- 1 to 4 do moveTo(canvas, x0 + 8 * i, y0 + 6 * i, alt = true)
      moveTo(canvas, x0 + 90, y0 + 90, alt = true, buttons = 0)
      check(isInactive(canvas), s"a move with no button did not end the bend drag: ${canvas.state.mouseAction.now()}")
      val bends = bendsOf(canvas, ab)
      check(bends.size == 1, s"the arrow has the bends $bends")
      near(bends.head.x, 135 + 32 / scale, 0.6, "the x of the bend at the lost release")
      near(bends.head.y, 90 - 24 / scale, 0.6, "the y of the bend at the lost release")
      Future.unit

  // ------------------------------------------------------------ A4: the selected bend point

  test("each bend handle has a tooltip that tells how to move and remove the point"):
    withBentArrow(two): (canvas, _) =>
      handles(canvas).foreach: h =>
        val title = Option(h.querySelector("title")).map(_.textContent).getOrElse("")
        check(title.contains("Drag") && title.contains("Delete") && title.contains("Double-click"), s"the handle has the tooltip '$title'")
      Future.unit

  test("a click on a bend handle selects the point, and Delete removes only that point in one undo step"):
    withBentArrow(two): (canvas, ab) =>
      clickHandle(canvas, 0).flatMap: _ =>
        same(selectedHandles(canvas), Seq("0"), "the click on the first handle did not select its point")
        same(canvas.state.selection.now(), ElementIds.from(ab), "the click on a handle changed the selection")
        same(bendsOf(canvas, ab), two, "the click on a handle changed the bends")
        val before = canvas.svg
        key(canvas, "Delete")
        same(bendsOf(canvas, ab), Vector(LayoutPoint(180, 90)), "Delete did not remove only the selected point")
        check(canvas.state.fullGraphNow().arrows.contains(ab), "Delete removed the arrow")
        same(canvas.state.selection.now(), ElementIds.from(ab), "Delete of a point changed the selection")
        redrawn(canvas, before).map: _ =>
          check(selectedHandles(canvas).isEmpty, s"a removed point stays selected: ${selectedHandles(canvas)}")
          canvas.state.history.undo()
          same(bendsOf(canvas, ab), two, "one undo did not put the point back")

  test("a click on a bend handle selects the point, and Backspace removes only that point"):
    withBentArrow(two): (canvas, ab) =>
      clickHandle(canvas, 1).map: _ =>
        same(selectedHandles(canvas), Seq("1"), "the click on the second handle did not select its point")
        key(canvas, "Backspace")
        same(bendsOf(canvas, ab), Vector(LayoutPoint(90, 90)), "Backspace did not remove only the selected point")
        check(canvas.state.fullGraphNow().arrows.contains(ab), "Backspace removed the arrow")
        canvas.state.history.undo()
        same(bendsOf(canvas, ab), two, "one undo did not put the point back")

  test("with no selected point, Backspace and Delete still delete the selected arrow"):
    withBentArrow(two): (canvas, ab) =>
      key(canvas, "Backspace")
      check(!canvas.state.fullGraphNow().arrows.contains(ab), "Backspace with no selected point did not delete the arrow")
      val bc = arrowOf(canvas, b, c).id
      canvas.state.selection.set2(bc)
      key(canvas, "Delete")
      check(!canvas.state.fullGraphNow().arrows.contains(bc), "the Delete key with no selected point did not delete the arrow")
      Future.unit

  test("a double-click on a bend handle with 400 ms between the clicks removes the point"):
    withBentArrow(two): (canvas, ab) =>
      val nodes0 = canvas.state.fullGraphNow().nodeIds
      clickHandle(canvas, 0)
        .flatMap(_ => Waits.after(370))
        .map: _ =>
          val h      = handles(canvas)(0)
          val (x, y) = centerOf(h)
          click(h, x, y)
          Option(dom.document.elementFromPoint(x, y)).foreach(_.dispatchEvent(mouse("dblclick", x, y, buttons = 0)))
          same(bendsOf(canvas, ab), Vector(LayoutPoint(180, 90)), "a double-click with 400 ms between the clicks did not remove the point")
          same(canvas.state.fullGraphNow().nodeIds, nodes0, "the double-click on a handle added a node")

  test("Escape clears the selected point first, and a second Escape clears the selection"):
    withBentArrow(two): (canvas, ab) =>
      clickHandle(canvas, 0).flatMap: _ =>
        same(selectedHandles(canvas), Seq("0"), "the click did not select the point")
        key(canvas, "Escape")
        Waits.after(30).map: _ =>
          check(selectedHandles(canvas).isEmpty, s"Escape did not clear the selected point: ${selectedHandles(canvas)}")
          same(canvas.state.selection.now(), ElementIds.from(ab), "the first Escape cleared the selection")
          key(canvas, "Escape")
          same(canvas.state.selection.now(), ElementIds(), "the second Escape did not clear the selection")

  test("the selected point clears on a press elsewhere, on a change of the selection, and when the point goes away"):
    withBentArrow(two): (canvas, ab) =>
      clickHandle(canvas, 0)
        .flatMap: _ =>
          same(selectedHandles(canvas), Seq("0"), "the click did not select the point")
          // A click on the path of the arrow: the arrow stays selected.
          val (px, py) = pointOnPath(edgeGroup(canvas, ab), 0.15)
          click(dom.document.elementFromPoint(px, py), px, py)
          Waits.after(30)
        .flatMap: _ =>
          check(selectedHandles(canvas).isEmpty, s"a click on the path did not clear the selected point: ${selectedHandles(canvas)}")
          same(canvas.state.selection.now(), ElementIds.from(ab), "a click on the path of the arrow changed the selection")
          clickHandle(canvas, 1)
        .flatMap: _ =>
          same(selectedHandles(canvas), Seq("1"), "the click did not select the second point")
          canvas.state.selection.set2(arrowOf(canvas, b, c).id)
          selectArrow(canvas, ab, 2)
        .flatMap: _ =>
          check(selectedHandles(canvas).isEmpty, s"a change of the selection did not clear the selected point: ${selectedHandles(canvas)}")
          clickHandle(canvas, 1)
        .flatMap: _ =>
          same(selectedHandles(canvas), Seq("1"), "the click did not select the second point again")
          relayout(canvas)(canvas.state.setArrowBends(ab, Vector(LayoutPoint(90, 90))))
        .flatMap(_ => Waits.after(30))
        .flatMap: _ =>
          check(selectedHandles(canvas).isEmpty, s"a point that went away stays selected: ${selectedHandles(canvas)}")
          // The undo gives the point back, but not its selection.
          relayout(canvas)(canvas.state.history.undo())
        .flatMap(_ => Waits.after(30))
        .map: _ =>
          same(bendsOf(canvas, ab), two, "precondition: the undo did not put the point back")
          check(selectedHandles(canvas).isEmpty, s"the undo selected the point again: ${selectedHandles(canvas)}")
          key(canvas, "Backspace")
          check(!canvas.state.fullGraphNow().arrows.contains(ab), "with no selected point, Backspace did not delete the arrow")

end ManualGesturesSpec
