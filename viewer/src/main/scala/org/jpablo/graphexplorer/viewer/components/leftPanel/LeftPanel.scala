package org.jpablo.graphexplorer.viewer.components.leftPanel

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.viewer.state.LeftPanelWidth
import org.jpablo.graphexplorer.viewer.widgets.{PanelEdge, PanelResizer}
import org.scalajs.dom

/** The left panel: the elements of the open diagram.
  *
  * The list of the other diagrams is not here. The title of the title bar opens it (`DiagramSwitcher`).
  *
  * The diagram workspace mounts this panel one time, for all its diagrams. The person drags the right edge to set the
  * width.
  *
  * @param visible    false while the panel is closed
  * @param chosen     the width that the person chose. The panel can show less (see [[LeftPanelWidth.shown]]).
  * @param rightPanel the width that the right panel takes. It is 0 while that panel is closed.
  * @param elements   the Elements list ([[ElementsList]]). The caller gives it, because it belongs to one diagram.
  */
def LeftPanel(visible: Signal[Boolean], chosen: Var[Int], rightPanel: Signal[Int], elements: Modifier[HtmlElement]): Div =
  // A drag reads the same value as the page shows.
  val roomV = Var(PanelRoom(dom.window.innerWidth, rightPanel = 0))
  // Each box gets its `width`, and not a custom property: WebKit computes the style of all the rows of the list again
  // when a custom property above them changes. A drag in a large diagram was two times slower.
  val shown = chosen.signal.combineWithFn(roomV.signal)((px, room) => room.fit(px)).distinct

  div(
    cls := "gx-left-pane border-r border-base-300",
    cls("gx-pane-closed") <-- visible.map(!_),
    rightPanel --> (px => roomV.update(_.copy(rightPanel = px))),
    windowEvents(_.onResize) --> (_ => roomV.update(_.copy(window = dom.window.innerWidth))),
    // Panel content
    div(
      idAttr := "left-panel",
      cls <-- visible.map(if _ then "opacity-100 visible" else "opacity-0 invisible"),
      width.px <-- shown.combineWithFn(visible)((px, isVisible) => if isVisible then px else 0),
      div(
        cls := "header-section flex flex-col h-full",
        // The content keeps its width while the panel opens and closes.
        width.px <-- shown,
        div(cls := "gx-panel-head", h2(cls := "gx-panel-title", "Elements")),
        // The list takes the rest of the height.
        div(cls := "gx-panel-elements grow min-h-0 flex flex-col", elements)
      )
    ),
    // It is beside `#left-panel` and not in it, because that box cuts its content at the edge.
    PanelResizer(
      PanelEdge.Right,
      size = () => roomV.now().fit(chosen.now()),
      setSize = px => chosen.set(roomV.now().fit(px)),
      reset = () => chosen.set(LeftPanelWidth.default),
      cls := "left-panel-resizer",
      cls("hidden") <-- visible.map(!_)
    )
  )

/** What limits the left panel: the width of the window, and the width that the right panel takes. */
private final case class PanelRoom(window: Double, rightPanel: Int):
  def fit(px: Double): Int = LeftPanelWidth.shown(px, window, rightPanel)
