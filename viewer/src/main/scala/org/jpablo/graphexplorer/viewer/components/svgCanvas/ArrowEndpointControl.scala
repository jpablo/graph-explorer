package org.jpablo.graphexplorer.viewer.components.svgCanvas

import com.raquo.laminar.api.L.*
import com.raquo.laminar.nodes.ReactiveSvgElement
import org.jpablo.graphexplorer.SvgMods
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.ArrowPosition
import org.jpablo.graphexplorer.viewer.components.selection.EdgeElement
import org.jpablo.graphexplorer.viewer.models.ClientSize
import org.jpablo.graphexplorer.viewer.state.mouseActions.ArrowEndpoint

/** The largest part of the length of an arrow that one disk covers. The two disks of a short arrow, or of an arrow in a
  * view of a whole big diagram, then leave the arrow visible between them.
  */
private val MaxPartOfArrow = 0.3

/** The distance from the start of the arrow to its farthest point, in user units. For an arrow from a node to the same
  * node, the two ends are near each other, and this distance is the size of the loop.
  */
private[svgCanvas] def reachOf(position: ArrowPosition): Double =
  val s = position.startPoint
  (position.endPoint :: position.controlPoints).map(p => math.hypot(p.x - s.x, p.y - s.y)).max

/** Creates a small disk placed near the endpoint of an edge.
  *
  * @param edge
  *   The EdgeElement the disk is associated with.
  * @param endpoint
  *   Whether this disk is for the source or target endpoint.
  * @param clientSize
  *   The client size for scaling calculations.
  * @param userPerPx
  *   The user units for one CLIENT pixel in the frame of the edge. The disk keeps a constant SCREEN size, and
  *   ScreenConstant.refit re-derives it from the same scale when the zoom moves under it.
  * @return
  *   A reactive SVG group element containing the disk.
  */
def ArrowEndpointControl(
    edge:          EdgeElement,
    endpoint:      ArrowEndpoint,
    clientSize:    ClientSize,
    userPerPx:     Double,
    edgePositions: Map[String, ArrowPosition] = Map.empty,
    svgMods:       SvgMods*
): ReactiveSvgElement[dom.svg.G] =
  val isSource = endpoint == ArrowEndpoint.source
  // The disk in its own units: the outer side of its stroke (see `style.scss`) is the side of the design box.
  val designBox   = 10.0
  val strokeWidth = 1.5
  val radius      = (designBox - strokeWidth) / 2

  val currentClientSize = clientSize match
    case ClientSize.Small  => 24.0
    case ClientSize.Normal => 10.0

  // The anchor is the arrow's endpoint from the LAYOUT — a point on the
  // drawing, so it needs no screen-space offset of its own.
  val position = edgePositions.get(edge.elementId.value)
  val (trX, trY) =
    position
      .map { arrowPos =>
        val point = if isSource then arrowPos.startPoint else arrowPos.endPoint
        (point.x, -point.y) // Flip Y coordinate: Graphviz uses upward Y, SVG uses downward Y
      }
      .getOrElse {
        (0.0, 0.0) // Fallback if no position data available
      }

  val anchored =
    ScreenConstant.Anchored(
      trX,
      trY,
      oxPx = 0,
      oyPx = 0,
      sizePx = currentClientSize,
      designBox = designBox,
      maxUser = position.map(reachOf(_) * MaxPartOfArrow)
    )

  svg.g(
    svg.cls           := s"edge-endpoint-disk edge-endpoint-disk-${if (isSource) "source" else "target"}",
    svg.pointerEvents := "all", // Keep interactive
    // One transform, not a translate wrapping a scale: the disk is drawn
    // around the origin, so translate-then-scale places and sizes it in one
    // step — the shape [[ScreenConstant.refit]] knows how to rewrite.
    svg.circle(svg.r := radius.toString, svg.strokeWidth := strokeWidth.toString),
    ScreenConstant.mods(anchored, userPerPx),
    svgMods
  )
