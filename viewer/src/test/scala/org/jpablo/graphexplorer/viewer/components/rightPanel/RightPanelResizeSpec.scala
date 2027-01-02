package org.jpablo.graphexplorer.viewer.components.rightPanel

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.render
import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.router.Router
import org.jpablo.graphexplorer.viewer.components.{Commands, RouterCommands, TopLevel}
import org.jpablo.graphexplorer.viewer.state.{RightPanelSection, ViewTarget, ViewerSettings, ViewerState}
import org.jpablo.graphexplorer.viewer.utils.{AppStyles, TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The person drags the left edge of the right panel, in the page of a diagram with the styles of the app. `LeftPanelResizeSpec`
  * is for the other panel.
  */
class RightPanelResizeSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "RightPanelResizeSpec"

  override def munitFixtures = List(mockStorageFixture())

  private def mouse(kind: String, x: Double): dom.MouseEvent =
    val init = new dom.MouseEventInit {}
    init.clientX = x
    init.clientY = 300
    init.bubbles = true
    init.cancelable = true
    dom.MouseEvent(kind, init)

  /** The page of a diagram with the right panel open. */
  private def withPanel(theme: String)(body: dom.html.Element => Future[Unit]): Future[Unit] =
    val owner = ManualOwner()
    val box   = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    box.style.cssText =
      s"position: fixed; left: 0; top: 0; width: ${dom.window.innerWidth}px; height: 600px; display: flex; flex-direction: column"
    dom.document.body.appendChild(box)
    withGraphvizAsync: graphviz =>
      AppStyles.withTheme(Some(theme)):
        val state =
          ViewerState(ViewTarget.diagram("right-panel-resize"), graphviz, initialSource = Some("digraph { a -> b }"))(using owner)
        state.rightPanelWidth.set(ViewerSettings.defaultRightPanelWidth)
        state.rightPanelActiveSection.set(RightPanelSection.inspector)
        val root = render(box, TopLevel(state, Commands(state, RouterCommands(Router()))))
        // The view takes the theme from the settings. Put the theme of the test back.
        dom.document.documentElement.setAttribute("data-theme", theme)
        // The panel opens with a transition.
        def isOpen = box.querySelector("#right-panel").getBoundingClientRect().width == ViewerSettings.defaultRightPanelWidth
        Waits
          .settle(isOpen, timeoutMs = 10000)
          .flatMap(_ => body(box))
          .transform: outcome =>
            // The stored settings outlive the mock storage of a test.
            state.rightPanelWidth.set(ViewerSettings.defaultRightPanelWidth)
            state.rightPanelActiveSection.set(RightPanelSection.none)
            root.unmount()
            outcome
    .transform: outcome =>
      box.remove()
      owner.killSubscriptions()
      outcome

  for theme <- Seq("islands", "islands-dark", "drafting") do
    test(s"$theme: the edge of the right panel stays under the pointer during a drag"):
      withPanel(theme): box =>
        val panel         = box.querySelector("#right-panel")
        val edge          = box.querySelector(".right-panel-resizer")
        def width: Double = panel.getBoundingClientRect().width
        def middle: Double =
          val r = edge.getBoundingClientRect()
          r.left + r.width / 2
        def duration: String = dom.window.getComputedStyle(panel).getPropertyValue("transition-duration")

        val x      = middle
        val start  = width
        val atRest = duration
        same(start, ViewerSettings.defaultRightPanelWidth.toDouble, s"$theme: the width with no drag")
        check(atRest.contains("0.2s"), s"$theme: the panel opens with no transition: $atRest")

        edge.dispatchEvent(mouse("mousedown", x))
        // At once, with no wait: a transition of the width keeps the edge behind the pointer.
        for px <- Seq(40, 100, 60) do
          dom.window.dispatchEvent(mouse("mousemove", x - px))
          same(width, start + px, s"$theme: the width after a move of $px px")
          check((middle - (x - px)).abs < 1, s"$theme: the edge is at $middle, and the pointer at ${x - px}")
        dom.window.dispatchEvent(mouse("mouseup", x - 60))
        same(width, start + 60, s"$theme: the width after the release of the button")
        same(duration, atRest, s"$theme: the transition after the drag")
        Future.unit
