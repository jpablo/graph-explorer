package org.jpablo.graphexplorer.viewer.graph

import org.jpablo.graphexplorer.viewer.formats.dot.{HtmlLabelGaps, HtmlLabels}
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{Cluster, GraphType, GvId, HeadPort, Id, Label, Name, Style, TailPort}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraphElements
import org.jpablo.graphexplorer.viewer.models.{Arrow, GroupId, NodeId, ViewerGroup, ViewerNode, Attributes as ViewerAttributes}

/** The DOT text of `elements` (see [[printElements]]). */
def viewerGraphElementsToText(
    elements:     ViewerGraphElements,
    graphName:    String = "G",
    graphType:    GraphType = GraphType.digraph,
    omitInternal: Boolean = false
): String =
  printElements(elements, graphName, graphType, omitInternal).text

/** A DOT text from the printer, and the default statements of that text with the reach of each element (ADR 0007). */
private[graph] final case class PrintedText(text: String, sourceDefaults: SourceDefaults)

/** The DOT text of the graph with the elements `source`. The elements have their style in one text (see
  * [[ViewerGraphElements.combineStyleAttributes]]).
  *
  * The text for a file (`omitInternal`) keeps the `node [...]` and `edge [...]` statements of the source, and an element
  * has only the values that are different from the defaults at its place (see [[ScopeDefaults]]). The text for the layout
  * has all the values of each element, and no such statement: there, `node [...]` is the theme.
  */
private[graph] def printElements(
    source:       ViewerGraphElements,
    graphName:    String,
    graphType:    GraphType,
    omitInternal: Boolean
): PrintedText =
  val elements = if omitInternal then source else source.withoutSourceDefaults
  import org.jpablo.graphexplorer.viewer.models.AttributeId

  import scala.collection.mutable.ListBuffer

  val lines = ListBuffer[String]()

  // Detect if this is a complex graph with nested subgraphs or has HTML labels
  // (a nested subgraph = a membership whose child is itself a group)
  val hasNestedSubgraphs = elements.memberships.exists {
    case (_: GroupId, parentId) => elements.groups.contains(parentId)
    case _                      => false
  }

  // An HTML-like value of a label key (see `HtmlLabels.labelKeys`) with more than one line.
  def isMultiLineHtml(key: String, value: AttrValue): Boolean =
    HtmlLabels.isHtmlFor(key, value) && value.toString.trim.split("\n").length > 1

  // True when the attributes have a multi-line HTML-like label of one of the label keys.
  def hasMultiLineHtml(attrs: ViewerAttributes): Boolean =
    attrs.values.exists((attrId, attrValue) => isMultiLineHtml(attrId.value, attrValue))

  // Check if any node has HTML labels with multi-line content
  val hasComplexHtmlLabels = elements.nodes.exists((_, node) => hasMultiLineHtml(node.attributes))

  // Helper function for padding - use 4 spaces for complex graphs or graphs with multi-line HTML labels, 2 for simple
  def padding(level: Int): String =
    if (hasNestedSubgraphs || hasComplexHtmlLabels) "    " * level else "  " * level

  // Escape a raw string for embedding inside a DOT double-quoted string.
  // Only the double-quote delimiter is escaped here: a label value is already
  // in the DOT form (see formats.dot.LabelSyntax), so escaping its backslashes
  // again would double them.
  def escapeDotString(value: String): String = value.replace("\"", "\\\"")

  // The ONE way to emit a DOT double-quoted string — every quoted id, name, port and
  // value goes through here, so no emission site can accidentally skip the escaping.
  def quoted(value: String): String = s""""${escapeDotString(value)}""""

  // An attribute key with no quotes must be a DOT ID with no quotes: letters,
  // `_`, and digits, with no digit first, or a numeral. A DOT keyword is not
  // such an ID. Another key gets quotes. For example, the Mermaid reader
  // gives the key `mermaid_classDef_my-class`, and Graphviz refuses a `-` in
  // a key with no quotes.
  val BareId   = "[A-Za-z_][A-Za-z_0-9]*".r
  val Numeral  = "-?(\\.[0-9]+|[0-9]+(\\.[0-9]*)?)".r
  val Keywords = Set("node", "edge", "graph", "digraph", "subgraph", "strict")
  def attributeKey(key: String): String =
    val bare = (BareId.matches(key) && !Keywords.contains(key.toLowerCase)) || Numeral.matches(key)
    if bare then key else quoted(key)


  // Helper to format an attribute: a label or the name of an arrow (see `HtmlLabels.acceptsHtml`) with an
  // HTML-like value uses the <> notation, and each other value uses quotes.
  def formatAttribute(key: String, value: AttrValue): String =
    // Graphviz draws the spaces of a text. Thus only the blanks that it ignores go away.
    if HtmlLabels.isHtmlFor(key, value) then s"$key=<${HtmlLabelGaps.oneLine(value.toString)}>"
    else s"${attributeKey(key)}=${quoted(value.toString)}"

  // The text for the layout gives each element an `id` of its own: `node:a`,
  // `group:g`, or `arrow.toSvg`. The SVG element gets this id, and a click
  // finds the element by it. Thus the layout text does not write the `id`
  // attribute of the source, because that attribute would replace this id.
  // The text for a file (omitInternal) does not write the layout id. It
  // writes the `id` attribute of the source, as each other attribute.
  def layoutId(id: => String): Option[(String, AttrValue)] =
    Option.when(!omitInternal)(Id.attrId.value -> AttrValue(id))
  def isReplacedByLayoutId(key: String): Boolean =
    !omitInternal && key == Id.attrId.value

  // Helper to collect attributes from ViewerNode directly
  def collectNodeAttributes(
      node:        ViewerNode,
      excludeKeys: Set[String] = Set.empty
  ): List[(String, AttrValue)] = {
    val attrs          = ListBuffer[(String, AttrValue)]()
    val allExcludeKeys = excludeKeys + GvId.attrId.value // Always exclude _gvid from output

    attrs ++= layoutId(s"node:${node.id.value}")

    // Process attributes directly from ViewerNode
    node.attributes.values.foreach { case (attrId, value) =>
      val key = attrId.value
      if (!allExcludeKeys.contains(key) && !isReplacedByLayoutId(key)) {
        attrs += key -> value
      }
    }

    attrs.toList
  }

  // Helper to collect attributes from ViewerGroup directly.
  // `inherited` has the graph attribute values that the subgraph gets from its parent: cgraph copies them when it
  // makes the subgraph.
  def collectClusterAttributes(
      group:       ViewerGroup,
      inherited:   Map[String, AttrValue],
      excludeKeys: Set[String] = Set.empty
  ): List[(String, AttrValue)] = {
    val attrs          = ListBuffer[(String, AttrValue)]()
    // `name` is the source name of the subgraph. It goes after the
    // `subgraph` keyword, and it is not an attribute of the subgraph.
    val allExcludeKeys = excludeKeys + GvId.attrId.value + Name.attrId.value

    attrs ++= layoutId(s"group:${group.id.value}")

    // A default value (for example `labelloc=t`) is not written when the subgraph inherits no different value. A
    // group from the DOT reader has only its own values, thus its `labelloc=t` can stop an inherited `labelloc=b`.
    // In the same way, `style=solid` can stop an inherited `style=filled`, or the look of a parent group (ADR 0006).
    def isDefaultValue(key: String, value: AttrValue): Boolean = {
      import org.jpablo.graphexplorer.viewer.models.ViewerGroup.defaultGroupAttributes
      if key == Style.attrId.value then elements.isNeedlessSolid(group.id)
      else
        defaultGroupAttributes.values.get(AttributeId(key)).contains(value) &&
          inherited.get(key).forall(v => v.toString.isEmpty || v == value)
    }

    // Process attributes directly from ViewerGroup
    group.attributes.values.foreach { case (attrId, value) =>
      val key = attrId.value
      if (!allExcludeKeys.contains(key) && !isReplacedByLayoutId(key)) {
        // A group has a label only when it sets one. An empty label is also written: it stops the inherited label.
        if (key == "label" && !excludeKeys.contains("label")) {
          attrs += key -> value
        } else if (key == "cluster") {
          // Always include cluster attribute (like the original SimpleGraphToText)
          attrs += key -> value
        } else if (key != "label" && !isDefaultValue(key, value)) {
          // Only add non-default values
          attrs += key -> value
        }
      }
    }

    attrs.toList
  }

  // Helper to collect attributes from graph-level attributes directly
  def collectGraphAttributes(attrs: ViewerAttributes, excludeKeys: Set[String] = Set.empty): List[(String, AttrValue)] = {
    val result = ListBuffer[(String, AttrValue)]()
    attrs.values.foreach { case (attrId, value) =>
      val key = attrId.value
      if (!excludeKeys.contains(key)) {
        result += key -> value
      }
    }
    result.toList
  }

  // An empty label is the default of Graphviz for an arrow and for the root
  // graph. The reader gives each arrow `label=""` when one arrow has a label,
  // and the root graph `label=""` when one cluster has a label. Thus the text
  // for a file (omitInternal) leaves these values out, and a change to one
  // element does not change the text of the others. An empty arrow label
  // stays when the `edge` statement gives a label, because then it overrides
  // that label. The text for the layout keeps each value: Graphviz draws the
  // same diagram.
  val edgeDefaultLabel = elements.defaultArrowAttributes.values.get(Label.attrId).map(_.toString).getOrElse("")
  def isDefaultEmptyLabel(key: String, value: AttrValue, default: String): Boolean =
    omitInternal && key == Label.attrId.value && value.toString.isEmpty && default.isEmpty

  // Helper to collect attributes from Arrow directly
  def collectEdgeAttributes(arrow: Arrow, excludeKeys: Set[String] = Set.empty): List[(String, AttrValue)] = {
    val attrs          = ListBuffer[(String, AttrValue)]()
    val allExcludeKeys = excludeKeys + GvId.attrId.value // Always exclude _gvid from output

    // Add the layout id for arrows.
    //
    // From `arrow.toSvg`, NOT rebuilt from the parts. This id becomes the SVG element's id
    // and so the id a click hands back, which is then looked up in the `arrows` map — where
    // the key is `Arrow.id`. Deriving it a second time here let the two drift: `Arrow.id`
    // includes the ports, this did not, so an edge with a tailport/headport was keyed
    // `A:se->B/0` and advertised itself as `A->B/0`. Selecting it found nothing, so every
    // control in the toolbar read its default, and edits were dropped on the floor —
    // `updateAttributes` filters by the same key. One derivation, one id.
    attrs ++= layoutId(arrow.toSvg)

    // Process arrow attributes directly
    arrow.attributes.values.foreach { case (attrId, value) =>
      val key = attrId.value
      if (!allExcludeKeys.contains(key) && !isReplacedByLayoutId(key) && !isDefaultEmptyLabel(key, value, edgeDefaultLabel)) {
        attrs += key -> value
      }
    }

    attrs.toList
  }

  // Helper to format attribute list
  def formatAttributes(attrs: List[(String, AttrValue)]): String =
    if (attrs.isEmpty) "" else s" [${attrs.map(formatAttribute).mkString(", ")}]"

  // Helper to format attributes in multi-line format for complex cases
  def formatAttributesMultiLine(attrs: List[(String, AttrValue)], level: Int, forceMultiLine: Boolean = false): String = {
    if (attrs.isEmpty) ""
    else if (
      forceMultiLine || hasNestedSubgraphs || hasComplexHtmlLabels || attrs.exists((k, v) => isMultiLineHtml(k, v))
    ) {
      val formattedAttrs = attrs.zipWithIndex.map { case ((key, value), idx) =>
        val isLast = idx == attrs.length - 1
        // HTML labels use comma with space, others use comma without space
        val comma = if (isLast) "" else if (hasComplexHtmlLabels) ", " else ","

        if (isMultiLineHtml(key, value)) {
          // The tags of a table get extra indentation. A text keeps its lines, because Graphviz draws each space.
          val htmlPadding = if (hasComplexHtmlLabels) "              " else s"${padding(level + 2)}"
          val html        = HtmlLabelGaps.multiLine(value.toString, htmlPadding, padding(level + 1))
          s"${padding(level + 1)}$key=<$html>$comma"
        } else {
          s"${padding(level + 1)}${formatAttribute(key, value)}$comma"
        }
      }
      s" [\n${formattedAttrs.mkString("\n")}\n${padding(level)}]"
    } else {
      formatAttributes(attrs)
    }
  }

  // Start graph
  val graphTypeStr = if graphType.isDirected then "digraph" else "graph"
  val edgeOp    = if graphType.isDirected then "->" else "--"

  lines += s"""$graphTypeStr ${quoted(graphName)} {"""

  // Emit a `graph`/`node`/`edge` attribute statement (multi-line when > 1 attr)
  def emitAttrStatement(keyword: String, attrs: List[(String, AttrValue)], level: Int = 1): Unit = {
    if (attrs.nonEmpty) {
      val attrFormatting = if (attrs.length > 1)
        formatAttributesMultiLine(attrs, level, true)
      else
        formatAttributes(attrs)
      lines += s"${padding(level)}$keyword$attrFormatting;"
    }
  }

  // The graph attributes with a place among the child subgraphs of a scope (see AttributePlaces). A statement goes
  // before the first child subgraph with a `_gvid` at or above its place. `rest` gives the statements after the last
  // child subgraph.
  final class PlacedAttributes(attrs: List[(String, AttrValue)], places: Map[AttributeId, Int]):
    private var pending = attrs

    def before(childOrder: Double): List[(String, AttrValue)] =
      val (due, later) = pending.partition: (key, _) =>
        places.get(AttributeId(key)).exists(place => place != AttributePlaces.AfterAll && place <= childOrder)
      pending = later
      due

    def rest(): List[(String, AttrValue)] =
      val all = pending
      pending = Nil
      all

  // Graph attributes (name/directed are handled specially), then default node/edge attributes.
  // A root attribute with a place goes between the subgraphs (see below).
  val (rootPlaced, rootUnplaced) =
    collectGraphAttributes(elements.graphAttributes, Set("name", "directed"))
      .filterNot((key, value) => isDefaultEmptyLabel(key, value, default = ""))
      .partition((key, _) => elements.attributePlaces.root.contains(AttributeId(key)))
  emitAttrStatement("graph", rootUnplaced)
  emitAttrStatement("node", collectGraphAttributes(elements.defaultNodeAttributes))
  emitAttrStatement("edge", collectGraphAttributes(elements.defaultArrowAttributes))

  // One pass over memberships/arrows up front instead of a rescan per cluster.
  val childGroupsByParent: Map[GroupId, List[GroupId]] =
    elements.memberships.toList.collect { case (childGroupId: GroupId, parentId) => (parentId, childGroupId) }.groupMap(_._1)(_._2)
  val nodesByParent: Map[GroupId, List[NodeId]] =
    elements.memberships.toList.collect { case (nodeId: NodeId, parentId) => (parentId, nodeId) }.groupMap(_._1)(_._2)
  val arrowsByOwner: Map[GroupId, List[Arrow]] =
    elements.arrows.values.toList.flatMap(a => elements.arrowMemberships.get(a.id).map(_ -> a)).groupMap(_._1)(_._2)

  // Sort groups by their _gvid attribute to preserve original order
  def inGvidOrder(groupIds: Iterable[GroupId]): List[GroupId] =
    groupIds.toList.sortBy(groupId => gvidOrder(elements.groups(groupId).attributes))

  // The nested groups of a group. memberships is an unordered Map — sort by the groups' _gvid so nested
  // clusters serialize in DECLARATION order (fdp layouts are order-sensitive;
  // an arbitrary order here swapped G and H in "wrong ownership of arrows").
  def childGroups(groupId: GroupId): List[GroupId] =
    inGvidOrder(childGroupsByParent.getOrElse(groupId, Nil))

  // The level of the scope that the text is in. The root graph has the level 1.
  var scopeLevel = 1

  // The default statements of the source: where each one goes, and which values an element needs under them.
  val defaults = ScopeDefaults(
    elements,
    ownArrows = scope =>
      scope.fold(elements.arrows.values.toList.filterNot(a => elements.arrowMemberships.get(a.id).exists(elements.groups.contains)))(
        arrowsByOwner.getOrElse(_, Nil)
      ),
    write = (target, values) =>
      val keyword = target match
        case DefaultTarget.Node => "node"
        case DefaultTarget.Edge => "edge"
      emitAttrStatement(keyword, values, scopeLevel)
  )

  // The place of a node in the text: its _gvid, to preserve the original order. A node that an edit moved can come later
  // (see ScopeDefaults.orderOf).
  def nodeOrder(nodeId: NodeId): Double =
    defaults.orderOf(nodeId, gvidOrder(elements.nodes(nodeId).attributes))

  // The nodes that belong to a group, in their order in the text
  def ownNodes(groupId: GroupId): List[NodeId] =
    nodesByParent.getOrElse(groupId, Nil).sortBy(nodeId => (nodeOrder(nodeId), gvidOrder(elements.nodes(nodeId).attributes)))

  // The arrows DECLARED in a group (innermost owner), in their order in the text
  def ownArrows(groupId: GroupId): List[Arrow] =
    defaults.inOrder(Some(groupId), arrowsByOwner.getOrElse(groupId, Nil))

  // A rank subgraph can list nodes declared in other scopes. The text has these
  // references as well as the declarations owned by the subgraph.
  def references(groupId: GroupId): List[ViewerNode] =
    (elements.rankMembers.getOrElse(groupId, Set.empty) -- nodesByParent.getOrElse(groupId, Nil)).iterator
      .flatMap(elements.nodes.get)
      .toList
      .sortBy(node => (gvidOrder(node.attributes), node.id.value))

  // Emit one arrow statement at the given nesting level. Arrows live in the
  // subgraph they were DECLARED in (elements.arrowMemberships) — fdp lays
  // clusters out separately, so re-serializing an intra-cluster edge at top
  // level changes the whole layout ("wrong ownership of arrows").
  val emittedArrows = scala.collection.mutable.Set[org.jpablo.graphexplorer.viewer.models.ArrowId]()
  def emitArrow(arrow: Arrow, level: Int): Unit = {
    defaults.beforeArrow(arrow)

    // A port has two homes (see `Arrow.drawnSourcePort`). In an edge with both forms, for example
    // `"A":"se" -> "B" [tailport="n"]`, Graphviz uses the attribute, and the port of the arrow end
    // has no effect. Thus the writer writes only the drawn port, as the port of the arrow end.
    // An `edge` statement can also give a port. The arrow then has no port in the text when it has this port, and an empty
    // port attribute when it has none.
    val portKeys = Set(TailPort.attrId.value, HeadPort.attrId.value)
    val ports =
      List(TailPort.attrId.value -> arrow.drawnSourcePort, HeadPort.attrId.value -> arrow.drawnTargetPort)
        .collect { case (key, Some(port)) if port.nonEmpty => key -> AttrValue(port) }
    val (ownPorts, edgeAttrs) =
      defaults.ownArrowValues(arrow.id, collectEdgeAttributes(arrow, portKeys ++ Set("tail", "head")) ++ ports)
        .partition((key, value) => portKeys(key) && value.toString.nonEmpty)
    def port(key: String): String = ownPorts.toMap.get(key).fold("")(p => ":" + quoted(p.toString))
    val tailPort = port(TailPort.attrId.value)
    val headPort = port(HeadPort.attrId.value)

    val attrFormatting = if (hasNestedSubgraphs || hasComplexHtmlLabels || edgeAttrs.length > 1)
      formatAttributesMultiLine(edgeAttrs, level, hasComplexHtmlLabels || edgeAttrs.length > 1)
    else
      formatAttributes(edgeAttrs)

    lines += s"""${padding(level)}${quoted(arrow.source.value)}$tailPort $edgeOp ${quoted(arrow.target.value)}$headPort$attrFormatting;"""
    emittedArrows += arrow.id
  }

  // Emit one node statement at the given nesting level (shared by cluster members and
  // standalone nodes — the formatting decision is identical).
  val emittedNodes = scala.collection.mutable.Set[NodeId]()
  def emitNode(node: ViewerNode, level: Int): Unit = {
    emittedNodes += node.id
    defaults.beforeNode(node.id, nodeOrder(node.id))
    val nodeAttrs = defaults.ownNodeValues(node.id, collectNodeAttributes(node))
    val hasMultiLineHtmlLabel = hasMultiLineHtml(node.attributes)
    val attrFormatting = if (hasNestedSubgraphs || hasMultiLineHtmlLabel || hasComplexHtmlLabels || nodeAttrs.length > 1)
      formatAttributesMultiLine(nodeAttrs, level, hasComplexHtmlLabels || nodeAttrs.length > 1)
    else
      formatAttributes(nodeAttrs)
    lines += s"""${padding(level)}${quoted(node.id.value)}$attrFormatting;"""
  }

  // One name for each subgraph, and no two subgraphs with one name.
  val subgraphNames = dotSubgraphNames(elements.groups.values)

  // A `graph [...]` statement inside a subgraph at the given nesting level.
  def emitClusterGraphStatement(attrs: List[(String, AttrValue)], level: Int): Unit = {
    if (attrs.nonEmpty) {
      // Use multi-line formatting for clusters with multiple attributes or nested subgraphs
      val attrFormatting = if (hasNestedSubgraphs || hasComplexHtmlLabels || attrs.length > 1)
        formatAttributesMultiLine(attrs, level, attrs.length > 1)
      else
        formatAttributes(attrs)
      lines += s"${padding(level)}graph$attrFormatting;"
    }
  }

  // The groups to write at the root: the top-level groups (those not referenced as members of any other group), then
  // each other group. A group whose parent is not written is not top level, and no written group holds it: its parent
  // does not exist, or the memberships make a cycle. Such a group goes to the top level, as in the Mermaid writer.
  // Without this step, the group and its members went away from the text. The writer does nothing for a group that it
  // wrote before.
  val rootGroups: List[GroupId] =
    inGvidOrder(elements.groups.keys.filterNot(elements.memberships.contains)) ++ inGvidOrder(elements.groups.keys)

  // A node that no written group owns. A node whose group does not exist is one of them.
  def isRootNode(nodeId: NodeId): Boolean =
    !elements.memberships.get(nodeId).exists(elements.groups.contains)

  // The nodes to write before each group, so that the text names the nodes in the order of the source.
  val nodesBefore: Map[GroupId, List[NodeId]] =
    if elements.groups.isEmpty then Map.empty
    else
      nodesBeforeGroups(
        sourceOrder = elements.nodes.toVector
          .map((nodeId, node) => (nodeId, nodeOrder(nodeId), gvidOrder(node.attributes)))
          .filter((_, order, _) => order != NoGvid)
          .sortBy((_, order, gvid) => (order, gvid))
          .map(_._1),
        topLevel = rootGroups,
        rootNodes = elements.nodes.keysIterator.filter(isRootNode).toList,
        needsMentionInGroup = defaults.needsMentionInGroup,
        body = groupId =>
          GroupBody(
            groups = childGroups(groupId),
            nodes = ownNodes(groupId),
            otherMentions = ownArrows(groupId).flatMap(a => List(a.source, a.target)) ++ references(groupId).map(_.id)
          )
      )

  // Helper to process clusters recursively with proper nesting (using ViewerGraphElements directly).
  // `inherited` has the graph attribute values that the parent scope gives to this subgraph.
  def processCluster(
      groupId:         GroupId,
      level:           Int,
      processedGroups: scala.collection.mutable.Set[GroupId],
      inherited:       Map[String, AttrValue]
  ): Unit = {
    if (processedGroups.contains(groupId)) return
    processedGroups += groupId

    val group = elements.groups(groupId)

    defaults.beforeGroup(groupId, gvidOrder(group.attributes))
    lines += s"""${padding(level)}subgraph ${quoted(subgraphNames(groupId))} {"""
    defaults.open(groupId)
    scopeLevel = level + 1

    // An attribute with a place goes between the nested subgraphs, as in the source (see AttributePlaces).
    // `values` has the values that a nested subgraph inherits at this point of the text.
    val groupPlaces        = elements.attributePlaces.groups.getOrElse(groupId, Map.empty)
    val (placed, unplaced) =
      collectClusterAttributes(group, inherited).partition((key, _) => groupPlaces.contains(AttributeId(key)))
    val pending            = PlacedAttributes(placed, groupPlaces)
    var values             = inherited ++ unplaced
    emitClusterGraphStatement(unplaced, level + 1)

    // Process nested subgraphs first (groups that are members of this group). A node of this group that
    // comes before the nodes of a nested subgraph in the source goes before that subgraph.
    childGroups(groupId).foreach { childGroupId =>
      if (!processedGroups.contains(childGroupId)) {
        nodesBefore.getOrElse(childGroupId, Nil).foreach(nodeId => emitNode(elements.nodes(nodeId), level + 1))
        val due = pending.before(gvidOrder(elements.groups(childGroupId).attributes))
        emitClusterGraphStatement(due, level + 1)
        values = values ++ due
        processCluster(childGroupId, level + 1, processedGroups, values)
      }
    }
    emitClusterGraphStatement(pending.rest(), level + 1)

    ownNodes(groupId).filterNot(emittedNodes).foreach(nodeId => emitNode(elements.nodes(nodeId), level + 1))
    ownArrows(groupId).foreach(emitArrow(_, level + 1))
    references(groupId).foreach: node =>
      defaults.beforeReference(node.id)
      lines += s"${padding(level + 1)}${quoted(node.id.value)};"

    defaults.close()
    scopeLevel = level
    lines += s"${padding(level)}}"
  }

  // Write one top-level group. Before it, write the nodes that the source has
  // before the nodes of the group, and the root attributes with a place at or
  // below the `_gvid` of the group (see AttributePlaces).
  val processedGroups = scala.collection.mutable.Set[GroupId]()
  val rootPending = PlacedAttributes(rootPlaced, elements.attributePlaces.root)
  var rootValues  = rootUnplaced.toMap
  def processTopLevel(groupId: GroupId): Unit =
    if !processedGroups.contains(groupId) then
      nodesBefore.getOrElse(groupId, Nil).foreach: nodeId =>
        // A node of a group gets only its name here. Its statement is in its group.
        if isRootNode(nodeId) then emitNode(elements.nodes(nodeId), 1)
        else
          defaults.beforeNode(nodeId, nodeOrder(nodeId))
          lines += s"${padding(1)}${quoted(nodeId.value)};"
      val due = rootPending.before(gvidOrder(elements.groups(groupId).attributes))
      emitAttrStatement("graph", due)
      rootValues = rootValues ++ due
      processCluster(groupId, 1, processedGroups, rootValues)

  rootGroups.foreach(processTopLevel)

  // The root attributes with a place after the last subgraph.
  emitAttrStatement("graph", rootPending.rest())

  // Add standalone nodes: each node that no cluster wrote. A node whose group
  // does not exist is one of them.
  // They are in the order of the source. With default statements, a moved node can come later (see `nodeOrder`).
  val standalone = elements.nodes.values.filterNot(node => emittedNodes.contains(node.id)).toVector
  val inOrder =
    if elements.sourceDefaults.statements.isEmpty then standalone
    else standalone.sortBy(node => (nodeOrder(node.id), gvidOrder(node.attributes)))
  inOrder.foreach(emitNode(_, 1))

  // Add remaining top-level arrows (anything not already emitted inside its
  // declaring cluster — includes arrows whose recorded group no longer exists).
  // `arrows` is an unordered Map — sort them as the arrows of a group.
  defaults.inOrder(None, elements.arrows.values.toList.filterNot(a => emittedArrows.contains(a.id))).foreach(emitArrow(_, 1))
  defaults.finish()

  lines += "}"
  PrintedText(lines.mkString("\n"), defaults.result)
end printElements

/** The name of each group after the `subgraph` keyword in DOT.
  *
  * Graphviz draws a subgraph as a cluster only when its name starts with
  * `cluster`, and `GroupId.fromDot` removes that prefix from the id. Thus the
  * id cannot give the source name back: `clusterB` and `cluster_B` both give
  * the id `B`, and the second of them gets `B_2` (see `GroupId.fromDotNames`).
  * The reader keeps the source name in the `name` attribute. A group gets
  * that name when the name agrees with the group: `GroupId.canBeFromDot`
  * accepts the id, and the name gives the same `cluster` flag. A copy of a
  * group gets a new id, and the `cluster` flag can change. Then the old name
  * belongs to a different group, so the group does not get it. A group with
  * no such name, for example a new group, gets `cluster_<id>` when it is a
  * cluster, and `<id>` when it is not.
  *
  * Graphviz merges two subgraphs that have one name and one parent, and the
  * members of the two then go into one group. Thus each group gets a
  * different name. The source names come first, in the order of `_gvid`. A
  * name that an earlier group has does not go to a second group. A group with
  * no free source name gets its fallback name, with `_2`, `_3`, and so on when
  * a different group has that name.
  *
  * The `cluster` flag comes from the `cluster` attribute, not from the
  * spelling of the id. The spelling lost the cluster flag for ids with
  * capitals or underscores, or with more than 10 characters.
  */
def dotSubgraphNames(groups: Iterable[ViewerGroup]): Map[GroupId, String] =
  def isCluster(group: ViewerGroup): Boolean =
    group.attributes.values.get(Cluster.attrId).exists(_.toString == "true")
  def sourceName(group: ViewerGroup): Option[String] =
    group.attributes.values
      .get(Name.attrId)
      .map(_.toString)
      .filter(name => GroupId.canBeFromDot(name, group.id) && GroupId.fromDot(name)._2 == isCluster(group))
  def fallbackName(group: ViewerGroup): String =
    if isCluster(group) && !group.id.value.startsWith("cluster") then s"cluster_${group.id.value}"
    else group.id.value

  type Names = (Map[GroupId, String], Set[String])
  def give(names: Names, group: ViewerGroup, name: String): Names =
    (names._1 + (group.id -> name), names._2 + name)

  val ordered = groups.toVector.sortBy(g => (gvidOrder(g.attributes), g.id.value))
  val withSource = ordered.foldLeft[Names]((Map.empty, Set.empty)): (names, group) =>
    sourceName(group).filterNot(names._2).fold(names)(give(names, group, _))
  val all = ordered.filterNot(g => withSource._1.contains(g.id)).foldLeft(withSource): (names, group) =>
    val base = fallbackName(group)
    give(names, group, (Iterator(base) ++ Iterator.from(2).map(n => s"${base}_$n")).filterNot(names._2).next())
  all._1

/** The declaration order of an element: its `_gvid`. An element with no
  * `_gvid` comes last.
  */
private def gvidOrder(attrs: ViewerAttributes): Double =
  attrs.values.get(GvId.attrId).map(_.toString.toDouble).getOrElse(NoGvid)

/** The declaration order of an element with no `_gvid`. */
private val NoGvid = Double.MaxValue
