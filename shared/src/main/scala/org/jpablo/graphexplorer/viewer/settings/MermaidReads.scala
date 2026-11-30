package org.jpablo.graphexplorer.viewer.settings

import org.jpablo.graphexplorer.viewer.backends.mermaid.MermaidLinks
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.*
import org.jpablo.graphexplorer.viewer.models.AttributeId

/** The attributes that the Mermaid printer writes, and thus the attributes that Mermaid draws (ADR 0005).
  *
  * The lists follow `FromViewerGraph`: the shape table (`MermaidShapes`, with the round brackets of a rounded box), the
  * style line of a node (`nodeStyleDirectiveCss`), the `click` line of a URL and the direction of the flowchart. An
  * arrow has its label, the `linkStyle` line (`edgeStyleDirectiveCss`) and the link token (`MermaidLinks`). A group has
  * its title and the style line of the subgraph (`groupStyleDirectiveCss`).
  *
  * A later batch (the shape palette by renderer) reads the shapes of `MermaidShapes` for the options of the Shape row.
  */
object MermaidReads:

  /** The graph attributes that Mermaid draws: the title and the direction. */
  val diagram: Set[AttributeId] = Set(Label.attrId, Rankdir.attrId)

  /** The node attributes that Mermaid draws. */
  val node: Set[AttributeId] = Set(
    Label.attrId,
    Shape.attrId,
    CornerStyle.attrId,
    FillColor.attrId,
    Color.attrId,
    PenWidth.attrId,
    BorderStyle.attrId,
    FontColor.attrId,
    FontName.attrId,
    FontSize.attrId,
    InvisibleStyle.attrId,
    URL.attrId
  )

  /** The arrow attributes that Mermaid draws: the label, the `linkStyle` line, and the attributes of the link token. */
  val arrow: Set[AttributeId] =
    Set(Label.attrId, Color.attrId, PenWidth.attrId, FontColor.attrId, FontName.attrId, FontSize.attrId) ++
      MermaidLinks.dotAttributes

  /** The group attributes that Mermaid draws: the title, and the style line of the subgraph. */
  val group: Set[AttributeId] =
    Set(Label.attrId, FillColor.attrId, PenColor.attrId, Color.attrId, PenWidth.attrId, FontColor.attrId, FontName.attrId, FontSize.attrId)

  /** True when Mermaid draws the attribute `id` of an element of kind `kind`. A table cell has no list yet. */
  def reads(kind: Kind, id: AttributeId): Boolean =
    val ids = kind match
      case Kind.Diagram => diagram
      case Kind.Node    => node
      case Kind.Arrow   => arrow
      case Kind.Group   => group
      case Kind.Cell    => Set.empty[AttributeId]
    kind == Kind.Cell || ids.exists(_.value == id.value)

  /** True when Mermaid draws the option `option` of the row `attr`: Mermaid reads the row, and the option gives another
    * drawing than the default of the row. The ends and the stroke of an arrow come from `MermaidLinks`: for example,
    * Mermaid draws `arrowhead=box` as the default arrow point, and `style=tapered` as the normal stroke.
    */
  def readsOption(kind: Kind, attr: DotAttribute[?], option: String): Boolean =
    def differs[A](f: String => A)(using CanEqual[A, A]) = f(option) != f(attr.default.toString)
    val id = attr.attrId.value
    reads(kind, attr.attrId) && (kind match
      case Kind.Arrow if id == ArrowHead.attrId.value || id == ArrowTail.attrId.value => differs(MermaidLinks.endOf)
      case Kind.Arrow if id == EdgeStyle.attrId.value                                 => differs(MermaidLinks.strokeOf)
      case _                                                                           => true
    )
