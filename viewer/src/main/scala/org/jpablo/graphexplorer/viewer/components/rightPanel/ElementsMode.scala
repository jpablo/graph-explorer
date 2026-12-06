package org.jpablo.graphexplorer.viewer.components.rightPanel

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.viewer.components.inspector.InspectorPane
import org.jpablo.graphexplorer.viewer.state.{ViewerSettings, ViewerState}
import org.scalajs.dom

/** The Elements mode of the right panel (design M.19 in `docs/structure-editor/analysis.md`).
  *
  * The Elements list is on top: it holds the structure of the diagram (groups, nodes, arrows, the cells of a record). The inspector is
  * under it: it holds the values of the focus. Thus the list shows no attribute values, and no value shows two times. The person drags the
  * divider between them to give more height to one of them.
  */
def ElementsMode(state: ViewerState): Div =
  div(
    idAttr := "elements-mode",
    // The share travels as a custom property, so the drag writes one property for each frame.
    styleAttr <-- state.elementsListShare.signal.map(share => s"--elements-list-share: ${share * 100}%"),
    ElementsList(state),
    listDivider(state),
    InspectorPane(state)
  )

/** A drag of the divider: where the pointer went down, the share at that time, and the height of the mode. */
private case class DividerDrag(startY: Double, startShare: Double, height: Double)

/** The change of the share for one press of an arrow key on the divider. */
private val dividerKeyStep = 0.05

/** The divider between the Elements list and the inspector. A drag moves it, a double-click puts it back at the default, and the up and
  * down arrow keys move it in steps.
  */
private def listDivider(state: ViewerState): Div =
  val drag = Var(Option.empty[DividerDrag])

  // The window listeners exist only during a drag, as for the left edge of the right panel.
  def whileDragging[A](events: => EventStream[A]): EventStream[A] =
    drag.signal.flatMapSwitch:
      case None    => EventStream.empty
      case Some(_) => events

  def setShare(share: Double): Unit =
    state.elementsListShare.set(ViewerSettings.clampElementsListShare(share))

  val resizingClass = "resizing-v"

  div(
    cls              := "elements-divider",
    role             := "separator",
    tabIndex         := 0,
    aria.label       := "Divider between the Elements list and the inspector",
    aria.orientation := "horizontal",
    aria.valueMin    := ViewerSettings.minElementsListShare * 100,
    aria.valueMax    := ViewerSettings.maxElementsListShare * 100,
    aria.valueNow <-- state.elementsListShare.signal.map(share => math.round(share * 100).toDouble),
    cls("dragging") <-- drag.signal.map(_.isDefined),
    inContext: el =>
      // preventDefault stops the native drag of the browser, which takes the mouseup and keeps the divider on the
      // pointer.
      onMouseDown.preventDefault --> { ev =>
        val height = Option(el.ref.parentElement).fold(0.0)(_.getBoundingClientRect().height)
        if height > 0 then
          drag.set(Some(DividerDrag(ev.clientY, state.elementsListShare.now(), height)))
          dom.document.documentElement.classList.add(resizingClass)
      },
    onDblClick --> { _ => setShare(ViewerSettings.defaultElementsListShare) },
    onKeyDown --> { ev =>
      val step = ev.key match
        case "ArrowUp"   => Some(-dividerKeyStep)
        case "ArrowDown" => Some(dividerKeyStep)
        case _           => None
      step.foreach: delta =>
        ev.preventDefault()
        setShare(state.elementsListShare.now() + delta)
    },
    whileDragging(windowEvents(_.onMouseMove)) --> { ev =>
      drag.now().foreach: d =>
        setShare(d.startShare + (ev.clientY - d.startY) / d.height)
    },
    whileDragging(windowEvents(_.onMouseUp)) --> { _ =>
      drag.set(None)
      dom.document.documentElement.classList.remove(resizingClass)
    }
  )
