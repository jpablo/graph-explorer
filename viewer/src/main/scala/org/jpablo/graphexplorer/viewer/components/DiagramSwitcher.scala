package org.jpablo.graphexplorer.viewer.components

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.library.{FileText, Library, ShownFile}
import org.jpablo.graphexplorer.viewer.backends.DefaultDiagramLanguages
import org.jpablo.graphexplorer.viewer.backends.graphviz.Graphviz
import org.jpablo.graphexplorer.viewer.domUtils.ariaActiveDescendant
import org.jpablo.graphexplorer.viewer.widgets.{MenuOpening, MenuPlace, Popup, PopupButton}
import org.scalajs.dom
import org.scalajs.dom.KeyValue

import scala.concurrent.ExecutionContext.Implicits.global
import scala.scalajs.js

/** The title of the open diagram. A click on it opens the grid of the diagrams and the examples.
  *
  * The title bar has the path "Library › this diagram". Thus the list of the other diagrams belongs to the title. The
  * left panel has only the contents of this diagram.
  *
  * A diagram with a file shows the file beside its title, so that the person always knows which file is open.
  *
  * The title bar mounts this part one time, and gives it the views one after the other in `views`.
  *
  * @param diagramName the title to show
  */
def DiagramSwitcher(views: Signal[DiagramView], diagramName: Signal[String]): Div =
  val file: Signal[Option[ShownFile]] =
    views.flatMapSwitch(_.state.documentSession).map(_.map(open => Library.shownFile(open.path))).distinct
  def beside(part: (ShownFile, String) => Option[HtmlElement]) =
    child.maybe <-- file.combineWithFn(diagramName)((file, name) => file.flatMap(part(_, name)))
  PopupButton("dialog")(
    idAttr := "diagram-switcher",
    cls    := "gx-title-button",
    title <-- file.map(file => ("Open a different diagram" +: file.map(_.path).toList).mkString("\n")),
    beside(FileText.beforeTitle),
    span(cls := "gx-title-text", text <-- diagramName),
    beside(FileText.afterName),
    UnsavedMark(views.flatMapSwitch(_.state.documentDirty)),
    beside(FileText.afterTitle),
    i(cls := "bi bi-chevron-down", aria.hidden := true)
  )(
    onOpen = () => (),
    // All the views of a window have one graph engine, so a switch of the view keeps the box.
    box = popup => div(cls := "contents", child <-- views.map(_.state.graphviz).distinct.map(SwitcherBox(views, popup, _)))
  )

/** The sections that the grid shows. */
enum SwitcherFilter(val label: String) derives CanEqual:
  case All      extends SwitcherFilter("All")
  case Diagrams extends SwitcherFilter("My diagrams")
  case Examples extends SwitcherFilter("Examples")

/** A part of the grid that can have the highlight. */
enum SwitcherSpot derives CanEqual:
  case Card(place: Place)

  /** "New diagram" */
  case Create

/** The cards of the grid, and after them "New diagram".
  *
  * @param diagrams the cards of the first section
  * @param examples the cards of the second section
  * @param isSearch true when the person typed a word. Then the best match is the first card of its section.
  */
final case class SwitcherCards(diagrams: Vector[DiagramChoice], examples: Vector[DiagramChoice], isSearch: Boolean) derives CanEqual:

  val cards: Vector[DiagramChoice] = diagrams ++ examples

  def has(spot: SwitcherSpot): Boolean =
    spot match
      case SwitcherSpot.Card(place) => cards.exists(_.place == place)
      case SwitcherSpot.Create      => true

  /** The highlight before the person moves it: the best match, or the open diagram.
    *
    * It is never "New diagram". Thus Enter after a word with no match does not make a diagram.
    */
  def start: Option[SwitcherSpot] =
    (if isSearch then cards.headOption else cards.find(_.isOpen)).map(card => SwitcherSpot.Card(card.place))

  /** The highlight after a key, or None for a key that does not move it.
    *
    * Each section starts a new line of the grid. "New diagram" is the last line. The lines and the cards are a ring.
    *
    * @param columns the number of cards on one line
    */
  def move(key: String, now: Option[SwitcherSpot], columns: Int): Option[SwitcherSpot] =
    val lines: Vector[Vector[SwitcherSpot]] =
      Vector(diagrams, examples).flatMap(_.map(card => SwitcherSpot.Card(card.place)).grouped(columns.max(1))) :+ Vector(SwitcherSpot.Create)
    val spots = lines.flatten
    def around[A](items: Vector[A], at: Int): A = items(((at % items.size) + items.size) % items.size)
    // With no highlight, a step forward gives the first part, and a step back gives the last one.
    def step(by: Int): SwitcherSpot =
      now.map(spots.indexOf).filter(_ >= 0).fold(if by > 0 then spots.head else spots.last)(at => around(spots, at + by))
    def stepLine(by: Int): SwitcherSpot =
      val place = for spot <- now; line <- lines.indices.find(lines(_).contains(spot)) yield (line, lines(line).indexOf(spot))
      place.fold(step(by)): (line, column) =>
        val next = around(lines, line + by)
        next(column.min(next.size - 1))
    key match
      case KeyValue.ArrowDown  => Some(stepLine(1))
      case KeyValue.ArrowUp    => Some(stepLine(-1))
      case KeyValue.ArrowRight => Some(step(1))
      case KeyValue.ArrowLeft  => Some(step(-1))
      case _                   => None

object SwitcherCards:

  def of(choices: DiagramChoices, visited: Vector[Place], filter: SwitcherFilter, term: String): SwitcherCards =
    val words = SearchResults.words(term)
    def found(section: SwitcherFilter, all: Vector[DiagramChoice]): Vector[DiagramChoice] =
      if filter != SwitcherFilter.All && filter != section then Vector.empty
      else if words.isEmpty then all
      // A card shows its file, so a word can also be a part of the path.
      else SearchResults.best(words, all.toList)(_.name, _.file.fold("")(_.text)).toVector
    SwitcherCards(
      found(SwitcherFilter.Diagrams, DiagramChoices.recentFirst(choices.diagrams, visited)),
      found(SwitcherFilter.Examples, choices.examples),
      isSearch = words.nonEmpty
    )

/** True when an arrow key at the sides moves the highlight, and not the cursor of the search field.
  *
  * At the end of the text, the right key has no other use. The left key belongs to the text until the person moves the
  * highlight.
  */
private def movesSideways(key: String, field: dom.html.Input, moved: Boolean): Boolean =
  val isEmpty = field.value.isEmpty
  val atEnd   = field.selectionStart == field.value.length && field.selectionEnd == field.value.length
  key match
    case KeyValue.ArrowRight => isEmpty || atEnd
    case KeyValue.ArrowLeft  => isEmpty || (moved && atEnd)
    case _                   => true

/** The open grid: a search field, a filter, the cards, and "New diagram".
  *
  * The focus stays in the field. The arrow keys move the highlight, and Enter runs it.
  */
private def SwitcherBox(views: Signal[DiagramView], popup: Popup, graphviz: Graphviz): HtmlElement =
  // These values belong to this opening.
  val term   = Var("")
  val filter = Var(SwitcherFilter.All)
  // The part that the person moved the highlight to. None for the start.
  val moved     = Var(Option.empty[SwitcherSpot])
  val pictures  = DiagramPictures(graphviz)
  val languages = DefaultDiagramLanguages(graphviz)

  /** All the values of a view come through one `flatMapSwitch`. Thus the grid never shows the mark of one view with the
    * title of a different view.
    */
  val cards: Signal[SwitcherCards] =
    views
      .flatMapSwitch: view =>
        val state = view.state
        // Each view reads the names again, because an edit of the view before it can change a title and no id.
        val known = DiagramChoices.Known.signal(languages)
        // `known` gives a value after each change of the library, and the place of a file can change then.
        known
          .combineWith(state.displayTitle, view.commands.routerCmds.visited)
          .map: (known, title, visited) =>
            val open = Place.of(state.target)
            (DiagramChoices.of(known, open, Some(title)), open.toVector ++ visited.flatMap(Place.of(_)))
      .combineWithFn(filter.signal, term.signal):
        case ((choices, visited), filter, term) => SwitcherCards.of(choices, visited, filter, term)
      .distinct

  val active: Signal[Option[SwitcherSpot]] =
    moved.signal.combineWithFn(cards)((moved, cards) => moved.filter(cards.has).orElse(cards.start)).distinct

  val listId = s"${popup.id}-list"
  def spotId(spot: SwitcherSpot): String =
    spot match
      case SwitcherSpot.Card(Place.InLibrary(id))     => s"${popup.id}-diagram-${id.value}"
      case SwitcherSpot.Card(Place.OpenFile(session)) => s"${popup.id}-file-${session.value}"
      case SwitcherSpot.Card(Place.Example(slug))     => s"${popup.id}-example-$slug"
      case SwitcherSpot.Create                        => s"${popup.id}-create"

  /** Close the grid, and then run the part, as a menu does. */
  def run(spot: SwitcherSpot, view: DiagramView): Unit =
    popup.close(giveFocusBack = true)
    spot match
      // The view already shows this diagram.
      case SwitcherSpot.Card(place) => if !Place.of(view.state.target).contains(place) then view.commands.routerCmds.openPlace(place)
      case SwitcherSpot.Create      => view.commands.routerCmds.createDiagram.execute()

  def option(spot: SwitcherSpot, activeClass: String): Seq[Modifier[HtmlElement]] =
    val isActive = active.map(_.contains(spot)).distinct
    Seq(
      role   := "option",
      idAttr := spotId(spot),
      cls(activeClass) <-- isActive,
      aria.selected <-- isActive,
      // A move of the pointer, and not its place: a scroll with the keys puts a different card under a pointer at rest.
      onMouseMove --> { _ => if !moved.now().contains(spot) then moved.set(Some(spot)) },
      // The field keeps the focus.
      onMouseDown.preventDefault --> Observer.empty,
      onClick(_.sample(views)) --> (view => run(spot, view)),
      inContext { thisNode =>
        isActive --> { on =>
          if on then thisNode.ref.asInstanceOf[js.Dynamic].scrollIntoView(js.Dynamic.literal(block = "nearest"))
        }
      }
    )

  def section(name: SwitcherFilter, choices: SwitcherCards => Vector[DiagramChoice]): Div =
    div(
      role       := "group",
      aria.label := name.label,
      cls        := "gx-switcher-section",
      hidden <-- cards.map(choices(_).isEmpty).distinct,
      div(cls := "gx-menu-title", aria.hidden := true, name.label),
      div(
        cls := "gx-cards",
        // A card stays in the page while it is a result, so a new letter does not draw its preview again.
        children <-- cards
          .map(choices)
          .distinct
          .split(_.place)((place, first, choice) =>
            DiagramCard(first, choice, pictures)(option(SwitcherSpot.Card(place), "gx-card-active"))
          )
      )
    )

  val rows = div(
    cls := "gx-switcher-diagrams",
    pictures.look,
    section(SwitcherFilter.Diagrams, _.diagrams),
    section(SwitcherFilter.Examples, _.examples),
    child.maybe <-- cards
      .combineWithFn(term.signal, filter.signal): (cards, term, filter) =>
        Option.when(cards.cards.isEmpty)(if cards.isSearch then emptySearch(filter, term.trim) else "The library has no diagrams")
      .distinct
      .map(_.map(p(cls := "gx-switcher-empty", _)))
  )

  /** The number of cards on one line, from the page: the width of the window gives it. */
  def columnsNow(): Int =
    Option(rows.ref.querySelector(".gx-switcher-section:not([hidden]) .gx-cards"))
      .fold(1)(grid => dom.window.getComputedStyle(grid).getPropertyValue("grid-template-columns").split(" ").length)

  def handleKey(e: dom.KeyboardEvent, cards: SwitcherCards, active: Option[SwitcherSpot], view: DiagramView): Unit =
    // A key with the command key stays with the page, for example ⌘K. The canvas does not get the other keys.
    if MenuOpening.isPlain(e) then
      e.stopPropagation()
      if e.key == KeyValue.Escape then
        e.preventDefault()
        popup.close(giveFocusBack = true)
      else
        // Tab goes to the filter, and then it goes out of the grid and closes it.
        e.target match
          case field: dom.html.Input if e.key == KeyValue.Enter =>
            e.preventDefault()
            active.foreach(run(_, view))
          case field: dom.html.Input if movesSideways(e.key, field, moved.now().isDefined) =>
            cards.move(e.key, active, columnsNow()).foreach: spot =>
              e.preventDefault()
              moved.set(Some(spot))
          case _ => ()

  div(
    role       := "dialog",
    aria.label := "Diagrams",
    cls        := "gx-menu gx-switcher",
    popup.layer,
    // A key that ends an input method (Japanese, Chinese) is not a key of the grid.
    onKeyDown.filter(!isComposing(_)).compose(_.withCurrentValueOf(cards, active, views)) --> handleKey.tupled,
    div(
      cls := "gx-switcher-head",
      label(
        cls := "gx-switcher-field",
        i(cls := "bi bi-search", aria.hidden := true),
        input(
          typ           := "text",
          role          := "combobox",
          autoComplete  := "off",
          spellCheck    := false,
          placeholder   := "Find a diagram or an example",
          aria.label    := "Find a diagram or an example",
          aria.expanded := true,
          aria.controls := listId,
          ariaActiveDescendant <-- active.map(_.fold("")(spotId)),
          onMountCallback(ctx => MenuOpening.focus(ctx.thisNode.ref)),
          onInput.mapToValue --> (text => Var.set(term -> text, moved -> None)),
          popup.closeOnFocusLoss
        )
      ),
      div(
        role       := "group",
        aria.label := "Show",
        cls        := "gx-switcher-filter",
        SwitcherFilter.values.toSeq.map: value =>
          button(
            typ := "button",
            aria.pressed <-- filter.signal.map(now => (now == value).toString),
            value.label,
            onMouseDown.preventDefault --> Observer.empty,
            onClick --> { _ => Var.set(filter -> value, moved -> None) },
            popup.closeOnFocusLoss
          )
      )
    ),
    div(
      idAttr := listId,
      role   := "listbox",
      cls    := "gx-switcher-rows",
      rows,
      div(cls := "gx-menu-line", aria.hidden := true),
      div(
        cls := "gx-menu-row",
        option(SwitcherSpot.Create, "gx-menu-row-active"),
        i(cls := "gx-menu-icon bi bi-plus-lg", aria.hidden := true),
        span(cls := "gx-menu-text", "New diagram")
      )
    ),
    popup.place(MenuPlace.below, cards, tallest = 620)
  )

private def emptySearch(filter: SwitcherFilter, term: String): String =
  filter match
    case SwitcherFilter.All      => s"No diagrams and no examples match “$term”"
    case SwitcherFilter.Diagrams => s"No diagrams match “$term”"
    case SwitcherFilter.Examples => s"No examples match “$term”"
