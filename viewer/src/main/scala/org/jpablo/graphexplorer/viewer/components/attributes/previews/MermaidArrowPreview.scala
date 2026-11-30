package org.jpablo.graphexplorer.viewer.components.attributes.previews

import com.raquo.laminar.api.L.*
import com.raquo.laminar.nodes.ReactiveSvgElement
import org.jpablo.graphexplorer.viewer.backends.mermaid.MermaidLinks

/** The previews of the ends and the strokes of a Mermaid link, for the Head, Tail and Style rows of the arrow toolbar
  * (ADR 0005). When Mermaid draws the diagram, these rows show what Mermaid draws, not the Graphviz glyphs.
  *
  * The previews are static data from real Mermaid 11.12 ([[MermaidArrowPreviews]]): `MermaidArrowPreviewSpec`
  * (viewer, browser) draws each link of Mermaid, and compares its markers and its strokes with the data. When Mermaid
  * changes a marker or a stroke, the test fails and prints the new data. The data has no text, so it does not depend
  * on the fonts of the platform.
  */
object MermaidArrowPreview:

  /** A marker of Mermaid: the mark at one end of a link. The attributes are the attributes of the SVG `marker`, with
    * `markerUnits="userSpaceOnUse"`.
    *
    * @param viewBox     the box of the marker, "x y width height"
    * @param refX        the point of the marker that Mermaid puts at the end of the line
    * @param width       the width of the marker (`markerWidth`), in the units of the line
    * @param path        the outline of the mark, in the coordinates of the box
    * @param strokeWidth the width of the outline, in the coordinates of the box
    * @param filled      Mermaid fills the outline
    */
  final case class Marker(
      viewBox:     String,
      refX:        Double,
      refY:        Double,
      width:       Double,
      height:      Double,
      path:        String,
      strokeWidth: Double,
      filled:      Boolean
  ) derives CanEqual

  /** A stroke of Mermaid: the width of the line, and its dashes (`stroke-dasharray`, "0" for a solid line). */
  final case class Stroke(width: Double, dashes: String) derives CanEqual

  /** The name of the marker of Mermaid for the end `end`, at the end of a link or at its start (a tail). None for no
    * end.
    */
  def markerName(end: MermaidLinks.End, atStart: Boolean): Option[String] =
    val kind = end match
      case MermaidLinks.End.NoEnd  => None
      case MermaidLinks.End.Point  => Some("point")
      case MermaidLinks.End.Circle => Some("circle")
      case MermaidLinks.End.Cross  => Some("cross")
    kind.map(k => if atStart then s"${k}Start" else s"${k}End")

  /** The length of the line of a preview. The marks of Mermaid are 8 to 12 units long. */
  private val line = 16.0

  /** The half height of the box of a preview. The largest marker is 11 units high. */
  private val half = 8.0

  /** The space past the vertex of a mark: the point of Mermaid goes 4 units past the end of the line. */
  private val past = 6.0

  private type Svg = ReactiveSvgElement[org.scalajs.dom.svg.SVG]

  /** The preview of the end `end` of a link: a line and the mark at its end (`atStart = false`, a head) or at its start
    * (`atStart = true`, a tail). The line goes from left to right, as Mermaid draws a link of `flowchart LR`.
    */
  def end(end: MermaidLinks.End, atStart: Boolean, w: Int = 20, h: Int = 20): () => Svg =
    // The vertex of the mark is at x = 0. A head has the line on the left, and a tail has the line on the right.
    val (x1, x2) = if atStart then (0.0, line) else (-line, 0.0)
    val marker   = markerName(end, atStart).flatMap(MermaidArrowPreviews.markers.get)
    val minX     = if atStart then -past else -line
    () =>
      svg.svg(
        svg.cls     := s"mermaid-arrow-preview mermaid-arrow-preview-${markerName(end, atStart).getOrElse("none")}",
        svg.width   := w.toString,
        svg.height  := h.toString,
        svg.viewBox := s"$minX ${-half} ${line + past} ${2 * half}",
        lineOf(x1, x2, MermaidArrowPreviews.strokes.getOrElse("normal", Stroke(1, "0"))),
        marker.map(markOf)
      )

  /** The preview of the stroke `stroke` of a link: a line with the width and the dashes of Mermaid. None for the
    * invisible stroke, which Mermaid does not draw.
    */
  def stroke(stroke: MermaidLinks.Stroke, w: Int = 20, h: Int = 20): Option[() => Svg] =
    MermaidArrowPreviews.strokes.get(stroke.toString).filter(_.width > 0).map: s =>
      () =>
        svg.svg(
          svg.cls     := s"mermaid-arrow-preview mermaid-arrow-preview-$stroke",
          svg.width   := w.toString,
          svg.height  := h.toString,
          svg.viewBox := s"0 ${-half} ${line + past} ${2 * half}",
          lineOf(0, line + past, s)
        )

  private def lineOf(x1: Double, x2: Double, s: Stroke) =
    svg.line(
      svg.x1          := x1.toString,
      svg.y1          := "0",
      svg.x2          := x2.toString,
      svg.y2          := "0",
      svg.stroke      := "currentColor",
      svg.strokeWidth := s.width.toString,
      svg.strokeDashArray := s.dashes
    )

  /** The mark of `m` at the point (0, 0), with the direction of a line from left to right (`orient="auto"`). */
  private def markOf(m: Marker) =
    val Array(_, _, boxW, boxH) = m.viewBox.split(' ').map(_.toDouble)
    // The marker maps its box to `width` × `height` units of the line.
    val scale = math.min(m.width / boxW, m.height / boxH)
    svg.g(
      svg.transform := s"scale($scale) translate(${-m.refX} ${-m.refY})",
      svg.path(
        svg.d           := m.path,
        svg.stroke      := "currentColor",
        svg.strokeWidth := m.strokeWidth.toString,
        svg.fill        := (if m.filled then "currentColor" else "none")
      )
    )
