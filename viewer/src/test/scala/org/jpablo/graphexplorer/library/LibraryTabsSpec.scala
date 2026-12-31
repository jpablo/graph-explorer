package org.jpablo.graphexplorer.library

import com.raquo.laminar.api.L.*
import munit.FunSuite
import org.jpablo.graphexplorer.router.Router
import org.jpablo.graphexplorer.viewer.backends.graphviz.DotExamples
import org.jpablo.graphexplorer.viewer.components.RouterCommands
import org.jpablo.graphexplorer.viewer.state.ViewerSettings
import org.jpablo.graphexplorer.viewer.utils.TestHelpers
import org.scalajs.dom
import upickle.default.{read, write}

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.{Future, Promise}
import scala.scalajs.js

/** The home page has two tabs: "Library" (the diagrams and the boards of the user) and "Examples" (the examples of
  * the app). Requested on 2026-12-02: "let's make Library a tab, and Examples a new tab".
  *
  * The rules:
  *   - The tab strip is a `role="tablist"` with one `role="tab"` for each tab. The selected tab has
  *     `aria-selected="true"`.
  *   - The Library tab is the default. It shows the grid of the diagrams (`#projects-grid`) and the boards. It does not
  *     show the grid of the examples (`#examples-grid`). A library with no diagram and no board shows how to start, and
  *     then the boards do not show.
  *   - The Examples tab shows the grid of the examples, with one card for each example but the two empty graphs. It
  *     does not show the grid of the diagrams or the boards.
  *   - The settings keep the selected tab (`ViewerSettings.libraryTab`), so the page opens on the last tab. Settings
  *     from before this field read as the Library tab.
  *
  * The test renders `libraryBody`, the part of the home page under the top navbar. The whole page has the About dialog,
  * and the test build links a `BuildInfo` with no build time (see LibraryViewSpec).
  */
class LibraryTabsSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "LibraryTabsSpec"

  override def munitFixtures = List(mockStorageFixture())

  private def after(ms: Int): Future[Unit] =
    val p = Promise[Unit]()
    js.timers.setTimeout(ms.toDouble)(p.success(()))
    p.future

  private def tabs(box: dom.Element): Seq[dom.html.Element] =
    box.querySelectorAll("[role='tablist'] [role='tab']").toSeq.collect { case e: dom.html.Element => e }

  private def tab(box: dom.Element, name: String): dom.html.Element =
    tabs(box).find(_.textContent.trim == name).getOrElse(throw AssertionError(s"[$checkPrefix] no tab '$name'"))

  private def selected(box: dom.Element, name: String): Boolean =
    tab(box, name).getAttribute("aria-selected") == "true"

  private def has(box: dom.Element, selector: String): Boolean = box.querySelector(selector) != null

  /** The number of examples that the Examples tab shows: all but the two empty graphs. */
  private val shownExamples =
    DotExamples.examples.values.count(e => e.path != DotExamples.emptyGraph.path && e.path != DotExamples.emptyMermaidGraph.path)

  /** Render `libraryBody` with `settings`, run `body`, and remove the page. */
  private def withBody(settings: Var[ViewerSettings])(body: dom.html.Element => Future[Unit]): Future[Unit] =
    val box = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    dom.document.body.appendChild(box)
    withGraphvizAsync: graphviz =>
      val router = Router()
      val root   = render(box, libraryBody(graphviz, router, RouterCommands(router), settings))
      after(100)
        .flatMap(_ => body(box))
        .transform: outcome =>
          root.unmount()
          box.remove()
          outcome

  test("the home page has a Library tab and an Examples tab, and the Library tab is the default"):
    BrowserLibrary.createDiagram("First", "digraph { a -> b }")
    withBody(Var(ViewerSettings())): box =>
      val names = tabs(box).map(_.textContent.trim)
      check(names == Seq("Library", "Examples"), s"the tabs are $names, not Library and Examples")
      check(selected(box, "Library"), "the Library tab is not selected at the start")
      check(!selected(box, "Examples"), "the Examples tab is selected at the start")
      check(has(box, "#projects-grid"), "the Library tab does not show the grid of the diagrams")
      check(box.textContent.contains("Boards"), "the Library tab does not show the boards")
      check(!has(box, "#examples-grid"), "the Library tab shows the grid of the examples")
      Future.unit

  test("an empty library shows how to start, and a diagram or a search changes the page"):
    LibraryFixture.clear()
    withBody(Var(ViewerSettings())): box =>
      check(has(box, "#library-first-start"), "an empty library does not show how to start")
      check(!has(box, "input[type=search]"), "an empty library has a search box")
      check(!box.textContent.contains("Boards"), "an empty library shows the boards")
      BrowserLibrary.createDiagram("First", "digraph { a -> b }")
      after(50).flatMap: _ =>
        check(!has(box, "#library-first-start"), "a library with a diagram still shows the first start")
        check(has(box, "#projects-grid .project-card"), "the new diagram has no card")
        val search = box.querySelector("input[type=search]").asInstanceOf[dom.html.Input]
        search.value = "zebra"
        search.dispatchEvent(new dom.Event("input", new dom.EventInit { bubbles = true }))
        after(400).flatMap: _ =>
          val text = Option(box.querySelector("#library-nothing-found")).map(_.textContent).getOrElse("")
          check(text.contains("zebra"), s"a search that finds nothing shows '$text'")
          box.querySelector("#library-nothing-found button").asInstanceOf[dom.html.Button].click()
          after(50).map: _ =>
            check(search.value.isEmpty, "Clear the search keeps the text in the search box")
            check(has(box, "#projects-grid .project-card"), "Clear the search does not show the list again")

  test("a click on the Examples tab shows the examples, and not the diagrams or the boards"):
    withBody(Var(ViewerSettings())): box =>
      tab(box, "Examples").click()
      after(50).map: _ =>
        check(selected(box, "Examples"), "the Examples tab is not selected after a click")
        check(!selected(box, "Library"), "the Library tab is still selected after a click on Examples")
        check(has(box, "#examples-grid"), "the Examples tab does not show the grid of the examples")
        val cards = box.querySelectorAll("#examples-grid .example-card").length
        check(cards == shownExamples, s"the Examples tab shows $cards examples, not $shownExamples")
        check(!has(box, "#projects-grid"), "the Examples tab shows the grid of the diagrams")
        check(!box.textContent.contains("Boards"), "the Examples tab shows the boards")

  test("a click on the Library tab goes back to the diagrams"):
    withBody(Var(ViewerSettings())): box =>
      tab(box, "Examples").click()
      after(50).flatMap: _ =>
        tab(box, "Library").click()
        after(50).map: _ =>
          check(selected(box, "Library"), "the Library tab is not selected after a click")
          check(has(box, "#projects-grid"), "the Library tab does not show the grid of the diagrams")
          check(!has(box, "#examples-grid"), "the Library tab shows the grid of the examples")

  test("the settings keep the selected tab, and the page opens on it"):
    val settings = Var(ViewerSettings())
    withBody(settings): box =>
      tab(box, "Examples").click()
      after(50).map: _ =>
        val stored = settings.now().libraryTab
        check(stored.contains("Examples"), s"the settings keep the tab $stored, not Examples")
    .flatMap: _ =>
      withBody(Var(read[ViewerSettings](write(settings.now())))): box =>
        check(selected(box, "Examples"), "the page does not open on the Examples tab of the settings")
        check(has(box, "#examples-grid"), "the page that opens on the Examples tab does not show the examples")
        Future.unit

  test("settings from before the tabs read as the Library tab"):
    val old = read[ViewerSettings]("""{"currentTheme":"signal","libraryListMode":true}""")
    check(old.libraryTab.isEmpty, s"the old settings read with the tab ${old.libraryTab}")
    check(old.libraryListMode, "the old settings lost the list mode")
