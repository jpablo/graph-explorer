package org.jpablo.graphexplorer.viewer.widgets

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.Mods
import org.jpablo.graphexplorer.viewer.domUtils.{ariaActiveDescendant, ariaHasPopup, popover}
import org.jpablo.graphexplorer.viewer.widgets.MenuEntry.*
import org.jpablo.graphexplorer.viewer.widgets.MenuPlacement.{Anchor, Rect, Size}
import org.scalajs.dom
import org.scalajs.dom.KeyValue

import scala.scalajs.js

/** One line of a menu. */
enum MenuEntry[+A] derives CanEqual:

  /** A row that a person can select.
    *
    * @param elem     the text of the row, or its picture
    * @param shortcut the keys that do the same, as the menu shows them, for example "⇧⌘Z"
    * @param icon     the name of an icon of Bootstrap Icons, for example "bi-trash3"
    */
  case MenuOption(
      elem:        Modifier.Base | String,
      value:       A,
      description: Option[String] = None,
      shortcut:    Option[String] = None,
      icon:        Option[String] = None
  )

  /** The title of the rows below it. */
  case Heading(text: String)

  /** A line between two groups of rows. */
  case Sep

object MenuEntry:

  /** A group of rows, with an optional title. */
  final case class Group[+A](title: Option[String], rows: Seq[MenuOption[A]])

  /** The lines of a menu with groups. The title of a group separates it from the group above. A group with no title has
    * a separator. A group with no rows gives no line, so no title and no separator stands alone.
    */
  def grouped[A](groups: Seq[Group[A]]): Seq[MenuEntry[A]] =
    groups
      .filter(_.rows.nonEmpty)
      .zipWithIndex
      .flatMap: (group, i) =>
        val start = group.title.map(Heading(_)).orElse(Option.when(i > 0)(Sep))
        start.toSeq ++ group.rows

/** The places of the rows of a menu. */
enum MenuLayout derives CanEqual:
  /** One row below the other. */
  case Rows

  /** Pictures in lines of `columns`. */
  case Pictures(columns: Int)

  /** Colors: a line with the first `suggested` colors, and then lines with one color of each hue. */
  case Colors(suggested: Int)

  /** The lines of a menu with `count` rows, for the keys. */
  def lines(count: Int): Vector[MenuKeys.Line] =
    this match
      case Rows              => MenuKeys.lines(count, 1)
      case Pictures(columns) => MenuKeys.lines(count, columns)
      case Colors(suggested) =>
        MenuKeys.lines(suggested.min(count), suggested.max(1)) ++ MenuKeys.lines(count - suggested, MenuLayout.hues)

object MenuLayout:
  /** The number of hues of the palette (`TailWindColors`). */
  val hues = 22

/** What makes a menu a picker: one of its values is the current one.
  *
  * @param name      the name of the picker for a screen reader, for example "Shape"
  * @param valueName the name of the current value, or an empty text when the picker has nothing to say about it
  * @param isCurrent true for the current value. When two rows have that value, only the first one has the mark.
  * @param code      a short code of a value for the last line of a grid, for example "#bae6fd"
  */
final case class MenuChoice[A](
    name:      String,
    valueName: Signal[String],
    isCurrent: Signal[A => Boolean],
    code:      A => Option[String] = (_: A) => None
)

/** The keys of a shortcut, as gray text at the end of a row. */
def ShortcutKeys(text: String): HtmlElement = kbd(cls := "gx-keys", text)

/** A button with a menu.
  *
  * @param title     the text or the accessible name of the button
  * @param onPick    the action of a row. The menu is closed, and the focus is back, before the action runs. Thus an
  *                  action can move the focus.
  * @param optionKey the text of the `data-gx-option` attribute of each row, from its value. The popup cards of the
  *                  rows put the same attribute on their options. Without it, the rows have no such attribute.
  * @param choice    when it is defined, the menu is a picker. The button then gets its name from it.
  */
def Dropdown[A](
    title:       Modifier.Base,
    options:     Signal[Seq[MenuEntry[A]]],
    onPick:      EventStream[A] => Modifier[HtmlElement],
    icon:        Modifier.Base = i(cls := "bi bi-chevron-down"),
    join:        Boolean = false,
    menuCls:     String = "",
    optionKey:   Option[A => String] = None,
    place:       MenuPlace = MenuPlace.below,
    layout:      MenuLayout = MenuLayout.Rows,
    closeOnPick: Boolean = true,
    onOpen:      () => Unit = () => (),
    choice:      Option[MenuChoice[A]] = None
): Div =
  MenuButton(options, onPick, menuCls, optionKey, place, layout, closeOnPick, onOpen, choice)(
    cls              := "btn btn-ghost btn-xs whitespace-nowrap p-1 ml-1",
    cls("join-item") := join,
    title,
    icon
  )

/** The behavior of a button with a menu. The caller gives the look of the button in `button`. [[PopupButton]] gives the
  * open and the close.
  *
  * The rules of the menu:
  *
  *   - When a key opens the menu, a row has the highlight.
  *   - The arrow keys, Home, End and the first letters move the highlight. Enter and Space select the row.
  *   - Escape and Tab close the menu.
  *   - The keys of the canvas do nothing while the menu is open.
  *
  * The rules of a picker (`choice`), a menu with a current value:
  *
  *   - The row of the current value has a mark, and the keys start there.
  *   - For a screen reader, the menu is a list of options, and the button says the name and the current value.
  *
  * @param options the lines of the menu. Each opening makes them, so a closed palette does not make a signal for each of its
  *                options.
  * @param isEmpty true while the menu has no rows: the button is then disabled. Without it, `options` gives the answer, so
  *                the button observes the options also while the menu is closed.
  */
private[widgets] def MenuButton[A](
    options:     => Signal[Seq[MenuEntry[A]]],
    onPick:      EventStream[A] => Modifier[HtmlElement],
    menuCls:     String,
    optionKey:   Option[A => String],
    place:       MenuPlace,
    layout:      MenuLayout,
    closeOnPick: Boolean,
    onOpen:      () => Unit,
    choice:      Option[MenuChoice[A]] = None,
    isEmpty:     Option[Signal[Boolean]] = None
)(look: Mods*): Div =
  val picks = EventBus[A]()

  def pick(popup: Popup)(value: A): Unit =
    if closeOnPick then popup.close(giveFocusBack = true)
    picks.emit(value)

  PopupButton(if choice.isDefined then "listbox" else "menu")(
    look,
    choice.map(c => aria.label <-- c.valueName.map(value => if value.isEmpty then c.name else s"${c.name}: $value")),
    // A menu with no rows does not open.
    disabled <-- isEmpty.getOrElse(options.map(!_.exists { case _: MenuOption[A] => true; case _ => false }).distinct)
  )(
    onOpen,
    popup => MenuPanel(popup, options, pick(popup), optionKey, place, layout, choice).amend(cls := menuCls)
  ).amend(onPick(picks.events))

/** A button that opens a box, and the box while it is open.
  *
  * The box is in the top layer of the browser (`popover`). Thus no other box cuts it, and no other part covers it. The
  * box is in the page only while it is open.
  *
  * The rules:
  *
  *   - A click on the button opens the box, and a second click closes it. The keys Enter, Space, up and down on the
  *     button also open it.
  *   - A press outside closes the box. A click outside with no press also does, for example the click of a screen
  *     reader. Thus only one box is open at a time, and a box inside an open box is a part of it.
  *   - The box closes when its button leaves the page.
  *   - At the close, the focus goes back to the element that had it before, if there was one. A mouse press on the
  *     button does not take the focus. Thus the keys of the canvas work again after a click on a row.
  *
  * @param kind the kind of the box, for a screen reader (`aria-haspopup`)
  * @param look the look of the button
  * @param box  the box of one opening. It has the modifiers of [[Popup]].
  */
private[viewer] def PopupButton(kind: String)(look: Mods*)(onOpen: () => Unit, box: Popup => HtmlElement): Div =
  // None while the box is closed.
  val opening = Var(Option.empty[MenuOpening])
  val boxId   = MenuOpening.nextId()

  def open(button: dom.HTMLElement, start: MenuStart): Unit =
    onOpen()
    // After a mouse click, a page with no focus stays with no focus. Else the button keeps the focus, and it shows its
    // frame at the next key, also when that key belongs to a different menu.
    val focusBefore = MenuOpening.focusNow().orElse(Option.when(start != MenuStart.NoRow)(button))
    opening.set(Some(MenuOpening(button, focusBefore, start)))

  def close(giveFocusBack: Boolean): Unit =
    val closed = opening.now()
    opening.set(None)
    if giveFocusBack then closed.foreach(_.giveFocusBack())

  div(
    cls := "gx-dropdown",
    button(
      typ := "button",
      look,
      ariaHasPopup := kind,
      aria.expanded <-- opening.signal.map(_.isDefined),
      aria.controls := boxId,
      onMouseDown.preventDefault --> Observer.empty,
      inContext { button =>
        Seq(
          onClick --> { e =>
            // A click with no mouse (`detail` is 0) comes from Enter or Space.
            if opening.now().isDefined then close(giveFocusBack = true)
            else open(button.ref, if e.detail == 0 then MenuStart.First else MenuStart.NoRow)
          },
          onKeyDown.filter(e => MenuOpening.isPlain(e) && opening.now().isEmpty) --> { e =>
            val start = e.key match
              case KeyValue.ArrowDown => Some(MenuStart.First)
              case KeyValue.ArrowUp   => Some(MenuStart.Last)
              case _                  => None
            start.foreach: start =>
              e.preventDefault()
              e.stopPropagation()
              open(button.ref, start)
          }
        )
      }
    ),
    child.maybe <-- opening.signal.map(_.map(opening => box(Popup(boxId, opening, close)))),
    // Without this, the box is open again when the button comes back, for example when its row hides and shows.
    onUnmountCallback(_ => opening.set(None))
  )

/** The row with the highlight when a menu opens. `NoRow` is for the mouse, and the other two are for the keys. */
private[widgets] enum MenuStart derives CanEqual:
  case NoRow, First, Last

/** One opening of a menu.
  *
  * @param button      the button of the menu
  * @param focusBefore the element that gets the focus at the close: the one that had it before. With None, no element
  *                    gets it.
  */
private[widgets] final case class MenuOpening(button: dom.HTMLElement, focusBefore: Option[dom.HTMLElement], start: MenuStart):

  def giveFocusBack(): Unit =
    focusBefore.foreach(element => MenuOpening.focus(if element.isConnected then element else button))

/** One opening of a [[PopupButton]], as its box sees it. A box puts these modifiers on its root: [[layer]], then its
  * content, then [[place]].
  *
  * @param id       the id of the box
  * @param closeBox closes the box. The parameter is true when the focus goes back to its element of before.
  */
private[viewer] final class Popup private[widgets] (
    val id:                   String,
    private[widgets] val opening: MenuOpening,
    closeBox:                 Boolean => Unit
):
  def close(giveFocusBack: Boolean): Unit = closeBox(giveFocusBack)

  private def isOutside(target: dom.EventTarget): Boolean =
    target match
      case node: dom.Node => !Option(opening.button.parentNode).exists(_.contains(node))
      case _              => true

  /** The box goes to the top layer, and a press outside closes it. */
  def layer: Modifier[HtmlElement] =
    Seq[Modifier[HtmlElement]](
      idAttr  := id,
      popover := "manual",
      // A browser with no `showPopover` shows the box at a fixed place (see `.gx-menu` in menus.scss).
      onMountCallback: ctx =>
        val box = ctx.thisNode.ref.asInstanceOf[js.Dynamic]
        if js.typeOf(box.showPopover) == "function" then box.showPopover()
      ,
      documentEvents(_.onPointerDown.useCapture).filter(e => isOutside(e.target)) --> { _ => close(giveFocusBack = true) },
      documentEvents(_.onClick.useCapture).filter(e => isOutside(e.target)) --> { _ => close(giveFocusBack = true) }
    )

  /** The box is at its button, also after a change of `content` and of the window.
    *
    * @param content the value that the box shows. This modifier comes after the one that puts the content in the page.
    *                Then the box has its new size when this modifier measures it.
    * @param tallest the largest height of the box
    */
  def place(place: MenuPlace, content: Signal[Any], tallest: Double = MenuPlacement.tallest): Modifier[HtmlElement] =
    inContext { thisNode =>
      Seq[Modifier[HtmlElement]](
        content --> { _ => putAtButton(thisNode.ref, place, tallest) },
        windowEvents(_.onResize) --> { _ => putAtButton(thisNode.ref, place, tallest) },
        documentEvents(_.onScroll.useCapture).filter(e => isOutside(e.target)) --> { _ => putAtButton(thisNode.ref, place, tallest) }
      )
    }

  /** For the element of the box that has the focus: when the focus goes to a different part of the page, for example to a
    * dialog, the box closes, and the focus stays there.
    */
  def closeOnFocusLoss: Modifier[HtmlElement] =
    onBlur.filter(e => e.relatedTarget != null && isOutside(e.relatedTarget)) --> { _ => close(giveFocusBack = false) }

  /** For a box with more than one control: the box closes when the focus goes to a different part of the page, also to the
    * button of the box. The focus stays there.
    */
  def closeWhenFocusLeaves: Modifier[HtmlElement] =
    inContext: thisNode =>
      // The capture phase, because a focus event does not bubble.
      onBlur.useCapture --> { e =>
        e.relatedTarget match
          case next: dom.Node if !thisNode.ref.contains(next) => close(giveFocusBack = false)
          case _                                              => ()
      }

  /** Put the box at its button. The size comes from all the content, also from the rows that do not show. */
  private def putAtButton(box: dom.HTMLElement, place: MenuPlace, tallest: Double): Unit =
    val button = opening.button.getBoundingClientRect()
    // A list below a wide field is not narrower than the field (menus.scss).
    box.style.setProperty("--gx-button-width", s"${button.width}px")
    val placed = MenuPlacement(
      Rect(button.left, button.top, button.right, button.bottom),
      Size(box.offsetWidth, box.scrollHeight + box.offsetHeight - box.clientHeight),
      Size(dom.window.innerWidth, dom.window.innerHeight),
      place,
      tallest
    )
    box.style.left = s"${placed.left}px"
    box.style.maxHeight = s"${placed.maxHeight}px"
    placed.anchor match
      case Anchor.FromTop(distance) =>
        box.style.top = s"${distance}px"
        box.style.bottom = "auto"
      case Anchor.FromBottom(distance) =>
        box.style.top = "auto"
        box.style.bottom = s"${distance}px"

private[viewer] object MenuOpening:
  private var lastId = 0

  private[widgets] def nextId(): String =
    lastId += 1
    s"gx-menu-$lastId"

  /** The element with the focus, or None when no element has it. */
  private[widgets] def focusNow(): Option[dom.HTMLElement] =
    dom.document.activeElement match
      case e: dom.HTMLElement if !(e eq dom.document.body) => Some(e)
      case _                                               => None

  def focus(element: dom.HTMLElement): Unit =
    element.asInstanceOf[js.Dynamic].focus(js.Dynamic.literal(preventScroll = true))

  /** True for a key with no command key. Shift is a part of a letter. */
  def isPlain(e: dom.KeyboardEvent): Boolean = !e.metaKey && !e.ctrlKey && !e.altKey

private def MenuPanel[A](
    popup:     Popup,
    options:   Signal[Seq[MenuEntry[A]]],
    pick:      A => Unit,
    optionKey: Option[A => String],
    place:     MenuPlace,
    layout:    MenuLayout,
    choice:    Option[MenuChoice[A]]
): Div =
  // These values belong to this opening.
  val highlight = Var(Option.empty[Int])
  var typed     = MenuKeys.Typed.none
  var started   = false

  val rows: Signal[Vector[MenuOption[A]]] = options.map(_.collect { case option: MenuOption[A] => option }.toVector)

  // The rows can change while the menu is open. A highlight past the last row is no highlight.
  val active: Signal[Option[Int]] =
    highlight.signal.combineWithFn(rows)((row, rows) => row.filter(_ < rows.size)).distinct

  val current: Signal[Option[Int]] =
    choice.fold(Signal.fromValue(Option.empty[Int])): choice =>
      rows
        .combineWithFn(choice.isCurrent)((rows, isCurrent) => Some(rows.indexWhere(row => isCurrent(row.value))).filter(_ >= 0))
        .distinct

  def rowId(row: Int) = s"${popup.id}-$row"

  def showElement(element: dom.Element): Unit =
    element.asInstanceOf[js.Dynamic].scrollIntoView(js.Dynamic.literal(block = "nearest"))

  def showRow(row: Int): Unit = Option(dom.document.getElementById(rowId(row))).foreach(showElement)

  def textOf(option: MenuOption[A]): Option[String] =
    option.elem match
      case text: String     => Some(text)
      case _: Modifier.Base => option.description

  def optionRow(option: MenuOption[A], row: Int, withIcons: Boolean): Div =
    val isActive = active.map(_.contains(row)).distinct
    div(
      if choice.isEmpty then role := "menuitem"
      else
        val isCurrent = current.map(_.contains(row)).distinct
        Seq[Modifier[HtmlElement]](role := "option", aria.selected <-- isCurrent, cls("gx-option-on") <-- isCurrent)
      ,
      idAttr := rowId(row),
      cls    := "gx-menu-row",
      cls("gx-menu-row-active") <-- isActive,
      layout match
        case MenuLayout.Colors(suggested) if row < suggested => cls := "gx-color-suggested"
        case _                                               => emptyMod
      ,
      title.maybe(option.description),
      // A picture has no text of its own.
      Option.when(layout != MenuLayout.Rows)(option.description.map(aria.label := _)),
      optionKey.map(key => dataAttr("gx-option") := key(option.value)),
      // The icons have one column, also for a row with no icon.
      Option.when(withIcons)(i(cls := "gx-menu-icon", option.icon.map(name => cls := s"bi $name"), aria.hidden := true)),
      option.elem match
        case text: String     => span(cls := "gx-menu-text", text)
        case m: Modifier.Base => m
      ,
      option.shortcut.map(ShortcutKeys),
      Option.when(choice.isDefined && layout == MenuLayout.Rows)(i(cls := "bi bi-check2 gx-menu-check", aria.hidden := true)),
      // A move of the pointer, and not its place: a scroll with the keys puts a different row under a pointer at rest.
      onMouseMove --> { _ => if !highlight.now().contains(row) then highlight.set(Some(row)) },
      onClick --> { _ => pick(option.value) },
      inContext { thisNode =>
        isActive --> { on => if on then showElement(thisNode.ref) }
      }
    )

  def lines(entries: Seq[MenuEntry[A]]): Seq[HtmlElement] =
    val withIcons = entries.exists { case o: MenuOption[A] => o.icon.isDefined; case _ => false }
    val rowOf     = entries.scanLeft(0)((row, entry) => entry match { case _: MenuOption[A] => row + 1; case _ => row })
    entries.zip(rowOf).map:
      case (option: MenuOption[A], row) => optionRow(option, row, withIcons)
      case (Heading(text), _)           => div(cls := "gx-menu-title", text)
      case (Sep, _)                     => div(role := "separator", cls := "gx-menu-line")

  /** The lines in the page. The rows and the place of the menu both follow this one signal, in this order. Airstream
    * tells an observer of `options` before it computes `options.map(…)`. Thus an observer of `options` measures the old
    * rows.
    */
  val shownLines = options.map(lines)

  def handleKey(e: dom.KeyboardEvent, rows: Vector[MenuOption[A]], current: Option[Int]): Unit =
    // A key with the command key stays with the page, for example ⌘K.
    if MenuOpening.isPlain(e) then
      e.stopPropagation()
      val now = highlight.now().filter(_ < rows.size)
      // With no highlight, the keys start at the current value.
      val from = now.orElse(current)
      def goTo(row: Option[Int]): Unit =
        e.preventDefault()
        row.foreach(r => highlight.set(Some(r)))
      e.key match
        case KeyValue.Escape =>
          e.preventDefault()
          popup.close(giveFocusBack = true)
        // The browser then moves the focus from the element that had it before.
        case KeyValue.Tab => popup.close(giveFocusBack = true)
        case " " if typed.isCurrent(e.timeStamp) =>
          typed = typed.add(" ", e.timeStamp)
          goTo(MenuKeys.typed(rows.map(textOf), from, typed.text))
        case KeyValue.Enter | " " =>
          e.preventDefault()
          now.foreach(row => pick(rows(row).value))
        case letter if letter.length == 1 =>
          typed = typed.add(letter, e.timeStamp)
          goTo(MenuKeys.typed(rows.map(textOf), from, typed.text))
        case key =>
          val next = MenuKeys.move(key, from, layout.lines(rows.size))
          if next.isDefined then goTo(next)

  /** The last line of a grid: the name of the picture with the highlight, or of the current value. That value can be one
    * with no picture in the grid, for example a color of the source. Each picture has its name for a screen reader, so the
    * line is only for the eye.
    */
  def nameLine(choice: MenuChoice[A]): Div =
    div(
      cls         := "gx-menu-name",
      aria.hidden := true,
      children <-- rows.combineWithFn(active, current, choice.valueName): (rows, active, current, valueName) =>
        active.orElse(current).flatMap(rows.lift) match
          case None => Seq(span(cls("gx-menu-code") := valueName.startsWith("#"), valueName))
          case Some(option) =>
            textOf(option).map(span(_)).toSeq ++ choice.code(option.value).map(code => span(cls := "gx-menu-code", code))
    )

  div(
    role := (if choice.isDefined then "listbox" else "menu"),
    choice.map(c => Seq[Modifier[HtmlElement]](aria.label := c.name, cls := "gx-picker")),
    cls      := "gx-menu",
    tabIndex := -1,
    layout match
      case MenuLayout.Rows              => emptyMod
      case MenuLayout.Pictures(columns) =>
        Seq[Modifier[HtmlElement]](cls := "gx-menu-grid", styleAttr := s"--gx-menu-columns: $columns")
      case MenuLayout.Colors(_) =>
        Seq[Modifier[HtmlElement]](cls := "gx-menu-colors", styleAttr := s"--gx-menu-columns: ${MenuLayout.hues}")
    ,
    ariaActiveDescendant <-- active.map(_.fold("")(rowId)),
    popup.layer,
    children <-- shownLines,
    choice.filter(_ => layout != MenuLayout.Rows).map(nameLine),
    onMountCallback(ctx => MenuOpening.focus(ctx.thisNode.ref)),
    popup.place(place, shownLines),
    rows.combineWith(current) --> { (rows, current) =>
      if !started then
        started = true
        popup.opening.start match
          case MenuStart.First => highlight.set(current.orElse(Some(0)))
          case MenuStart.Last  => highlight.set(current.orElse(Some(rows.size - 1)))
          // The mouse gives no highlight, but the current value of a long list is in view.
          case MenuStart.NoRow => current.foreach(showRow)
    },
    onKeyDown.compose(_.withCurrentValueOf(rows, current)) --> handleKey.tupled,
    onMouseLeave --> { _ => highlight.set(None) },
    popup.closeOnFocusLoss
  )
