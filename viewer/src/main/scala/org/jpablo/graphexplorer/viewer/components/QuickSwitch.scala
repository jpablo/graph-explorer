package org.jpablo.graphexplorer.viewer.components

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.viewer.backends.DefaultDiagramLanguages
import org.jpablo.graphexplorer.viewer.backends.graphviz.Graphviz
import org.scalajs.dom
import org.scalajs.dom.KeyValue

import scala.concurrent.ExecutionContext.Implicits.global

/** The quick switch while the person holds Ctrl: the recent diagrams, and the one with the highlight.
  *
  * @param cards the open diagram is the first card. The page of the library has no open diagram.
  * @param at    the index of the card with the highlight. It is always an index of `cards`.
  */
final case class QuickSwitch private (cards: Vector[DiagramChoice], at: Int) derives CanEqual:

  def chosen: DiagramChoice = cards(at)

  /** Move the highlight by `by` cards. The cards are a ring. */
  def move(by: Int): QuickSwitch = copy(at = Math.floorMod(at + by, cards.size))

  def moveTo(place: Place): QuickSwitch =
    cards.indexWhere(_.place == place) match
      case -1 => this
      case i  => copy(at = i)

object QuickSwitch:

  /** One row of cards fits in most windows. The grid of the title has all the diagrams. */
  val maxCards = 5

  /** The switch at the first press of the key. The highlight starts on the diagram of before, so one press and a release
    * go back to it, and the same again returns.
    *
    * @param back true with Shift: the highlight starts at the other end
    * @return None when there is no different diagram to go to
    */
  def start(cards: Vector[DiagramChoice], back: Boolean): Option[QuickSwitch] =
    val first = if back then cards.lastIndexWhere(!_.isOpen) else cards.indexWhere(!_.isOpen)
    Option.when(first >= 0)(QuickSwitch(cards, first))

  /** Ctrl+Tab, and Ctrl+` for a browser: a browser keeps Ctrl+Tab for its own tabs, and the page does not see it. With
    * Shift, the highlight goes back.
    */
  def isKey(e: dom.KeyboardEvent): Boolean =
    e.ctrlKey && !e.metaKey && !e.altKey && (e.key == KeyValue.Tab || e.key == "`" || e.code == "Backquote")

  /** The key to show to the person. */
  def shortcut(isDesktop: Boolean): Shortcut = Shortcut(if isDesktop then KeyValue.Tab else "`", ctrl = true)

  /** The time before the cards show. A fast press and release goes to the diagram of before with no flash of the cards. */
  val showAfterMs = 120

/** The row of the recent diagrams, as the switch of the windows of an operating system: hold Ctrl, press Tab to move the
  * highlight, and release Ctrl to open the diagram.
  *
  * The app mounts one, above all its pages, so the key works also in an example and in the library page. The focus does
  * not move. While a dialog or a menu is open, the key belongs to it.
  */
def QuickSwitchRow(graphviz: Graphviz, routerCmds: RouterCommands): HtmlElement =
  val switch    = Var(Option.empty[QuickSwitch])
  val languages = DefaultDiagramLanguages(graphviz)

  def cancel(): Unit = switch.set(None)

  def finish(): Unit =
    for now <- switch.now() do
      cancel()
      if !now.chosen.isOpen then routerCmds.openPlace(now.chosen.place)

  def take(e: dom.Event): Unit =
    e.preventDefault()
    e.stopPropagation()

  def onKey(e: dom.KeyboardEvent): Unit =
    val isKey = QuickSwitch.isKey(e)
    switch.now() match
      case None if isKey && dom.document.querySelector("dialog[open], .gx-menu[popover]") == null =>
        take(e)
        if !e.repeat then switch.set(QuickSwitch.start(routerCmds.recentChoices(languages), back = e.shiftKey))
      case None => ()
      // The page did not see the release of Ctrl.
      case Some(_) if !e.ctrlKey => cancel()
      case Some(now) =>
        take(e)
        // A held key repeats fast, so only a press moves the highlight.
        if !e.repeat then
          e.key match
            case _ if isKey          => switch.set(Some(now.move(if e.shiftKey then -1 else 1)))
            case KeyValue.ArrowRight => switch.set(Some(now.move(1)))
            case KeyValue.ArrowLeft  => switch.set(Some(now.move(-1)))
            case KeyValue.Enter      => finish()
            case KeyValue.Escape     => cancel()
            case _                   => ()

  def row(cards: Vector[DiagramChoice]): HtmlElement =
    val pictures = DiagramPictures(graphviz)
    div(
      cls := "gx-quick-switch",
      pictures.look,
      // On a Mac, a click with Ctrl also asks for the menu of the browser.
      onContextMenu.preventDefault --> Observer.empty,
      div(
        role       := "listbox",
        aria.label := "Recent diagrams",
        cls        := "gx-quick-cards",
        cards.map: card =>
          val isActive = switch.signal.map(_.exists(_.chosen.place == card.place)).distinct
          DiagramCard(card, Val(card), pictures)(
            role := "option",
            cls("gx-card-active") <-- isActive,
            aria.selected <-- isActive,
            // A move of the pointer, and not its place: the cards can come under a pointer at rest.
            onMouseMove --> { _ => switch.update(_.map(_.moveTo(card.place))) },
            onMouseDown.preventDefault --> { _ =>
              switch.update(_.map(_.moveTo(card.place)))
              finish()
            }
          )
      ),
      // The focus is not in the list, so a screen reader reads the name here.
      div(cls := "sr-only", aria.live := "polite", text <-- switch.signal.map(_.fold("")(_.chosen.name)).distinct)
    )

  // The cards of one opening do not change.
  val shown: Signal[Option[Vector[DiagramChoice]]] =
    switch.signal
      .map(_.map(_.cards))
      .distinct
      .flatMapSwitch:
        case None        => Val(None)
        case Some(cards) => EventStream.fromValue(Some(cards)).delay(QuickSwitch.showAfterMs).startWith(None)

  div(
    cls := "contents",
    // In the capture phase, so that the key does not reach the canvas or the editor of the source.
    windowEvents(_.onKeyDown.useCapture) --> onKey,
    windowEvents(_.onKeyUp.useCapture).filter(_.key == "Control") --> { _ => finish() },
    // The release of Ctrl goes to the other window.
    windowEvents(_.onBlur) --> { _ => cancel() },
    child.maybe <-- shown.map(_.map(row))
  )
