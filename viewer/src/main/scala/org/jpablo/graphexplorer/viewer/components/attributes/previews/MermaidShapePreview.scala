package org.jpablo.graphexplorer.viewer.components.attributes.previews

import com.raquo.laminar.api.L.*
import com.raquo.laminar.nodes.ReactiveSvgElement

/** The preview of a Mermaid figure in the shape palette (ADR 0005, the shape palette by renderer).
  *
  * The previews are static data from real Mermaid 11.12 ([[MermaidShapePreviews]]): `MermaidShapePreviewSpec`
  * (viewer, browser) draws each figure of the palette with real Mermaid, as the canvas does, and compares the outlines
  * with the data. When Mermaid changes a figure, the test fails and prints the new data. Thus the palette shows what
  * Mermaid draws, with no Mermaid render when the palette opens.
  */
object MermaidShapePreview:

  /** A part of the outline of a figure, in the coordinates of the Mermaid node. */
  enum Part derives CanEqual:
    /** A path. A filled path is a dark area of the figure (for example the bar of `fork`). */
    case Path(d: String, filled: Boolean = false)

    /** A group with the transform of Mermaid (for example `translate(0,-3.4)`). */
    case Group(transform: String, parts: List[Part])

  /** The outline of one figure, and the box around it ("x y width height"). */
  final case class Data(viewBox: String, parts: List[Part]) derives CanEqual

  private def draw(part: Part): ReactiveSvgElement[org.scalajs.dom.svg.Element] = part match
    case Part.Path(d, filled) => svg.path(svg.cls := (if filled then "node-preview-fill" else "node-preview"), svg.d := d)
    case Part.Group(t, ps)    => svg.g(svg.transform := t, ps.map(draw))

  /** The preview of the figure `name` (a name of `MermaidShapes.palette`), or None for a figure with no outline (the
    * palette then shows its name).
    */
  def apply(name: String, w: Int = 20, h: Int = 20): Option[() => ReactiveSvgElement[org.scalajs.dom.svg.SVG]] =
    MermaidShapePreviews.byName.get(name).filter(_.parts.nonEmpty).map: data =>
      () =>
        svg.svg(
          svg.cls     := s"mermaid-preview mermaid-preview-$name",
          svg.width   := w.toString,
          svg.height  := h.toString,
          svg.viewBox := data.viewBox,
          data.parts.map(draw)
        )
