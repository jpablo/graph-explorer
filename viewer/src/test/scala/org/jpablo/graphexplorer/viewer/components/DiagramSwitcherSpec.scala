package org.jpablo.graphexplorer.viewer.components

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.{div, idAttr, render}
import munit.FunSuite
import org.jpablo.graphexplorer.library.{BrowserLibrary, DiagramCardInfo, DiagramSummary, Library, LibraryIndex, LoggedChecks}
import org.jpablo.graphexplorer.router.Router
import org.jpablo.graphexplorer.viewer.backends.DiagramFormat
import org.jpablo.graphexplorer.viewer.backends.graphviz.DotExamples
import org.jpablo.graphexplorer.viewer.models.DiagramId
import org.jpablo.graphexplorer.viewer.state.{DiagramLoadStatus, DiagramSnapshot, ViewerState, ViewTarget}
import org.jpablo.graphexplorer.viewer.utils.{AppStyles, CommandWindows, DiagramLists, Menus, TestHelpers}
import org.jpablo.graphexplorer.viewer.utils.KeyEvents.keyDown
import org.jpablo.graphexplorer.viewer.utils.Waits.{after, settle}
import org.scalajs.dom

import scala.collection.mutable
import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js

/** The list of the diagrams that the title of the title bar opens, in the web app.
  *
  * The left panel had this list as its section "Library". There, it was beside the contents of one diagram, and the
  * title bar had a second "Library".
  */
class DiagramSwitcherSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "DiagramSwitcherSpec"

  override def munitFixtures = List(mockStorageFixture())

  // ------------------------------------------------------------ the cards (pure)

  private val (one, two, three) = (DiagramId("one"), DiagramId("two"), DiagramId("three"))

  private def info(name: String, problem: Option[String] = None) = DiagramCardInfo(DiagramFormat.DOT, name, None, problem)

  private val known = DiagramChoices.Known(
    LibraryIndex(
      List(
        DiagramSummary(one, "Release plan", lastModified = 10, createdAt = 90),
        DiagramSummary(two, "Untitled", lastModified = 20, createdAt = 20),
        DiagramSummary(three, "The plan", lastModified = 30, createdAt = 30)
      )
    ),
    Map(one -> info("An old title"), two -> info("Plan of the source"), three -> info("The plan", Some("The file is missing")))
  )

  private def choicesFor(open: Option[Place]) = DiagramChoices.of(known, open, Some("Release plan"))

  private def cardsFor(
      term:    String,
      open:    Option[Place] = Some(Place.InLibrary(one)),
      visited: Vector[Place] = Vector.empty,
      filter:  SwitcherFilter = SwitcherFilter.All
  ): SwitcherCards =
    SwitcherCards.of(choicesFor(open), open.toVector ++ visited, filter, term)

  private def spot(id: DiagramId) = SwitcherSpot.Card(Place.InLibrary(id))

  test("the open diagram is the first card, then the visited ones, and then the last change"):
    same(cardsFor("  ").diagrams.map(_.name), Vector("Release plan", "The plan", "Plan of the source"))
    same(cardsFor("", visited = Vector(Place.InLibrary(two))).diagrams.map(_.place), Vector(one, two, three).map(Place.InLibrary(_)))
    same(cardsFor("").cards.filter(_.isOpen).map(_.place), Vector(Place.InLibrary(one)), "the mark")
    same(cardsFor("").start, Some(spot(one)), "the highlight")
    same(cardsFor("").diagrams.map(_.problem), Vector(None, Some("The file is missing"), None), "the problem of a file")

  test("the examples are in the order of the Examples page, also after a visit"):
    val slug  = DotExamples.slugFor(DotExamples.shownExamples.keys.toVector(3))
    val cards = cardsFor("", open = Some(Place.Example(slug)))
    same(cards.examples.map(_.name.nonEmpty).size, DotExamples.shownExamples.size)
    same(cards.examples.indexWhere(_.isOpen), 3, "the mark")
    same(cards.start, Some(SwitcherSpot.Card(Place.Example(slug))), "the highlight")

  test("a word keeps the diagrams and the examples that match, and the best match is the first card of its section"):
    val cards = cardsFor("plan")
    same(cards.diagrams.map(_.place), Vector(two, one, three).map(Place.InLibrary(_)))
    same(cards.start, Some(spot(two)), "the highlight")
    same(cardsFor("old").diagrams, Vector.empty, "the title of the view is newer than the name in the library")
    val example = DotExamples.shownExamples.keys.head
    same(cardsFor(example).examples.headOption.map(_.name), Some(example))

  test("the filter keeps one section, with and without a word"):
    for term <- Seq("", "a") do
      check(cardsFor(term, filter = SwitcherFilter.Diagrams).examples.isEmpty, s"'$term': an example is a diagram of the person")
      check(cardsFor(term, filter = SwitcherFilter.Diagrams).diagrams.nonEmpty, s"'$term': no diagrams")
      check(cardsFor(term, filter = SwitcherFilter.Examples).diagrams.isEmpty, s"'$term': a diagram of the person is an example")
      check(cardsFor(term, filter = SwitcherFilter.Examples).examples.nonEmpty, s"'$term': no examples")

  test("New diagram has no highlight at the start"):
    for cards <- Seq(cardsFor(""), cardsFor("plan"), cardsFor("qqq zebra"), cardsFor("", open = None)) do
      check(!cards.start.contains(SwitcherSpot.Create), s"Enter makes a diagram: $cards")
    same(cardsFor("qqq zebra").start, None, "a word with no match")

  // The two sections, with two cards on one line:  a b / c — d e / f — New diagram
  private val (sixCards, sixSpots) =
    def choice(name: String) = DiagramChoice(Place.InLibrary(DiagramId(name)), name, isOpen = false)
    (
      SwitcherCards(Vector("a", "b", "c").map(choice), Vector("d", "e", "f").map(choice), isSearch = false),
      Vector("a", "b", "c", "d", "e", "f").map(name => SwitcherSpot.Card(Place.InLibrary(DiagramId(name)))) :+ SwitcherSpot.Create
    )

  test("the keys up and down go from line to line, and each section starts a new line"):
    val Vector(a, b, c, d, e, f, create) = sixSpots: @unchecked
    def down(from: SwitcherSpot)         = sixCards.move("ArrowDown", Some(from), columns = 2)
    def up(from: SwitcherSpot)           = sixCards.move("ArrowUp", Some(from), columns = 2)
    same(Seq(a, b, c, d, e, f, create).map(down), Seq(c, c, d, f, f, create, a).map(Some(_)), "down")
    same(Seq(a, b, c, d, e, f, create).map(up), Seq(create, create, a, c, c, d, f).map(Some(_)), "up")

  test("the keys at the sides go through all the cards as a ring, for each number of columns"):
    for columns <- 0 to 8 do
      val right = sixSpots.map(from => sixCards.move("ArrowRight", Some(from), columns))
      same(right, (sixSpots.tail :+ sixSpots.head).map(Some(_)), s"$columns columns, right")
      same(sixSpots.tail.map(from => sixCards.move("ArrowLeft", Some(from), columns)), sixSpots.init.map(Some(_)), s"$columns columns, left")
    same(sixCards.move("ArrowDown", None, 2), sixSpots.headOption, "down with no highlight")
    same(sixCards.move("ArrowUp", None, 2), sixSpots.lastOption, "up with no highlight")
    same(sixCards.move("x", sixSpots.headOption, 2), None, "a letter")

  // ------------------------------------------------------------ the list on the page

  /** The source of the open diagram. The diagram has the default name, so the title is the one that the source declares. */
  private def openSource(title: String): String =
    s"digraph G {\n  label=\"$title\"\n  a\n}"

  private val charlieSource = "digraph G {\n  c\n}"

  private final class Page(
      val state:   ViewerState,
      val box:     dom.html.Element,
      val open:    DiagramId,
      val bravo:   DiagramId,
      val charlie: DiagramId
  ):
    /** The keys that came to the document. The canvas reads its keys there. */
    val leaked = mutable.Buffer.empty[String]

    def title: dom.html.Button = DiagramLists.button(box)
    def path: String           = dom.window.location.pathname

    def highlighted: Seq[String] =
      DiagramLists.opened.toSeq.flatMap(_.querySelectorAll(".gx-card-active, .gx-menu-row-active").toSeq).map(Menus.labelOf)

    def write(text: String): Unit =
      DiagramLists.field.value = text
      DiagramLists.field.dispatchEvent(dom.Event("input", new dom.EventInit { bubbles = true }))

    /** Press a key at the element with the focus. */
    def press(key: String, meta: Boolean = false): dom.KeyboardEvent =
      val event = keyDown(key, meta = meta)
      dom.document.activeElement.dispatchEvent(event)
      event

  /** Make three diagrams in an empty browser library, show the title bar of the first one, and run `body` after the view
    * loads.
    */
  private def withPage(body: Page => Future[Unit]): Future[Unit] =
    val startHref = dom.window.location.href
    val owner     = ManualOwner()
    val box       = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    BrowserLibrary.indexNow().diagrams.foreach(d => BrowserLibrary.deleteDiagram(d.id))
    val open    = BrowserLibrary.createDiagram(DiagramSnapshot.defaultDiagramName, openSource("Open one"))
    val bravo   = BrowserLibrary.createDiagram("Bravo", "digraph G {\n  b\n}")
    val charlie = BrowserLibrary.createDiagram("Charlie", charlieSource)
    withGraphvizAsync: graphviz =>
      val state    = ViewerState(ViewTarget.Diagram(open), graphviz)(using owner)
      val commands = Commands(state, RouterCommands(Router()))
      dom.document.body.appendChild(box)
      val root = render(box, div(idAttr := "top-level", Toolbar(state.displayTitle, commands, state, isMac = true)))
      val page = Page(state, box, open, bravo, charlie)
      val listener: js.Function1[dom.KeyboardEvent, Unit] = e => { page.leaked += e.key; () }
      dom.document.body.addEventListener("keydown", listener)
      // A wait after the load, so that a later write of the index gives a new `lastModified`.
      settle(state.loadStatus.now() != DiagramLoadStatus.Loading)
        .flatMap(_ => after(20))
        .flatMap: _ =>
          check(!Library.isDesktop, "precondition: the library is not the browser library")
          same(page.title.textContent.trim, "Open one", "precondition: the title")
          body(page)
        .transform: outcome =>
          dom.document.body.removeEventListener("keydown", listener)
          root.unmount()
          owner.killSubscriptions()
          dom.window.history.replaceState(null, "", startHref)
          outcome
    .transform: outcome =>
      box.remove()
      outcome

  test("a click on the title opens the grid, with the diagrams, the examples, and a mark on the open diagram"):
    withPage: page =>
      check(DiagramLists.opened.isEmpty, "the grid is in the page before the click")
      page.title.click()
      same(DiagramLists.names.headOption, Some("Open one"))
      same(DiagramLists.names.toSet, Set("Charlie", "Bravo", "Open one"))
      same(DiagramLists.examples.map(Menus.labelOf), DotExamples.shownExamples.keys.toSeq, "the examples")
      same(DiagramLists.marked, Seq("Open one"), "the mark")
      same(DiagramLists.row("Open one").map(_.getAttribute("aria-current")), Some("true"))
      same(page.highlighted, Seq("Open one"), "the highlight")
      same(DiagramLists.opened.toSeq.flatMap(Menus.rowsOf).map(Menus.labelOf), Seq("New diagram"))
      check(dom.document.activeElement eq DiagramLists.field, "the field does not have the focus")
      page.title.click()
      check(DiagramLists.opened.isEmpty, "the second click did not close the grid")
      Future.unit

  test("a card shows the drawing of its diagram"):
    withPage: page =>
      AppStyles.withTheme(Some("islands")):
        page.title.click()
        def drawn(name: String) = DiagramLists.row(name).exists(_.querySelector(".gx-card-drawing svg:not(.skeleton)") != null)
        settle(Seq("Open one", "Bravo", "Charlie").forall(drawn)).map: _ =>
          for (name, node) <- Seq("Open one" -> "a", "Bravo" -> "b", "Charlie" -> "c") do
            val drawing = DiagramLists.row(name).map(_.querySelector(".gx-card-drawing").textContent).getOrElse("")
            check(drawing.contains(node), s"$name: the card does not show the node $node: '${drawing.trim}'")

  test("a click on an example opens it, and the library gets no copy"):
    withPage: page =>
      page.title.click()
      val (name, before) = (DotExamples.shownExamples.keys.head, Library.indexNow().diagrams.size)
      DiagramLists.examples.find(Menus.labelOf(_) == name).foreach(_.click())
      same(page.path, s"/example/${DotExamples.slugFor(name)}", "the address")
      same(Library.indexNow().diagrams.size, before, "the diagrams of the library")
      Future.unit

  test("the filter shows one section, and the field keeps the focus"):
    withPage: page =>
      page.title.click()
      def press(label: String): Unit =
        DiagramLists.opened.toSeq
          .flatMap(_.querySelectorAll(".gx-switcher-filter button").toSeq)
          .collectFirst { case b: dom.html.Button if b.textContent == label => b }
          .foreach(_.click())
      press("Examples")
      same((DiagramLists.names.size, DiagramLists.examples.size), (0, DotExamples.shownExamples.size), "Examples")
      press("My diagrams")
      same((DiagramLists.names.size, DiagramLists.examples.size), (3, 0), "My diagrams")
      press("All")
      same((DiagramLists.names.size, DiagramLists.examples.size), (3, DotExamples.shownExamples.size), "All")
      check(dom.document.activeElement eq DiagramLists.field, "the field lost the focus")
      Future.unit

  test("a click on a row opens its diagram, and closes the list"):
    withPage: page =>
      check(DiagramLists.pick(page.box, "Bravo"), "precondition: no row Bravo")
      same(page.path.split('/').last, page.bravo.value, "the address")
      check(DiagramLists.opened.isEmpty, "the list stays open")
      Future.unit

  test("a click on the open diagram only closes the list"):
    withPage: page =>
      val before = (page.path, dom.window.history.length)
      check(DiagramLists.pick(page.box, "Open one"), "precondition: no row of the open diagram")
      same((page.path, dom.window.history.length), before, "the address")
      check(DiagramLists.opened.isEmpty, "the list stays open")
      Future.unit

  test("a person finds a diagram with the keys, and the canvas does not get them"):
    withPage: page =>
      page.title.focus()
      page.title.dispatchEvent(keyDown("ArrowDown"))
      check(DiagramLists.opened.isDefined, "the arrow key did not open the list")
      page.press("ArrowRight")
      same(page.highlighted, DiagramLists.names.slice(1, 2), "after right")
      page.write("char")
      same(DiagramLists.names, Seq("Charlie"))
      same(page.highlighted, Seq("Charlie"), "the best match")
      page.press("h")
      same(page.leaked.toSeq, Nil, "the keys that came to the page")
      page.press("Enter")
      same(page.path.split('/').last, page.charlie.value, "the address")
      check(dom.document.activeElement eq page.title, "the focus did not go back to the title")
      Future.unit

  test("the command key + K closes the list and opens the command window"):
    withPage: page =>
      page.title.click()
      page.press("k", meta = true)
      check(CommandWindows.field.exists(_ eq dom.document.activeElement), "the command window does not have the focus")
      check(DiagramLists.opened.isEmpty, "the list stays open behind the command window")
      page.press("Escape")
      Future.unit

  test("Escape closes the list, and the next opening has an empty field"):
    withPage: page =>
      page.title.click()
      page.write("bravo")
      page.press("Escape")
      check(DiagramLists.opened.isEmpty, "Escape did not close the list")
      page.title.click()
      same((DiagramLists.field.value, DiagramLists.names.size), ("", 3))
      Future.unit

  test("a word with no match says so, and Enter does not make a diagram"):
    withPage: page =>
      page.title.click()
      page.write("qqq zebra")
      same((DiagramLists.names.size, DiagramLists.examples.size), (0, 0))
      check(
        DiagramLists.opened.exists(_.textContent.contains("No diagrams and no examples match “qqq zebra”")),
        "the grid does not say why it is empty"
      )
      val before = (page.path, Library.indexNow().diagrams.size)
      page.press("Enter")
      same((page.path, Library.indexNow().diagrams.size), before, "Enter made a diagram")
      Future.unit

  test("New diagram makes a diagram and opens it"):
    withPage: page =>
      page.title.click()
      // The open diagram is on the first line, and New diagram is the last line.
      page.press("ArrowUp")
      same(page.highlighted, Seq("New diagram"))
      page.press("Enter")
      same(Library.indexNow().diagrams.size, 4, "the diagrams of the library")
      val made = Library.indexNow().diagrams.map(_.id).filterNot(Set(page.open, page.bravo, page.charlie))
      same(made.map(_.value), List(page.path.split('/').last), "the address is not the new diagram")
      Future.unit

  test("the title and the open list follow the source, the new diagrams and the deleted diagrams"):
    withPage: page =>
      page.title.click()
      page.state.sourceText.set(openSource("Open two"))
      afterMicrotasks:
        same(page.title.textContent.trim, "Open two", "the title")
        same(DiagramLists.names.headOption, Some("Open two"), "the open card")
        same(DiagramLists.marked, Seq("Open two"), "the mark")
        BrowserLibrary.createDiagram("Delta", "digraph G {\n  d\n}")
        BrowserLibrary.deleteDiagram(page.bravo)
      .flatMap: _ =>
        afterMicrotasks:
          // The list can read the name of the new diagram before its payload is there, so this test does not check it.
          val names = DiagramLists.names
          same((names.size, names.head, names.last), (3, "Open two", "Charlie"), "the new diagram is not the second one, or Bravo stays")

  // In the web app, each write of a diagram writes the index again with a new `lastModified`. The list shows nothing of
  // that, so its rows must stay: a new row under the pointer loses a click.
  test("a write that moves only the lastModified of a diagram keeps the rows"):
    withPage: page =>
      page.title.click()
      val before = DiagramLists.rows
      def times  = Library.indexNow().diagrams.map(_.lastModified)
      val old    = times
      Library.storeDiagram(page.charlie, DiagramSnapshot.minimal(Some(charlieSource)).copy(name = "Charlie"))
      check(times != old, "precondition: the write did not change the index")
      afterMicrotasks:
        val now = DiagramLists.rows
        same(before.count(card => now.exists(_ eq card)), 3, "the cards that are the same DOM nodes")

  for theme <- Seq("islands", "islands-dark", "drafting", "light") do
    test(s"$theme: a long name stays on one line of its card, and ends with an ellipsis"):
      val longName = "Type hierarchy: Cats type classes, all their instances, and the laws of each one of them"
      withPage: page =>
        AppStyles.withTheme(Some(theme)):
          page.state.sourceText.set(openSource(longName))
          page.title.click()
          afterMicrotasks:
            val card = DiagramLists.row(longName).getOrElse(throw AssertionError("precondition: no card with the long name"))
            val name = card.querySelector(".gx-menu-text")
            val grid = DiagramLists.opened.get.getBoundingClientRect()
            check(card.getBoundingClientRect().right <= grid.right, s"$theme: the card goes past the grid")
            check(name.scrollWidth > name.clientWidth, s"$theme: the name is not cut: ${name.scrollWidth} in ${name.clientWidth} px")
            same(dom.window.getComputedStyle(name).getPropertyValue("text-overflow"), "ellipsis")
            check(name.getBoundingClientRect().height < 20, s"$theme: the name has more than one line")
            check(grid.top >= page.title.getBoundingClientRect().bottom, s"$theme: the grid covers the title")

  test("many diagrams scroll, and the field and New diagram stay in view"):
    withPage: page =>
      (1 to 40).foreach(i => BrowserLibrary.createDiagram(s"Filler $i", s"digraph F$i { f$i }"))
      AppStyles.withTheme(Some("islands")):
        page.title.click()
        afterMicrotasks:
          def grid = DiagramLists.opened.get.getBoundingClientRect()
          def inView(e: dom.Element) =
            val box = e.getBoundingClientRect()
            box.top >= grid.top && box.bottom <= grid.bottom
          same(DiagramLists.names.size, 43)
          check(grid.height <= 620, s"the grid is ${grid.height} px high")
          check(inView(DiagramLists.row("Open one").get), "the open diagram is not in view")
          check(inView(DiagramLists.field), "the field is not in view")
          check(inView(Menus.rowsOf(DiagramLists.opened.get).last), "New diagram is not in view")
          // The step down goes to the card under this one, and a card out of view comes into view.
          page.press("ArrowDown")
          val columns = DiagramLists.names.indexOf(page.highlighted.head)
          check(columns > 1, s"the key down went $columns cards forward")
          (1 to 9).foreach(_ => page.press("ArrowDown"))
          same(DiagramLists.names.indexOf(page.highlighted.head), 10 * columns, "ten lines down")
          check(inView(DiagramLists.row(page.highlighted.head).get), "the highlight is not in view")
