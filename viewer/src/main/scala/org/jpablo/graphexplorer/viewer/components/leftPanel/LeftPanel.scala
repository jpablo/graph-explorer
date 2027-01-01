package org.jpablo.graphexplorer.viewer.components.leftPanel

import com.raquo.laminar.api.L.*

/** The left panel: the elements of the open diagram.
  *
  * The list of the other diagrams is not here. The title of the title bar opens it (`DiagramSwitcher`).
  *
  * The diagram workspace mounts this panel one time, for all its diagrams.
  *
  * @param visible  false while the panel is closed
  * @param elements the Elements list ([[ElementsList]]). The caller gives it, because it belongs to one diagram.
  */
def LeftPanel(visible: Signal[Boolean], elements: Modifier[HtmlElement]): Div =
  div(
    cls := "gx-left-pane border-r border-base-300",
    cls("gx-pane-closed") <-- visible.map(!_),
    // Panel content
    div(
      idAttr := "left-panel",
      cls <-- visible.map(if _ then "opacity-100 visible" else "opacity-0 invisible"),
      styleAttr <-- visible.map(visible =>
        if visible then "--left-panel-width: 17rem; --left-panel-border-width: 0px;"
        else "--left-panel-width: 0px; --left-panel-border-width: 0px;"
      ),
      div(
        cls := "header-section flex flex-col h-full",
        div(cls := "gx-panel-head", h2(cls := "gx-panel-title", "Elements")),
        // The list takes the rest of the height.
        div(cls := "gx-panel-elements grow min-h-0 flex flex-col", elements)
      )
    )
  )
