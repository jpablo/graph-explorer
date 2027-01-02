package org.jpablo.graphexplorer.viewer

import com.raquo.laminar.api.L.{EventBus, render}
import munit.FunSuite
import org.jpablo.graphexplorer.library.{BrowserBoards, Library, LoggedChecks}
import org.jpablo.graphexplorer.router.{Route, Router}
import org.jpablo.graphexplorer.viewer.components.{RouterCommands, daisyThemes}
import org.jpablo.graphexplorer.viewer.logging.Level
import org.jpablo.graphexplorer.viewer.models.ClientSize
import org.jpablo.graphexplorer.viewer.utils.{AppStyles, TestHelpers, Waits}
import org.scalajs.dom

import scala.collection.mutable
import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.duration.*
import scala.concurrent.Future
import scala.scalajs.js

/** The title bar of the page in the macOS desktop app. The window has no title bar of its own there, so the page keeps
  * free space for the window buttons (`title-bar.scss`), and it moves the window (`title_bar.js` of the shell).
  *
  * Each test takes a copy of the real pages (`AppRoutes`) into an iframe. Thus the page is at the top left corner of its
  * own window, the window has the size of the test, and the script of the shell does not stay for the next tests.
  *
  * A browser has no window buttons. So the numbers below are the places of the buttons, measured in the desktop app.
  */
class TitleBarSpec extends FunSuite with TestHelpers with LoggedChecks:

  import TitleBarSpec.*

  def checkPrefix = "TitleBarSpec"

  override def munitTimeout: Duration = 60.seconds

  override def munitFixtures = List(mockStorageFixture())

  // ---- The pages ----

  /** The HTML of each page, as the app draws it. */
  private lazy val pages: Future[Pages] =
    val startHref = dom.window.location.href
    Library.loadViewerSettings().update(_.copy(leftPanelVisible = true))
    val diagram = Library.createDiagram("Orders and payments", "digraph { alpha1 -> alpha2 }")
    val board   = BrowserBoards.create("The plan of the quarter").fold(cause => throw AssertionError(cause), identity)
    TestHelpers.sharedGraphviz.flatMap: graphviz =>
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
      dom.document.body.appendChild(box)
      router.navigateTo(Route.Home)
      val root = render(box, AppRoutes(services))
      def html(route: Route, ready: String): Future[String] =
        router.navigateTo(route)
        Waits.settle(box.querySelector(ready) != null, timeoutMs = 10000).map: _ =>
          check(box.querySelector(ready) != null, s"precondition: the page of $route has no $ready")
          box.innerHTML
      val all =
        for
          library <- html(Route.Home, "#projects-view .navbar")
          editor  <- html(Route.Diagram(diagram.value), "#top-level #toolbar")
          board   <- html(Route.Board(board), "#board-view .board-bar")
          missing <- html(Route.Example("no-such-example"), ".gx-missing-page")
        yield Pages(
          Bar("editor", editor, "#top-level #toolbar"),
          Bar("library", library, "#projects-view > .navbar"),
          Bar("board", board, "#board-view .board-bar"),
          missing
        )
      all.transform: outcome =>
        root.unmount()
        box.remove()
        dom.window.history.replaceState(null, "", startHref)
        outcome

  /** Show `html` in a window of its own, with the styles of the app and with `theme`. */
  private def withWindow[A](html: String, theme: String = "islands", width: Int = 1280, height: Int = 700)(
      body: TestWindow => A
  ): A =
    val window = TestWindow.open(html, theme, width, height)
    try body(window)
    finally window.close()

  // ---- No change without the mark ----

  test("each rule of title-bar.scss needs the mark on the page, so a browser, Linux and Windows have no change"):
    val sheet = js.Dynamic.newInstance(js.Dynamic.global.CSSStyleSheet)()
    sheet.replaceSync(AppStyles.titleBarCss)
    def selectors(rules: js.Dynamic): Seq[String] =
      (0 until rules.length.asInstanceOf[Int]).map(rules.item(_)).flatMap: rule =>
        if js.isUndefined(rule.selectorText) then selectors(rule.cssRules)
        else rule.selectorText.asInstanceOf[String].split(",").toSeq.map(_.trim)
    val all = selectors(sheet.cssRules)
    check(all.size > 5, s"precondition: the file has the selectors $all")
    same(all.filterNot(_.startsWith(":root[data-title-bar")), Seq.empty, "the selectors without the mark")

  // ---- The space for the window buttons ----

  for theme <- daisyThemes do
    test(s"$theme: the bar of each page is the title bar, and no control is at the window buttons"):
      pages.map: pages =>
        for bar <- pages.bars; (width, height) <- Seq((1280, 700), SmallestWindow) do
          val at = s"$theme, ${bar.name}, $width px"
          withWindow(bar.html, theme, width, height): window =>
            window.startTitleBar()
            val box = window.box(bar.selector)
            same((box.left, box.top, box.right), (0.0, 0.0, width.toDouble), s"$at: the place of the bar")
            check((box.bottom - Height).abs <= 0.5, s"$at: the bar ends at ${box.bottom} px")
            val parts = window.controls(bar.selector) ++ window.texts(bar.selector)
            check(parts.size >= 2, s"$at: precondition: the bar has the parts $parts")
            val first = parts.map(_.left).min
            check(first >= ButtonsEnd + 12, s"$at: the first control starts at $first px, and the buttons end at $ButtonsEnd px")
            check(first <= ButtonsEnd + 24, s"$at: the first control starts at $first px, so the bar has a hole")
            for part <- parts do
              check(part.right <= width, s"$at: '${part.name}' ends at ${part.right} px")
              check(part.top >= 0 && part.bottom <= Height, s"$at: '${part.name}' is from ${part.top} to ${part.bottom} px")
              check((part.middle - ButtonsMiddle).abs <= 2, s"$at: the middle of '${part.name}' is at ${part.middle} px")

    test(s"$theme: the space for the window buttons is not there in full screen"):
      pages.map: pages =>
        for bar <- pages.bars do
          def firstPart(window: TestWindow) = (window.controls(bar.selector) ++ window.texts(bar.selector)).map(_.left).min
          val own = withWindow(bar.html, theme)(firstPart)
          withWindow(bar.html, theme): window =>
            window.startTitleBar()
            check(firstPart(window) > own + 40, s"$theme, ${bar.name}: precondition: the window has no space for the buttons")
            window.root.setAttribute("data-title-bar", "full-screen")
            same(firstPart(window), own, s"$theme, ${bar.name}: the start of the first part in full screen")
            check((window.box(bar.selector).bottom - Height).abs <= 0.5, s"$theme, ${bar.name}: the page moves in full screen")
            // The shell writes the first mark again before the window leaves full screen.
            window.root.setAttribute("data-title-bar", "window")
            check(firstPart(window) >= ButtonsEnd + 12, s"$theme, ${bar.name}: the space does not come back")

  test("the space for the window buttons comes back at once, because the buttons come back with the window"):
    pages.map: pages =>
      for bar <- pages.bars do
        val window = TestWindow.open(bar.html, "islands", 1280, 700, transitions = true)
        window.startTitleBar()
        window.root.setAttribute("data-title-bar", "full-screen")
        window.controls(bar.selector)
        window.root.setAttribute("data-title-bar", "window")
        val first = window.controls(bar.selector).map(_.left).min
        window.close()
        check(first >= ButtonsEnd + 12, s"${bar.name}: the first control starts at $first px")

  for theme <- daisyThemes do
    test(s"$theme: the name of the diagram has space in the smallest window"):
      pages.map: pages =>
        withWindow(pages.editor.html, theme, SmallestWindow._1, SmallestWindow._2): window =>
          window.startTitleBar()
          val name = window.box("#toolbar .gx-title-text")
          check(name.right - name.left >= 100, s"$theme: the name 'Orders and payments' has ${name.right - name.left} px")

  test("a page with no bar, and a dialog in a low window, keep the title bar free"):
    pages.map: pages =>
      for theme <- Seq("islands", "light") do
        withWindow(pages.missing, theme, 480, 130): window =>
          window.startTitleBar()
          val text = window.box(".gx-missing-page > *")
          check(text.top >= Height, s"$theme: the text of the page with no bar starts at ${text.top} px")
        val lines = "<p>A line</p>" * 60
        for dialogClass <- Seq("modal", "modal gx-search-dialog") do
          withWindow(s"""<dialog class="$dialogClass"><div class="modal-box">$lines</div></dialog>""", theme, 480, 320): window =>
            window.startTitleBar()
            window.document.querySelector("dialog").showModal()
            val box = window.box(".modal-box")
            check(box.top >= ButtonsBottom, s"$theme, $dialogClass: the dialog starts at ${box.top} px, over the window buttons")

  // ---- The window moves ----

  test("a drag of an empty part of the bar moves the window, and each bar has such a part"):
    pages.map: pages =>
      for bar <- pages.bars; (width, height) <- Seq((1280, 700), SmallestWindow) do
        withWindow(bar.html, width = width, height = height): window =>
          window.startTitleBar()
          // The points in the middle of the bar, from the window buttons to the right edge. A point at the edge of a
          // control is for neither, because the browser rounds the edges.
          val controls     = window.controls(bar.selector)
          val points       = (ButtonsEnd until width by 4).toSeq
          val moving       = points.filter(x => window.drag(x, ButtonsMiddle) == Seq("Drag"))
          val free         = points.filter(x => controls.forall(c => x < c.left - 1 || x > c.right + 1))
          val onControl    = points.filter(x => controls.exists(c => x > c.left + 1 && x < c.right - 1))
          same(free.diff(moving), Seq.empty, s"${bar.name}, $width px: the free points that do not move the window")
          same(onControl.intersect(moving), Seq.empty, s"${bar.name}, $width px: the points of a control that move the window")
          // The longest line of points with no control between them.
          val (longest, _) = points.foldLeft((0, 0)):
            case ((best, run), x) => if free.contains(x) then (best.max(run + 4), run + 4) else (best, 0)
          check(longest >= 36, s"${bar.name}, $width px: the longest empty part of the bar is $longest px")

  test("a press on a control of the bar is for the control"):
    pages.map: pages =>
      for bar <- pages.bars do
        withWindow(bar.html): window =>
          window.startTitleBar()
          for control <- window.controls(bar.selector) do
            same(window.drag(control.left + 2, control.middle), Seq.empty, s"${bar.name}: a drag from '${control.name}'")
            window.fire("dblclick", control.left + 2, control.middle)
            same(window.requests, Seq.empty, s"${bar.name}: a double-click on '${control.name}'")

  test("each page moves the window, also a page with no bar and the empty page before the start"):
    pages.map: pages =>
      for (name, html) <- Seq("missing page" -> pages.missing, "empty page" -> """<div id="app"></div>""", "no page" -> "") do
        withWindow(html): window =>
          window.startTitleBar()
          same(window.drag(400, 5), Seq("Drag"), s"$name: a drag at the top")
          same(window.drag(400, Height - 1), Seq("Drag"), s"$name: a drag at the end of the title bar")
          same(window.drag(400, Height), Seq.empty, s"$name: a drag below the title bar")

  /** An empty bar, with a counter of the presses that the page gets. */
  private def withEmptyBar(body: TestWindow => Unit, html: String = ""): Unit =
    withWindow(s"""<div id="bar" style="height: 44px"></div>$html"""): window =>
      window.startTitleBar()
      body(window)

  test("a click with no movement is for the page only, for example to close a menu"):
    withEmptyBar: window =>
      val seen = window.countPresses("#bar")
      check(window.fire("mousedown", 300, 20), "the script stops the default action of the press")
      window.fire("mousemove", 302, 20)
      window.fire("mouseup", 302, 20, buttons = 0)
      window.fire("mousemove", 400, 20, buttons = 0)
      same(window.requests, Seq.empty, "the requests")
      same(seen(), 1, "the presses that the page gets")

  test("one drag sends one request, and only with the main button down"):
    withEmptyBar: window =>
      window.fire("mousedown", 300, 20)
      for x <- 304 to 340 by 4 do window.fire("mousemove", x, 20)
      same(window.requests, Seq("Drag"), "the requests of one drag")
      // The page does not get the release of a drag of the window.
      window.fire("mousedown", 300, 20)
      window.fire("mousemove", 340, 20, buttons = 0)
      window.fire("mousemove", 360, 20)
      same(window.requests, Seq.empty, "the requests after a release outside the page")
      window.fire("mousedown", 300, 20, button = 2, buttons = 2)
      window.fire("mousemove", 340, 20, buttons = 2)
      same(window.requests, Seq.empty, "the requests of the right button")
      window.fire("mousedown", 300, 20, ctrl = true)
      window.fire("mousemove", 340, 20)
      same(window.requests, Seq.empty, "the requests of a click with Control, which is a right click on macOS")

  test("a double-click on an empty part of the bar sends one request"):
    withEmptyBar: window =>
      window.fire("dblclick", 300, 20)
      same(window.requests, Seq("DoubleClick"), "the requests")
      window.fire("dblclick", 300, Height)
      same(window.requests, Seq.empty, "the requests of a double-click below the bar")

  test("a press on the bar selects no text, and it drags no picture"):
    withEmptyBar: window =>
      for event <- Seq("selectstart", "dragstart") do
        check(window.fire(event, 300, 20), s"$event: the script stops it with no press")
        window.fire("mousedown", 300, 20)
        check(!window.fire(event, 300, 20), s"$event: the script does not stop it after a press on the bar")
        window.fire("mouseup", 300, 20, buttons = 0)
        check(window.fire(event, 300, 20), s"$event: the script stops it after the release")
        window.fire("mousedown", 300, 20)
        // The release was outside the page.
        window.fire("mousemove", 300, 20, buttons = 0)
        check(window.fire(event, 300, 20), s"$event: the script stops it after a release that the page did not get")

  test("a press on a control of the bar selects no text, but a field and a menu keep their selection"):
    val parts = Seq("""<a href="#">Library</a>""" -> false, "<button>Title</button>" -> false, "<input>" -> true, "<div popover>Text</div>" -> true)
    for (part, selects) <- parts do
      withWindow(s"""<div id="bar" style="height: 44px">$part</div>"""): window =>
        window.startTitleBar()
        val element = window.document.querySelector("#bar > *")
        element.setAttribute("style", "position: fixed; inset: 0 auto auto 200px; margin: 0; width: 200px; height: 40px; display: block")
        window.fire("mousedown", 300, 20)
        same(window.fire("selectstart", 300, 20), selects, s"$part: the page selects text")
        check(window.fire("dragstart", 300, 20), s"$part: the script stops a drag that the page starts")

  test("a menu and a message that are over the bar keep their presses"):
    val over =
      """<div popover="manual" style="position: fixed; inset: 0 auto auto 200px; margin: 0; width: 200px; height: 90px">A menu</div>
        |<div role="alert" style="position: fixed; left: 500px; top: 0; width: 200px; height: 90px">A message</div>""".stripMargin
    withEmptyBar(
      window =>
        window.document.querySelector("[popover]").showPopover()
        same(window.drag(300, 20), Seq.empty, "a drag from the menu")
        same(window.drag(600, 20), Seq.empty, "a drag from the message")
        same(window.drag(450, 20), Seq("Drag"), "a drag between the two"),
      over
    )

  test("the dark layer of a dialog moves the window at the top, and it still closes the dialog below the bar"):
    withWindow("""<button id="under">Under</button><dialog class="modal"><div class="modal-box">Text</div></dialog>"""): window =>
      window.startTitleBar()
      window.document.querySelector("dialog").showModal()
      val seen = window.countPresses("dialog")
      same(window.drag(300, 20), Seq("Drag"), "a drag of the dark layer at the top")
      same(window.drag(window.box("#under").left + 2, window.box("#under").middle), Seq("Drag"), "a drag over a control that the layer covers")
      same(seen(), 0, "the presses at the top that the dialog gets")
      same(window.drag(300, Height + 10), Seq.empty, "a drag of the dark layer below the bar")
      same(seen(), 1, "the presses below the bar that the dialog gets")
      window.document.querySelector(".modal-box").setAttribute("style", "position: fixed; top: 0; left: 0; margin: 0")
      same(window.drag(window.box(".modal-box").left + 5, 20), Seq.empty, "a drag from the content of a dialog at the top")

  // ---- The theme of the page ----

  for (from, to, first, next) <- Seq(
      ("islands", "islands-dark", Seq("LightPage"), Seq("DarkPage")),
      ("islands-dark", "night", Seq("DarkPage"), Seq.empty),
      ("night", "nord", Seq("DarkPage"), Seq("LightPage")),
      ("light", "retro", Seq("LightPage"), Seq.empty)
    )
  do
    test(s"the page tells the shell if it is light or dark: $from, and then $to"):
      val window = TestWindow.open("", from, 1280, 700)
      window.startTitleBar()
      window.fire("load", 0, 0)
      val atStart = window.requests
      window.root.setAttribute("data-theme", to)
      Waits.after(20).map: _ =>
        val afterChange = window.requests
        window.close()
        same(atStart, first, "the requests at the start")
        same(afterChange, next, "the requests after the change")

object TitleBarSpec:

  /** `TITLE_BAR_HEIGHT` in `title_bar.rs`. */
  private val Height = 44

  /** The places of the window buttons, measured in the desktop app: from 16 to 76 px, and from 14 to 30 px. */
  private val ButtonsEnd    = 76
  private val ButtonsBottom = 30
  private val ButtonsMiddle = 22

  /** `SMALLEST_WINDOW` in `title_bar.rs`. */
  private val SmallestWindow = (640, 400)

  /** A page with a bar at its top: its HTML, and the selector of the bar. */
  private final case class Bar(name: String, html: String, selector: String)

  private final case class Pages(editor: Bar, library: Bar, board: Bar, missing: String):
    def bars: Seq[Bar] = Seq(editor, library, board)

  /** The box of one part of a bar, in px. */
  private final case class Part(name: String, left: Double, top: Double, right: Double, bottom: Double):
    def middle: Double = (top + bottom) / 2

  private object Part:
    def of(name: String, box: js.Dynamic): Part =
      Part(
        name,
        box.left.asInstanceOf[Double],
        box.top.asInstanceOf[Double],
        box.right.asInstanceOf[Double],
        box.bottom.asInstanceOf[Double]
      )

  /** The window of an iframe, with a stand-in for the shell. The elements are from another window, so the types of
    * `org.scalajs.dom` do not match them, and this class uses `js.Dynamic`.
    */
  private final class TestWindow(frame: dom.html.IFrame):
    private val window: js.Dynamic = frame.contentWindow.asInstanceOf[js.Dynamic]
    val document: js.Dynamic       = window.document
    def root: js.Dynamic           = document.documentElement

    private val sent = mutable.Buffer.empty[String]

    def close(): Unit = frame.remove()

    /** Run the script of the shell, as the shell does. */
    def startTitleBar(): Unit =
      val invoke: js.Function2[String, js.Dynamic, js.Promise[Unit]] = (command, args) =>
        sent += (if command == "title_bar" then args.request.asInstanceOf[String] else s"the command $command")
        js.Promise.resolve[Unit](())
      window.__TAURI_INTERNALS__ = js.Dynamic.literal(invoke = invoke)
      window.eval(s"${AppStyles.titleBarScript.trim}($Height)")
      ()

    /** The requests since the last call. */
    def requests: Seq[String] =
      val all = sent.toSeq
      sent.clear()
      all

    def box(selector: String): Part = Part.of(selector, document.querySelector(selector).getBoundingClientRect())

    /** The controls that a person can press in the element `selector`. */
    def controls(selector: String): Seq[Part] =
      list(document.querySelectorAll(s"$selector :is(a, button, input, select)")).map: element =>
        val label = element.getAttribute("aria-label")
        Part.of((if label == null then element.textContent else label).asInstanceOf[String].trim, element.getBoundingClientRect())
      .filter(visible)

    /** The texts and the pictures in the element `selector`. */
    def texts(selector: String): Seq[Part] =
      list(document.querySelectorAll(s"$selector :is(span, img)"))
        .map(element => Part.of(element.tagName.asInstanceOf[String] + " " + element.textContent, element.getBoundingClientRect()))
        .filter(visible)

    private def visible(part: Part) = part.right > part.left && part.bottom > part.top

    private def list(nodes: js.Dynamic): Seq[js.Dynamic] = (0 until nodes.length.asInstanceOf[Int]).map(nodes.item(_))

    /** Send one mouse event to the element at the point. False when a listener stopped the default action. */
    def fire(name: String, x: Double, y: Double, button: Int = 0, buttons: Int = 1, ctrl: Boolean = false): Boolean =
      val init = js.Dynamic.literal(
        bubbles = true, cancelable = true, composed = true, clientX = x, clientY = y, screenX = x + 100, screenY = y + 50,
        button = button, buttons = buttons, ctrlKey = ctrl
      )
      val at     = document.elementFromPoint(x, y)
      val target = if name == "load" then window else if at == null then root else at
      target.dispatchEvent(js.Dynamic.newInstance(window.MouseEvent)(name, init)).asInstanceOf[Boolean]

    /** Press at the point, move, and release. The result is the requests. */
    def drag(x: Double, y: Double): Seq[String] =
      fire("mousedown", x, y)
      fire("mousemove", x + 10, y)
      fire("mouseup", x + 10, y, buttons = 0)
      requests

    /** Count the presses that the element gets from now. */
    def countPresses(selector: String): () => Int =
      var count = 0
      val listener: js.Function1[js.Any, Unit] = _ => count += 1
      document.querySelector(selector).addEventListener("mousedown", listener)
      () => count

  private object TestWindow:
    /** With no transition, the styles have their end values at once. */
    def open(html: String, theme: String, width: Int, height: Int, transitions: Boolean = false): TestWindow =
      val still = if transitions then "" else "*, *::before, *::after { transition: none !important; animation: none !important }"
      val frame = dom.document.createElement("iframe").asInstanceOf[dom.html.IFrame]
      frame.setAttribute("style", s"position: fixed; left: 0; top: 0; border: 0; width: ${width}px; height: ${height}px")
      dom.document.body.appendChild(frame)
      val document = frame.contentWindow.asInstanceOf[js.Dynamic].document
      document.open()
      document.write(s"""<!DOCTYPE html><html data-theme="$theme"><head><style>${AppStyles.css}</style>
        |<style>$still</style>
        |</head><body>$html</body></html>""".stripMargin)
      document.close()
      TestWindow(frame)
