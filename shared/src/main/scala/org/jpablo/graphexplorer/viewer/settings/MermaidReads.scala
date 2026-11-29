package org.jpablo.graphexplorer.viewer.settings

import org.jpablo.graphexplorer.viewer.formats.dot.attributes.*
import org.jpablo.graphexplorer.viewer.models.AttributeId

/** The attributes that the Mermaid printer writes, and thus the attributes that Mermaid draws (ADR 0005).
  *
  * The lists follow `FromViewerGraph`: the shape table (`MermaidShapes`, with the round brackets of a rounded box), the
  * style line of a node (`nodeStyleDirectiveCss`), the `click` line of a URL and the direction of the flowchart. The
  * links of an arrow come from `MermaidLinks`.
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

  /** True when Mermaid draws the attribute `id` of an element of kind `kind`. The kinds of the later batches (arrows,
    * groups) have no list yet, so Mermaid reads all their attributes.
    */
  def reads(kind: Kind, id: AttributeId): Boolean = kind match
    case Kind.Diagram => diagram.exists(_.value == id.value)
    case Kind.Node    => node.exists(_.value == id.value)
    case _            => true
