package org.jpablo.graphexplorer.viewer.widgets

import com.raquo.laminar.api.L.*

/** A row of words that selects what a panel shows. Exactly one word is active, or none when `selected` is not one of
  * the options.
  *
  * @param name    the name of the group, for a screen reader.
  * @param options each value, and the content of its button.
  */
def Segment[A](
    name:     String,
    options:  Seq[(A, Modifier[HtmlElement])],
    selected: Signal[A],
    onSelect: Observer[A]
)(using CanEqual[A, A]): Div =
  div(
    cls        := "gx-segment",
    role       := "group",
    aria.label := name,
    options.map: (value, content) =>
      val isActive = selected.map(_ == value).distinct
      button(
        typ := "button",
        cls := "gx-segment-item",
        cls("active") <-- isActive,
        aria.pressed <-- isActive.map(_.toString),
        content,
        onClick.mapTo(value) --> onSelect
      )
  )
