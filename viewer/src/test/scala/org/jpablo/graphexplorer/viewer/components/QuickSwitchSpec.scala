package org.jpablo.graphexplorer.viewer.components

import com.raquo.laminar.api.L.render
import munit.FunSuite
import org.jpablo.graphexplorer.library.{Library, LoggedChecks}
import org.jpablo.graphexplorer.router.{Route, Router}
import org.jpablo.graphexplorer.viewer.models.DiagramId
import org.jpablo.graphexplorer.viewer.utils.{Menus, TestHelpers}
import org.jpablo.graphexplorer.viewer.utils.KeyEvents.{keyDown, keyUp}
import org.jpablo.graphexplorer.viewer.utils.Waits.{after, settle}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The quick switch: hold Ctrl, press Tab to move the highlight, and release Ctrl to open the diagram. */
class QuickSwitchSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "QuickSwitchSpec"

  override def munitFixtures = List(mockStorageFixture())

  // ------------------------------------------------------------ the highlight (pure)

  private def card(id: String, isOpen: Boolean = false) = DiagramChoice(Place.InLibrary(DiagramId(id)), id, isOpen)

  private val cards = Vector(card("open", isOpen = true), card("before"), card("old"))

  private def start(cards: Vector[DiagramChoice], back: Boolean = false) = QuickSwitch.start(cards, back).map(_.chosen.name)

  test("the highlight starts on the diagram of before, and with Shift on the last one"):
    same(start(cards), Some("before"), "the start")
    same(start(cards, back = true), Some("old"), "the start with Shift")

  test("with no open diagram, as in the library page, the highlight starts on the last visit"):
    same(start(cards.tail), Some("before"), "the start")

  test("with no different diagram, there is no switch"):
    same(start(cards.take(1)), None, "only the open diagram")
    same(start(Vector.empty), None, "no diagram")

  test("the cards are a ring"):
    val first = QuickSwitch.start(cards, back = false)
    same((0 to 3).map(n => first.map(_.move(n).chosen.name)), Seq("before", "old", "open", "before").map(Some(_)), "forward")
    same((0 to 3).map(n => first.map(_.move(-n).chosen.name)), Seq("before", "open", "old", "before").map(Some(_)), "back")

  // ------------------------------------------------------------ the keys

  private final class Page(val router: Router, val a: DiagramId, val b: DiagramId, val c: DiagramId, box: dom.Element):

    def row: Option[dom.Element] = Option(box.querySelector(".gx-quick-switch"))

    def cards: Seq[dom.html.Element] =
      box.querySelectorAll(".gx-quick-switch [role=option]").toSeq.collect { case card: dom.html.Element => card }

    def names: Seq[String] = cards.map(Menus.labelOf)

    def highlighted: Seq[String] = cards.filter(_.getAttribute("aria-selected") == "true").map(Menus.labelOf)

    def press(key: String, shift: Boolean = false, repeat: Boolean = false): dom.KeyboardEvent =
      val event = keyDown(key, ctrl = true, shift = shift, repeat = repeat)
      dom.document.body.dispatchEvent(event)
      event

    def release(): Unit = dom.document.body.dispatchEvent(keyUp("Control"))

    def route: Route = router.currentRouteNow

    def shown: Future[Unit] = settle(row.isDefined).map(_ => check(row.isDefined, "the row does not show"))

  /** The person opened C, the example, B and then A. The library also has D. */
  private def withPage(body: Page => Future[Unit]): Future[Unit] =
    val startHref    = dom.window.location.href
    val Seq(a, b, c) = Seq("Alpha", "Bravo", "Charlie").map(name => Library.createDiagram(name, "digraph G { a -> b; }"))
    Library.createDiagram("Delta", "digraph G { d -> e; }")
    withGraphvizAsync: graphviz =>
      val router = Router()
      for id <- Seq(c, b, a) do router.navigateTo(Route.Diagram(id.value))
      val box = dom.document.createElement("div")
      dom.document.body.appendChild(box)
      val root = render(box, QuickSwitchRow(graphviz, RouterCommands(router)))
      Future
        .unit
        .flatMap(_ => body(Page(router, a, b, c, box)))
        .transform: outcome =>
          root.unmount()
          box.remove()
          dom.window.history.replaceState(null, "", startHref)
          outcome

  test("one fast press goes to the diagram of before, and the next one goes back, with no row on the screen"):
    withPage: page =>
      check(page.press("Tab").defaultPrevented, "the browser also got the key")
      page.release()
      same(page.route, Route.Diagram(page.b.value), "the first press")
      page.press("Tab")
      page.release()
      same(page.route, Route.Diagram(page.a.value), "the second press")
      after(QuickSwitch.showAfterMs + 80).map(_ => check(page.row.isEmpty, "the row shows after the release"))

  test("the row has the open diagram, then the recent ones, then the other ones of the library"):
    withPage: page =>
      page.press("Tab")
      check(page.row.isEmpty, "the row shows at once, so a fast press gives a flash")
      page.shown.map: _ =>
        same(page.names.take(3), Seq("Alpha", "Bravo", "Charlie"), "the cards of the visits")
        // A view of a different spec can still write its diagram to the library of this test.
        check(page.names.drop(3).contains("Delta"), s"the other diagrams of the library: ${page.names}")
        same(page.highlighted, Seq("Bravo"), "the highlight at the start")
        page.press("Tab")
        same(page.highlighted, Seq("Charlie"), "the highlight after Tab")
        page.press("Tab", repeat = true)
        same(page.highlighted, Seq("Charlie"), "a held Tab moved the highlight")
        page.press("Tab", shift = true)
        page.press("ArrowLeft")
        same(page.highlighted, Seq("Alpha"), "the highlight after Shift+Tab and the left arrow")
        page.press("ArrowRight")
        page.press("ArrowRight")
        same(page.route, Route.Diagram(page.a.value), "a move of the highlight opened a diagram")
        page.release()
        same(page.route, Route.Diagram(page.c.value), "the release of Ctrl")
        check(page.row.isEmpty, "the row stays after the release")

  test("an example that the person opened is in the row"):
    withPage: page =>
      page.router.navigateTo(Route.Example("finite-state-machine"))
      page.router.navigateTo(Route.Diagram(page.a.value))
      page.press("Tab")
      page.release()
      same(page.route, Route.Example("finite-state-machine"), "the diagram of before")
      Future.unit

  test("from the library page, one press goes to the last diagram"):
    withPage: page =>
      page.router.navigateTo(Route.Home)
      page.press("Tab")
      page.release()
      same(page.route, Route.Diagram(page.a.value), "the last diagram")
      Future.unit

  test("Ctrl+` is the key for a browser, because a browser keeps Ctrl+Tab"):
    withPage: page =>
      page.press("`")
      page.release()
      same(page.route, Route.Diagram(page.b.value), "the diagram of before")
      Future.unit

  test("Escape, and a switch to a different window, close the row and open nothing"):
    withPage: page =>
      page.press("Tab")
      page.shown
        .flatMap: _ =>
          page.press("Escape")
          check(page.row.isEmpty, "Escape does not close the row")
          page.release()
          page.press("Tab")
          page.shown
        .map: _ =>
          dom.window.dispatchEvent(dom.Event("blur"))
          check(page.row.isEmpty, "the row stays when the window loses the focus")
          page.release()
          same(page.route, Route.Diagram(page.a.value), "the open diagram")

  test("a press of the mouse on a card opens its diagram"):
    withPage: page =>
      page.press("Tab")
      page.shown.map: _ =>
        val init = new dom.MouseEventInit {}
        init.bubbles = true
        init.cancelable = true
        page.cards.find(Menus.labelOf(_) == "Charlie").foreach(_.dispatchEvent(dom.MouseEvent("mousedown", init)))
        same(page.route, Route.Diagram(page.c.value), "the diagram of the card")
        check(page.row.isEmpty, "the row stays after the press")
        page.release()
        same(page.route, Route.Diagram(page.c.value), "the release after the press")

  test("a diagram that the person deleted is not in the row"):
    withPage: page =>
      Library.deleteDiagram(page.b)
      page.press("Tab")
      page.release()
      same(page.route, Route.Diagram(page.c.value), "the diagram before the deleted one")
      Future.unit

  test("while a dialog is open, the key belongs to the dialog"):
    withPage: page =>
      val dialog = dom.document.createElement("dialog")
      dialog.setAttribute("open", "")
      dom.document.body.appendChild(dialog)
      val event = page.press("Tab")
      page.release()
      dialog.remove()
      check(!event.defaultPrevented, "the switch took the key from the dialog")
      same(page.route, Route.Diagram(page.a.value), "the open diagram")
      Future.unit

  test("the command window has the command, and it goes to the diagram of before"):
    withPage: page =>
      RouterCommands(page.router).previousDiagram.execute()
      same(page.route, Route.Diagram(page.b.value), "the diagram of before")
      Future.unit
