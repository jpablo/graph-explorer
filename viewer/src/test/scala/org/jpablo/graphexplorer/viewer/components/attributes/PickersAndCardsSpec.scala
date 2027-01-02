package org.jpablo.graphexplorer.viewer.components.attributes

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.{Signal, div, emptyMod, idAttr, render}
import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.router.Router
import org.jpablo.graphexplorer.viewer.components.attributes.views.{colorOptions, colorsWithSuggestions}
import org.jpablo.graphexplorer.viewer.components.rightPanel.RightPanel
import org.jpablo.graphexplorer.viewer.components.{AttributesToolbar, Commands, RouterCommands, TopLevelFrame}
import org.jpablo.graphexplorer.viewer.models.{ArrowId, ElementId, ElementIds, GroupId, NodeId}
import org.jpablo.graphexplorer.viewer.state.{RightPanelSection, ViewTarget, ViewerState}
import org.jpablo.graphexplorer.viewer.utils.KeyEvents.keyDown
import org.jpablo.graphexplorer.viewer.utils.{AppStyles, Menus, MouseEvents, TestHelpers, Waits}
import org.jpablo.graphexplorer.viewer.widgets.MenuLayout
import org.scalajs.dom

import scala.collection.mutable
import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js

/** The pickers of the Inspector and of the selection bar, and the cards of the selection bar, as a person uses them with
  * the mouse, with the keys and with a screen reader.
  *
  * Before, the focus alone opened them, Escape did not close them, and the arrow keys did nothing. The options had no
  * role, and the edge of a panel cut a long list.
  *
  * The cost of a closed picker is in `SelectionCostSpec`. The behavior of each menu is in `PopupMenuSpec`.
  */
class PickersAndCardsSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "PickersAndCardsSpec"

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  override def munitFixtures = List(mockStorageFixture())

  private val source =
    """digraph G {
      |  subgraph cluster_back { label="Back end"; db }
      |  a [shape=hexagon style=filled fillcolor="#bae6fd"]
      |  a -> b [label="calls" style=bold]
      |  a -> db
      |}
      |""".stripMargin

  private final class View(val state: ViewerState, val box: dom.html.Element):
    /** The keys that came to the document. The canvas reads its keys there. */
    val leaked = mutable.Buffer.empty[String]

    def find(selector: String): dom.html.Element =
      Option(box.querySelector(selector)) match
        case Some(e: dom.html.Element) => e
        case _                         => throw AssertionError(s"[$checkPrefix] no $selector in the page")
    def select(ids: ElementId*): Unit = state.selection.set(ElementIds(ids.toSet))
    def inspect(ids: ElementId*): Unit =
      state.rightPanelActiveSection.set(RightPanelSection.inspector)
      select(ids*)
    def arrow: ArrowId = state.fullGraphNow().arrows.values.find(_.target == NodeId("b")).get.id

    def bar: dom.html.Element       = find("#selection-toolbar")
    def inspector: dom.html.Element = find("#inspector")

    def picker(in: dom.Element, attr: String): dom.html.Button =
      Option(in.querySelector(s"[data-gx-attr='$attr']")).flatMap(Menus.buttonsIn(_).headOption)
        .getOrElse(throw AssertionError(s"[$checkPrefix] the row $attr has no picker"))
    def card(name: String): dom.html.Button =
      Menus.cardButtonsIn(bar).find(_.title == name)
        .getOrElse(throw AssertionError(s"[$checkPrefix] no card $name in ${Menus.cardButtonsIn(bar).map(_.title)}"))

    def press(key: String, meta: Boolean = false): Unit =
      dom.document.activeElement.dispatchEvent(keyDown(key, meta = meta)): Unit
    def highlighted: Option[dom.Element] = Menus.opened.flatMap(m => Option(m.querySelector(".gx-menu-row-active")))
    def source: String                   = state.sourceText.now()

  private def focusIsOn(element: dom.Element): Boolean = dom.document.activeElement eq element
  private def focused: String                          = dom.document.activeElement.outerHTML.take(120)
  private def valueOf(option: dom.Element): String     = option.getAttribute("data-gx-option")

  private def withEditor(name: String)(body: View => Future[Unit]): Future[Unit] =
    val owner = ManualOwner()
    val box   = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    dom.document.body.appendChild(box)
    TestHelpers.sharedGraphviz
      .flatMap: graphviz =>
        val state = ViewerState(ViewTarget.diagram(name), graphviz, initialSource = Some(source))(using owner)
        val view  = View(state, box)
        val listener: js.Function1[dom.KeyboardEvent, Unit] = e => { view.leaked += e.key; () }
        Waits
          .settle(state.fullGraphNow().arrowIds.size == 2 && state.nodePlacesNow().nonEmpty, timeoutMs = 10000)
          .flatMap: _ =>
            state.rightPanelActiveSection.set(RightPanelSection.none)
            dom.document.addEventListener("keydown", listener)
            // The real ancestors: the panes cut their content, and the themes read the ids.
            val root = render(
              box,
              TopLevelFrame(
                header = emptyMod,
                leftPanel = div(idAttr := "left-panel"),
                canvas = AttributesToolbar(Signal.fromValue("d"), Commands(state, RouterCommands(Router())), state),
                below = emptyMod,
                rest = RightPanel(state)
              )
            )
            body(view).transform: outcome =>
              // The stored settings outlive the mock storage of a test.
              state.rightPanelActiveSection.set(RightPanelSection.none)
              root.unmount()
              dom.document.removeEventListener("keydown", listener)
              outcome
      .transform: outcome =>
        box.remove()
        owner.killSubscriptions()
        outcome

  /** With the styles of the app, an element with the class `hidden` does not take the focus. */
  private def withStyledEditor(name: String)(body: View => Future[Unit]): Future[Unit] =
    AppStyles.withTheme(Some("islands"))(withEditor(name)(body))

  // ------------------------------------------------------------------ 1. open, move, choose, close

  /** A button with a box, for each place where a person finds one. */
  private val places = List[(String, View => dom.html.Button)](
    "the shapes of the bar"            -> (v => { v.select(NodeId("a")); v.picker(v.bar, "shape") }),
    "the colors of the bar"            -> (v => { v.select(NodeId("a")); v.picker(v.bar, "fillcolor") }),
    "the corners of the Inspector"     -> (v => { v.inspect(NodeId("a")); v.picker(v.inspector, "cornerstyle") }),
    "the colors of the Inspector"      -> (v => { v.inspect(NodeId("a")); v.picker(v.inspector, "fillcolor") }),
    "the styles behind a track"        -> (v => { v.inspect(v.arrow); v.picker(v.inspector, "style") }),
    "the font card"                    -> (v => { v.select(NodeId("a")); v.card("Font") }),
    "the card with the other values"   -> (v => { v.select(NodeId("a")); v.card("More attributes") })
  )

  private def openBoxes: Int = dom.document.querySelectorAll(".gx-menu, .gx-popup-card").length

  for (place, buttonOf) <- places do
    test(s"$place: a click and the arrow key open it, and Escape closes it and gives the focus to its button"):
      withEditor("pickers-open"): view =>
        Future:
          val button = buttonOf(view)
          button.focus()
          check(openBoxes == 0, "the focus alone opened it")
          // `click()` has no mouse, as the click that the browser makes from Enter and Space.
          for (how, open) <- List[(String, () => Unit)](
              "the mouse"     -> (() => MouseEvents.pressAndClick(button)),
              "Enter"         -> (() => button.click()),
              "the arrow key" -> (() => button.dispatchEvent(keyDown("ArrowDown")))
            )
          do
            open()
            check(openBoxes == 1, s"$how opened $openBoxes boxes")
            check(button.getAttribute("aria-expanded") == "true", s"$how: the button does not say that it is open")
            val box = dom.document.getElementById(button.getAttribute("aria-controls"))
            check(box != null && box.contains(dom.document.activeElement), s"$how: the focus is on $focused")
            view.press("Escape")
            check(openBoxes == 0, s"$how: Escape did not close it")
            check(focusIsOn(button), s"$how: after Escape, the focus is on $focused")

    test(s"$place: a press outside closes it, and a press on a different button opens only that one"):
      withEditor("pickers-outside"): view =>
        Future:
          val button = buttonOf(view)
          MouseEvents.pressAndClick(button)
          MouseEvents.pressAt(view.find("#left-panel"))
          check(openBoxes == 0, "a press outside did not close it")
          MouseEvents.pressAndClick(button)
          val other = Menus.buttonsIn(view.box).filter(b => !(b eq button) && b.getClientRects().length > 0).head
          MouseEvents.pressAndClick(other)
          check(openBoxes == 1 && other.getAttribute("aria-expanded") == "true", s"$openBoxes boxes are open")

  test("the keys start at the current value, the arrow keys move, and Enter writes the value"):
    withEditor("pickers-keys"): view =>
      view.select(NodeId("a"))
      val button = view.picker(view.bar, "shape")
      button.focus()
      button.click()
      check(view.highlighted.map(valueOf).contains("hexagon"), s"the keys start at ${view.highlighted.map(valueOf)}")
      val rows = Menus.rowsOf(Menus.opened.get).map(valueOf)
      view.press("ArrowRight")
      view.press("ArrowDown")
      val next = view.highlighted.map(valueOf)
      check(next.contains(rows(rows.indexOf("hexagon") + 9)), s"right and down go to $next")
      check(view.source.contains("hexagon"), "a move wrote a value")
      view.press("Enter")
      check(openBoxes == 0 && focusIsOn(button), s"after Enter, $openBoxes boxes are open, and the focus is on $focused")
      Waits.settle(next.exists(view.source.contains), timeoutMs = 5000).map: _ =>
        check(next.exists(view.source.contains), s"the source has no $next: ${view.source}")

  test("a selection of a different element closes an open picker and an open card"):
    withEditor("pickers-selection"): view =>
      Future:
        for open <- List[View => dom.html.Button](v => v.picker(v.bar, "shape"), _.card("Font")) do
          view.select(NodeId("a"))
          open(view).click()
          check(openBoxes == 1, "precondition: nothing is open")
          view.select(NodeId("b"))
          check(openBoxes == 0, "the box of the first element is still open")

  test("the keys of a track move the focus, and only Enter writes the value"):
    withEditor("pickers-track"): view =>
      view.inspect(NodeId("a"))
      val track   = view.find("#inspector [data-gx-attr='borderstyle'] [role=radiogroup]")
      val options = track.querySelectorAll("[role=radio]").toSeq.map(_.asInstanceOf[dom.html.Element])
      val stops   = options.filter(_.tabIndex == 0)
      check(stops.size == 1 && stops.head.getAttribute("aria-checked") == "true", s"the Tab key finds ${stops.map(_.title)}")
      val before = view.source
      stops.head.focus()
      view.press("ArrowRight")
      check(focusIsOn(options(1)), s"the focus is on $focused")
      check(options.filter(_.tabIndex == 0).map(_.title) == Seq(options(1).title), "the Tab key does not come back to the option with the focus")
      check(view.source == before, "a move of the focus wrote a value")
      view.press("Enter")
      Waits.settle(view.source != before, timeoutMs = 5000).map: _ =>
        check(view.source.contains(valueOf(options(1))), s"the source has no ${valueOf(options(1))}: ${view.source}")
        check(options(1).isConnected && focusIsOn(options(1)), s"after Enter, the focus is on $focused")
        check(options(1).getAttribute("aria-checked") == "true", "the track does not mark the new value")

  test("the last place of a track shows the current value when that value has no place of its own"):
    withEditor("pickers-more"): view =>
      Future:
        view.inspect(view.arrow)
        val more = view.picker(view.inspector, "style")
        check(more.title == "Bold", s"the last place says '${more.title}' for a bold arrow")
        val checkedOptions = view.find("#inspector [data-gx-attr='style']").querySelectorAll("[aria-checked=true]").length
        check(checkedOptions == 0, s"$checkedOptions options of the track are active for a bold arrow")

  // ------------------------------------------------------------------ 2. a screen reader

  test("each picker and each card has a role, a name and a current value for a screen reader"):
    withStyledEditor("pickers-roles"): view =>
      Future:
        def nameOf(e: dom.Element): String = Option(e.getAttribute("aria-label")).getOrElse(e.textContent).trim
        val inBar                          = List[ElementId](NodeId("a"), view.arrow, GroupId("back")).map(id => () => view.select(id))
        val inInspector                    = List[ElementId](NodeId("a"), view.arrow, GroupId("back")).map(id => () => view.inspect(id))
        for show <- inBar ++ inInspector do
          show()
          val buttons = Menus.buttonsIn(view.box).filter(_.getClientRects().length > 0)
          check(buttons.size > 3, s"only ${buttons.size} buttons show")
          for button <- buttons do
            val name = nameOf(button)
            check(name.nonEmpty, s"a button has no name: ${button.outerHTML.take(200)}")
            button.click()
            val box  = dom.document.getElementById(button.getAttribute("aria-controls"))
            val role = box.getAttribute("role")
            check(role == button.getAttribute("aria-haspopup"), s"$name: the button says ${button.getAttribute("aria-haspopup")}, the box is a $role")
            check(nameOf(box).nonEmpty && name.startsWith(nameOf(box)), s"the button is '$name', the box is '${nameOf(box)}'")
            if role == "listbox" then
              val options = Menus.rowsOf(box)
              check(options.forall(_.getAttribute("role") == "option"), s"$name: a row is not an option")
              check(options.forall(nameOf(_).nonEmpty), s"$name: an option has no name")
              val selected = options.filter(_.getAttribute("aria-selected") == "true")
              check(selected.size <= 1, s"$name: ${selected.size} options are selected")
              check(selected.forall(o => name.endsWith(Menus.labelOf(o)) || name.endsWith(nameOf(o)) || name.contains("#")), s"$name: ${selected.map(nameOf)} is selected")
              val active = box.getAttribute("aria-activedescendant")
              check(options.exists(_.id == active), s"$name: no option has the id '$active' of the highlight")
            else
              val controls = box.querySelectorAll("button, input, [role=radiogroup]").toSeq.filter(_.getClientRects().length > 0)
              check(controls.nonEmpty && controls.forall(c => nameOf(c).nonEmpty || c.hasAttribute("title")), s"$name: a control has no name")
            view.press("Escape")

  test("the button of a picker and of a card says its current value"):
    withEditor("pickers-names"): view =>
      Future:
        view.select(NodeId("a"))
        def label(button: dom.html.Button) = button.getAttribute("aria-label")
        check(label(view.picker(view.bar, "shape")) == "Shape: hexagon", s"the shape is '${label(view.picker(view.bar, "shape"))}'")
        check(label(view.card("Font")).matches("Font: .+, 14"), s"the font card is '${label(view.card("Font"))}'")
        check(label(view.card("More attributes")) == "More attributes", s"'${label(view.card("More attributes"))}'")

  // ------------------------------------------------------------------ 3. inside the window

  for theme <- List("islands", "islands-dark", "light") do
    test(s"$theme: each picker and each card is in the window, and no part of the page cuts it or covers it"):
      AppStyles.withTheme(Some(theme)):
        withEditor("pickers-window"): view =>
          Future:
            val (width, height) = (dom.window.innerWidth, dom.window.innerHeight)
            view.find("#top-level").style.height = s"${height}px"
            for
              (where, show) <- List[(String, ElementId => Unit)]("bar" -> (view.select(_)), "Inspector" -> (view.inspect(_)))
              id            <- List[ElementId](NodeId("a"), view.arrow, GroupId("back"))
              _ = show(id)
              // The row at the lower edge of its panel, and the row at the upper edge.
              edge   <- List("end", "start")
              button <- Menus.buttonsIn(view.box).filter(_.getClientRects().length > 0)
            do
              button.asInstanceOf[js.Dynamic].scrollIntoView(js.Dynamic.literal(block = edge))
              MouseEvents.pressAndClick(button)
              val box  = dom.document.getElementById(button.getAttribute("aria-controls"))
              val name = s"${button.getAttribute("aria-label")} ($where)"
              val r    = box.getBoundingClientRect()
              check(r.width > 60 && r.height > 20, s"$name has a size of ${r.width} × ${r.height}")
              check(r.left >= 0 && r.right <= width && r.top >= 0 && r.bottom <= height, s"$name is at ${r.left}, ${r.top}, ${r.right}, ${r.bottom}")
              val (x, y) = (r.left + r.width / 2, r.top + r.height / 2)
              for (px, py) <- List((x, r.top + 2), (x, r.bottom - 3), (r.left + 2, y), (r.right - 3, y)) do
                check(box.contains(dom.document.elementFromPoint(px, py)), s"$name: a different part is at $px, $py")
              val b = button.getBoundingClientRect()
              check(r.top >= b.bottom || r.bottom <= b.top, s"$name covers its button")
              // The list of a picker is never wider than its box.
              check(box.scrollWidth <= box.clientWidth, s"$name: its content is ${box.scrollWidth} wide, the box ${box.clientWidth}")
              MouseEvents.pressAndClick(button)
              check(openBoxes == 0, s"$name does not close")

  // ------------------------------------------------------------------ 4. the keys of the canvas

  test("a key in an open picker and in an open card does not come to the canvas"):
    withEditor("pickers-leak"): view =>
      Future:
        val canvasKeys = List("Delete", "Backspace", "g", "h", " ", "ArrowLeft", "ArrowUp")
        def pressAll(where: String): Unit =
          view.leaked.clear()
          canvasKeys.foreach(view.press(_))
          check(view.leaked.isEmpty, s"$where: the canvas gets ${view.leaked}")

        view.select(NodeId("a"))
        MouseEvents.pressAndClick(view.picker(view.bar, "cornerstyle"))
        pressAll("a picker")
        view.press("k", meta = true)
        check(view.leaked == Seq("k"), "a command key does not come to the page")
        view.press("Escape")

        MouseEvents.pressAndClick(view.card("Font"))
        pressAll("a card")
        val fonts = view.picker(Menus.openedCard.get, "fontname")
        MouseEvents.pressAndClick(fonts)
        pressAll("a picker in a card")
        Menus.opened.foreach(_ => view.press("Escape"))
        // The control with the focus leaves the page, and the browser gives the focus to the page.
        dom.document.activeElement.asInstanceOf[dom.html.Element].blur()
        check(focusIsOn(dom.document.body), "precondition: a part of the page has the focus")
        pressAll("a card with no focus")
        check(Menus.openedCard.isDefined, "the card is closed")
        check(view.state.fullGraphNow().nodeIds.contains(NodeId("a")), "the node is not in the diagram")

  // ------------------------------------------------------------------ cards: the focus and the picker inside

  test("a picker in a card closes before the card"):
    withStyledEditor("pickers-card-keys"): view =>
      Future:
        view.select(NodeId("a"))
        val button = view.card("Font")
        button.focus()
        button.click()
        val card  = Menus.openedCard.get
        val fonts = view.picker(card, "fontname")
        check(focusIsOn(fonts), s"the focus starts on $focused")
        fonts.click()
        check(Menus.opened.isDefined, "the list of the fonts is not open")
        view.press("Escape")
        check(Menus.opened.isEmpty && Menus.openedCard.exists(_ eq card), "one Escape closed the two boxes")
        check(focusIsOn(fonts), s"after the first Escape, the focus is on $focused")
        view.press("Escape")
        check(openBoxes == 0 && focusIsOn(button), s"after the second Escape, the focus is on $focused")

  test("in a card, the keys up and down go through the controls that do not use them"):
    withStyledEditor("pickers-card-arrows"): view =>
      Future:
        view.select(NodeId("a"))
        view.card("More attributes").click()
        def rowOfFocus = Option(dom.document.activeElement.closest("[data-gx-attr]")).map(_.getAttribute("data-gx-attr"))
        val first = rowOfFocus
        view.press("ArrowDown")
        val second = rowOfFocus
        check(first.isDefined && second.isDefined && first != second, s"the focus went from $first to $second")
        // A text box uses the two keys itself, so the focus stays in it.
        view.press("ArrowDown")
        check(rowOfFocus == second, s"from the text box of $second, the focus went to $rowOfFocus")

  test("a card closes when the focus goes out of it, and the focus stays there"):
    withStyledEditor("pickers-card-leave"): view =>
      Future:
        view.select(NodeId("a"))
        view.card("Font").click()
        val next = view.card("More attributes")
        next.focus()
        check(openBoxes == 0, "the card is open with no focus in it")
        check(focusIsOn(next), s"the focus is on $focused")

  test("a pick in a picker of a card keeps the card open"):
    withEditor("pickers-card-pick"): view =>
      view.select(NodeId("a"))
      view.card("Font").click()
      val card = Menus.openedCard.get
      Menus.choose(card.querySelector("[data-gx-attr='fontname']"))(_.title == "Courier New")
      Waits.settle(view.source.contains("Courier"), timeoutMs = 5000).map: _ =>
        check(view.source.contains("Courier"), s"the source has no Courier: ${view.source}")
        check(Menus.openedCard.exists(_ eq card), "the pick closed the card")

  // ------------------------------------------------------------------ 5 and 6. a slider, and its undo

  test("a pull of a slider keeps its card and the slider, and one undo puts back the value of before"):
    withEditor("pickers-slider"): view =>
      view.select(NodeId("a"))
      MouseEvents.pressAndClick(view.card("Border"))
      val card   = Menus.openedCard.get
      val slider = card.querySelector("[data-gx-attr='penwidth'] input[type=range]").asInstanceOf[dom.html.Input]
      val before = view.source
      def pull(values: Int*): Future[Unit] =
        MouseEvents.pressAt(slider)
        slider.focus()
        values.foldLeft(Future.unit): (done, value) =>
          done.flatMap: _ =>
            slider.value = value.toString
            slider.dispatchEvent(new dom.Event("input", js.Dynamic.literal(bubbles = true).asInstanceOf[dom.EventInit]))
            // The slider has steps, so its value can be near `value`.
            val written = s"penwidth=${slider.value}"
            Waits.settle(view.source.contains(written), timeoutMs = 5000).map: _ =>
              check(view.source.contains(written), s"the source has no $written: ${view.source}")
              check(Menus.openedCard.exists(_ eq card), s"the card closed at $value")
              check(slider.isConnected && focusIsOn(slider), s"the slider left the page at $value, the focus is on $focused")
      for
        _ <- pull(2, 3, 4)
        first = view.source
        _ <- pull(5, 6)
        _ = view.state.history.undo()
        _ <- Waits.settle(view.source == first, timeoutMs = 5000)
        _ = check(view.source == first, s"one undo gives ${view.source}")
        _ = check(Menus.openedCard.exists(_ eq card), "the undo closed the card")
        _ = view.state.history.undo()
        _ <- Waits.settle(view.source == before, timeoutMs = 5000)
      yield check(view.source == before, s"the second undo gives ${view.source}")

  // ------------------------------------------------------------------ 7. the look

  for theme <- List("islands", "islands-dark") do
    test(s"$theme: a row of a card has the fields of the Inspector"):
      AppStyles.withTheme(Some(theme)):
        withEditor("pickers-look"): view =>
          Future:
            def look(row: dom.Element): List[String] =
              val field = Menus.buttonsIn(row).head
              field.style.setProperty("transition", "none")
              val style = dom.window.getComputedStyle(field)
              List(s"${field.offsetHeight}px", style.backgroundColor, style.borderRadius, style.fontSize, style.fontWeight)
            view.inspect(NodeId("a"))
            val inspector = look(view.find("#inspector [data-gx-attr='fontname']"))
            view.state.rightPanelActiveSection.set(RightPanelSection.none)
            MouseEvents.pressAndClick(view.card("Font"))
            val card = look(Menus.openedCard.get.querySelector("[data-gx-attr='fontname']"))
            check(card == inspector, s"the card has $card, the Inspector has $inspector")

  // "doublecircle" was a full disc, and "point" and "tapered" were black on the dark theme. Found on 2027-01-01.
  test("islands-dark: the pictures of the options have the color of the text, and only a full shape has a fill"):
    AppStyles.withTheme(Some("islands-dark")):
      withEditor("pickers-pictures"): view =>
        Future:
          def parts(option: dom.html.Element) =
            option.querySelectorAll("svg :is(path, circle, ellipse, polygon, polyline, rect, line, text)").toSeq
          def fillOf(part: dom.Element) = dom.window.getComputedStyle(part).getPropertyValue("fill")
          view.inspect(NodeId("a"))
          Menus.withOptions(view.find("#inspector [data-gx-attr='shape']")): options =>
            val black = options.filter(parts(_).exists(fillOf(_) == "rgb(0, 0, 0)")).map(valueOf)
            check(black.isEmpty, s"these shapes have black parts: $black")
            for (shape, full) <- List("doublecircle" -> false, "point" -> true) do
              val fills = options.filter(valueOf(_) == shape).flatMap(parts(_).map(fillOf))
              check(fills.nonEmpty && fills.forall(_ != "none") == full, s"$shape has the fills $fills")
          view.inspect(view.arrow)
          Menus.withOptions(view.find("#inspector [data-gx-attr='style']")): options =>
            val black = options.filter(parts(_).exists(fillOf(_) == "rgb(0, 0, 0)")).map(valueOf)
            check(options.exists(valueOf(_) == "tapered"), s"no tapered in ${options.map(valueOf)}")
            check(!black.contains("tapered"), "the picture of tapered is black")

  test("the palette has one column for each hue and one line for each shade"):
    val lines = colorOptions.map(_.name).grouped(MenuLayout.hues).toList
    def split(name: String) = name.splitAt(name.lastIndexWhere(!_.isDigit) + 1)
    check(lines.size == 11 && lines.last.size == MenuLayout.hues, s"the palette has ${lines.size} lines, the last one has ${lines.last.size} colors")
    check(lines.forall(_.map(split(_)._2).distinct.size == 1), s"a line has different shades: ${lines.head}")
    check(lines.map(_.map(split(_)._1)).distinct.size == 1, s"a column has different hues: ${lines.take(2)}")
    check(colorsWithSuggestions == MenuLayout.Colors(suggested = 11), s"$colorsWithSuggestions")

end PickersAndCardsSpec
