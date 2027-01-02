package org.jpablo.graphexplorer.viewer.components.rightPanel

import com.raquo.laminar.api.L.*
import io.laminext.syntax.core.*
import org.jpablo.graphexplorer.viewer.components.RightPanelSegment
import org.jpablo.graphexplorer.viewer.components.inspector.InspectorPane
import org.jpablo.graphexplorer.viewer.state.RightPanelSection.{inspector, sources}
import org.jpablo.graphexplorer.viewer.state.{ViewerSettings, ViewerState}
import org.jpablo.graphexplorer.viewer.widgets.{PanelEdge, PanelResizer}
import org.scalajs.dom

/** The right panel. It has two sections, and only one shows at a time:
  *
  *   - Inspector: the values of the focus ([[InspectorPane]]). The Elements list, which selects the focus, is in the
  *     left panel.
  *   - Source: the source editor ([[SourceTab]]).
  *
  * The person drags the left edge to set the width. Each section stays in the page while the other one shows. Thus it
  * keeps its state (the path of the inspector, the scroll of the editor). A hidden inspector removes its body when the
  * focus changes.
  */
def RightPanel(state: ViewerState): Div =
  val activeSection = state.rightPanelActiveSection.signal

  div(
    idAttr := "right-panel",
    cls <-- activeSection.map(s => if s.isVisible then "visible" else "not-visible"),
    // Width travels as a custom property rather than an inline `width`, so the drag writes
    // ONE property per frame and the open/close transition above stays a pure CSS concern.
    styleAttr <-- state.rightPanelWidth.signal.map(px => s"--right-panel-width: ${px}px"),
    resizeHandle(state),
    div(
      idAttr := "right-panel-content",
      div(cls := "gx-panel-head", RightPanelSegment(state)),
      List(
        inspector -> InspectorPane(state, shown = state.isSectionActive(inspector)),
        sources   -> SourceTab(state)
      ).map: (section, child) =>
        child.amend(cls := "flex-1 min-h-0 flex flex-col", cls("hidden") <-- state.isSectionActive(section).not)
    )
  )

/** The panel's left edge, as a drag target. */
private def resizeHandle(state: ViewerState): Div =
  PanelResizer(
    PanelEdge.Left,
    size = () => state.rightPanelWidth.now(),
    setSize = px => state.rightPanelWidth.set(ViewerSettings.clampRightPanelWidth(px, dom.window.innerWidth)),
    reset = () => state.rightPanelWidth.set(ViewerSettings.defaultRightPanelWidth),
    cls := "right-panel-resizer",
    // Both sections dock, so the edge is a drag target whenever the panel shows.
    cls("hidden") <-- state.rightPanelActiveSection.signal.map(!_.isVisible)
  )
