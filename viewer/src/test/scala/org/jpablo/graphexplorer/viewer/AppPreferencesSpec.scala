package org.jpablo.graphexplorer.viewer

import com.raquo.laminar.api.L.*
import munit.FunSuite
import org.jpablo.graphexplorer.gxcore.model.{Board, BoardItem}
import org.jpablo.graphexplorer.library.{BrowserBoards, Library, LoggedChecks}
import org.jpablo.graphexplorer.router.{Route, Router}
import org.jpablo.graphexplorer.viewer.backends.mermaid.MermaidBackend
import org.jpablo.graphexplorer.viewer.components.RouterCommands
import org.jpablo.graphexplorer.viewer.logging.Level
import org.jpablo.graphexplorer.viewer.models.ClientSize
import org.jpablo.graphexplorer.viewer.utils.{AppMenu, KeyEvents, Platform, TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** Preferences opens on each page of the app, with the key and with "Settings…" of the app menu.
  *
  * The test renders the real pages (`AppRoutes`) with a web library. A page with no diagram changes the stored settings.
  */
class AppPreferencesSpec extends FunSuite, TestHelpers, LoggedChecks:

  def checkPrefix = "AppPreferencesSpec"

  override def munitFixtures = List(mockStorageFixture())

  private final class App(val box: dom.html.Element, val router: Router):
    def find(selector: String): Option[dom.html.Element] =
      Option(box.querySelector(selector)).collect { case e: dom.html.Element => e }

    def window: Option[dom.html.Element] = find("dialog[open] .gx-preferences")
    def windows: Int                     = box.querySelectorAll(".gx-preferences").length
    def close(): Unit                    = find(".gx-preferences-close").foreach(_.click())

    def pressKey(): Unit =
      dom.document.body.dispatchEvent(KeyEvents.keyDown(",", meta = Platform.isMac, ctrl = !Platform.isMac)): Unit

    /** Go to `route`, and wait for the element `ready` of its page. */
    def show(route: Route, ready: String): Future[Unit] =
      router.navigateTo(route)
      // The element can be a drawing, which is not an `html.Element`.
      def isReady = box.querySelector(ready) != null
      Waits.settle(isReady, timeoutMs = 10000).map(_ => check(isReady, s"precondition: $route shows no $ready"))

  private def withApp(body: App => Future[Unit]): Future[Unit] =
    val startHref = dom.window.location.href
    withGraphvizAsync: graphviz =>
      val router = Router()
      val services = AppServices(
        graphviz = graphviz,
        router = router,
        routerCmds = RouterCommands(router, _ => ()),
        errors = EventBus[String](),
        infos = EventBus[String](),
        viewerSettings = Library.loadViewerSettings(),
        setTheme = _ => (),
        clipboardWrite = _ => (),
        clipboardRead = () => Future.successful(""),
        clientSize = ClientSize.Normal,
        logLevel = Level.None
      )
      val box = dom.document.createElement("div").asInstanceOf[dom.html.Element]
      box.style.width = "1200px"
      box.style.height = "600px"
      dom.document.body.appendChild(box)
      val root = render(box, AppRoutes(services))
      body(App(box, router)).transform: outcome =>
        root.unmount()
        box.remove()
        dom.window.history.replaceState(null, "", startHref)
        outcome

  /** A board with one Mermaid item. */
  private def makeBoard(): String =
    val flow = Library.createDiagram("Login flow", "flowchart LR\n  A[Start] --> B[End]\n")
    val id   = BrowserBoards.create("Test board").fold(message => fail(message), identity)
    assertEquals(BrowserBoards.write(id, Board(Vector(BoardItem("flow", BrowserBoards.locationOf(flow), 0, 0)))), None)
    id

  test("the key and the item of the app menu open one Preferences window on each page"):
    val board   = makeBoard()
    val diagram = Library.createDiagram("Diagram", "digraph { a -> b }")
    val pages = Seq(
      (Route.Home, "#projects-view"),
      (Route.Diagram(diagram.value), "#toolbar"),
      (Route.Board(board), "#board-view"),
      (Route.Board("no-such-board"), ".gx-missing-page"),
      (Route.Example("no-such-example"), ".gx-missing-page"),
      (Route.File("no-such-session"), ".gx-missing-page")
    )
    withApp: app =>
      pages.foldLeft(Future.unit): (before, page) =>
        val (route, ready) = page
        before.flatMap(_ => app.show(route, ready)).map: _ =>
          for (name, ask) <- Seq("the key" -> (() => app.pressKey()), "the item" -> (() => AppMenu.settings())) do
            check(app.window.isEmpty, s"$route: Preferences is open before $name")
            ask()
            check(app.window.isDefined, s"$route: $name did not open Preferences")
            same(app.windows, 1, s"$route: the Preferences windows after $name")
            app.close()

  test("on a board, a change in Preferences applies at once, and it keeps the other stored settings"):
    val board = makeBoard()
    withApp: app =>
      // The page of a diagram has its own Var of the settings. Thus the Var of the app is old here.
      Library.loadViewerSettings().update(_.copy(wrapSourceLines = true))
      def sheetIsOff = app.find(".board-item-body").map(_.classList.contains(MermaidBackend.noSheetClass))
      app
        .show(Route.Board(board), ".board-item-body svg")
        .map: _ =>
          same(sheetIsOff, Some(false), "precondition: the sheet of the item is off")
          AppMenu.settings()
          app.box.querySelectorAll("[role=tab]").toSeq.collect { case tab: dom.html.Element if tab.textContent.trim == "Canvas" => tab }.foreach(_.click())
          val row = app.box.querySelectorAll(".gx-setting").toSeq.find(_.textContent.contains("Mermaid"))
          check(row.isDefined, "precondition: the section Canvas has no switch for the sheet")
          row.foreach(_.querySelector("input").asInstanceOf[dom.html.Input].click())
          same(sheetIsOff, Some(true), "the sheet of the item after the switch goes off")
          val stored = Library.readViewerSettings()
          same((stored.mermaidSheet, stored.wrapSourceLines), (false, true), "the stored settings")
