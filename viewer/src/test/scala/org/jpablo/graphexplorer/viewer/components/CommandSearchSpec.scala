package org.jpablo.graphexplorer.viewer.components

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.render
import munit.FunSuite
import org.jpablo.graphexplorer.library.{Library, LoggedChecks}
import org.jpablo.graphexplorer.router.{Route, Router}
import org.jpablo.graphexplorer.viewer.backends.SpecializedDiagram
import org.jpablo.graphexplorer.viewer.state.{DiagramSnapshot, ViewerState, ViewTarget}
import org.jpablo.graphexplorer.viewer.state.DiagramSnapshot.minimalGraphText
import org.jpablo.graphexplorer.viewer.models.{ElementId, NodeId}
import org.jpablo.graphexplorer.viewer.utils.{CommandWindows, Menus, Platform, TestHelpers, Waits}
import org.jpablo.graphexplorer.viewer.utils.KeyEvents.keyDown
import org.scalajs.dom

import scala.collection.mutable
import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js

/** The command window (⌘K, `CommandSearch`), as a person uses it: the button, the shortcut, a click on a row, the arrow
  * keys, and Enter.
  */
class CommandSearchSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "CommandSearchSpec"

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  override def munitFixtures = List(mockStorageFixture())

  /** The search button in the document, with the routes that its router went to. */
  private final class Palette(
      val state:  ViewerState,
      val box:    dom.Element,
      val field:  dom.html.TextArea,
      val routes: mutable.Buffer[Route],
      catcher:    js.Dynamic
  ):

    /** The errors that the listeners of the palette threw. */
    def listenerErrors: List[String] = catcher.caught.asInstanceOf[js.Array[String]].toList

    def button: dom.html.Button = box.querySelector("#command-search").asInstanceOf[dom.html.Button]

    def isOpen: Boolean = CommandWindows.field.isDefined

    def selected: Set[ElementId] = state.selection.now().ids.toSet[ElementId]

    def open(): Unit =
      button.click()
      check(isOpen, "a click on the search button opened no window")

    def input: dom.html.Input =
      CommandWindows.field.getOrElse(throw AssertionError("the command window is not open"))

    /** The rows of the results, in the order of the page. The titles are not rows. */
    def rows: Seq[dom.html.Element] = CommandWindows.rows

    def labels: Seq[String] = rows.map(Menus.labelOf)

    def titles: Seq[String] =
      dom.document.querySelectorAll("#gx-search-results .gx-menu-title").toSeq.map(_.firstChild.textContent)

    /** Click the row with the label `label`. The click closes the window. */
    def click(label: String): Unit =
      val row = rows.find(Menus.labelOf(_) == label)
      check(row.isDefined, s"the window has no row '$label': $labels")
      row.foreach(_.click())

    /** The positions of the rows that show the highlight. */
    def highlighted: Seq[Int] =
      rows.zipWithIndex.collect { case (row, i) if row.classList.contains("gx-menu-row-active") => i }

    /** Type `term` in the search box. */
    def search(term: String): Unit =
      input.value = term
      input.dispatchEvent(dom.Event("input", new dom.EventInit { bubbles = true }))

    /** Press `key` in the search box. */
    def press(key: String): Unit = input.dispatchEvent(keyDown(key))

    /** The keys that the search button shows for the shortcut of the window. */
    def hint: String = button.querySelector("kbd").textContent

  /** Catch the errors that the listeners of the page throw, until `restore`.
    *
    * A DOM listener that throws does not throw to `dispatchEvent`. The browser
    * sends the error to `window` as an `error` event, and the test runner
    * stops the whole run for that event. Thus each listener that an element
    * adds after this call goes in a wrapper. The wrapper keeps the error in
    * `caught`, and the error does not go to `window`.
    *
    * Unmount the palette before `restore`: the removal of a listener must
    * find its wrapper.
    */
  private def catchListenerErrors(): js.Dynamic =
    js.eval(
      """(function() {
        |  var proto = EventTarget.prototype;
        |  var add = proto.addEventListener, remove = proto.removeEventListener;
        |  var wrappers = new WeakMap(), caught = [];
        |  function wrap(fn) {
        |    var w = wrappers.get(fn);
        |    if (!w) {
        |      w = function(event) {
        |        try { return fn.call(this, event); } catch (error) { caught.push(String(error)); }
        |      };
        |      wrappers.set(fn, w);
        |    }
        |    return w;
        |  }
        |  proto.addEventListener = function(type, fn, options) {
        |    var own = this instanceof Element && typeof fn === 'function';
        |    return add.call(this, type, own ? wrap(fn) : fn, options);
        |  };
        |  proto.removeEventListener = function(type, fn, options) {
        |    var w = typeof fn === 'function' ? wrappers.get(fn) : undefined;
        |    return remove.call(this, type, w || fn, options);
        |  };
        |  return {
        |    caught: caught,
        |    restore: function() { proto.addEventListener = add; proto.removeEventListener = remove; }
        |  };
        |})()""".stripMargin
    ).asInstanceOf[js.Dynamic]

  /** Mount the search button of a browser diagram, and run `body` after the mount.
    * The end of the test removes the palette, and puts the URL back.
    *
    * `isMac` selects the platform of the palette. The page also has a text
    * field outside the palette, as the source editor is.
    */
  private def withPalette(isMac: Boolean = Platform.isMac, source: String = "digraph { a -> b }")(body: Palette => Future[Unit]): Future[Unit] =
    val startHref = dom.window.location.href
    val owner     = ManualOwner()
    withGraphvizAsync: graphviz =>
      val catcher  = catchListenerErrors()
      val router   = Router()
      val routes   = mutable.Buffer.empty[Route]
      router.currentRoute.changes.foreach(routes += _)(using owner)
      val state    = ViewerState(ViewTarget.diagram("command-search-spec"), graphviz, initialSource = Some(source))(using owner)
      val commands = Commands(state, RouterCommands(router))
      val box      = dom.document.createElement("div")
      val field    = dom.document.createElement("textarea").asInstanceOf[dom.html.TextArea]
      dom.document.body.appendChild(box)
      dom.document.body.appendChild(field)
      val root = render(box, CommandSearch(state, commands, isMac))
      Waits
        .settle(state.fullGraphNow().nodeIds.nonEmpty, timeoutMs = 10000)
        .flatMap(_ => body(Palette(state, box, field, routes, catcher)))
        .transform: outcome =>
          root.unmount()
          catcher.restore()
          box.parentNode.removeChild(box)
          field.parentNode.removeChild(field)
          owner.killSubscriptions()
          dom.window.history.replaceState(null, "", startHref)
          outcome

  private def openedDiagrams(palette: Palette): Seq[Route.Diagram] =
    palette.routes.toSeq.collect { case route: Route.Diagram => route }

  // ---------------------------------------------------------------------------
  // Bug 1: "Create new diagram" throws when the palette runs it.
  // ---------------------------------------------------------------------------

  // The palette runs each command with `cmd.execute()`, with no argument.
  // Before the fix, `createDiagram` was a command of one argument, and
  // `CmdAction.execute` threw IllegalArgumentException("argument required").
  // The new diagram must open with the text that the Create Diagram buttons
  // give it (`minimalGraphText`).
  // Failure before the fix: the click gives an error with "argument
  // required", and no new diagram opens.
  test("a click on Create new diagram in the palette opens a new diagram"):
    withPalette(): palette =>
      palette.open()
      palette.click("Create new diagram")
      check(!palette.isOpen, "the click on a row did not close the window")
      afterMicrotasks:
        same(palette.listenerErrors, Nil, "Create new diagram threw when the palette ran it")
        check(openedDiagrams(palette).nonEmpty, s"the palette did not open a new diagram: ${palette.routes}")
        same(
          openedDiagrams(palette).map(_.source),
          Seq(Some(minimalGraphText)),
          "the new diagram does not open with the text that the Create Diagram buttons give"
        )

  // The same command, from the keyboard: Enter runs the highlighted row with
  // `visibleCmds(idx).execute()`.
  // Failure: Enter gives an error with "argument required", and no new
  // diagram opens.
  test("Enter on Create new diagram in the palette opens a new diagram"):
    withPalette(): palette =>
      palette.open()
      palette.search("Create new diagram")
      check(
        palette.highlighted.headOption.map(palette.labels).contains("Create new diagram"),
        s"the best match has no highlight: ${palette.highlighted} of ${palette.labels}"
      )
      palette.press("Enter")
      check(!palette.isOpen, "Enter did not close the window")
      afterMicrotasks:
        same(palette.listenerErrors, Nil, "Create new diagram threw when the palette ran it")
        check(openedDiagrams(palette).nonEmpty, s"the palette did not open a new diagram: ${palette.routes}")
        same(
          openedDiagrams(palette).map(_.source),
          Seq(Some(minimalGraphText)),
          "the new diagram does not open with the text that the Create Diagram buttons give"
        )

  // ---------------------------------------------------------------------------
  // The specialized diagrams (docs/structure-editor/analysis.md, M.13).
  // ---------------------------------------------------------------------------

  // The palette has one command for each entry of the menu of the Create
  // Diagram button. A click on a row makes a new diagram in the home language
  // of the notation, with the starter text, and opens it. The web app writes
  // the payload, so the route has no source.
  // Failure: a row is missing, or the click opens no diagram or a diagram with
  // a different text.
  test("each Create new <notation> row in the palette opens a new diagram with the starter text of the notation"):
    withPalette(): palette =>
      SpecializedDiagram.values.foreach: diagram =>
        palette.open()
        palette.click(diagram.commandLabel)
      afterMicrotasks:
        same(palette.listenerErrors, Nil, "a Create new <notation> command threw when the palette ran it")
        val opened = openedDiagrams(palette)
        same(opened.map(_.source), SpecializedDiagram.values.toSeq.map(_ => None), s"the opened diagrams: $opened")
        val sources = opened.map: route =>
          Option(dom.window.localStorage.getItem(s"[StoredString]graph-explorer.project.${route.id}"))
            .map(upickle.default.read[DiagramSnapshot](_).source)
        same(sources, SpecializedDiagram.values.toSeq.map(d => Some(d.starterText)), "the texts of the new diagrams")

  // ---------------------------------------------------------------------------
  // Bug 3: the highlight shows on a row that Enter does not run.
  // ---------------------------------------------------------------------------

  // The old palette found the index of a row by its label. A command in two sections (New node, Create new diagram) got
  // the index of its FIRST copy. At that index two rows showed the highlight, and at the index of the second copy no row
  // showed it. Now the window has each command one time, and the highlight comes from the position of the row.
  // Failure: some positions have two highlighted rows, or none, or the highlight is not on the row that Enter runs.
  test("one row has the highlight at each position, and the arrow keys go through all rows and back to the first"):
    withPalette(): palette =>
      palette.open()
      val labels = palette.labels
      check(labels.size > 20, s"precondition: the window has few rows: $labels")
      same(labels.distinct, labels, "a command shows two times")
      val seen = labels.indices.map: _ =>
        val now = palette.highlighted
        palette.press("ArrowDown")
        now
      same(seen, labels.indices.map(Seq(_)), "the rows with the highlight at each position")
      same(palette.highlighted, Seq(0), "after the last row")
      palette.press("ArrowUp")
      same(palette.highlighted, Seq(labels.size - 1), "ArrowUp on the first row")
      Future.unit

  // ---------------------------------------------------------------------------
  // Bug 4: the palette key is not the command key of the platform.
  // ---------------------------------------------------------------------------

  /** Press a key in `target`, and give back the event. */
  private def pressIn(
      target: dom.EventTarget,
      key:    String,
      meta:   Boolean = false,
      ctrl:   Boolean = false,
      shift:  Boolean = false,
      alt:    Boolean = false
  ): dom.KeyboardEvent =
    val event = keyDown(key, meta, ctrl, shift, alt)
    target.dispatchEvent(event)
    event

  // At first the palette read only `metaKey`, so Ctrl+K did nothing on
  // Windows and Linux. Then it read `metaKey || ctrlKey`. On a Mac, Ctrl+K is
  // the key of "delete to the end of the line" in a text field and in
  // CodeMirror, so the palette took that key from the editor. The palette key
  // is the command key of the platform: ⌘K on a Mac.
  // Failure with `metaKey || ctrlKey`: on a Mac, the palette calls
  // preventDefault for Ctrl+K, and it moves the focus to the search box.
  test("on a Mac, Cmd+K opens the window, and Ctrl+K stays with the text field"):
    withPalette(isMac = true): palette =>
      palette.field.focus()
      val ctrlK = pressIn(palette.field, "k", ctrl = true)
      check(!ctrlK.defaultPrevented, "on a Mac, the palette called preventDefault for Ctrl+K")
      check(dom.document.activeElement eq palette.field, "on a Mac, Ctrl+K moved the focus out of the text field")
      val cmdK = pressIn(palette.field, "k", meta = true)
      check(cmdK.defaultPrevented, "on a Mac, the palette did not take Cmd+K")
      check(palette.isOpen && (dom.document.activeElement eq palette.input), "on a Mac, Cmd+K did not open the window with the focus on its field")
      same(palette.hint, "⌘K", "on a Mac, the hint does not show Cmd+K")
      Future.unit

  // On Windows and Linux, the palette key is Ctrl+K. Meta is the Windows key
  // or the Super key there, and the system uses it.
  // Failure with `metaKey || ctrlKey`: the palette takes Meta+K.
  test("on Windows and Linux, Ctrl+K opens the window, and Meta+K does not"):
    withPalette(isMac = false): palette =>
      palette.field.focus()
      val metaK = pressIn(palette.field, "k", meta = true)
      check(!metaK.defaultPrevented, "off a Mac, the palette called preventDefault for Meta+K")
      check(dom.document.activeElement eq palette.field, "off a Mac, Meta+K moved the focus out of the text field")
      val ctrlK = pressIn(palette.field, "k", ctrl = true)
      check(ctrlK.defaultPrevented, "off a Mac, the palette did not take Ctrl+K")
      check(palette.isOpen && (dom.document.activeElement eq palette.input), "off a Mac, Ctrl+K did not open the window with the focus on its field")
      same(palette.hint, "Ctrl+K", "off a Mac, the hint does not show Ctrl+K")
      Future.unit

  // Shift+⌘K is "delete line" in CodeMirror (Shift-Mod-k). The palette key
  // has no Shift and no Alt, as the ⌘S key has no Alt.
  // Failure before the fix: the palette takes Shift+⌘K and Alt+⌘K from the
  // text field.
  test("the command key with Shift or Alt is not the palette key"):
    withPalette(isMac = true): palette =>
      palette.field.focus()
      val taken = List(
        "Shift+Cmd+K" -> pressIn(palette.field, "K", meta = true, shift = true),
        "Alt+Cmd+K"   -> pressIn(palette.field, "k", meta = true, alt = true)
      ).collect { case (name, event) if event.defaultPrevented => name }
      same(taken, Nil, "the palette took a key with Shift or Alt")
      check(dom.document.activeElement eq palette.field, "a key with Shift or Alt moved the focus to the search box")
      Future.unit

  // ---------------------------------------------------------------------------
  // The window
  // ---------------------------------------------------------------------------

  test("the palette key closes the open window, and the focus goes back"):
    withPalette(isMac = true): palette =>
      palette.field.focus()
      pressIn(palette.field, "k", meta = true)
      check(palette.isOpen, "precondition: the window is not open")
      pressIn(palette.input, "k", meta = true)
      check(!palette.isOpen, "the second Cmd+K did not close the window")
      check(dom.document.activeElement eq palette.field, "the focus did not go back to the text field")
      Future.unit

  test("Escape closes the window, and the next opening starts with an empty search"):
    withPalette(): palette =>
      palette.field.focus()
      palette.open()
      palette.search("zoom")
      palette.press("Escape")
      check(!palette.isOpen, "Escape did not close the window")
      check(dom.document.activeElement eq palette.field, "the focus did not go back to the text field")
      palette.open()
      same(palette.input.value, "", "the text of the second opening")
      Future.unit

  test("the palette key does nothing while a different dialog is open"):
    withPalette(isMac = true): palette =>
      val other = dom.document.createElement("dialog")
      other.setAttribute("open", "")
      palette.box.appendChild(other)
      pressIn(palette.field, "k", meta = true)
      check(!palette.isOpen, "the window opened above a different dialog")
      Future.unit

  test("the results have the commands first, and then the elements of the diagram"):
    withPalette(source = "digraph { a [label=\"Zoom lens\"]; b; a -> b }"): palette =>
      palette.open()
      palette.search("zoom")
      check(palette.titles.take(2) == Seq("Commands", "Elements"), s"the titles are ${palette.titles}")
      check(palette.labels.contains("Zoom lens"), s"the rows are ${palette.labels}")
      Future.unit

  test("a click on an element selects it"):
    withPalette(source = "digraph { a [label=\"Lens\"]; b; a -> b }"): palette =>
      palette.open()
      palette.search("lens")
      palette.click("Lens")
      check(palette.selected == Set[ElementId](NodeId("a")), s"the selection is ${palette.selected}")
      check(!palette.isOpen, "the window did not close")
      Future.unit

  test("a hidden element says that it is hidden, and a click shows it and selects it"):
    withPalette(source = "digraph { a [label=\"Lens\"]; b; a -> b }"): palette =>
      palette.state.hideNodes(Set(NodeId("a")))
      palette.open()
      palette.search("lens")
      val row = palette.rows.find(Menus.labelOf(_) == "Lens")
      check(row.exists(_.textContent.contains("hidden")), s"the row does not say that the element is hidden: ${row.map(_.textContent)}")
      palette.click("Lens")
      check(!palette.state.hiddenElements.now().contains(NodeId("a")), "the element is still hidden")
      check(palette.selected == Set[ElementId](NodeId("a")), s"the selection is ${palette.selected}")
      Future.unit

  test("a click on a diagram opens it"):
    val id = Library.createDiagram("Telescope plan", "digraph { t }")
    withPalette(): palette =>
      palette.open()
      palette.search("telescope")
      palette.click("Telescope plan")
      afterMicrotasks:
        same(openedDiagrams(palette).map(_.id), Seq(id.value), "the diagram that opened")

  test("a search with no match says so, and Enter does nothing"):
    withPalette(): palette =>
      palette.open()
      palette.search("qqqq")
      same(palette.rows.size, 0, "the number of rows")
      val text = dom.document.querySelector(".gx-search-empty")
      check(text != null && text.textContent.contains("qqqq"), "the window does not say that there is no match")
      palette.press("Enter")
      check(palette.isOpen, "Enter closed the window with no result")
      Future.unit
