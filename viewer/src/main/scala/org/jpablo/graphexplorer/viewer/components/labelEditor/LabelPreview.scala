package org.jpablo.graphexplorer.viewer.components.labelEditor

import org.jpablo.graphexplorer.graphviz.layout.Coord
import org.jpablo.graphexplorer.viewer.attributes.styleSubAttributes.StyleSubAttributes
import org.jpablo.graphexplorer.viewer.backends.DiagramFormat
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{BgColor, BoldStyle, FillStyle, FontColor, FontName, FontSize, Label}
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{Pad, PenWidth, Shape, Style}
import org.jpablo.graphexplorer.viewer.formats.dot.{LabelSyntax, LabelText}
import org.jpablo.graphexplorer.viewer.graph.{ViewerGraph, ViewerGraphElements, dotSubgraphNames}
import org.jpablo.graphexplorer.viewer.models.*

import scala.annotation.tailrec
import scala.collection.immutable.VectorMap

/** The preview of a label in the label dialogs. */
object LabelPreview:

  /** The preview node of an arrow, a group or the title. A node keeps its own id.
    *
    * In a label of these, the canvas does not replace `\N`: a plain label then shows `N`, and markup shows `\N`. The
    * preview is a node, and Graphviz replaces the `\N` of a node with its id. Thus the id is `\N`: the text does not
    * change.
    */
  private val previewId = NodeId("\\N")

  /** The attributes of a node that the preview does not keep.
    *
    * The preview draws one node alone. These attributes do not change how the
    * node looks, or they make no sense without the diagram: the label (the
    * dialog gives a new one), the external label, the names and the ids, the
    * layout results (`pos`, `rects`, `vertices`), the links and the tooltips,
    * and the layout hints (`group`, `pin`, `ordering`, `sortv`, `layer`, `z`).
    * The preview keeps each other attribute, as the canvas does.
    */
  private val droppedNodeAttributes = Set(
    "label", "xlabel", "_gvid", "name", "id", "comment",
    "pos", "rects", "vertices",
    "URL", "href", "target", "tooltip", "class",
    "group", "pin", "ordering", "sortv", "layer", "z"
  )

  /** The attributes of an arrow or a group that the preview keeps: the font. */
  private val fontAttributes = Set(FontName.attrId, FontSize.attrId, FontColor.attrId)

  /** A small DOT graph that draws `label` as the element `element` of `graph`
    * draws it: with the same shape, style, colors and font.
    *
    * `label` is the text of a dialog for a Graphviz label, with the form of
    * the label. The text is HTML markup, plain text, or the record syntax of a
    * record node (see [[LabelSyntax]]).
    *
    * Each `\N` and `\G` draws the same text as on the canvas. `\N` is the id
    * of a node (for an arrow, a group and the title, see [[previewId]]). `\G`
    * is the name of the graph, and in the label of a group it is the name of
    * the group (see [[nameOf]]). A new element has no name before the save.
    * Thus `\N` of a new node draws the id that the dialog gives, and `\G` of a
    * new group draws the name of the graph.
    *
    * A node keeps its visual attributes over the node defaults that the
    * canvas uses. An arrow label and a group label have no box: the
    * preview draws them as a `plaintext` node with the font of the element.
    * An element that is not in `graph` (a new node, for example) gets only
    * the defaults.
    *
    * With `asText`, the preview draws `label` as an external label
    * (`xlabel`): as text with the font of the element, and with no shape. An
    * external label is not record syntax, also on a record node.
    */
  def previewDot(graph: ViewerGraph, element: ElementId, label: LabelText, asText: Boolean = false): String =
    val syntax    = if asText then LabelSyntax.Plain else LabelSyntax.of(DiagramFormat.DOT, graph, element)
    val drawnText = Label.attrId -> syntax.toLabel(label)
    val nodeId =
      element match
        case id: NodeId => id
        case _          => previewId
    if asText then
      // An external label (`xlabel`): the text alone, with the font of the element.
      val font =
        element match
          case id: NodeId  => (defaults(graph, element) ++ nodeAttributes(graph, id).values).filterKeys(fontAttributes)
          case id: ArrowId => arrowAttributes(graph, id)
          case id: GroupId => groupAttributes(graph, id)
      previewText(graph, nameOf(graph, element), nodeId, Attributes.empty, font + plaintext + drawnText)
    else
      val attributes =
        element match
          case id: NodeId  => nodeAttributes(graph, id)
          case id: ArrowId => arrowAttributes(graph, id) + plaintext
          case id: GroupId => groupAttributes(graph, id) + plaintext
      previewText(graph, nameOf(graph, element), nodeId, defaults(graph, element), attributes + drawnText)

  /** The font of an element: the Graphviz attributes `fontname`, `fontsize`
    * (points) and `fontcolor`. None is the default of Graphviz.
    */
  final case class ElementFont(face: Option[String], size: Option[Double], color: Option[String]) derives CanEqual

  /** The font that the canvas uses for the label of `element`. The rules are
    * the rules of [[previewDot]]: a node gets the node defaults and its own
    * attributes, an arrow and a group get the font of [[arrowAttributes]] and
    * [[groupAttributes]].
    */
  def elementFont(graph: ViewerGraph, element: ElementId): ElementFont =
    val attributes =
      element match
        case id: NodeId  => defaults(graph, element) ++ nodeAttributes(graph, id)
        case id: ArrowId => arrowAttributes(graph, id)
        case id: GroupId => groupAttributes(graph, id)
    def value(id: AttributeId) = attributes.get(id).map(_.toString.trim).filter(_.nonEmpty)
    ElementFont(
      face  = value(FontName.attrId),
      size  = value(FontSize.attrId).flatMap(_.toDoubleOption).filter(_ > 0),
      color = value(FontColor.attrId)
    )

  /** The fill color of `element` on the canvas, or None when the canvas does
    * not fill it. Only a node with the style `filled`, `radial`, `striped` or
    * `wedged` has a fill. The color is `fillcolor`, else `color`, else light
    * grey, as in Graphviz. For a gradient (`red:blue`), the color is the first
    * color.
    */
  def elementFill(graph: ViewerGraph, element: ElementId): Option[String] =
    element match
      case id: NodeId =>
        val attributes = drawnNodeAttributes(graph, id)
        def value(name: String) = attributes.get(AttributeId(name)).map(_.toString.trim).filter(_.nonEmpty)
        // The model keeps `filled` of `style` in the synthetic attribute `FillStyle`.
        // `radial`, `striped` and `wedged` stay in `style`, and they fill with no `filled`.
        val filled =
          value(FillStyle.attrId.value).contains("true") ||
            value("style").exists(_.split(",").map(_.trim.toLowerCase).contains(FillStyle.filled)) ||
            StyleSubAttributes.hasFillTokenWithoutPart(attributes)
        Option.when(filled):
          value("fillcolor").orElse(value("color")).getOrElse("lightgrey").takeWhile(_ != ':').takeWhile(_ != ';').trim
      case _ => None

  private val faceAttribute = """(?i)\bFACE\s*=\s*"([^"]*)"""".r

  /** The font faces of the diagram: the `fontname` attributes, and the `FACE`
    * attributes of the HTML-like labels. The list is sorted and has no
    * duplicates.
    */
  def diagramFaces(graph: ViewerGraph): List[String] =
    val sets =
      graph.nodes.values.map(_.attributes) ++
        graph.arrows.values.map(_.attributes) ++
        graph.groups.values.map(_.attributes) ++
        List(graph.elements.graphAttributes, graph.elements.defaultNodeAttributes, graph.elements.defaultArrowAttributes)
    val names = sets.flatMap(_.get(FontName.attrId)).map(_.toString)
    val faces = sets.flatMap(_.get(Label.attrId)).flatMap(l => faceAttribute.findAllMatchIn(l.toString).map(_.group(1)))
    (names ++ faces).map(_.trim).filter(_.nonEmpty).toList.distinct.sorted

  private def plaintext = Shape.attrId -> AttrValue(Shape.plaintext.toString)

  /** The node defaults of the preview graph. The canvas gives each node the
    * default theme (see `AttributesOps.withDefaultTheme`), and a graph can also
    * have defaults of its own. A graph from DOT has no defaults of its own,
    * because the reader gives each node its effective attributes.
    */
  private def defaults(graph: ViewerGraph, element: ElementId): Attributes =
    element match
      case _: NodeId => keepNodeAttributes(graph.defaultNodeTheme ++ graph.elements.defaultNodeAttributes)
      case _         => Attributes.empty

  private def keepNodeAttributes(attributes: Attributes): Attributes =
    attributes.filterKeys(id => !droppedNodeAttributes(id.value) && !id.value.startsWith("mermaid_"))

  /** The attributes that the canvas uses for the node `id`: its own values over the defaults. */
  private[components] def drawnNodeAttributes(graph: ViewerGraph, id: NodeId): Attributes =
    defaults(graph, id) ++ nodeAttributes(graph, id).values

  private def nodeAttributes(graph: ViewerGraph, id: NodeId): Attributes =
    graph.nodes.get(id).fold(Attributes.empty)(node => keepNodeAttributes(node.attributes))

  /** The font of an arrow: its own font over the arrow defaults. */
  private def arrowAttributes(graph: ViewerGraph, id: ArrowId): Attributes =
    val own = graph.arrows.get(id).fold(Attributes.empty)(_.attributes)
    (graph.defaultEdgeTheme ++ graph.elements.defaultArrowAttributes ++ own).filterKeys(fontAttributes)

  /** The font of a group. In Graphviz a cluster gets the attributes of the
    * graph and of each cluster that holds it. Thus the font of the graph comes
    * first, then the font of each outer group, and last the font of the group.
    */
  private def groupAttributes(graph: ViewerGraph, id: GroupId): Attributes =
    @tailrec
    def outerGroups(current: GroupId, seen: List[GroupId]): List[GroupId] =
      graph.membership(current) match
        // A cycle in the memberships stops the walk.
        case Some(parent) if !seen.contains(parent) && graph.groups.contains(parent) =>
          outerGroups(parent, parent :: seen)
        case _ => seen
    // `outerGroups` gives the outermost group first and `id` last.
    val chain = outerGroups(id, List(id))
    val own   = chain.flatMap(graph.groups.get).map(_.attributes)
    own.foldLeft(graph.elements.graphAttributes)(_ ++ _).filterKeys(fontAttributes)

  /** The name that `\G` draws in the label of `element`: the name of a group
    * of `graph`, as the DOT printer writes it for the canvas, else the name of
    * `graph`.
    */
  private def nameOf(graph: ViewerGraph, element: ElementId): String =
    element match
      case id: GroupId => dotSubgraphNames(graph.groups.values).getOrElse(id, graph.id)
      case _           => graph.id

  /** The DOT text of a graph with the name `name`, the type of `graph`, and
    * the one node `id`. The DOT printer of the model writes it, so the
    * quotes, the HTML labels and the style attributes are the same as on the
    * canvas. The `pad` of the graph is [[padOf]].
    */
  private def previewText(
      graph:        ViewerGraph,
      name:         String,
      id:           NodeId,
      nodeDefaults: Attributes,
      attributes:   Attributes
  ): String =
    val graphAttributes = Attributes(
      VectorMap(Pad.attrId -> AttrValue(padOf(nodeDefaults ++ attributes)), BgColor.attrId -> AttrValue("transparent"))
    )
    val elements = ViewerGraphElements(
      nodes = VectorMap(id -> ViewerNode.nodeNoDefaults(id, attributes)),
      graphAttributes = graphAttributes,
      defaultNodeAttributes = nodeDefaults
    )
    ViewerGraph.viewerGraphToText(ViewerGraph(elements, id = name, tpe = graph.tpe), omitInternal = true)

  /** The `pad` of the preview graph, in inches, for a node with the
    * attributes `attributes`. The pad is the space around the node.
    *
    * Graphviz draws the border of a node on the edge of the node box, and
    * the line has the same width on the two sides of that edge. The SVG
    * does not show what is outside the drawing. Thus the pad holds half the
    * width of the border (see [[borderWidth]]).
    *
    * Graphviz makes the drawing a whole number of points wide and high. It
    * rounds the size of the node plus the two pads. This can take up to
    * half a point from the right side and from the bottom side. Thus the
    * pad has half a point more.
    */
  private def padOf(attributes: Attributes): String =
    val points = borderWidth(attributes) / 2 + 0.5
    // Round up to 4 decimals: the DOT text stays short, and the pad does not become smaller.
    (math.ceil(points / 72 * 10000) / 10000).toString

  /** The width of the border of a node in points, as Graphviz gets it: the
    * `penwidth`, else the width that the style gives (`bold` is 2,
    * `setlinewidth(N)` is N), else 1. The model keeps `bold` of `style` in
    * the synthetic attribute `BoldStyle`, and the printer writes it before
    * the other tokens of `style`.
    */
  private def borderWidth(attributes: Attributes): Double =
    val bold  = Option.when(attributes.get(BoldStyle.attrId).exists(_.isTrue))(BoldStyle.bold)
    val style = (bold ++ attributes.get(Style.attrId).map(_.toString)).mkString(",")
    val width =
      Coord.penwidthOptM(name =>
        if name == Style.attrId.value then Some(style) else attributes.get(AttributeId(name)).map(_.toString)
      )
    math.max(0.0, width.getOrElse(PenWidth.default))
