package org.jpablo.graphexplorer.viewer.widgets

import com.raquo.laminar.api.L.*
import org.scalajs.dom
import org.scalajs.dom.KeyValue

/** The class of the card of a [[CardButton]]. */
private[widgets] val cardClass = "gx-popup-card"

/** A button that opens a card of controls. A list of values is a picker ([[RowPicker]]), and a list of commands is a
  * [[Dropdown]].
  *
  * @param name      the name of the card, and the tooltip of the button
  * @param valueName the values that the button shows, for a screen reader. An empty text when it shows none
  * @param face      the content of the button
  * @param body      the controls. Each opening makes them
  */
def CardButton(name: String, valueName: Signal[String], face: Modifier.Base)(body: () => HtmlElement): Div =
  PopupButton("dialog")(
    cls   := "btn btn-ghost btn-xs whitespace-nowrap p-1 ml-1",
    title := name,
    aria.label <-- valueName.map(value => if value.isEmpty then name else s"$name: $value"),
    face,
    i(cls := "bi bi-chevron-down")
  )(
    onOpen = () => (),
    box = popup => CardPanel(popup, name, body())
  )

/** The open card of a [[CardButton]].
  *
  *   - The focus goes to the first control when a key opens the card, and to the card when the mouse opens it.
  *   - Tab goes through the controls. After the last one, the card closes.
  *   - The arrow keys up and down go to the next control, when the control with the focus does not use them.
  *   - Escape closes the card. A picker inside the card takes its own keys first.
  *   - The card keeps each key with no command key, so the canvas does not get it.
  *   - The controls stay the same while the card is open. Thus a write of a slider does not stop its own pull.
  */
private def CardPanel(popup: Popup, name: String, body: HtmlElement): Div =

  def controls(card: dom.Element): Vector[dom.HTMLElement] =
    card
      .querySelectorAll("button:not(:disabled), input:not(:disabled), select:not(:disabled), textarea, [tabindex='0']")
      .toVector
      .collect { case e: dom.HTMLElement if e.tabIndex >= 0 && e.getClientRects().length > 0 => e }

  /** True when the control uses the arrow keys up and down: a slider, a number, a text, or a native list. */
  def usesArrows(target: dom.EventTarget): Boolean =
    target match
      case input: dom.HTMLInputElement                         => input.`type` != "checkbox"
      case _: (dom.HTMLTextAreaElement | dom.HTMLSelectElement) => true
      case _                                                   => false

  def moveFocus(card: dom.Element, key: String): Unit =
    val all = controls(card)
    val at  = all.indexWhere(_ eq dom.document.activeElement)
    MenuKeys.move(key, Option.when(at >= 0)(at), all.size).map(all).foreach(_.focus())

  def handleKey(card: dom.Element)(e: dom.KeyboardEvent): Unit =
    if MenuOpening.isPlain(e) then
      e.stopPropagation()
      e.key match
        case KeyValue.Escape =>
          e.preventDefault()
          popup.close(giveFocusBack = true)
        case key @ (KeyValue.ArrowDown | KeyValue.ArrowUp) if !usesArrows(e.target) =>
          e.preventDefault()
          moveFocus(card, key)
        case _ => ()

  div(
    role       := "dialog",
    aria.label := name,
    cls        := cardClass,
    tabIndex   := -1,
    popup.layer,
    body,
    popup.place(MenuPlace.belowFit, Signal.fromValue(())),
    onMountCallback: ctx =>
      val card  = ctx.thisNode.ref
      val first = popup.opening.start match
        case MenuStart.NoRow                   => None
        // The dot that resets a row comes before the control of the row.
        case MenuStart.First | MenuStart.Last => controls(card).find(!_.classList.contains("attr-changed"))
      MenuOpening.focus(first.getOrElse(card))
    ,
    inContext: card =>
      Seq(
        onKeyDown --> handleKey(card.ref),
        // An element that leaves the page takes the focus with it, for example the control of a row that hides after a
        // change. The keys then come to the page, and they still belong to the open card.
        documentEvents(_.onKeyDown.useCapture).filter(_ => MenuOpening.focusNow().isEmpty) --> { e =>
          MenuOpening.focus(card.ref)
          handleKey(card.ref)(e)
        }
      )
    ,
    popup.closeWhenFocusLeaves
  )
