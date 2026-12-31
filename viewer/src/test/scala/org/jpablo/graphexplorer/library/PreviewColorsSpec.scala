package org.jpablo.graphexplorer.library

import com.raquo.laminar.api.L.*
import munit.FunSuite
import org.jpablo.graphexplorer.board.{BoardView, BrowserBoardStore}
import org.jpablo.graphexplorer.gxcore.model.{Board, BoardItem}
import org.jpablo.graphexplorer.router.Router
import org.jpablo.graphexplorer.viewer.backends.DefaultDiagramLanguages
import org.jpablo.graphexplorer.viewer.components.RouterCommands
import org.jpablo.graphexplorer.viewer.components.svgCanvas.DiagramColors
import org.jpablo.graphexplorer.viewer.state.ViewerSettings
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, TimerHelpers}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js

/** The colors of the previews on a dark theme: the cards and the rows of the library, the cards of the examples, and
  * the items of a board. Requested on 2026-12-28: "Previews on cards and boards get dark colors, in all dark themes".
  *
  * The rules:
  *   - On a dark theme, a preview has the colors that the canvas of the editor gives the diagram ([[DiagramColors]]):
  *     white becomes the paper of the theme, and black becomes the ink of the theme.
  *   - A change of the theme changes the previews that are on the page.
  *   - With the setting "Adapt diagram colors to dark themes" off, a preview keeps the colors of its source, as the
  *     canvas does.
  *   - On a light theme, a preview keeps the colors of its source.
  *
  * The test page has no stylesheet of the app, so the test sets the CSS variables of the theme on the document.
  */
class PreviewColorsSpec extends FunSuite with TestHelpers with TimerHelpers with LoggedChecks:

  def checkPrefix = "PreviewColorsSpec"

  override def munitFixtures = List(mockStorageFixture())

  private val root = dom.document.documentElement.asInstanceOf[dom.html.Element]

  private def setTheme(name: String, paper: String, ink: String): Unit =
    root.style.setProperty("--color-base-100", paper)
    root.style.setProperty("--color-base-content", ink)
    root.style.setProperty("--gx-canvas-bg", paper)
    root.setAttribute("data-theme", name)

  private def darkTheme(): Unit  = setTheme("test-dark", "#1d232a", "#ecf9ff")
  private def nightTheme(): Unit = setTheme("test-night", "#0f172a", "#c8cad0")
  private def lightTheme(): Unit = setTheme("test-light", "#ffffff", "#1f2937")

  override def afterEach(context: AfterEach): Unit =
    List("--color-base-100", "--color-base-content", "--gx-canvas-bg").foreach(root.style.removeProperty)
    root.removeAttribute("data-theme")

  private val dot     = "digraph G {\n  a -> b // preview colors\n}"
  private val mermaid = "flowchart LR\n  A[Start] --> B[End]\n"

  /** The paper of a preview: the fill of the page of a Graphviz drawing, or the fill of the sheet of a Mermaid
    * drawing. `None` when the box has no such drawing yet.
    */
  private def paperOf(box: dom.Element): Option[String] =
    Option(box.querySelector("svg g.graph > polygon"))
      .orElse(Option(box.querySelector("svg rect.gx-sheet")))
      .map(_.getAttribute("fill"))

  /** The paper of each element of the page that `selector` finds. */
  private def papers(page: dom.Element, selector: String): Seq[Option[String]] =
    page.querySelectorAll(selector).toSeq.map(paperOf)

  /** Wait until each of the `count` previews of `selector` has a drawing with the paper `paper`. */
  private def waitForPaper(page: dom.Element, selector: String, count: Int, paper: String, why: String): Future[Unit] =
    waitFor(s"[$checkPrefix] $why: $count previews in $selector with the paper $paper, and not ${papers(page, selector)}", 8000):
      val found = papers(page, selector)
      found.size == count && found.forall(_.exists(p => DiagramColors.resolve(p).map(_.css).contains(paper)))

  /** Mount `content` in the page, run `body`, and remove it. */
  private def mounted(content: => HtmlElement)(body: dom.Element => Future[Unit]): Future[Unit] =
    val box = dom.document.createElement("div")
    dom.document.body.appendChild(box)
    val view = render(box, content)
    body(box).transform: outcome =>
      view.unmount()
      box.remove()
      outcome

  private def library(settings: Var[ViewerSettings])(body: dom.Element => Future[Unit]): Future[Unit] =
    withGraphvizAsync: graphviz =>
      val router = Router()
      mounted(libraryBody(graphviz, router, RouterCommands(router), settings))(body)

  /** The themes and the setting, on a page with `count` previews in `selector`. */
  private def followsThemeAndSetting(settings: Var[ViewerSettings], selector: String, count: Int): Future[Unit] =
    darkTheme()
    library(settings): page =>
      for
        _ <- waitForPaper(page, selector, count, "#1d232a", "a dark theme")
        _ = nightTheme()
        _ <- waitForPaper(page, selector, count, "#0f172a", "a second dark theme")
        _ = settings.update(_.copy(diagramDarkColors = false))
        _ <- waitForPaper(page, selector, count, "#ffffff", "the setting is off")
        _ = settings.update(_.copy(diagramDarkColors = true))
        _ <- waitForPaper(page, selector, count, "#0f172a", "the setting is on again")
        _ = lightTheme()
        _ <- waitForPaper(page, selector, count, "#ffffff", "a light theme")
      yield ()

  /** Make a library with one DOT diagram and one Mermaid diagram, and give the number of diagrams. The library starts
    * empty: a preview draws only when it comes in the view, so the diagrams of earlier tests must not fill the page.
    */
  private def addDiagrams(): Int =
    LibraryFixture.clear()
    Library.createDiagram("Orders", dot)
    Library.createDiagram("Login flow", mermaid)
    Library.indexNow().diagrams.size

  test("the cards of the library follow a dark theme and the setting"):
    val count = addDiagrams()
    followsThemeAndSetting(Var(ViewerSettings()), ".project-card figure", count)

  test("the rows of the library follow a dark theme and the setting"):
    val count = addDiagrams()
    followsThemeAndSetting(Var(ViewerSettings(libraryListMode = true)), ".row-thumb", count)

  test("the cards of the examples follow a dark theme and the setting"):
    // The test page has no example files, so each read of an example gets the same source.
    val window    = js.Dynamic.global.window
    val realFetch = window.fetch
    val fake: js.Function2[js.Any, js.UndefOr[js.Any], js.Promise[js.Any]] =
      (_, _) => js.Promise.resolve[js.Any](js.Dynamic.newInstance(js.Dynamic.global.Response)(dot))
    window.fetch = fake
    // The layout type with the fewest examples, so all of its cards are in the view.
    val (oneType, count) = ExampleFacets
      .layoutTypes(None)
      .map(label => label -> ExampleFacets.ofEngine(None).map(_._2).filter(_.layoutType == label))
      .collect { case (label, examples) if examples.forall(_.layout.isEmpty) => label -> examples.size }
      .minBy(_._2)
    followsThemeAndSetting(
      Var(ViewerSettings(libraryTab = Some("Examples"), examplesLayoutType = Some(oneType))),
      ".example-card figure",
      count
    ).transform: outcome =>
      window.fetch = realFetch
      outcome

  /** A board with a DOT item and a Mermaid item. */
  private def board(body: dom.Element => Future[Unit]): Future[Unit] =
    val orders = Library.createDiagram("Orders", dot)
    val flow   = Library.createDiagram("Login flow", mermaid)
    val id     = BrowserBoards.create("Test board").fold(message => fail(message), identity)
    val items  = Vector(
      BoardItem("orders", BrowserBoards.locationOf(orders), 0, 0),
      BoardItem("flow", BrowserBoards.locationOf(flow), 400, 0)
    )
    assertEquals(BrowserBoards.write(id, Board(items)), None)
    withGraphvizAsync: graphviz =>
      val store = BrowserBoardStore(id, DefaultDiagramLanguages(graphviz))
      mounted(BoardView(store, graphviz, Router(), EventBus[String]()))(body)

  test("the items of a board follow a dark theme"):
    darkTheme()
    board: page =>
      for
        _ <- waitForPaper(page, ".board-item-body", 2, "#1d232a", "a dark theme")
        _ = nightTheme()
        _ <- waitForPaper(page, ".board-item-body", 2, "#0f172a", "a second dark theme")
        _ = lightTheme()
        _ <- waitForPaper(page, ".board-item-body", 2, "#ffffff", "a light theme")
      yield ()

  test("the items of a board keep the colors of the source when the setting is off"):
    darkTheme()
    // A board reads the settings from the storage when it opens.
    Library.loadViewerSettings().update(_.copy(diagramDarkColors = false))
    board: page =>
      waitForPaper(page, ".board-item-body", 2, "#ffffff", "the setting is off")
