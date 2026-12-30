package org.jpablo.graphexplorer.viewer.components.rightPanel

import com.raquo.laminar.api.L.*
import io.laminext.syntax.core.*
import org.jpablo.graphexplorer.viewer.components.RightPanelSegment
import org.jpablo.graphexplorer.viewer.components.inspector.InspectorPane
import org.jpablo.graphexplorer.viewer.state.RightPanelSection.{inspector, sources}
import org.jpablo.graphexplorer.viewer.state.{ViewerSettings, ViewerState}
import org.scalajs.dom

/** The right panel. It has two sections, and only one shows at a time:
  *
  *   - Inspector: the values of the focus ([[InspectorPane]]). The Elements list, which selects the focus, is in the
  *     left panel.
  *   - Source: the source editor ([[SourceTab]]).
  *
  * The person drags the left edge to set the width. Each section stays mounted while the other one shows, so a section
  * keeps its state (the path of the inspector, the scroll of the editor).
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
        inspector -> InspectorPane(state),
        sources   -> SourceTab(state)
      ).map: (section, child) =>
        child.amend(cls := "flex-1 min-h-0 flex flex-col", cls("hidden") <-- state.isSectionActive(section).not)
    )
  )

/** In-flight drag: where the pointer went down, and how wide the panel was at that moment.
  * Anchoring to the START of the drag (rather than to the panel's current edge) keeps the
  * width tracking the pointer exactly, even when a frame is dropped or the width clamps.
  */
private case class PanelDrag(startX: Double, startWidth: Int)

/** The panel's left edge, as a drag target. */
private def resizeHandle(state: ViewerState): Div =
  val drag = Var(Option.empty[PanelDrag])

  // Window-level listeners exist only for the duration of a drag: mousemove fires on every
  // pointer motion anywhere in the app, so an always-on handler would do work on every frame
  // for a gesture that happens a few times a session.
  def whileDragging[A](events: => EventStream[A]): EventStream[A] =
    drag.signal.flatMapSwitch:
      case None    => EventStream.empty
      case Some(_) => events

  val resizingClass = "resizing-h"

  div(
    cls := "right-panel-resizer",
    cls("dragging") <-- drag.signal.map(_.isDefined),
    // Both sections dock, so the edge is a drag target whenever the panel shows.
    cls("hidden") <-- state.rightPanelActiveSection.signal.map(!_.isVisible),
    // preventDefault stops the browser's native text/image drag, which would swallow the
    // subsequent mouseup and leave the panel stuck to the pointer.
    onMouseDown.preventDefault --> { ev =>
      drag.set(Some(PanelDrag(ev.clientX, state.rightPanelWidth.now())))
      dom.document.documentElement.classList.add(resizingClass)
    },
    onDblClick --> { _ =>
      state.rightPanelWidth.set(ViewerSettings.defaultRightPanelWidth)
    },
    whileDragging(windowEvents(_.onMouseMove)) --> { ev =>
      // The panel is anchored to the right edge, so dragging LEFT (a smaller clientX) widens it.
      drag.now().foreach: d =>
        state.rightPanelWidth.set(
          ViewerSettings.clampRightPanelWidth(d.startWidth + (d.startX - ev.clientX), dom.window.innerWidth)
        )
    },
    whileDragging(windowEvents(_.onMouseUp)) --> { _ =>
      drag.set(None)
      dom.document.documentElement.classList.remove(resizingClass)
    }
  )
