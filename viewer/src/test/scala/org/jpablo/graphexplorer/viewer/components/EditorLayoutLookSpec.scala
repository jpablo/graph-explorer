package org.jpablo.graphexplorer.viewer.components

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.*
import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.router.Router
import org.jpablo.graphexplorer.viewer.components.leftPanel.ElementsList
import org.jpablo.graphexplorer.viewer.state.{ViewerState, ViewTarget}
import org.jpablo.graphexplorer.viewer.utils.{AppStyles, TestHelpers, TimerHelpers}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.concurrent.duration.*

/** The look of the editor layout (design M.20) with the styles of the app: the title bar, the canvas between the panels,
  * and the bar of the actions.
  *
  * [[LegendLookSpec]] checks that the bars do not cover the legend.
  */
class EditorLayoutLookSpec extends FunSuite with TestHelpers with TimerHelpers with LoggedChecks:

  def checkPrefix = "EditorLayoutLookSpec"

  override def munitTimeout: Duration = 60.seconds

  override def munitFixtures = List(mockStorageFixture())

  /** Show `content` in a page that is `width` px wide, with the styles of the app. */
  private def withPage(theme: String, width: Int, source: String = "digraph { a -> b [label=calls] }")(content: DiagramView => HtmlElement)(body: dom.Element => Unit): Future[Unit] =
    val owner = ManualOwner()
    val box   = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    box.style.cssText = s"position: fixed; left: 0; top: 0; width: ${width}px; height: 600px"
    dom.document.body.appendChild(box)
    TestHelpers.sharedGraphviz
      .flatMap: graphviz =>
        AppStyles.withTheme(Some(theme)):
          val state = ViewerState(ViewTarget.diagram("layout-look"), graphviz, initialSource = Some(source))(using owner)
          val view  = DiagramView(state, Commands(state, RouterCommands(Router())))
          val root  = render(box, div(idAttr := "top-level", styleAttr := "height: 600px", content(view)))
          after(100)(body(box)).transform: outcome =>
            root.unmount()
            outcome
      .transform: outcome =>
        box.remove()
        owner.killSubscriptions()
        outcome

  private val longTitle = "Type hierarchy: Cats type classes, all their instances, and the laws of each one"

  for theme <- Seq("islands", "drafting", "light") do
    test(s"$theme: a long title ends with an ellipsis, and the buttons of the title bar stay in the window"):
      withPage(theme, width = 620)(view => Toolbar(Val(longTitle), view.commands, view.state)): box =>
        val title = box.querySelector("#toolbar [title='Rename diagram']")
        val style = dom.window.getComputedStyle(title)
        check(title.scrollWidth > title.clientWidth, s"$theme: the title is not cut: ${title.scrollWidth} in ${title.clientWidth} px")
        same(style.getPropertyValue("text-overflow"), "ellipsis", s"$theme: the end of the title")
        val menu  = box.querySelector("#diagram-menu").getBoundingClientRect()
        // The controls at the right: the search field, or Undo when the window is too narrow for the field.
        val end   = box.querySelector("#toolbar .navbar-end").getBoundingClientRect()
        val panel = box.querySelector("#toggle-right-panel").getBoundingClientRect()
        check(menu.right <= end.left, s"$theme: the menu of the diagram ends at ${menu.right}, and the controls start at ${end.left}")
        check(end.left - menu.right < 24, s"$theme: the title leaves ${end.left - menu.right} px of free space")
        check(panel.right <= 620, s"$theme: the button of the right panel ends at ${panel.right}")

    // The scene of the 3D view sets a width in px on its canvas. That width kept the canvas box wide when a panel
    // opened, so the scene went under the right panel.
    test(s"$theme: wide content does not make the canvas wider than its place between the panels"):
      withPage(theme, width = 900)(_ =>
        div(
          cls := "gx-panes flex flex-1 min-h-0 relative",
          div(
            cls := "gx-stage relative flex flex-1 min-w-0",
            div(
              cls := "gx-canvas-pane relative flex flex-1 min-w-0",
              div(idAttr := "canvas-container", div(styleAttr := "width: 2000px; height: 100px"))
            )
          ),
          div(styleAttr := "width: 300px; flex: none")
        )
      ): box =>
        val canvas = box.querySelector("#canvas-container").getBoundingClientRect()
        check(canvas.right <= 600.5, s"$theme: the canvas ends at ${canvas.right}, and the panel starts at 600")

    test(s"$theme: the bar of the actions has one line on a very narrow canvas, and stays inside it"):
      withPage(theme, width = 280)(view =>
        div(
          cls := "gx-panes flex flex-1 min-h-0 relative",
          div(
            cls := "gx-stage relative flex flex-1 min-w-0",
            CanvasBars(Val(view), view.state.settings3D, view.state.rendererOption.available)
          )
        )
      ): box =>
        val stage = box.querySelector(".gx-stage").getBoundingClientRect()
        val bar   = box.querySelector("#create-toolbar").getBoundingClientRect()
        val zoom  = box.querySelector("#zoom-toolbar").getBoundingClientRect()
        check((bar.height - zoom.height).abs < 1, s"$theme: the bar of the actions is ${bar.height} px high, and the zoom bar ${zoom.height} px")
        check(bar.left >= stage.left && bar.right <= stage.right, s"$theme: the bar is from ${bar.left} to ${bar.right} in ${stage.left} to ${stage.right}")

    test(s"$theme: the row of an arrow has one arrow, a space before its label, and its name in the column of the nodes"):
      // The styles of the rows are the ones of the left panel.
      withPage(theme, width = 600, source = "digraph { a -> b [label=calls]; c }")(view =>
        div(idAttr := "left-panel", ElementsList(view.state))
      ): box =>
        // Each node starts closed.
        box.querySelector(".el-row .el-closed").asInstanceOf[dom.html.Element].click()
        val row   = box.querySelector(".el-row:has(.el-kind)")
        val label = row.querySelector(".el-id")
        same(label.textContent, "calls", s"$theme: the label in the row")
        // The box of the text of the name only, because the element can also hold the label.
        def textOf(row: dom.Element) =
          val range = dom.document.createRange()
          range.selectNodeContents(row.querySelector(".el-label").firstChild)
          range.getBoundingClientRect()
        val space = label.getBoundingClientRect().left - textOf(row).right
        check(space >= 4, s"$theme: the space is $space px")
        same(row.querySelectorAll(".bi-arrow-right, .bi-arrow-left, .el-mark").length, 1, s"$theme: the pictures in the row")
        check(!"→←".exists(row.querySelector(".el-label").textContent.contains(_)), s"$theme: the name has a second arrow")
        // The marks of the nodes are in one column, also the mark of a node with no arrow.
        val names = box.querySelectorAll(".el-row:has(.el-mark)").toSeq.map(textOf(_).left)
        check(names.size > 1 && names.forall(x => math.abs(x - names.head) <= 1), s"$theme: the names of the nodes start at $names")

    test(s"$theme: a name that is wider than the list does not move the count of a row to the edge"):
      val longName = "a_name_that_is_much_wider_than_the_panel_at_the_left_of_the_canvas"
      withPage(theme, width = 600, source = s"digraph { a -> b; $longName }")(view =>
        div(idAttr := "left-panel", width.px := 260, ElementsList(view.state))
      ): box =>
        val list = box.querySelector("#elements-list .el-contents")
        check(list.scrollWidth > list.clientWidth, s"$theme: the name is not wider than the list")
        val count = dom.document.createRange()
        count.selectNodeContents(box.querySelector(".el-count"))
        val row   = box.querySelector(".el-row:has(.el-count)").asInstanceOf[dom.html.Element]
        val inset = dom.window.getComputedStyle(row).paddingLeft.stripSuffix("px").toDouble
        val gap   = list.getBoundingClientRect().right - count.getBoundingClientRect().right
        check(math.abs(gap - inset) <= 1, s"$theme: the gap is $gap px, and the row starts with $inset px")
        // The end of a row covers the name only when it shows a control.
        val nameRow = box.querySelectorAll(".el-row").toSeq.find(_.textContent.contains(longName)).get.asInstanceOf[dom.html.Element]
        def covers  = dom.window.getComputedStyle(nameRow.querySelector(".el-end")).backgroundColor != "rgba(0, 0, 0, 0)"
        check(!covers, s"$theme: the empty end of the row covers the name")
        nameRow.click()
        check(covers, s"$theme: the name shows under the eye")
