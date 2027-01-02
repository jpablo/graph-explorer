package org.jpablo.graphexplorer.viewer.components.svgCanvas

import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.models.{ElementIds, NodeId}
import org.jpablo.graphexplorer.viewer.utils.{AppStyles, BBox, ClientPoint, TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The new-arrow controls of the selected node show only while the pointer is on the node, or on the way from the node
  * to a control.
  */
class ArrowControlHoverSpec extends FunSuite with TestHelpers with LoggedChecks with CanvasFixture:

  def checkPrefix     = "ArrowControlHoverSpec"
  def canvasDiagramId = "arrow-control-hover"

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  override def munitFixtures = List(mockStorageFixture())

  // --- The decision ---

  private val node     = BBox(100, 100, 40, 20)
  private val controls = Seq(BBox(72, 102, 16, 16), BBox(152, 102, 16, 16))

  private def shown(x: Double, y: Double, before: Boolean): Boolean =
    ArrowControlHover.isShown(ClientPoint(x, y), node, controls, before)

  test("the controls show when the pointer comes to the node, and not when it comes to the place of a control"):
    check(shown(120, 110, before = false), "the pointer is on the node")
    check(!shown(160, 110, before = false), "the pointer is on the place of a hidden control")
    check(!shown(120, 140, before = false), "the pointer is below the node")

  test("the controls that show stay until the pointer leaves the node and the controls"):
    check(shown(146, 110, before = true), "the pointer is between the node and a control")
    check(shown(160, 110, before = true), "the pointer is on a control")
    check(!shown(200, 110, before = true), "the pointer is after the control")
    check(!shown(120, 140, before = true), "the pointer is below the node")

  // --- In the canvas ---

  private val a = NodeId("a")
  private val b = NodeId("b")

  private def withStyledCanvas(body: TestCanvas => Future[Unit]): Future[Unit] =
    AppStyles.withTheme(Some("islands")):
      withCanvas("digraph { rankdir=LR; a -> b }", a): canvas =>
        canvas.box.id = "top-level"
        Waits.after(50).flatMap(_ => body(canvas))

  private def mouse(kind: String, x: Double, y: Double, buttons: Int = 0): dom.MouseEvent =
    val init = new dom.MouseEventInit {}
    init.clientX = x
    init.clientY = y
    init.button = 0
    init.buttons = buttons
    init.bubbles = kind != "mouseleave"
    init.cancelable = true
    dom.MouseEvent(kind, init)

  private def centerOf(e: dom.Element): (Double, Double) =
    val r = e.getBoundingClientRect()
    (r.left + r.width / 2, r.top + r.height / 2)

  private def shapeOf(canvas: TestCanvas, id: NodeId): dom.Element =
    canvas.nodeGroup(id).get.querySelector("ellipse, polygon")

  /** Send an event as the browser does it: to the top element at the point. */
  private def send(kind: String, at: (Double, Double), buttons: Int = 0): Unit =
    dom.document.elementFromPoint(at._1, at._2).dispatchEvent(mouse(kind, at._1, at._2, buttons))

  private def controlsOf(canvas: TestCanvas): Seq[dom.Element] =
    canvas.box.querySelectorAll(s"g.${ArrowControlHover.controlClass}").toSeq

  /** For each control: its opacity when the ease is complete, and true when it takes the pointer. */
  private def looks(canvas: TestCanvas): Future[Seq[(String, Boolean)]] =
    Waits.after(250).map: _ =>
      controlsOf(canvas).map: c =>
        val style = dom.window.getComputedStyle(c)
        (style.opacity, style.pointerEvents != "none")

  private val visible = Seq(("1", true), ("1", true))
  private val hidden  = Seq(("0", false), ("0", false))

  test("the controls of the selected node show only on hover"):
    withStyledCanvas: canvas =>
      check(dom.window.matchMedia("(hover: hover)").matches, "precondition: the browser of the test has no hover")
      canvas.state.selection.set(ElementIds(Set(a)))
      for
        _     <- Waits.settle(controlsOf(canvas).size == 2)
        start <- looks(canvas)
        _      = send("mousemove", centerOf(shapeOf(canvas, a)))
        onNode <- looks(canvas)
        // The control of the next arrow is at the right of the node.
        (right, y) = controlsOf(canvas).map(centerOf).maxBy(_._1)
        side       = shapeOf(canvas, a).getBoundingClientRect().right
        _          = send("mousemove", ((side + right) / 2, y))
        between   <- looks(canvas)
        _          = send("mousemove", (right, y))
        onControl <- looks(canvas)
        _          = send("mousemove", centerOf(shapeOf(canvas, b)))
        away      <- looks(canvas)
        _          = send("mousemove", centerOf(shapeOf(canvas, a)))
        again     <- looks(canvas)
        _          = canvas.svg.dispatchEvent(mouse("mouseleave", 0, 0))
        left      <- looks(canvas)
      yield
        val found = Seq(start, onNode, between, onControl, away, again, left)
        check(
          found == Seq(hidden, visible, visible, visible, hidden, visible, hidden),
          s"start, node, between, control, away, again, left:\n${found.mkString("\n")}"
        )

  test("a click on a node shows its controls at once, and a press on a control keeps them"):
    withStyledCanvas: canvas =>
      val at = centerOf(shapeOf(canvas, a))
      send("mousemove", at)
      send("mousedown", at, buttons = 1)
      send("mouseup", at)
      for
        _       <- Waits.settle(controlsOf(canvas).size == 2)
        clicked <- looks(canvas)
        control  = controlsOf(canvas).maxBy(centerOf(_)._1)
        _        = send("mousemove", centerOf(control))
        _        = send("mousedown", centerOf(control), buttons = 1)
        pressed <- looks(canvas)
      yield
        check(clicked == visible, s"after the click: $clicked")
        check(!controlsOf(canvas).exists(_ eq control), "precondition: the press did not build the controls again")
        check(pressed == visible, s"during the press: $pressed")

end ArrowControlHoverSpec
