package org.jpablo.graphexplorer.viewer.components

import com.raquo.laminar.api.L.render
import munit.FunSuite
import org.jpablo.graphexplorer.library.{Library, LibraryView, LoggedChecks}
import org.jpablo.graphexplorer.router.Router
import org.jpablo.graphexplorer.viewer.state.ViewerSettings
import org.jpablo.graphexplorer.viewer.utils.{AppStyles, KeyEvents, Menus, TestHelpers, Waits}
import org.scalajs.dom
import org.scalajs.dom.KeyValue

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** Preferences: a window with a list of sections. The rules:
  *
  *   - One section shows at a time, and each setting is in one section.
  *   - "Follow the system" is on when the person chose no theme. A click on a theme turns it off.
  *   - The card of a theme has the colors of that theme, and not of the page.
  *   - The window keeps its size in each section.
  *   - Escape, the close button and a press outside of the window close it.
  */
class PreferencesDialogSpec extends FunSuite, TestHelpers, LoggedChecks:

  def checkPrefix = "PreferencesDialogSpec"

  override def munitFixtures = List(mockStorageFixture())

  import PreferencesSection.*

  private val followSystem = "Follow the system"

  private def withDialog(body: PreferencesFixture => Future[Unit]): Future[Unit] =
    val box = dom.document.createElement("div")
    dom.document.body.appendChild(box)
    val fixture = PreferencesFixture()
    val root    = render(box, fixture.dialog)
    Future.unit
      .flatMap(_ => body(fixture))
      .transform: outcome =>
        root.unmount()
        box.remove()
        outcome

  // ------------------------------------------------------------ the sections

  test("the arrow keys go through all the sections in a circle, and a different key selects nothing"):
    for s <- PreferencesSection.values do
      val forward = Iterator.iterate(s)(afterKey(_, KeyValue.ArrowDown).get).take(PreferencesSection.values.length).toSet
      same(forward, PreferencesSection.values.toSet, s"the sections after $s")
      for (key, back) <- Seq(KeyValue.ArrowDown -> KeyValue.ArrowUp, KeyValue.ArrowRight -> KeyValue.ArrowLeft) do
        same(afterKey(s, key).flatMap(afterKey(_, back)), Some(s), s"$key and then $back from $s")
      same(afterKey(s, KeyValue.Home), Some(Appearance), s"Home from $s")
      same(afterKey(s, KeyValue.End), Some(Experimental), s"End from $s")
      for key <- Seq("a", KeyValue.Tab, KeyValue.Escape, KeyValue.Enter) do same(afterKey(s, key), None, s"$key from $s")

  test("a section shows its own settings, and each setting is in one section"):
    withDialog: page =>
      same(page.selected, Seq("Appearance"), "the first section")
      val names = PreferencesSection.values.toSeq.map: s =>
        page.show(s)
        same(page.selected, Seq(s.toString), "the selected section")
        s -> page.settingNames
      same(
        names,
        Seq(
          Appearance   -> Seq(followSystem),
          Canvas       -> Seq("Adapt the colors to a dark theme", "Sheet behind Mermaid drawings"),
          Editing      -> Seq("Ask for the label of a new node", "Wrap long lines in the source"),
          Experimental -> Seq("3D view")
        ),
        "the settings"
      )
      Future.unit

  test("a key in the list selects the section and moves the focus to it"):
    withDialog: page =>
      page.tab(Appearance).focus()
      val event = KeyEvents.keyDown(KeyValue.ArrowDown)
      page.tab(Appearance).dispatchEvent(event)
      same(page.selected, Seq("Canvas"), "the section after the key")
      check(dom.document.activeElement eq page.tab(Canvas), "the focus did not move to the selected section")
      check(event.defaultPrevented, "the key also scrolls the page")
      same(page.tabs.filter(_.tabIndex == 0).map(_.textContent.trim), Seq("Canvas"), "the sections that Tab can reach")
      Future.unit

  test("each switch changes its own setting and no other"):
    withDialog: page =>
      val switches = Seq(
        (Canvas, "Adapt the colors to a dark theme", page.diagramDarkColors),
        (Canvas, "Sheet behind Mermaid drawings", page.mermaidSheet),
        (Editing, "Ask for the label of a new node", page.promptLabel),
        (Editing, "Wrap long lines in the source", page.wrapSourceLines),
        (Experimental, "3D view", page.enable3D)
      )
      for (section, name, setting) <- switches do
        val before = switches.map(_._3.now())
        page.show(section)
        same(page.switch(name).checked, setting.now(), s"$name: the switch")
        page.switch(name).click()
        val changed = switches.map(_._3.now()).zip(before).zip(switches).collect { case ((now, old), s) if now != old => s._2 }
        same(changed, Seq(name), "the settings that changed")
      Future.unit

  // ------------------------------------------------------------ the theme

  test("with no chosen theme, the switch is on, and the card of the default theme is marked"):
    withDialog: page =>
      for stored <- Seq(None, Some("dracula")) do
        page.theme.set(stored)
        check(page.switch(followSystem).checked, s"the stored theme $stored: the switch is off")
        same(page.markedThemes, Seq(resolveTheme(None, SystemScheme.isDark.now())), s"the stored theme $stored: the marked cards")
      Future.unit

  test("a click on a theme selects it, and turns the switch off"):
    withDialog: page =>
      same(page.themeCards.map(_.getAttribute(themeChoiceAttr)), daisyThemes, "the cards")
      for theme <- daisyThemes do
        page.themeCard(theme).click()
        same(page.theme.now(), Some(theme), "the theme after a click")
        same(page.markedThemes, Seq(theme), "the marked cards")
        check(!page.switch(followSystem).checked, s"$theme: the switch is on")
      Future.unit

  test("the switch gives the theme back to the system, and with the switch off the theme on the screen stays"):
    withDialog: page =>
      page.theme.set(Some("retro"))
      page.switch(followSystem).click()
      same(page.theme.now(), None, "the theme after the switch goes on")
      val shown = page.markedThemes
      page.switch(followSystem).click()
      same(page.theme.now(), Some(resolveTheme(None, SystemScheme.isDark.now())), "the theme after the switch goes off")
      same(page.markedThemes, shown, "the marked cards")
      Future.unit

  test("each theme has its own name on the screen"):
    same(themeLabel("islands-dark"), "Islands dark")
    same(daisyThemes.map(themeLabel).distinct.size, daisyThemes.size, "the number of different names")

  test("on the library page, the switch removes the stored theme and applies the theme of the system"):
    val box = dom.document.createElement("div")
    dom.document.body.appendChild(box)
    withGraphvizAsync: graphviz =>
      val router   = Router()
      val settings = Library.loadViewerSettings()
      settings.set(ViewerSettings(currentTheme = Some("retro")))
      var applied = Seq.empty[String]
      val root    = render(box, LibraryView(graphviz, router, RouterCommands(router), settings, theme => applied :+= theme))
      Waits
        .settle(box.querySelector(".navbar .bi-gear") != null)
        .map: _ =>
          val gear = Menus.buttonsIn(box).find(_.querySelector(".bi-gear") != null).get
          Menus.withOpen(gear)(Menus.rowsOf(_).find(_.textContent.contains("Preferences")).foreach(_.click()))
          def switch = box.querySelector(".gx-setting input").asInstanceOf[dom.html.Input]
          check(!switch.checked, "precondition: the switch is on with a chosen theme")
          switch.click()
          same(Library.readViewerSettings().currentTheme, None, "the stored theme")
          same(applied, Seq(resolveTheme(None, SystemScheme.isDark.now())), "the themes that the page applied")
        .transform: outcome =>
          root.unmount()
          box.remove()
          outcome

  // ------------------------------------------------------------ the look

  private def style(e: dom.Element, name: String): String = dom.window.getComputedStyle(e).getPropertyValue(name)

  for pageTheme <- Seq("islands", "synthwave") do
    test(s"on a page with the theme $pageTheme, each card has the colors of its own theme"):
      AppStyles.withTheme(Some(pageTheme)):
        withDialog: page =>
          val root = dom.document.documentElement
          // The canvas of the app takes its colors from the document element.
          def appCanvas(theme: String): Seq[String] =
            val canvas = dom.document.createElement("div")
            canvas.setAttribute("style", "background: var(--gx-canvas-img) var(--gx-canvas-bg); color: var(--color-base-100)")
            root.setAttribute("data-theme", theme)
            root.appendChild(canvas)
            try Seq("background-color", "background-image", "color").map(style(canvas, _))
            finally
              canvas.remove()
              root.setAttribute("data-theme", pageTheme)
          val pictures = daisyThemes.map: theme =>
            val card = page.themeCard(theme)
            val picture = card.querySelector(".gx-theme-preview-canvas")
            theme -> Seq(style(picture, "background-color"), style(picture, "background-image"), style(card.querySelector(".gx-theme-preview-side"), "background-color"))
          for (theme, colors) <- pictures do same(colors, appCanvas(theme), s"$theme: the canvas, the pattern and the panel")
          same(pictures.map(_._2).distinct.size, daisyThemes.size, "the number of different pictures")
          Future.unit

  for theme <- Seq("islands", "light", "signal") do
    test(s"$theme: the window has one size for all the sections, and nothing is wider than the window"):
      AppStyles.withTheme(Some(theme)):
        withDialog: page =>
          val sizes = PreferencesSection.values.toSeq.map: s =>
            page.show(s)
            val box     = page.window.get
            val content = box.querySelector(".gx-preferences-page")
            check(content.scrollWidth <= content.clientWidth, s"$s: the page is ${content.scrollWidth} wide in ${content.clientWidth}")
            (box.offsetWidth, box.offsetHeight)
          same(sizes.distinct.size, 1, s"the number of different sizes: $sizes")
          Future.unit

  // ------------------------------------------------------------ the close paths

  private def closes(how: String)(act: PreferencesFixture => Unit): Unit =
    test(s"$how closes the window"):
      withDialog: page =>
        check(page.window.isDefined, "precondition: the window is not open")
        act(page)
        check(!page.open.now() && page.window.isEmpty, "the window is open")
        Future.unit

  private def press(target: dom.Element): Unit =
    target.dispatchEvent(dom.MouseEvent("mousedown", new dom.MouseEventInit { bubbles = true }))

  closes("Escape")(page => page.window.get.dispatchEvent(KeyEvents.keyDown(KeyValue.Escape)))
  closes("the close button")(_.window.get.querySelector(".gx-preferences-close").asInstanceOf[dom.html.Element].click())
  closes("a press outside of the window")(page => press(page.dialog.ref.querySelector("dialog")))

  test("a press in the window does not close it"):
    withDialog: page =>
      Seq(".gx-preferences", ".gx-preferences-page", ".gx-setting").foreach(s => press(page.dialog.ref.querySelector(s)))
      check(page.window.isDefined, "the window closed")
      Future.unit

  test("the window opens again with the section of the last visit"):
    withDialog: page =>
      page.show(Editing)
      page.open.set(false)
      page.open.set(true)
      same(page.selected, Seq("Editing"), "the section after the second start")
      Future.unit
