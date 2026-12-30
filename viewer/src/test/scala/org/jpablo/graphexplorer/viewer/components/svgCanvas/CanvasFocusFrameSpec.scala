package org.jpablo.graphexplorer.viewer.components.svgCanvas

import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.models.NodeId
import org.jpablo.graphexplorer.viewer.utils.{AppStyles, TestHelpers}
import org.jpablo.graphexplorer.viewer.utils.Waits.after
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The focus frame of the canvas.
  *
  * The app gives the focus to the canvas after a selection and after a dialog, so that the canvas gets the keys. The
  * browser then shows a frame around the full canvas, also when the person used only the pointer. The frame helps only
  * a person who moves through the page with the Tab key. Found on 2026-12-29.
  *
  * The rules:
  *   - The canvas shows no frame when the app or the pointer gives it the focus.
  *   - The canvas shows the frame when the Tab key gives it the focus.
  *   - A press of the pointer on the page ends that frame.
  */
class CanvasFocusFrameSpec extends FunSuite with TestHelpers with LoggedChecks with CanvasFixture:

  def checkPrefix     = "CanvasFocusFrameSpec"
  def canvasDiagramId = "canvas-focus-frame"

  override def munitFixtures = List(mockStorageFixture())

  private val a = NodeId("a")

  private def withStyledCanvas(theme: String)(body: (TestCanvas, dom.html.Element) => Future[Unit]): Future[Unit] =
    AppStyles.withTheme(Some(theme)):
      withCanvas("digraph { a -> b }", a): canvas =>
        // The rules of the canvas in style.scss are inside the rules of the page of a diagram.
        canvas.box.id = "top-level"
        dom.document.activeElement match
          case e: dom.html.Element => e.blur()
          case _                   => ()
        body(canvas, canvas.box.querySelector("#canvas-container").asInstanceOf[dom.html.Element])

  private def frame(container: dom.Element): String = dom.window.getComputedStyle(container).outlineStyle

  private def isFocused(container: dom.Element): Boolean = dom.document.activeElement eq container

  /** A Tab key that moves the focus to `target`: the browser sends the key-down, moves the focus, and sends the key-up. */
  private def tabTo(target: dom.html.Element): Unit =
    def tab(name: String) =
      dom.KeyboardEvent(name, new dom.KeyboardEventInit { key = "Tab"; bubbles = true; cancelable = true })
    dom.document.body.dispatchEvent(tab("keydown"))
    target.focus()
    target.dispatchEvent(tab("keyup"))

  for theme <- Seq("islands", "islands-dark", "drafting") do
    test(s"$theme: the canvas shows no frame after a selection gives it the focus"):
      withStyledCanvas(theme): (canvas, container) =>
        canvas.state.selection.set2(a)
        after(100).map: _ =>
          check(isFocused(container), "precondition: the selection did not give the focus to the canvas")
          same(frame(container), "none", s"$theme: the focus frame of the canvas")

    test(s"$theme: the canvas shows the frame after the Tab key, until a press of the pointer"):
      withStyledCanvas(theme): (_, container) =>
        tabTo(container)
        after(20).flatMap: _ =>
          check(isFocused(container), "precondition: the canvas does not have the focus")
          check(frame(container) != "none", s"$theme: the canvas shows no frame after the Tab key")
          container.dispatchEvent(
            dom.MouseEvent("mousedown", new dom.MouseEventInit { bubbles = true; cancelable = true })
          )
          after(20).map: _ =>
            check(isFocused(container), "precondition: the press moved the focus")
            same(frame(container), "none", s"$theme: the frame after a press of the pointer")
