package org.jpablo.graphexplorer.viewer.backends.mermaid

import org.jpablo.graphexplorer.viewer.backends.mermaid.MermaidAttrKeys.*
import org.jpablo.graphexplorer.viewer.formats.dot.HtmlLabels
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{ArrowHead, ArrowTail, CornerStyle, GraphType, Label, Rankdir, Shape, Style, Target, Tooltip, URL}
import org.jpablo.graphexplorer.viewer.graph.{ImageNode, ViewerGraph, ViewerGraphElements}
import org.jpablo.graphexplorer.viewer.models.*

import scala.collection.immutable.VectorMap

/** Converts a MermaidGraph to a ViewerGraph.
  *
  * Since Mermaid has a simpler attribute model than DOT, this conversion maps Mermaid concepts to their closest DOT
  * equivalents.
  */
def toViewerGraph(mermaidGraph: MermaidGraph): ViewerGraph =
  ViewerGraph(
    elements = toViewerGraphElements(mermaidGraph),
    id = MermaidGraphId,
    tpe = GraphType.digraph // Mermaid flowcharts are always directed
  )

/** The `seq` of the arrow of each edge of a flowchart, in the order of the edges.
  *
  * The arrows between the same two ends get 1, 2, 3 in the order of the edges. The extractor and
  * [[MermaidDrawnIds.ofSourceEdges]] use this one function, so that they give the same arrow ids.
  */
def flowchartArrowSeqs(ends: List[(String, String)]): List[Int] =
  ends
    .foldLeft((List.empty[Int], Map.empty[(String, String), Int])):
      case ((seqs, counts), key) =>
        val seq = counts.getOrElse(key, 0) + 1
        (seq :: seqs, counts.updated(key, seq))
    ._1
    .reverse

/** The stored label for the title `title` of a diagram. It is a string, because Mermaid draws the tags of a title as
  * text (see `LabelSyntax.MermaidTitle`).
  */
private def titleValue(title: String): AttrValue =
  HtmlLabels.labelValue(MermaidLabelText.titleToStored(title), html = false)

/** Converts a MermaidGraph to ViewerGraphElements.
  *
  * The nodes, the arrows and the groups keep the order of `mermaidGraph`. The lists of the elements read this order,
  * because an element of a Mermaid text has no `_gvid` (see `membersInOrder`).
  */
def toViewerGraphElements(mermaidGraph: MermaidGraph): ViewerGraphElements =
  val referencedNodeIds: Set[String] =
    mermaidGraph.edges.iterator.flatMap(e => Iterator(e.start, e.end)).toSet ++
      mermaidGraph.subgraphs.iterator.flatMap(_.nodes).toSet

  val subgraphIds: Set[String] = mermaidGraph.subgraphs.iterator.map(_.id).toSet

  // Convert vertices to nodes. mermaid.js also lists subgraph ids in its vertices
  // dictionary — those are groups, not nodes, and materializing them here would emit
  // a stray standalone node statement on the next serialization.
  val nodes: VectorMap[NodeId, ViewerNode] =
    mermaidGraph.vertices.iterator.foldLeft(VectorMap.empty[NodeId, ViewerNode]) { case (acc, (rawKey, vertex)) =>
      val vertexId = Option(vertex.id).filter(_.nonEmpty)
      val canonicalId =
        if referencedNodeIds.contains(rawKey) then rawKey
        else vertexId.filter(referencedNodeIds.contains).getOrElse(rawKey)
      val nodeId      = NodeId(canonicalId)
      val attrs       = vertexToAttributes(vertex.copy(id = canonicalId))
      if subgraphIds.contains(canonicalId) || acc.contains(nodeId) then acc
      else acc.updated(nodeId, ViewerNode.nodeNoDefaults(nodeId, attrs))
    }

  // Convert edges to arrows
  val arrows: VectorMap[ArrowId, Arrow] =
    VectorMap.from(mermaidGraph.edges.zip(flowchartArrowSeqs(mermaidGraph.edges.map(e => (e.start, e.end)))).map { (edge, seq) =>
      val sourceId = NodeId(edge.start)
      val targetId = NodeId(edge.end)

      val attrs = edgeToAttributes(edge)
      val arrow = Arrow(
        source = sourceId,
        target = targetId,
        seq = seq,
        attributes = attrs
      )
      arrow.id -> arrow
    })

  // A subgraph that a link, a `style` line or a `:::` names has a vertex too. That
  // vertex is not a node of the graph, thus the group gets its styles, its classes and its link.
  val subgraphVertices: Map[String, MermaidVertex] =
    mermaidGraph.vertices.iterator.flatMap { case (rawKey, v) =>
      List(rawKey, v.id).find(subgraphIds.contains).map(_ -> v)
    }.toMap

  // Convert subgraphs to groups
  val groups: VectorMap[GroupId, ViewerGroup] =
    VectorMap.from(mermaidGraph.subgraphs.map { subgraph =>
      val groupId = GroupId(subgraph.id)
      val attrs   = subgraphToAttributes(subgraph, subgraphVertices.get(subgraph.id))
      groupId -> ViewerGroup.group(groupId, attrs)
    })

  // Ensure all edge endpoints exist in nodes
  val missingNodes = arrows.values.flatMap(_.endpoints).filterNot(nodes.contains)
  val allNodes = nodes ++ missingNodes.map(nid => nid -> ViewerNode.nodeNoDefaults(nid, Attributes.empty))

  // Build memberships from subgraphs. Mermaid lists a NESTED subgraph's id in the
  // parent's member list, so an id naming another subgraph becomes a group->group
  // membership; treating it as a node would both lose the nesting and fabricate a
  // phantom node membership.
  // Mermaid also lists the value of a statement that is not a node, for example the
  // id of a link in `e1@{ animate: true }`. Such a member gives no membership.
  val memberships: VectorMap[GroupMemberId, GroupId] =
    VectorMap.from(
      for
        subgraph <- mermaidGraph.subgraphs
        memberId <- subgraph.nodes
        member: GroupMemberId <-
          if subgraphIds.contains(memberId) then Some(GroupId(memberId))
          else Some(NodeId(memberId)).filter(allNodes.contains)
      yield member -> GroupId(subgraph.id)
    )

  // Build graph attributes from direction, title, and classDefs
  val graphAttrs = scala.collection.mutable.ListBuffer[(AttributeId, AttrValue)]()
  mermaidGraph.direction.foreach(d => graphAttrs += Rankdir.attrId -> AttrValue(d))
  mermaidGraph.title.foreach(t => graphAttrs += Label.attrId -> titleValue(t))
  // `FlowDB` gives the styles with plain commas. The text gets the escape back, as in the source.
  def classDefText(styles: List[String]) = AttrValue(styles.map(MermaidStyleDeclarations.escapeCommas).mkString(","))
  mermaidGraph.classDefs.foreach { case (name, classDef) =>
    if classDef.styles.nonEmpty then
      graphAttrs += AttributeId(MermaidClassDefPrefix + name) -> classDefText(classDef.styles)
    if classDef.textStyles.nonEmpty then
      graphAttrs += AttributeId(MermaidClassDefTextPrefix + name) -> classDefText(classDef.textStyles)
  }
  if mermaidGraph.defaultEdgeStyle.nonEmpty then
    graphAttrs += MermaidDefaultLinkStyleAttr -> AttrValue(mermaidGraph.defaultEdgeStyle.mkString(","))
  mermaidGraph.defaultEdgeInterpolate.foreach(v =>
    graphAttrs += MermaidDefaultLinkInterpolateAttr -> AttrValue(v)
  )
  mermaidGraph.initConfig.foreach(config => graphAttrs ++= MermaidInitDirective.toAttributes(config))
  mermaidGraph.comments.foreach(outline => graphAttrs += MermaidCommentsAttr -> AttrValue(outline))

  ViewerGraphElements(
    nodes = allNodes,
    arrows = arrows,
    memberships = memberships,
    groups = groups,
    graphAttributes = Attributes.fromOrdered(graphAttrs)
  )

/** Converts a Mermaid state diagram to a ViewerGraph.
  *
  * A state is a node, a transition is an arrow, and a composite state is a
  * group. A start or end state (`[*]`) is a node too, with its kind in
  * `MermaidStateTypeAttr`. The graph keeps the kind of diagram in
  * `MermaidDiagramAttr`, so that the printer writes a state diagram back.
  */
def stateDiagramToViewerGraph(diagram: MermaidStateGraph): ViewerGraph =
  ViewerGraph(
    elements = stateDiagramToViewerGraphElements(diagram),
    id = MermaidGraphId,
    tpe = GraphType.digraph
  )

def stateDiagramToViewerGraphElements(diagram: MermaidStateGraph): ViewerGraphElements =
  val compositeIds = diagram.composites.iterator.map(_.id).toSet

  // A composite state is a group, not a node. The flowchart conversion does the
  // same with a subgraph.
  val nodes: VectorMap[NodeId, ViewerNode] =
    diagram.states.iterator.filterNot(s => compositeIds.contains(s.id)).foldLeft(VectorMap.empty[NodeId, ViewerNode]) { (acc, state) =>
      val nodeId = NodeId(state.id)
      if acc.contains(nodeId) then acc
      else acc.updated(nodeId, ViewerNode.nodeNoDefaults(nodeId, stateToAttributes(state)))
    }

  val numbered = diagram.numberedTransitions
  val arrows: VectorMap[ArrowId, Arrow] =
    VectorMap.from(numbered.map { (transition, seq) =>
      val arrow = Arrow(
        source = NodeId(transition.start),
        target = NodeId(transition.end),
        seq = seq,
        attributes = transitionToAttributes(transition)
      )
      arrow.id -> arrow
    })

  val groups: VectorMap[GroupId, ViewerGroup] =
    VectorMap.from(diagram.composites.map { composite =>
      val groupId = GroupId(composite.id)
      groupId -> ViewerGroup.group(groupId, compositeToAttributes(composite))
    })

  val memberships: VectorMap[GroupMemberId, GroupId] =
    VectorMap.from(
      diagram.states.iterator.collect {
        case s if !compositeIds.contains(s.id) && s.parent.exists(compositeIds.contains) =>
          (NodeId(s.id): GroupMemberId) -> GroupId(s.parent.get)
      } ++
        diagram.composites.iterator.collect {
          case c if c.parent.exists(compositeIds.contains) => (GroupId(c.id): GroupMemberId) -> GroupId(c.parent.get)
        }
    )

  // A transition to a composite state ends at a node with the id of the group,
  // as an edge to a subgraph does in a flowchart.
  val missingNodes =
    numbered.iterator.flatMap((t, _) => Iterator(NodeId(t.start), NodeId(t.end))).filterNot(nodes.contains).distinct
  val allNodes = nodes ++ missingNodes.map(nid => nid -> ViewerNode.nodeNoDefaults(nid, Attributes.empty))

  val graphAttrs = scala.collection.mutable.ListBuffer[(AttributeId, AttrValue)]()
  graphAttrs += MermaidDiagramAttr -> AttrValue(StateDiagramHeader)
  diagram.direction.foreach(d => graphAttrs += Rankdir.attrId -> AttrValue(d))
  diagram.title.foreach(t => graphAttrs += Label.attrId -> titleValue(t))
  diagram.classDefs.foreach { (name, styles) =>
    if styles.nonEmpty then graphAttrs += AttributeId(MermaidClassDefPrefix + name) -> AttrValue(styles.mkString(","))
  }
  diagram.initConfig.foreach(config => graphAttrs ++= MermaidInitDirective.toAttributes(config))

  ViewerGraphElements(
    nodes = allNodes,
    arrows = arrows,
    memberships = memberships,
    groups = groups,
    graphAttributes = Attributes.fromOrdered(graphAttrs)
  )

/** Converts a state of a state diagram to Attributes. */
private def stateToAttributes(state: MermaidState): Attributes =
  val attrs = scala.collection.mutable.ListBuffer[(AttributeId, AttrValue)]()
  state.label.foreach(l => attrs += Label.attrId -> AttrValue(MermaidLabelText.toStored(l)))
  state.kind.keyword.foreach(k => attrs += MermaidStateTypeAttr -> AttrValue(k))
  // A description cannot contain a line break, so one line holds one description.
  if state.descriptions.nonEmpty then attrs += MermaidStateDescriptionsAttr -> AttrValue(state.descriptions.mkString("\n"))
  if state.styles.nonEmpty then attrs += Style.attrId -> AttrValue(state.styles.mkString(","))
  if state.classes.nonEmpty then attrs += MermaidClassAttr -> AttrValue(state.classes.mkString(" "))
  Attributes.fromOrdered(attrs)

/** Converts a transition to Attributes. The DOM id (`edge<N>`) keeps the order
  * of the source, so that the printer writes the transitions in the same order.
  */
private def transitionToAttributes(transition: MermaidTransition): Attributes =
  val attrs = scala.collection.mutable.ListBuffer[(AttributeId, AttrValue)]()
  transition.label.foreach(l => attrs += Label.attrId -> AttrValue(MermaidLabelText.toStored(l)))
  transition.domId.foreach(d => attrs += MermaidDomIdAttr -> AttrValue(d))
  Attributes.fromOrdered(attrs)

/** Converts a composite state to Attributes. */
private def compositeToAttributes(composite: MermaidCompositeState): Attributes =
  val attrs = scala.collection.mutable.ListBuffer[(AttributeId, AttrValue)]()
  composite.label.foreach(l => attrs += Label.attrId -> AttrValue(MermaidLabelText.toStored(l)))
  if composite.styles.nonEmpty then attrs += Style.attrId -> AttrValue(composite.styles.mkString(","))
  if composite.classes.nonEmpty then attrs += MermaidClassAttr -> AttrValue(composite.classes.mkString(" "))
  Attributes.fromOrdered(attrs)

/** Converts a MermaidVertex to Attributes. */
private def vertexToAttributes(vertex: MermaidVertex): Attributes =
  val link = clickLinkOf(vertex)
  val v    = vertex.copy(classes = sourceClasses(vertex.classes, link))
  val attrs = v.img.filter(_.trim.nonEmpty) match
    case Some(src) => imageVertexToAttributes(v, src)
    case None      => shapedVertexToAttributes(v)
  attrs ++ linkAttributes(link)

/** The class that Mermaid gives to a node or a subgraph with a `click` line. */
private[mermaid] val ClickableClass = "clickable"

/** The classes that the source gives to an element with the classes `classes` and the link `link`. `FlowDB.setLink` gives
  * the element of a link the class `clickable`. The link line gives it back, so the class is not a class of the source.
  */
private def sourceClasses(classes: List[String], link: Option[MermaidClickLink]): List[String] =
  if link.isDefined then classes.filterNot(_ == ClickableClass) else classes

private def clickLinkOf(vertex: MermaidVertex): Option[MermaidClickLink] =
  vertex.link.map(url => MermaidClickLink(url, vertex.tooltip, vertex.linkTarget))

/** The link of a `click id href "url" "tooltip" _target` line, in the DOT attributes `URL`, `tooltip` and `target`. */
private def linkAttributes(link: Option[MermaidClickLink]): Attributes =
  link.filter(_.url.trim.nonEmpty) match
    case None => Attributes.fromOrdered(Nil)
    case Some(MermaidClickLink(url, tooltip, target)) =>
      Attributes.fromOrdered(
        List(URL.attrId -> AttrValue(url.trim)) ++
          tooltip.filter(_.nonEmpty).map(t => Tooltip.attrId -> AttrValue(t)) ++
          target.filter(_.nonEmpty).map(t => Target.attrId -> AttrValue(t))
      )

/** The attributes of an image shape: the image form of [[ImageNode]], then the styles and the classes. */
private def imageVertexToAttributes(vertex: MermaidVertex, src: String): Attributes =
  val size =
    for
      w <- vertex.assetWidth.filter(_ > 0)
      h <- vertex.assetHeight.filter(_ > 0)
    yield (math.round(w).toInt, math.round(h).toInt)
  // Mermaid gives the text "" to an image with no label.
  val label = if vertex.text == vertex.id then "" else MermaidLabelText.toStored(vertex.text)
  val form  = ImageNode.attributes(ImageNode.Spec(src.trim, size, label))
  val (_, cssClasses) = vertex.classes.partition(_.startsWith(ShapeClassPrefix))
  val extra = scala.collection.mutable.ListBuffer[(AttributeId, AttrValue)]()
  vertex.domId.foreach(v => extra += MermaidDomIdAttr -> AttrValue(v))
  if vertex.styles.nonEmpty then extra += Style.attrId -> AttrValue(vertex.styles.mkString(","))
  if cssClasses.nonEmpty then extra += MermaidClassAttr -> AttrValue(cssClasses.mkString(" "))
  Attributes.fromOrdered(form.values.toList ++ extra)

private def shapedVertexToAttributes(vertex: MermaidVertex): Attributes =
  val attrs = scala.collection.mutable.ListBuffer[(AttributeId, AttrValue)]()

  // Label (use text if different from id), converted to the stored (DOT-escaped) form
  if vertex.text != vertex.id then attrs += Label.attrId -> AttrValue(MermaidLabelText.toStored(vertex.text))

  // gx-shape-* marker classes carry DOT shapes that have no Mermaid bracket form
  // (record, house, ...); they win over the collapsed-to-rectangle bracket shape.
  val (shapeMarkers, cssClasses) = vertex.classes.partition(_.startsWith(ShapeClassPrefix))
  shapeMarkers.headOption.map(_.stripPrefix(ShapeClassPrefix)) match
    case Some(dotShape) =>
      attrs += Shape.attrId -> AttrValue(dotShape)
    case None =>
      vertex.shape.foreach { shape =>
        // The closest DOT form draws the node with Graphviz. An unknown name is a box.
        val form = MermaidShapes.dotForm(shape).getOrElse(MermaidShapes.formOf("box"))
        attrs += Shape.attrId -> AttrValue(form.shape)
        // Mermaid's round brackets are DOT's box with rounded corners
        if form.rounded then attrs += CornerStyle.attrId -> AttrValue("rounded")
        // The DOT form of `doc` (`note`) does not give `doc` back. Thus the graph keeps the Mermaid name.
        if MermaidShapes.needsName(shape) then attrs += MermaidShapeAttr -> AttrValue(shape)
      }

  // Store Mermaid-specific data as custom attributes
  vertex.domId.foreach(v => attrs += MermaidDomIdAttr -> AttrValue(v))

  // Combine styles into a single style attribute if present
  if vertex.styles.nonEmpty then attrs += Style.attrId -> AttrValue(vertex.styles.mkString(","))

  // Store classes as a custom attribute
  if cssClasses.nonEmpty then attrs += MermaidClassAttr -> AttrValue(cssClasses.mkString(" "))

  Attributes.fromOrdered(attrs)

/** Converts a MermaidEdge to Attributes. */
private def edgeToAttributes(edge: MermaidEdge): Attributes =
  val attrs = scala.collection.mutable.ListBuffer[(AttributeId, AttrValue)]()

  // Label, converted to the stored (DOT-escaped) form
  edge.text.filter(_.nonEmpty).foreach(v => attrs += Label.attrId -> AttrValue(MermaidLabelText.toStored(v)))

  // The type, the stroke and the length of the link, in their DOT form (see MermaidLinks). The app draws an arrow
  // with dir=both (see ViewerGraph.defaultEdgeTheme), thus ArrowHead and ArrowTail alone give the drawn ends.
  val link = MermaidLinks.fromFacts(edge.edgeType, edge.stroke, edge.length)
  MermaidLinks.dotStyle(link.stroke).foreach(v => attrs += Style.attrId -> AttrValue(v))
  MermaidLinks.dotArrow(link.end).foreach(v => attrs += ArrowHead.attrId -> AttrValue(v))
  if link.double then
    attrs += ArrowTail.attrId -> AttrValue(MermaidLinks.tailValue(link.end))
  if link.length > 1 then attrs += MermaidLinks.MinLenAttr -> AttrValue(link.length.toString)

  // Store edge type as custom attribute
  edge.edgeType.foreach(v => attrs += MermaidEdgeTypeAttr -> AttrValue(v))
  if edge.styles.nonEmpty then attrs += MermaidEdgeStyleAttr -> AttrValue(edge.styles.mkString(","))
  edge.interpolate.foreach(v => attrs += MermaidEdgeInterpolateAttr -> AttrValue(v))

  Attributes.fromOrdered(attrs)

/** Converts a MermaidSubgraph to Attributes.
  *
  * @param vertex
  *   The vertex with the id of the subgraph. Mermaid draws the subgraph with the styles and the classes of this vertex
  *   (`FlowDB.getData`). `FlowDB.setLink` puts the link of the subgraph on this vertex, if the vertex exists at that
  *   line.
  */
private def subgraphToAttributes(subgraph: MermaidSubgraph, vertex: Option[MermaidVertex]): Attributes =
  val attrs         = scala.collection.mutable.ListBuffer[(AttributeId, AttrValue)]()
  val styles        = vertex.toList.flatMap(_.styles)
  val vertexClasses = vertex.toList.flatMap(_.classes)
  val link          = subgraph.link.orElse(vertex.flatMap(clickLinkOf))
  // `FlowDB.setClass` gives a class to the subgraph and to its vertex, if they exist at that line. Thus a class that
  // only the subgraph has comes before the vertex. It goes first, because the last class has priority in the drawing.
  val subgraphOnly = subgraph.classes.filterNot(vertexClasses.contains)
  val classes      = sourceClasses(subgraphOnly ++ vertexClasses, link)

  subgraph.title.foreach(v => attrs += Label.attrId -> AttrValue(MermaidLabelText.toStored(v)))
  if styles.nonEmpty then attrs += Style.attrId -> AttrValue(styles.mkString(","))
  if classes.nonEmpty then attrs += MermaidClassAttr -> AttrValue(classes.mkString(" "))
  // The `direction` line of the subgraph. The graph has its direction in `rankdir`, thus a group has it there too.
  subgraph.direction.foreach(d => attrs += Rankdir.attrId -> AttrValue(d))

  Attributes.fromOrdered(attrs) ++ linkAttributes(link)
