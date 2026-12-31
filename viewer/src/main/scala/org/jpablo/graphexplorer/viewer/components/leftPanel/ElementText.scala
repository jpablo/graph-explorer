package org.jpablo.graphexplorer.viewer.components.leftPanel

import org.jpablo.graphexplorer.viewer.formats.dot.LabelSummary
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{BgColor, FillColor}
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

  def nodeFill(graph: ViewerGraph, nodeId: NodeId): Option[String] =
    graph.getNode(nodeId).flatMap(_.attributes.values.get(FillColor.attrId)).map(_.toString).filter(_.nonEmpty)

  def groupLabel(graph: ViewerGraph, groupId: GroupId): String =
    graph.groups
      .get(groupId)
      .map: g =>
        val lbl = LabelSummary.short(g.label)
        if lbl.nonEmpty then lbl else groupId.value
      .getOrElse(groupId.value)

  /** A cluster's background is `bgcolor`; `fillcolor` also paints one when
    * Graphviz fills the group. Either tints the folder glyph, the way the same
    * rule paints the collapsed box.
    */
  def groupFill(graph: ViewerGraph, groupId: GroupId): Option[String] =
    graph.groups.get(groupId).flatMap { g =>
      g.attributes.get(BgColor).orElse(graph.elements.ownFillColor(groupId)).map(_.toString).filter(_.nonEmpty)
    }

  def realGroupIds(graph: ViewerGraph): Set[GroupId] =
    (graph.groupIds - ViewerGraphElements.defaultRootId).filterNot(graph.isLayoutOnlyAlignment)

  /** The one line of an arrow: the names of its two ends. */
  def arrowLabel(graph: ViewerGraph, arrow: Arrow): String =
    s"${nodeLabel(graph, arrow.source)} → ${nodeLabel(graph, arrow.target)}"
