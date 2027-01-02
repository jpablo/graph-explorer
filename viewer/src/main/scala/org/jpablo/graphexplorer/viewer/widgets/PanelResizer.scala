package org.jpablo.graphexplorer.viewer.widgets

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.Mods
import org.scalajs.dom

/** The edge of a panel that a person drags. The panel is fixed at the opposite edge, so a drag away from it makes the panel
  * larger.
  *
  * @param pageClass the class of the page during a drag. It keeps the cursor, and it stops a selection of text.
  */
enum PanelEdge(val pageClass: String) derives CanEqual:
  case Left  extends PanelEdge("resizing-h")
  case Right extends PanelEdge("resizing-h")
  case Top   extends PanelEdge("resizing-v")

  private[widgets] def at(e: dom.MouseEvent): Double =
    this match
      case Left | Right => e.clientX
      case Top          => e.clientY

  /** The pixels that the panel gets when the pointer goes from `start` to `end`. */
  private[widgets] def growth(start: Double, end: Double): Double =
    this match
      case Left | Top => start - end
      case Right      => end - start

/** In-flight drag: where the pointer went down, and how large the panel was at that moment.
  * Anchoring to the START of the drag (rather than to the panel's current edge) keeps the
  * size tracking the pointer exactly, even when a frame is dropped or the size clamps.
  */
private final case class PanelDrag(start: Double, size: Int)

/** The edge of a panel, as a drag target.
  *
  * @param size    the size of the panel at the start of a drag, in pixels
  * @param setSize gets the new size during a drag. The caller applies its limits.
  * @param reset   a double click on the edge gives the default size
  */
def PanelResizer(edge: PanelEdge, size: () => Int, setSize: Double => Unit, reset: () => Unit, mods: Mods*): Div =
  val drag = Var(Option.empty[PanelDrag])

  // Window-level listeners exist only for the duration of a drag: mousemove fires on every
  // pointer motion anywhere in the app, so an always-on handler would do work on every frame
  // for a gesture that happens a few times a session.
  def whileDragging[A](events: => EventStream[A]): EventStream[A] =
    drag.signal.flatMapSwitch:
      case None    => EventStream.empty
      case Some(_) => events

  div(
    cls("dragging") <-- drag.signal.map(_.isDefined),
    // preventDefault stops the browser's native text/image drag, which would swallow the
    // subsequent mouseup and leave the panel stuck to the pointer.
    onMouseDown.preventDefault --> { ev =>
      drag.set(Some(PanelDrag(edge.at(ev), size())))
      dom.document.documentElement.classList.add(edge.pageClass)
    },
    onDblClick --> (_ => reset()),
    whileDragging(windowEvents(_.onMouseMove)) --> { ev =>
      drag.now().foreach(d => setSize(d.size + edge.growth(d.start, edge.at(ev))))
    },
    whileDragging(windowEvents(_.onMouseUp)) --> { _ =>
      drag.set(None)
      dom.document.documentElement.classList.remove(edge.pageClass)
    },
    mods
  )
