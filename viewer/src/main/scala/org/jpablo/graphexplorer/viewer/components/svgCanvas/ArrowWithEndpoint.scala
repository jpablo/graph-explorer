package org.jpablo.graphexplorer.viewer.components.svgCanvas

import com.raquo.laminar.api.L.*
import com.raquo.laminar.nodes.ReactiveSvgElement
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
  // The preview must not inherit the source path's inline styles: Mermaid promotes
  // linkStyle declarations to inline `!important` (and hit-area clones are inline
  // transparent), either of which would beat the #dragging-arrow-group CSS and the
  // stroke-width attribute set below, leaving the preview mis-colored or invisible.
  clonedPath.removeAttribute("style")
  val pathData = clonedPath.getAttribute("d")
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
  clonedPath.setAttribute("d", updatedPathData)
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
