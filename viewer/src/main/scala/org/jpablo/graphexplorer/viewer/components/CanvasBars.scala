package org.jpablo.graphexplorer.viewer.components

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.viewer.backends.Renderer
import org.jpablo.graphexplorer.viewer.state.Settings3D
import org.scalajs.dom

/** The bars at the bottom of the canvas: the zoom at the left, the actions on the drawing at the center, and the
  * renderer at the right. The legend of the diagram is after the renderer, and it belongs to the canvas area
  * ([[NotationLegend]]).
  *
  * The diagram workspace mounts these bars one time, and gives them the views one after the other in `views`. Thus a
  * switch of diagrams keeps their DOM nodes.
  *
  * @param settings3D the 3D settings. The workspace gives its own value, because the values outlive each view.
  * @param renderers  the renderers of the select. Each view has the same list.
  */
def CanvasBars(views: Signal[DiagramView], settings3D: Settings3D, renderers: List[Renderer]): Div =
  val heightChanges = EventBus[Unit]()
  div(
    cls := CanvasBarsPlacement.barsClass,
    CanvasBarsPlacement.onHeightChange(() => heightChanges.emit(())),
    // The bars take a different space from the drawing.
    heightChanges.events.sample(views) --> (_.state.fitSpaceChanged()),
    div(
      cls := "gx-canvas-bars-row",
      div(cls := "gx-bar-start", ZoomToolbar(views)),
      div(cls := "gx-bar-center", CreateToolbar(views)),
      div(cls := "gx-bar-end", RenderToolbar(views, settings3D, renderers))
    )
  )

/** The space that the bars take from the drawing. The styles put the bars on one line, or on more lines when the canvas
  * is narrow (`.gx-canvas-bars` in style.scss).
  */
object CanvasBarsPlacement:

  /** The class of the box of the canvas area and of its bars. */
  val stageClass = "gx-stage"

  /** The class of the bars. A fit keeps the drawing above them (see `CanvasFit.marginsOver`). */
  val barsClass = "gx-canvas-bars"

  /** Runs `changed` when the height of the element changes, for example when a panel opens and the bars get a second
    * line. It does not run for the first height: the fit of a new drawing measures the bars.
    *
    * The browser calls the observer before it paints, so no frame shows the old view with the new line.
    */
  def onHeightChange(changed: () => Unit): Modifier[HtmlElement] =
    onMountUnmountCallbackWithState(
      mount = ctx =>
        val element = ctx.thisNode.ref
        var last    = Option.empty[Double]
        val observer = dom.ResizeObserver: (_, _) =>
          val height = element.getBoundingClientRect().height
          if last.exists(h => (h - height).abs > 0.5) then changed()
          last = Some(height)
        observer.observe(element)
        observer
      ,
      unmount = (_, observer) => observer.foreach(_.disconnect())
    )
