package org.jpablo.graphexplorer.viewer.widgets

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.Mods

/** The space that an [[EmptyState]] has. */
enum EmptySize derives CanEqual:

  /** A full page or a canvas. */
  case Page

  /** One section of a page, or a panel. */
  case Section

/** A part of the app that has nothing to show. It says what is not here, and it gives the next step.
  *
  * All the empty parts of the app use this function, so that they have one look: an icon, a title, a sentence, and the
  * actions.
  *
  * @param icon    the name of an icon of Bootstrap Icons, for example "bi-search"
  * @param title   what is not here, with no period at the end
  * @param text    the reason, or what the person can do
  * @param actions the next steps: a `Button`, or an [[EmptyStep]]
  */
def EmptyState(icon: String, title: String, text: Modifier[HtmlElement], size: EmptySize = EmptySize.Page)(
    actions: HtmlElement*
): Div =
  div(
    cls                := "gx-empty",
    cls("gx-empty-section") := size == EmptySize.Section,
    div(cls := "gx-empty-icon", aria.hidden := true, i(cls := s"bi $icon")),
    p(cls := "gx-empty-title", title),
    p(cls := "gx-empty-text", text),
    Option.when(actions.nonEmpty)(div(cls := "gx-empty-actions", actions))
  )

/** One step of an [[EmptyState]] that has a key: a row with an icon, the name of the action, and its keys.
  *
  * A mouse press does not take the focus, as on a menu button. Thus the keys of the canvas work after the click.
  */
def EmptyStep(icon: String, label: String, keys: Option[String], mods: Mods*)(action: => Unit): Button =
  button(
    typ := "button",
    cls := "gx-empty-step",
    onMouseDown.preventDefault --> Observer.empty,
    onClick --> (_ => action),
    i(cls := s"bi $icon"),
    span(label),
    keys.map(ShortcutKeys),
    mods
  )
