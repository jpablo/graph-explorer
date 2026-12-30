package org.jpablo.graphexplorer.library

import com.raquo.laminar.api.L.*
import munit.FunSuite
import org.jpablo.graphexplorer.router.Router
import org.jpablo.graphexplorer.viewer.components.{daisyThemes, RouterCommands}
import org.jpablo.graphexplorer.viewer.state.ViewerSettings
import org.jpablo.graphexplorer.viewer.utils.{AppStyles, TestHelpers, TimerHelpers}
import org.jpablo.graphexplorer.viewer.widgets.MenuEntry.MenuOption
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The layers of the home page: the settings menu, the bar of the list, and the cards.
  *
  * In the themes `islands` and `islands-dark`, the bar of the list stays at the top of the list and has a z-index. That
  * bar covered the settings menu, so a click on "Preferences…" went to the bar. Found on 2026-12-29.
  *
  * The rules, in each theme:
  *   - Each entry of the open settings menu gets the click at its center.
  *   - After a scroll of the list, no card covers the bar of the list. Only a theme with its own scroll area has this
  *     bar.
  *
  * The test renders the title bar and `libraryBody`, not the whole page (see [[LibraryViewSpec]]).
  */
class LibraryMenuSpec extends FunSuite with TestHelpers with TimerHelpers with LoggedChecks:

  def checkPrefix = "LibraryMenuSpec"

  override def munitFixtures = List(mockStorageFixture())

  private val entries = Seq("Preferences…", "About Graph Explorer", "Source on GitHub")

  /** The home page in the full window, with four diagrams. */
  private def withPage(theme: String)(body: dom.html.Element => Future[Unit]): Future[Unit] =
    val diagrams = (1 to 4).map(n => BrowserLibrary.createDiagram(s"Menu $n", s"digraph G { a -> b$n }"))
    withGraphvizAsync: graphviz =>
      AppStyles.withTheme(Some(theme)):
        val box = dom.document.createElement("div").asInstanceOf[dom.html.Element]
        box.style.cssText = "position: fixed; inset: 0; overflow: auto"
        dom.document.body.appendChild(box)
        val router = Router()
        val menu   = Signal.fromValue(entries.map(name => MenuOption(name, () => (), None, None)))
        val root = render(
          box,
          div(
            idAttr := "projects-view",
            libraryNavbar(menu),
            libraryBody(graphviz, router, RouterCommands(router), Var(ViewerSettings()))
          )
        )
        waitFor("a drawing in a card")(box.querySelector(".project-card figure svg") != null)
          .flatMap(_ => body(box))
          .transform: outcome =>
            root.unmount()
            box.remove()
            outcome
    .transform: outcome =>
      diagrams.foreach(BrowserLibrary.deleteDiagram)
      outcome

  /** The element that gets a click at the center of `element`. */
  private def hitAtCenter(element: dom.Element): dom.Element =
    val r = element.getBoundingClientRect()
    dom.document.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2)

  private def describe(element: dom.Element): String =
    if element == null then "nothing" else s"<${element.tagName.toLowerCase} class='${element.getAttribute("class")}'>"

  for theme <- daisyThemes do
    test(s"$theme: the settings menu of the library is above the list"):
      withPage(theme): page =>
        page.querySelector("[aria-label='Settings']").asInstanceOf[dom.html.Element].focus()
        def shown = page.querySelectorAll("#projects-view > .navbar a").toSeq.filter(_.getBoundingClientRect().height > 0)
        waitFor("the settings menu is open")(shown.size == entries.size).flatMap: _ =>
          // The menu has an animation at its open.
          after(300):
            shown.foreach: entry =>
              val hit = hitAtCenter(entry)
              check(
                hit != null && entry.contains(hit),
                s"$theme: a click on '${entry.textContent.trim}' goes to ${describe(hit)}"
              )

  for theme <- Seq("islands", "islands-dark") do
    test(s"$theme: no card covers the bar of the list after a scroll"):
      withPage(theme): page =>
        val list = page.querySelector("#projects-body").asInstanceOf[dom.html.Element]
        val bar  = list.querySelector(":scope > .navbar").asInstanceOf[dom.html.Element]
        // A low list, so that four cards are more than its height.
        list.style.setProperty("flex", "none")
        list.style.height = "180px"
        list.scrollTop = 120
        after(50):
          check(list.scrollTop > 0, "precondition: the list did not scroll")
          val r = bar.getBoundingClientRect()
          for
            x <- Iterator.iterate(r.left + 10)(_ + 40).takeWhile(_ < r.right).toSeq
            y <- Iterator.iterate(r.top + 4)(_ + 12).takeWhile(_ < r.bottom).toSeq
          do
            val hit = dom.document.elementFromPoint(x, y)
            check(hit != null && bar.contains(hit), s"$theme: at ($x, $y), ${describe(hit)} covers the bar of the list")
