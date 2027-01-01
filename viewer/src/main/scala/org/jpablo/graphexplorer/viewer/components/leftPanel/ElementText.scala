package org.jpablo.graphexplorer.viewer.components.leftPanel

import org.jpablo.graphexplorer.viewer.backends.mermaid.MermaidAttrKeys.MermaidShapeAttr
import org.jpablo.graphexplorer.viewer.backends.mermaid.MermaidShapes
import org.jpablo.graphexplorer.viewer.components.labelEditor.LabelPreview
import org.jpablo.graphexplorer.viewer.formats.dot.LabelSummary
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{BgColor, Color, CornerStyle, FillColor, PenColor, Shape}
import org.jpablo.graphexplorer.viewer.graph.{ViewerGraph, ViewerGraphElements}
import org.jpablo.graphexplorer.viewer.models.*

/** The text and the color that a list shows for an element of a diagram. The Elements list and the command window use
  * the same text, so a person finds an element by the name that the list shows.
  */
object ElementText:

  /** The one line a row shows for a node. A structured label is MARKUP — shown
    * raw, every table node read as `<table border="1" cellborder="0" cellsp…`,
    * which is long, mostly boilerplate, and identical to its neighbours.
    */
  def nodeLabel(graph: ViewerGraph, nodeId: NodeId): String =
    graph.getNode(nodeId).map { n =>
      val lbl = LabelSummary.short(n.label, graph.isRecordNode(nodeId))
      if lbl.nonEmpty then lbl else nodeId.toString
    }.getOrElse(nodeId.toString)

  /** Everything the node's label renders, markup gone — what the FILTER reads.
    * Searching the summary would hide matches in the rest of a table (typing
    * "Cook" would stop finding the task whose second row says it); searching
    * the raw markup matches attribute names like `cellborder` in every node.
    */
  def nodeSearchText(graph: ViewerGraph, nodeId: NodeId): String =
    graph.getNode(nodeId).map(n => LabelSummary.full(n.label, graph.isRecordNode(nodeId))).getOrElse("")

  /** The color that fills the node on the canvas, or None when the canvas does not fill it. A Mermaid node can have a
    * `fillcolor` with no fill style.
    */
  def nodeFill(graph: ViewerGraph, nodeId: NodeId): Option[String] =
    LabelPreview.elementFill(graph, nodeId).orElse(graph.elements.ownFillColor(nodeId).map(_.toString).filter(_.nonEmpty))

  /** The figure of Mermaid of a node. When Mermaid draws the diagram, each DOT shape with a figure has one, for example
    * the ellipse of `a([text])`, which is the figure `stadium`. Else only a node that keeps the name of a figure has one.
    */
  def mermaidFigure(graph: ViewerGraph, nodeId: NodeId, isDrawnByMermaid: Boolean): Option[MermaidShapes.PaletteShape] =
    val own = graph.nodes.get(nodeId).fold(Attributes.empty)(_.attributes)
    val kept = own.values.get(MermaidShapeAttr).map(_.toString)
    if isDrawnByMermaid then
      val drawn     = LabelPreview.drawnNodeAttributes(graph, nodeId)
      val isRounded = drawn.get(CornerStyle.attrId).exists(_.toString == CornerStyle.rounded.toString)
      MermaidShapes.shownShape(drawn.get(Shape.attrId).map(_.toString.trim).filter(_.nonEmpty), isRounded, kept)
    else kept.flatMap(MermaidShapes.paletteShape)

  /** The name of the shape that the canvas draws. It is the name that the inspector shows: the one of Mermaid for a figure
    * of Mermaid, else the one of Graphviz.
    */
  def nodeShape(graph: ViewerGraph, nodeId: NodeId, isDrawnByMermaid: Boolean): String =
    mermaidFigure(graph, nodeId, isDrawnByMermaid)
      .map(_.name)
      .orElse(LabelPreview.drawnNodeAttributes(graph, nodeId).get(Shape.attrId).map(_.toString.trim).filter(_.nonEmpty))
      .getOrElse(Shape.box.toString)

  def groupLabel(graph: ViewerGraph, groupId: GroupId): String =
    graph.groups
      .get(groupId)
      .map: g =>
        val lbl = LabelSummary.short(g.label)
        if lbl.nonEmpty then lbl else groupId.value
      .getOrElse(groupId.value)

  /** The color that fills the group on the canvas, or None when the canvas does not fill it (`emit_clusters` in emit.c).
    * With a fill style, the color is `fillcolor`, else `color`, else `bgcolor`, else light gray. With no fill style, only
    * `bgcolor` fills a group. For a gradient (`red:blue`), the color is the first color.
    */
  def groupFill(graph: ViewerGraph, groupId: GroupId): Option[String] =
    val background = groupValue(graph, groupId, BgColor.attrId)
    val fill =
      if graph.elements.isFilled(groupId) then
        groupValue(graph, groupId, FillColor.attrId)
          .orElse(groupValue(graph, groupId, Color.attrId))
          .orElse(background)
          .orElse(Some(FillColor.filledDefault))
      else background
    fill.map(_.takeWhile(c => c != ':' && c != ';').trim)

  /** The color of the border of the group on the canvas, or None when the group has no color for it. */
  def groupLine(graph: ViewerGraph, groupId: GroupId): Option[String] =
    groupValue(graph, groupId, PenColor.attrId).orElse(groupValue(graph, groupId, Color.attrId))

  /** The value that the canvas uses, also an inherited one. Graphviz ignores an empty color. */
  private def groupValue(graph: ViewerGraph, groupId: GroupId, attribute: AttributeId): Option[String] =
    graph.elements.drawnGroupValue(groupId, attribute).map(_.toString.trim).filter(_.nonEmpty)

  def realGroupIds(graph: ViewerGraph): Set[GroupId] =
    (graph.groupIds - ViewerGraphElements.defaultRootId).filterNot(graph.isLayoutOnlyAlignment)

  /** The one line of an arrow: the names of its two ends. In an undirected graph, the canvas draws a line with no head. */
  def arrowLabel(graph: ViewerGraph, arrow: Arrow): String =
    val line = if graph.tpe.isDirected then "→" else "—"
    s"${nodeLabel(graph, arrow.source)} $line ${nodeLabel(graph, arrow.target)}"
