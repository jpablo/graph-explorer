package org.jpablo.graphexplorer.viewer.components

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.*
import munit.FunSuite
import org.jpablo.graphexplorer.library.{Library, LibraryView, LoggedChecks}
import org.jpablo.graphexplorer.router.Router
import org.jpablo.graphexplorer.viewer.state.{ViewerState, ViewTarget}
import org.jpablo.graphexplorer.viewer.utils.{AppMenu, CommandWindows, KeyEvents, Menus, Platform, TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The ways to open Preferences: the key ⌘, (Ctrl+, on Windows and Linux), "Settings…" in the app menu of macOS, the
  * command window and the settings menu.
  *
  *   - The key works from each place of the page, on the page of a diagram and on the library page.
  *   - The item of the app menu has the same rule as the key. `AppPreferencesSpec` tests the other pages.
  *   - It opens Preferences of the diagram that shows now.
  *   - With a dialog open, it does nothing. The browser does not get it, because the browser opens its own settings.
  *   - The comma alone stays the key of a different command.
  */
class PreferencesKeySpec extends FunSuite, TestHelpers, LoggedChecks:

  def checkPrefix = "PreferencesKeySpec"

  override def munitFixtures = List(mockStorageFixture())

  /** The title bar and Preferences of two diagrams, as the workspace has them, and a text field as the source editor. */
  private final class Page(val views: Seq[DiagramView], val shown: Var[DiagramView], val box: dom.Element, val field: dom.html.TextArea):
    def open: Seq[Boolean] = views.map(_.state.preferencesDialogOpen.now())
    def closeAll(): Unit   = views.foreach(_.state.preferencesDialogOpen.set(false))

    /** Press the comma with some modifiers in the text field. True when the page took the key from the browser. */
    def press(meta: Boolean = false, ctrl: Boolean = false, shift: Boolean = false, alt: Boolean = false): Boolean =
      val event = KeyEvents.keyDown(",", meta, ctrl, shift, alt)
      field.dispatchEvent(event)
      event.defaultPrevented

    def gear: dom.html.Button = Menus.buttonsIn(box).find(_.querySelector(".bi-gear") != null).get

  private def withPage(isMac: Boolean)(body: Page => Unit): Future[Unit] =
    val startHref = dom.window.location.href
    val owner     = ManualOwner()
    withGraphvizAsync: graphviz =>
      val views = Seq("preferences-key-a", "preferences-key-b").map: id =>
        val state = ViewerState(ViewTarget.diagram(id), graphviz)(using owner)
        DiagramView(state, Commands(state, RouterCommands(Router())))
      val shown = Var(views.head)
      val box   = dom.document.createElement("div")
      val field = dom.document.createElement("textarea").asInstanceOf[dom.html.TextArea]
      dom.document.body.appendChild(box)
      dom.document.body.appendChild(field)
      val root = render(
        box,
        div(
          Toolbar(shown.signal, Val("Diagram"), Var(false), isMac),
          child <-- shown.signal.map(view => PreferencesDialog(view.state))
        )
      )
      field.focus()
      afterMicrotasks(())
        .map(_ => body(Page(views, shown, box, field)))
        .transform: outcome =>
          root.unmount()
          box.remove()
          field.remove()
          owner.killSubscriptions()
          dom.window.history.replaceState(null, "", startHref)
          outcome

  for (isMac, name) <- Seq(true -> "on a Mac, Cmd", false -> "on Windows and Linux, Ctrl") do
    test(s"$name + comma opens Preferences from a text field, and no other combination does"):
      withPage(isMac): page =>
        val wrong = Seq(
          "the comma alone"          -> page.press(),
          "the key of the other OS"  -> page.press(meta = !isMac, ctrl = isMac),
          "the command key + Shift"  -> page.press(meta = isMac, ctrl = !isMac, shift = true),
          "the command key + Alt"    -> page.press(meta = isMac, ctrl = !isMac, alt = true)
        )
        same(wrong.collect { case (key, true) => key }, Nil, "the keys that the page took")
        same(page.open, Seq(false, false), "Preferences after the wrong keys")
        check(page.press(meta = isMac, ctrl = !isMac), "the page did not take the key from the browser")
        same(page.open, Seq(true, false), "Preferences after the key")
        check(dom.document.querySelector("dialog[open] .gx-preferences") != null, "the window does not show")

  test("the key opens Preferences of the diagram that shows now"):
    withPage(isMac = true): page =>
      page.shown.set(page.views(1))
      page.press(meta = true)
      same(page.open, Seq(false, true), "Preferences after a change of the diagram")

  test("with a dialog open, the key does nothing, and the browser does not get it"):
    withPage(isMac = true): page =>
      val other = dom.document.createElement("dialog")
      other.setAttribute("open", "")
      dom.document.body.appendChild(other)
      try
        check(page.press(meta = true), "the browser got the key")
        same(page.open, Seq(false, false), "Preferences behind an open dialog")
      finally other.remove()
      page.press(meta = true)
      check(page.press(meta = true), "the browser got the key with Preferences open")
      same(page.open, Seq(true, false), "Preferences after a second press")

  test("\"Settings…\" of the app menu opens Preferences of the diagram that shows now"):
    withPage(isMac = true): page =>
      AppMenu.settings()
      same(page.open, Seq(true, false), "Preferences after the item, with the focus in a text field")
      page.closeAll()
      page.shown.set(page.views(1))
      AppMenu.settings()
      same(page.open, Seq(false, true), "Preferences after a change of the diagram")

  test("with a dialog open, the item of the app menu does nothing"):
    withPage(isMac = true): page =>
      val other = dom.document.createElement("dialog")
      other.setAttribute("open", "")
      dom.document.body.appendChild(other)
      try
        AppMenu.settings()
        same(page.open, Seq(false, false), "Preferences behind an open dialog")
      finally other.remove()
      AppMenu.settings()
      AppMenu.settings()
      same(page.open, Seq(true, false), "Preferences after a second click on the item")

  test("an item of the app menu before the page is ready has no effect, also not later"):
    AppMenu.settings()
    withPage(isMac = true): page =>
      same(page.open, Seq(false, false), "Preferences when the page is ready")

  test("the canvas leaves the key to the title bar, and the comma alone is a different command"):
    withPage(isMac = true): page =>
      val commands = page.views.head.commands
      for (meta, ctrl) <- Seq(true -> false, false -> true) do
        val event = KeyEvents.keyDown(",", meta = meta, ctrl = ctrl)
        commands.handleKeyDown(event)
        check(!event.defaultPrevented, s"the canvas took the key: meta $meta, ctrl $ctrl")
      same(page.open, Seq(false, false), "Preferences after the keys on the canvas")
      same(commands.byShortcut.get(Shortcut(",")).map(_.shortLabel), Some("Expand/contract predecessors"), "the comma alone")

  test("the command window finds Preferences by its name and by its settings, and opens it"):
    withPage(isMac = Platform.isMac): page =>
      val button = page.box.querySelector("#command-search").asInstanceOf[dom.html.Button]
      def search(term: String): Option[dom.html.Element] =
        val field = CommandWindows.field.get
        field.value = term
        field.dispatchEvent(dom.Event("input", new dom.EventInit { bubbles = true }))
        CommandWindows.rows.find(Menus.labelOf(_) == "Preferences")
      button.click()
      for term <- Seq("preferences", "settings", "theme") do check(search(term).isDefined, s"'$term' does not find Preferences")
      search("preferences")
      same(CommandWindows.rows.headOption.map(Menus.labelOf), Some("Preferences"), "the best match")
      val row = CommandWindows.rows.head
      same(row.querySelector("kbd").textContent, PreferencesEntry.shortcut.text(), "the keys of the row")
      row.click()
      check(CommandWindows.field.isEmpty, "the command window is open")
      same(page.open, Seq(true, false), "Preferences after a click on the row")

  for isMac <- Seq(true, false) do
    test(s"the settings menu shows the key, and opens Preferences (Mac: $isMac)"):
      withPage(isMac): page =>
        val keys = Menus.withOpen(page.gear)(Menus.rowsOf(_).head.querySelector("kbd").textContent)
        same(keys, Some(if isMac then "⌘," else "Ctrl+,"), "the keys of the first row")
        check(Menus.pick(page.gear, "Preferences…"), "the menu has no row with the name")
        same(page.open, Seq(true, false), "Preferences after a click on the row")

  test("on the library page, the key opens Preferences"):
    val box = dom.document.createElement("div")
    dom.document.body.appendChild(box)
    withGraphvizAsync: graphviz =>
      val router = Router()
      val root   = render(box, LibraryView(graphviz, router, RouterCommands(router), Library.loadViewerSettings(), _ => ()))
      def window = box.querySelector("dialog[open] .gx-preferences")
      Waits
        .settle(box.querySelector(".navbar .bi-gear") != null)
        .map: _ =>
          check(window == null, "precondition: Preferences is open")
          val event = KeyEvents.keyDown(",", meta = Platform.isMac, ctrl = !Platform.isMac)
          dom.document.body.dispatchEvent(event)
          check(event.defaultPrevented, "the browser got the key")
          check(window != null, "the key did not open Preferences")
        .transform: outcome =>
          root.unmount()
          box.remove()
          outcome
