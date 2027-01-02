package org.jpablo.graphexplorer.viewer.components.svgCanvas

import com.raquo.laminar.api.L.*
import com.raquo.laminar.nodes.ReactiveSvgElement
import org.jpablo.graphexplorer.viewer.backends.graphviz.ArrowPath
import org.jpablo.graphexplorer.viewer.components.selection.SelectableElement
import org.jpablo.graphexplorer.viewer.components.svgCanvas.arrowHeadMarker
import org.jpablo.graphexplorer.viewer.components.toSvgPoint
import org.jpablo.graphexplorer.viewer.domUtils.SvgUtils
import org.jpablo.graphexplorer.viewer.formats.svg.{EndDragPreview, PathCommand, SVGPathParser, SnapTarget}
import org.jpablo.graphexplorer.viewer.state.mouseActions.MouseAction.MoveArrowEndpointAction

/** The class of the preview line while it snaps to a drop target. */
val SnappedPreviewClass = "snapped"

/** The class of the arrow while the user drags one of its ends: the arrow fades. */
val EndDragOriginClass = "end-drag-origin"

/** The fade of the arrow while the user drags one of its ends. The preview line shows the new arrow. */
object EndDragFade:

  /** Fades the arrow `originator`, with its halo and its label. */
  def mark(originator: SelectableElement): Unit =
    val ref = originator.ref
    ref.classList.add(EndDragOriginClass)
    ref match
      // A Graphviz edge is a group that holds its halo and its label. Thus the class on the group is sufficient.
      // A Mermaid edge is only the path. Its halo and its label are in other places of the svg.
      case path: dom.svg.Path => mermaidPartsOf(path).foreach(_.classList.add(EndDragOriginClass))
      case _                  => ()

  /** The halo and the label of the Mermaid edge `path`.
    *
    * The halo is the previous sibling of the path, if it has the hit-area class. The label is the `g.edgeLabel` that
    * holds a `g.label` with the id of the path in `data-id`.
    */
  private def mermaidPartsOf(path: dom.svg.Path): Seq[dom.Element] =
    val halo =
      Option(path.previousElementSibling).filter(_.classList.contains(SelectableElement.hitAreaClass))
    val domId = path.id
    val label =
      for
        svgRoot <- Option(path.ownerSVGElement).filter(_ => domId.nonEmpty)
        inner <- svgRoot
          .querySelectorAll("g.label[data-id]")
          .find(_.getAttribute("data-id") == domId)
        labelGroup <- Option(inner.closest(".edgeLabel"))
      yield labelGroup
    halo.toSeq ++ label.toSeq

  /** Removes each fade in `root`. */
  def clear(root: dom.Element): Unit =
    root.querySelectorAll(s".$EndDragOriginClass").foreach(_.classList.remove(EndDragOriginClass))

/** The minimum length of a control arm of the preview curve, in client px. */
private val PreviewMinReachPx = 24.0

/** The preview line while the user drags one end of an arrow (see [[EndDragPreview]]).
  *
  * The preview is one curve from the fixed end to the moved end. In free space, the moved end is the pointer. On a
  * drop target (`snap`), the moved end is the attach point, and the line is solid.
  */
def ArrowBetweenPointerAndEndpoint(
    action:    MoveArrowEndpointAction,
    rootGroup: dom.svg.G,
    snap:      Option[SnapTarget]
): ReactiveSvgElement[dom.svg.G] =
  val basePath =
    action.originator.ref match
      case path: dom.svg.Path => path
      case _ => action.originator.ref.querySelector(SelectableElement.splineSelector).asInstanceOf[dom.svg.Path]
  val clonedPath = basePath.cloneNode().asInstanceOf[dom.svg.Path]
  // The preview gets its look only from the #dragging-arrow-group CSS and the attributes set below.
  // Thus the copy drops the inline style and the classes of the edge path:
  // - Mermaid puts linkStyle declarations inline with `!important`, and a hit-area copy is inline transparent.
  // - The Mermaid `<style>` gives the edge classes (`edge-thickness-normal`, `transition`) a stroke-width of 1px.
  //   This CSS rule beats the stroke-width attribute, and the line becomes thin.
  // - A dragged Mermaid edge is the path itself. Thus it also has the classes `selected` and
  //   `end-drag-origin`, and the preview would fade with the original arrow.
  clonedPath.removeAttribute("style")
  clonedPath.removeAttribute("class")
  // The `transition` class gave a Mermaid path `fill: none`. Without it, the path gets the fill of the group.
  clonedPath.setAttribute("fill", "none")
  // The preview bends the full route, also when the page shows the arrow with gaps.
  val pathData = ArrowPath.full(basePath).getOrElse("")
  val point    = action.rect.end.toSvgPoint(rootGroup.getScreenCTM())
  val minReach = ScreenConstant.userPerPx(rootGroup).getOrElse(1.0) * PreviewMinReachPx

  val updatedPathData = SVGPathParser.parse(pathData)
    .map: commands =>
      EndDragPreview
        .path(commands, action.endpoint.isSource, point.toTuple, snap, minReach)
        // A route with a command that the preview does not read keeps the old preview: the route with its end moved.
        .getOrElse:
          if action.endpoint.isSource then PathCommand.moveOrigin(commands, point.toTuple)
          else PathCommand.moveTarget(commands, point.toTuple)
    .map(PathCommand.toData)
    .getOrElse(pathData)

  val arrowhead = "arrowhead"
  val arrowtail = "arrowtail"

  val scale = SvgUtils.calculateSimpleScale(rootGroup, 1, clientSize = 3)

  clonedPath.setAttribute("id", "dragging-arrow-line")
  ArrowPath.draw(clonedPath, updatedPathData)
  clonedPath.setAttribute("stroke-width", scale.toString)
  if snap.isDefined then clonedPath.classList.add(SnappedPreviewClass)
  if action.endpoint.isTarget then
    clonedPath.setAttribute("marker-end", s"url(#$arrowhead)")
  else
    clonedPath.setAttribute("marker-start", s"url(#$arrowtail)")

  svg.g(
    svg.idAttr := "dragging-arrow-group",
    svg.defs(arrowHeadMarker(arrowhead), arrowTailMarker(arrowtail)),
    foreignSvgElement(svg.path, clonedPath)
  )
