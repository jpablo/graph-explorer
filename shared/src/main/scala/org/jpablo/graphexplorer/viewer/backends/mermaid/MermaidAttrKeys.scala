package org.jpablo.graphexplorer.viewer.backends.mermaid

import org.jpablo.graphexplorer.viewer.models.AttributeId

/** Single home for the synthetic attribute keys used to round-trip Mermaid-specific
  * data through a ViewerGraph. The importer (ToViewerGraph), the exporter
  * (FromViewerGraph), and the effective-attributes resolver (graph.AttributesOps)
  * must all agree on these spellings — keep them here and nowhere else.
  */
object MermaidAttrKeys:
  /** The id of each graph that the Mermaid reader makes. A DOT text can have the same name (`digraph "mermaid"`), for
    * example after a change of the format. Thus the id alone does not tell that a graph comes from a Mermaid text.
    */
  val MermaidGraphId = "mermaid"

  /** Reserved class-name prefix carrying DOT shapes that have no Mermaid form
    * (record, house, ...; see `MermaidShapes`) through the round trip: the serializer emits
    * `class <id> gx-shape-<shape>` (undefined classes are inert in Mermaid rendering)
    * and the parser restores the Shape attribute from it — keeping shape-gated
    * features like Split/Transpose Record available in Mermaid mode.
    */
  val ShapeClassPrefix = "gx-shape-"
  val MermaidClassDefPrefix     = "mermaid_classDef_"
  val MermaidClassDefTextPrefix = "mermaid_classDefText_"

  val MermaidClassAttr                  = AttributeId("mermaid_class")
  val MermaidDefaultLinkStyleAttr       = AttributeId("mermaid_linkStyle_default")
  val MermaidDefaultLinkInterpolateAttr = AttributeId("mermaid_linkInterpolate_default")
  val MermaidEdgeStyleAttr              = AttributeId("mermaid_edgeStyle")
  val MermaidEdgeInterpolateAttr        = AttributeId("mermaid_edgeInterpolate")
  val MermaidEdgeTypeAttr               = AttributeId("mermaid_edgeType")
  val MermaidDomIdAttr                  = AttributeId("mermaid_domId")

  /** A node attribute: the Mermaid name of the shape (`doc`, `lean_left`), when the DOT form of the node cannot give
    * the name back (see [[MermaidShapes]]). The printer writes it only while the DOT form of the node matches it.
    */
  val MermaidShapeAttr = AttributeId("mermaid_shape")

  /** Graph attributes: the global properties of the diagram, from the init
    * directive `%%{init: {...}}%%` (see [[MermaidInitDirective]]).
    * `MermaidInitAttr` keeps the full directive as JSON text, so that the
    * printer keeps the keys that have no attribute of their own.
    */
  val MermaidInitAttr       = AttributeId("mermaid_init")
  val MermaidThemeAttr      = AttributeId("mermaid_theme")
  val MermaidBackgroundAttr = AttributeId("mermaid_background")
  val MermaidFontSizeAttr   = AttributeId("mermaid_fontSize")
  val MermaidFontFamilyAttr = AttributeId("mermaid_fontFamily")

  /** A graph attribute: the `%%` comments of a flowchart and their places, as
    * JSON text (see [[MermaidComments]]). The printer writes the comments back.
    */
  val MermaidCommentsAttr = AttributeId("mermaid_comments")

  /** A graph attribute: the kind of Mermaid diagram when it is not a flowchart.
    * The printer reads it to write the same kind of diagram back.
    */
  val MermaidDiagramAttr = AttributeId("mermaid_diagram")

  /** The value of [[MermaidDiagramAttr]] for a state diagram, and its header. */
  val StateDiagramHeader = "stateDiagram-v2"

  /** A node attribute of a state diagram: `start`, `end`, `fork`, `join` or
    * `choice`. A plain state does not have it.
    */
  val MermaidStateTypeAttr = AttributeId("mermaid_stateType")

  /** A node attribute of a state diagram: the description lines of a state
    * after the first one. The first one is the label. Each line of the value is
    * one description.
    */
  val MermaidStateDescriptionsAttr = AttributeId("mermaid_stateDescriptions")

  /** Tokenizes a `mermaid_class` attribute value (a list of class names) — the one
    * parser for this format, shared by the exporter and the style resolver.
    */
  def parseMermaidClassNames(value: String): Vector[String] =
    value
      .split("[,\\s]+")
      .toVector
      .map(_.trim)
      .filter(_.nonEmpty)
