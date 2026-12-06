package org.jpablo.graphexplorer.viewer.components.rightPanel

import com.raquo.laminar.api.L.*
import io.laminext.syntax.core.*
import org.jpablo.graphexplorer.viewer.state.RightPanelSection.{elements, sources}
import org.jpablo.graphexplorer.viewer.state.{ViewerSettings, ViewerState}
import org.scalajs.dom

/** The right panel. It has two modes, and only one mode shows at a time (design M.19 in
  * `docs/structure-editor/analysis.md`):
  *
  *   - Elements: the Elements list on top, and the inspector of the focus under it ([[ElementsMode]]).
  *   - Source: the source editor ([[SourceTab]]).
  *
  * Both modes dock, and the person drags the left edge to set the width. Each mode stays mounted while the other mode
  * shows, so a mode keeps its state (the path of the inspector, the scroll of the editor).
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
      List(
        elements -> ElementsMode(state),
        sources  -> SourceTab(state)
      ).map: (section, child) =>
        child.amend(cls := "h-full max-h-full flex flex-col", cls("hidden") <-- state.isSectionActive(section).not)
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
    // Both modes dock, so the edge is a drag target whenever the panel shows.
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
