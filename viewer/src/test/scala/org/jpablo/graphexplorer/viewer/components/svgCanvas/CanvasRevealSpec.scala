package org.jpablo.graphexplorer.viewer.components.svgCanvas

import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.components.LegendPlacement
import org.jpablo.graphexplorer.viewer.models.NodeId
import org.jpablo.graphexplorer.viewer.state.FitMargins
import org.jpablo.graphexplorer.viewer.utils.{BBox, TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** `keyboardNav.reveal` moves the drawing until the element is in the free part of the canvas. The Elements list, the
  * command window and the arrow keys of the canvas use it.
  *
  * Found on 2026-12-31:
  *   - The move used the size of the window for the scale. The panels make the canvas smaller than the window, so the
  *     move was too short, and the element stayed out of the canvas.
  *   - The move did not know the open legend card. The element was in the canvas, but below the card.
  */
class CanvasRevealSpec extends FunSuite with TestHelpers with LoggedChecks with CanvasFixture:

  def checkPrefix = "CanvasRevealSpec"

  def canvasDiagramId = "canvas-reveal-spec"

  override def munitFixtures = List(mockStorageFixture())

  private val ids = List("a", "b", "c", "d", "e", "f").map(NodeId(_))
  private val dot = "digraph { rankdir=LR; a -> b -> c; a -> d -> e -> f }"

  /** The edges of an element, in px from the top-left corner of the canvas. */
  private case class Edges(left: Double, top: Double, right: Double, bottom: Double):
    def isIn(o: Edges): Boolean     = left >= o.left && top >= o.top && right <= o.right && bottom <= o.bottom
    def touches(o: Edges): Boolean  = left < o.right && right > o.left && top < o.bottom && bottom > o.top
    def distance(o: Edges): Double  = math.abs(left - o.left) + math.abs(top - o.top)

  /** Show each node, forward and back, in a canvas of `width` x `height` px with a zoom that hides some of them. */
  private def revealEach(width: Int, height: Int, card: Option[Edges]): Future[Unit] =
    withCanvas(dot, ids.head): canvas =>
      NewNodePlacementSpec.sizeLikeApp(canvas.box)
      canvas.box.style.width = s"${width}px"
      canvas.box.style.height = s"${height}px"
      val container = canvas.box.querySelector("#canvas-container").asInstanceOf[dom.html.Element]
      card.foreach: c =>
        val element = dom.document.createElement("div").asInstanceOf[dom.html.Element]
        element.className = LegendPlacement.cardClass
        element.style.cssText =
          s"position: absolute; left: ${c.left}px; top: ${c.top}px; width: ${c.right - c.left}px; height: ${c.bottom - c.top}px"
        container.parentElement.style.position = "relative"
        container.parentElement.appendChild(element)
      def edges(id: NodeId): Edges =
        val node = canvas.nodeGroup(id).get.getBoundingClientRect()
        val box  = container.getBoundingClientRect()
        Edges(node.left - box.left, node.top - box.top, node.right - box.left, node.bottom - box.top)
      // A zoom that hides some of the nodes, with room for one node in the free part.
      (1 to 40).foreach(_ => if edges(ids.head).bottom - edges(ids.head).top < 60 then canvas.state.zoomIn())
      // The toolbar of a selected element is at the top, and the bars are at the bottom.
      def shows(at: Edges) = at.isIn(Edges(8, 48, width - 8.0, height - 48.0)) && !card.exists(at.touches)
      def reveal(id: NodeId): Future[Unit] =
        val before = edges(id)
        canvas.state.keyboardNav.reveal(id)
        Waits
          .settle(shows(edges(id)), timeoutMs = 1000)
          .flatMap(_ => Waits.after(150))
          .map: _ =>
            val after = edges(id)
            check(shows(after), s"$id is at $after in a canvas of $width x $height px, and before at $before")
      def stays(id: NodeId): Future[Unit] =
        val before = edges(id)
        canvas.state.keyboardNav.reveal(id)
        Waits.after(150).map(_ => check(edges(id).distance(before) < 1, s"$id moved from $before to ${edges(id)}"))
      Waits.after(50).flatMap: _ =>
        check(!ids.forall(id => shows(edges(id))), s"precondition: all the nodes show: ${ids.map(edges)}")
        (ids ++ ids.reverse).foldLeft(Future.unit): (done, id) =>
          done.flatMap(_ => reveal(id)).flatMap(_ => stays(id))

  for (width, height) <- List((300, 400), (600, 200)) do
    test(s"each node comes into a canvas of $width x $height px, and a node that shows does not move"):
      revealEach(width, height, card = None)

  for (name, card) <- List("high" -> Edges(340, 60, 592, 392), "wide" -> Edges(120, 220, 592, 392)) do
    test(s"each node comes out of a $name card at the corner of the canvas"):
      revealEach(600, 400, Some(card))

  /** The move in a canvas of 600 x 400 px with a margin of 10 px at each edge. */
  private def moveOf(target: BBox, card: Option[BBox] = None): (Double, Double) =
    CanvasReveal.move(target, 600, 400, FitMargins(10, 10, 10, 10), card)

  private val card = Some(BBox(340, 60, 252, 332))

  test("an element that is larger than the canvas on one axis comes with its center on that axis"):
    assertEquals(moveOf(BBox(100, 500, 2000, 40)), (510.0, 150.0))

  test("an element below the card takes the shorter of the two ways out"):
    assertEquals(moveOf(BBox(330, 300, 40, 20), card), (42.0, 0.0))
    assertEquals(moveOf(BBox(540, 50, 40, 20), card), (0.0, 22.0))

  test("an element with no room beside the card moves as if there is no card"):
    assertEquals(moveOf(BBox(100, 100, 400, 100), card), (0.0, 0.0))
    assertEquals(moveOf(BBox(-50, 100, 400, 100), card), (-60.0, 0.0))
