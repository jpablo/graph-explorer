package org.jpablo.graphexplorer.library

import com.raquo.laminar.api.L.render
import munit.FunSuite
import org.jpablo.graphexplorer.gxcore.model.{Board, BoardItem}
import org.jpablo.graphexplorer.router.Router
import org.jpablo.graphexplorer.viewer.components.RouterCommands
import org.jpablo.graphexplorer.viewer.state.ViewerSettings
import org.jpablo.graphexplorer.viewer.utils.{AppStyles, TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The look of the library page, with the styles of the app. The pictures of the desktop app showed each of these
  * faults on 2026-12-31.
  */
class LibraryLookSpec extends FunSuite, TestHelpers, LoggedChecks:

  def checkPrefix = "LibraryLookSpec"

  override def munitFixtures = List(mockStorageFixture())

  /** Show the library page in a window of 1000 by 900 with the theme `theme`. */
  private def withPage(theme: String)(body: dom.html.Element => Future[Unit]): Future[Unit] =
    AppStyles.withTheme(Some(theme)):
      val box = dom.document.createElement("div").asInstanceOf[dom.html.Element]
      // The styles of the page are under this id.
      box.id = "projects-view"
      box.setAttribute("style", "position: fixed; left: 0; top: 0; width: 1000px; height: 900px; overflow: auto; z-index: 9999")
      dom.document.body.appendChild(box)
      withGraphvizAsync: graphviz =>
        val router = Router()
        val root   = render(box, libraryBody(graphviz, router, RouterCommands(router), com.raquo.laminar.api.L.Var(ViewerSettings())))
        body(box).transform: outcome =>
          root.unmount()
          box.remove()
          outcome

  private def settled(what: String)(condition: => Boolean): Future[Unit] =
    Waits.settle(condition, timeoutMs = 8000).map(_ => check(condition, what))

  private def style(e: dom.Element, name: String): String = dom.window.getComputedStyle(e).getPropertyValue(name)

  test("the date stays under a short name when the card next to it has a name of two lines"):
    LibraryFixture.clear()
    Library.createDiagram("Short", "digraph { a }")
    Library.createDiagram("A name that is so long that it needs two lines on a card of the library page", "digraph { a }")
    withPage("islands"): page =>
      def cards = page.querySelectorAll(".project-card").toSeq
      def gap(card: dom.Element): Double =
        card.querySelector(".library-detail").getBoundingClientRect().top - card.querySelector(".card-title").getBoundingClientRect().bottom
      settled("the page does not show two cards")(cards.size == 2).map: _ =>
        val gaps = cards.map(gap)
        check(cards.map(_.getBoundingClientRect().top).distinct.size == 1, "precondition: the two cards are not in one line")
        check(cards.map(_.querySelector(".card-title").getBoundingClientRect().height).distinct.size == 2, "precondition: no name has two lines")
        check((gaps.max - gaps.min).abs < 3, s"the distances from the name to the date are $gaps")

  test("the picture of a board keeps the colors and the lines of its drawings in a dark theme"):
    LibraryFixture.clear()
    val login = Library.createDiagram("Login", "sequenceDiagram\n  Browser->>API: GET /login\n  Note over API: checks the password")
    val board = BrowserBoards.create("Plan").fold(cause => throw AssertionError(cause), identity)
    BrowserBoards.write(board, Board(Vector(BoardItem("login", BrowserBoards.locationOf(login), 0, 0))))
    withPage("islands-dark"): page =>
      // Before the Mermaid library loads, the item has a drawing with no sheet.
      def drawing = page.querySelectorAll(".board-preview svg[data-gx-dark]").toSeq.find(_.querySelector("rect.gx-sheet") != null)
      settled("the picture of the board has no dark drawing")(drawing.isDefined).map: _ =>
        val sheet = drawing.get.querySelector("rect.gx-sheet")
        check(style(sheet, "fill") != "rgb(255, 255, 255)", "the sheet of the Mermaid drawing is white")
        val boxes = drawing.get.querySelectorAll("rect").toSeq.filterNot(_ eq sheet)
        check(boxes.nonEmpty, "precondition: the drawing has no boxes")
        check(boxes.forall(style(_, "vector-effect") == "none"), "the boxes of the drawing have lines that do not get smaller")
        val edge = page.querySelector(".board-preview-edge")
        check(style(edge, "vector-effect") == "non-scaling-stroke", "the edge of an item gets thinner with the picture")

  // The canvas of `workbench` is light paper, and the text of the theme is light.
  test("the edges of the board picture show on the paper of the workbench theme"):
    LibraryFixture.clear()
    val board = BrowserBoards.create("Plan").fold(cause => throw AssertionError(cause), identity)
    val login = Library.createDiagram("Login", "digraph { a }")
    BrowserBoards.write(board, Board(Vector(BoardItem("login", BrowserBoards.locationOf(login), 0, 0))))
    withPage("workbench"): page =>
      settled("the board has no picture")(page.querySelector(".board-preview-edge") != null).map: _ =>
        val probe = dom.document.createElement("div")
        probe.setAttribute("style", "color: color-mix(in oklab, #2b2a26 28%, transparent)")
        page.appendChild(probe)
        val edge = style(page.querySelector(".board-preview-edge"), "stroke")
        check(edge == style(probe, "color"), s"the color of the edge is $edge")
