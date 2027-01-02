package org.jpablo.graphexplorer.viewer.components.leftPanel

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.*
import munit.FunSuite
import org.jpablo.graphexplorer.library.{Library, LoggedChecks}
import org.jpablo.graphexplorer.router.Router
import org.jpablo.graphexplorer.viewer.components.{Commands, RouterCommands, TopLevel}
import org.jpablo.graphexplorer.viewer.models.{ElementIds, NodeId}
import org.jpablo.graphexplorer.viewer.state.{LeftPanelWidth, RightPanelSection, ViewTarget, ViewerState}
import org.jpablo.graphexplorer.viewer.utils.{AppStyles, TestHelpers, TimerHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.concurrent.duration.*

/** The person drags the right edge of the left panel, in the page of a diagram with the styles of the app.
  *
  * `LeftPanelWidthSpec` has the limits. `LibrarySwitchSpec` checks the width after a switch of diagrams.
  */
class LeftPanelResizeSpec extends FunSuite with TestHelpers with TimerHelpers with LoggedChecks:

  def checkPrefix = "LeftPanelResizeSpec"

  override def munitTimeout: Duration = 60.seconds

  override def munitFixtures = List(mockStorageFixture())

  /** The longest transition of a panel is 200 ms. */
  private val transition = 350.0

  private final class Page(val state: ViewerState, box: dom.html.Element):
    def rect(selector: String): dom.DOMRect = box.querySelector(selector).getBoundingClientRect()
    def width: Double                       = rect("#left-panel").width
    def style(selector: String): String     = box.querySelector(selector).getAttribute("style") + ""
    def edge: dom.Element                   = box.querySelector(".left-panel-resizer")

    /** The middle of the edge. */
    def grip: (Double, Double) =
      val r = edge.getBoundingClientRect()
      (r.left + r.width / 2, r.top + r.height / 2)

    def press(): Unit                        = edge.dispatchEvent(mouse("mousedown", grip._1, grip._2))
    def moveTo(x: Double): Unit              = dom.window.dispatchEvent(mouse("mousemove", x, grip._2))
    def release(): Unit                      = dom.window.dispatchEvent(mouse("mouseup", grip._1, grip._2))
    def dragBy(px: Double): Unit =
      val start = grip._1
      press()
      moveTo(start + px / 2)
      moveTo(start + px)
      release()

  private def mouse(kind: String, x: Double, y: Double): dom.MouseEvent =
    val init = new dom.MouseEventInit {}
    init.clientX = x
    init.clientY = y
    init.bubbles = true
    init.cancelable = true
    dom.MouseEvent(kind, init)

  private def withPage(theme: String)(body: Page => Future[Unit]): Future[Unit] =
    val owner = ManualOwner()
    val box   = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    box.style.cssText = s"position: fixed; left: 0; top: 0; width: ${dom.window.innerWidth}px; height: 600px; display: flex; flex-direction: column"
    dom.document.body.appendChild(box)
    withGraphvizAsync: graphviz =>
      AppStyles.withTheme(Some(theme)):
        Library.loadViewerSettings().update(_.copy(leftPanelVisible = true, leftPanelWidth = None, rightPanelTabIndex = RightPanelSection.none.stored))
        val state = ViewerState(ViewTarget.diagram("left-panel-resize"), graphviz, initialSource = Some("digraph { a -> b }"))(using owner)
        val root  = render(box, TopLevel(state, Commands(state, RouterCommands(Router()))))
        // The view takes the theme from the settings. Put the theme of the test back.
        dom.document.documentElement.setAttribute("data-theme", theme)
        Waits
          .settle(box.querySelector("#canvas-container svg g.node") != null, timeoutMs = 10000)
          .flatMap(_ => after(transition)(Page(state, box)))
          .flatMap(body)
          .transform: outcome =>
            // The stored settings outlive the mock storage of a test.
            state.leftPanelWidth.set(LeftPanelWidth.default)
            root.unmount()
            outcome
    .transform: outcome =>
      box.remove()
      owner.killSubscriptions()
      outcome

  for theme <- Seq("islands", "islands-dark", "drafting") do
    test(s"$theme: a drag of the edge changes the width, and the edge stays under the pointer"):
      withPage(theme): page =>
        same(page.width, LeftPanelWidth.default.toDouble, s"$theme: the width with no drag")
        val (x, y) = page.grip
        check(dom.document.elementFromPoint(x, y) eq page.edge, s"$theme: something covers the edge")
        same(dom.window.getComputedStyle(page.edge).getPropertyValue("cursor"), "col-resize", s"$theme: the cursor")
        val canvas = page.rect(".gx-canvas-pane")
        page.press()
        page.moveTo(x + 100)
        // At once, with no wait: a transition of the width keeps the edge behind the pointer.
        same(page.width, 372.0, s"$theme: the width during the drag")
        check((page.grip._1 - x - 100).abs < 1, s"$theme: the edge is at ${page.grip._1}, and the pointer at ${x + 100}")
        val moved = page.rect(".gx-canvas-pane")
        same((moved.left, moved.right), (canvas.left + 100, canvas.right), s"$theme: the left and the right of the canvas")
        check(page.rect("#elements-list").right <= page.rect("#left-panel").right, s"$theme: the list goes out of the panel")
        check(page.rect("#elements-list").width > 340, s"$theme: the list does not use the new width")
        // A custom property above the list makes WebKit compute the style of each row again. A drag in a large diagram was
        // two times slower.
        val above = Seq(".gx-left-pane", "#left-panel", ".header-section").map(page.style)
        check(!above.exists(_.contains("--")), s"$theme: a custom property above the list: $above")
        page.release()
        page.moveTo(x + 200)
        same(page.width, 372.0, s"$theme: the width after the release of the button")
        Future.unit

  test("the width stops at the limits, and a double click gives the default width"):
    withPage("islands"): page =>
      page.dragBy(-2000)
      same(page.state.leftPanelWidth.now(), LeftPanelWidth.min, "a drag to the left")
      page.dragBy(5000)
      same(page.state.leftPanelWidth.now(), (dom.window.innerWidth * 0.4).toInt, "a drag to the right")
      page.edge.dispatchEvent(mouse("dblclick", page.grip._1, page.grip._2))
      after(transition):
        same(page.width, LeftPanelWidth.default.toDouble, "the width after a double click")
        same(Library.readViewerSettings().leftPanelWidth, None, "the stored width after a double click")

  test("the settings keep the width, and the panel opens again with it"):
    withPage("islands"): page =>
      page.dragBy(83)
      same(Library.readViewerSettings().leftPanelWidth, Some(355), "the stored width")
      val next = ViewerState(ViewTarget.diagram("left-panel-resize-next"), page.state.graphviz)(using ManualOwner())
      same(next.leftPanelWidth.now(), 355, "the width of a new view")
      page.state.leftPanelVisible.set(false)
      for
        _ <- after(transition):
          same(page.width, 0.0, "the width of the closed panel")
          same(page.edge.getBoundingClientRect().width, 0.0, "the closed panel has an edge")
          page.state.leftPanelVisible.set(true)
        _ <- after(transition)(same(page.width, 355.0, "the width of the open panel"))
      yield ()

  test("the panel gives way to the right panel, and it gets its width back"):
    withPage("islands"): page =>
      val window = dom.window.innerWidth
      page.dragBy(5000)
      val chosen = page.state.leftPanelWidth.now()
      // Only 300 px stay beside the chosen width.
      page.state.rightPanelWidth.set((window - chosen - 300).toInt)
      page.state.rightPanelActiveSection.set(RightPanelSection.inspector)
      for
        _ <- after(transition):
          same(page.width, (chosen - 60).toDouble, "the width beside the right panel")
          same(page.state.leftPanelWidth.now(), chosen, "the right panel changed the choice")
          page.state.rightPanelActiveSection.set(RightPanelSection.none)
        _ <- after(transition)(same(page.width, chosen.toDouble, "the width after the right panel closed"))
      yield ()

  test("a drag is not an undo step, and it changes no selection and no zoom"):
    withPage("islands"): page =>
      val state = page.state
      state.selection.set(ElementIds(Set(NodeId("a"))))
      def facts = (state.sourceText.now(), state.canvasPlace)
      val before = facts
      page.dragBy(120)
      after(transition):
        same(facts, before, "the source and the place of the drawing")
        same(state.selection.now().ids.map(_.toString), Set(NodeId("a").toString), "the selection")
        same(state.history.canUndoNow, false, "the drag is an undo step")
