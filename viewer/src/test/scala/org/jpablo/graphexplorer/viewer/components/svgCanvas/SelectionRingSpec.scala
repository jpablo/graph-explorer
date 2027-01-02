package org.jpablo.graphexplorer.viewer.components.svgCanvas

import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.components.selection.SelectableElement
import org.jpablo.graphexplorer.viewer.models.{ElementIds, NodeId}
import org.jpablo.graphexplorer.viewer.utils.{AppStyles, TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js

/** The marks of a selected element have the form of the element and a size that agrees with its size on the screen.
  *
  * Before, each selected node had a rectangle with the same line widths at each size. In a view of a whole big diagram,
  * the mark was as thick as the node. In the same view, the two disks at the ends of a short arrow covered the arrow.
  */
class SelectionRingSpec extends FunSuite with TestHelpers with LoggedChecks with CanvasFixture:

  def checkPrefix     = "SelectionRingSpec"
  def canvasDiagramId = "selection-ring"

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  override def munitFixtures = List(mockStorageFixture())

  import SelectionCasing.RingWidths

  // --- The widths ---

  private val sides = Seq(1.0, 5.0, 12.0, 20.0, 30.0, 40.0, 80.0, 1000.0)
  private val owns  = Seq(0.1, 1.0, 2.0, 4.0, 12.0)

  test("the mark of a small element is smaller, and the mark of a large element has a limit"):
    owns.foreach: own =>
      val reaches = sides.map(RingWidths.of(own, _).reachPx)
      check(reaches == reaches.sorted, s"border $own: a larger element has a smaller mark: $reaches")
      check(reaches.last <= RingWidths.maxReachPx, s"border $own: $reaches, and the limit is ${RingWidths.maxReachPx}")
    val (small, large) = (RingWidths.of(0.3, 12).reachPx, RingWidths.of(1, 60).reachPx)
    check(small < 0.6 * large, s"the mark of a node of 12 px is $small px, and the mark of a node of 60 px is $large px")

  test("the ring is never thinner than 1.5 px, and it has at least 0.75 of a border up to 4 px"):
    for own <- owns; side <- sides do
      val ring = RingWidths.of(own, side).ringPx
      check(ring >= 1.5 && ring >= 0.75 * math.min(own, 4), s"border $own, side $side: the ring is $ring px")

  // --- The form ---

  private val a = NodeId("a")

  private def withNode(attributes: String)(body: TestCanvas => Future[Unit]): Future[Unit] =
    AppStyles.withTheme(Some("islands")):
      withCanvas(s"digraph { rankdir=LR; a [$attributes]; b; a -> b }", a): canvas =>
        canvas.box.id = "top-level"
        canvas.state.selection.set(ElementIds(Set(a)))
        Waits.settle(ring(canvas) != null && ring(canvas).hasAttribute("d")).flatMap(_ => Waits.after(50)).flatMap: _ =>
          check(ring(canvas) != null, "precondition: the node has no ring")
          body(canvas)

  private def ring(canvas: TestCanvas): dom.Element =
    canvas.box.querySelector(s".${SelectableElement.selectionRingClass}")

  /** Points on the path `e`, in user units. */
  private def along(e: dom.Element, n: Int = 60): Seq[(Double, Double)] =
    val path   = e.asInstanceOf[js.Dynamic]
    val length = path.getTotalLength().asInstanceOf[Double]
    (0 until n).map: i =>
      val p = path.getPointAtLength(length * i / n)
      (p.x.asInstanceOf[Double], p.y.asInstanceOf[Double])

  private def num(e: dom.Element, name: String): Double = e.getAttribute(name).toDouble

  test("a circle has a circle around it"):
    withNode("shape=circle"): canvas =>
      val shape = canvas.nodeGroup(a).get.querySelector("ellipse")
      val (cx, cy, r) = (num(shape, "cx"), num(shape, "cy"), num(shape, "rx"))
      val radii = along(ring(canvas)).map((x, y) => math.hypot(x - cx, y - cy))
      check(radii.max - radii.min < 0.1, s"the ring is not a circle: its radii are ${radii.min} to ${radii.max}")
      check(radii.min > r, s"the ring has the radius ${radii.min}, and the node has $r")
      Future.unit

  test("a diamond has a diamond around it: the ring is not in the corners of its box"):
    withNode("shape=diamond"): canvas =>
      val shape = canvas.nodeGroup(a).get.querySelector("polygon").asInstanceOf[js.Dynamic].getBBox().asInstanceOf[dom.SVGRect]
      val (cx, cy) = (shape.x + shape.width / 2, shape.y + shape.height / 2)
      // On a side of the diamond this sum is 1. In a corner of the box it is 2.
      val sums = along(ring(canvas)).map((x, y) => math.abs(x - cx) / (shape.width / 2) + math.abs(y - cy) / (shape.height / 2))
      check(sums.forall(s => s > 1 && s < 1.5), s"the ring is not along the diamond: ${sums.min} to ${sums.max}")
      Future.unit

  test("the marks have no fill, and they take no pointer events: the node keeps its colors"):
    withNode("shape=box, style=filled, fillcolor=gold"): canvas =>
      val marks = canvas.nodeGroup(a).get.querySelectorAll(SelectableElement.markSelector).toSeq
      val looks = marks.map(dom.window.getComputedStyle(_)).map(s => (s.getPropertyValue("fill"), s.pointerEvents))
      check(looks == Seq(("none", "none"), ("none", "none")), s"the marks are $looks")
      Future.unit

  // --- The disks at the ends of an arrow ---

  private def disks(canvas: TestCanvas): Seq[dom.Element] =
    canvas.box.querySelectorAll("g.edge-endpoint-disk circle").toSeq

  /** The width of a disk on the screen with its stroke. The client box does not include the stroke. */
  private def outerWidth(disk: dom.Element): Double =
    val r = num(disk, "r")
    disk.getBoundingClientRect().width * (2 * r + num(disk, "stroke-width")) / (2 * r)

  /** The widths of the two disks, and the distance between their centers, with a zoom out of `steps` steps. */
  private def disksAt(canvas: TestCanvas, steps: Int): Future[(widths: Seq[Double], distance: Double)] =
    (1 to steps).foreach(_ => canvas.state.zoomOut())
    Waits.after(100).map: _ =>
      disks(canvas) match
        case ds @ Seq(d1, d2) =>
          val (p, q) = (d1.getBoundingClientRect(), d2.getBoundingClientRect())
          (widths = ds.map(outerWidth), distance = math.hypot(p.left - q.left, p.top - q.top))
        case other => throw AssertionError(s"[$checkPrefix] the arrow has ${other.size} disks, and not 2")

  test("the disks at the ends of an arrow shrink with the arrow, down to a minimum"):
    AppStyles.withTheme(Some("islands")):
      withCanvas("digraph { rankdir=LR; a -> b }", a): canvas =>
        canvas.box.id = "top-level"
        val arrow = canvas.state.visibleGraphNow().arrows.keys.head
        canvas.state.selection.set(ElementIds(Set(arrow)))
        for
          _     <- Waits.settle(disks(canvas).size == 2)
          _      = (1 to 8).foreach(_ => canvas.state.zoomIn())
          large <- disksAt(canvas, steps = 0)
          small <- disksAt(canvas, steps = 60)
        yield
          check(large.distance > 40, s"precondition: the arrow is $large")
          check(large.widths.forall(w => math.abs(w - 10) < 0.1), s"the disks of a long arrow are $large")
          check(small.distance < 12, s"precondition: the arrow is $small")
          check(small.widths.forall(w => math.abs(w - 6) < 0.1), s"the disks of a short arrow are $small")

end SelectionRingSpec
