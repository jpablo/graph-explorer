package org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph

import org.jpablo.graphexplorer.graphviz.html.Entities
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{
  Area,
  ArrowHead,
  ArrowSize,
  ArrowTail,
  BgColor,
  BorderStyle,
  Class,
  Cluster,
  ClusterLabelLoc,
  Color,
  ColorScheme,
  Constraint,
  Dir,
  FillColor,
  FixedSize,
  FontColor,
  FontName,
  FontSize,
  ForceLabels,
  GraphType,
  GvId,
  Head,
  HeadPort,
  Height,
  Id,
  Image,
  ImagePath,
  ImagePos,
  Label,
  LabelDistance,
  LabelFloat,
  LabelFontColor,
  LabelFontName,
  LabelJust,
  Layer,
  Layout,
  Len,
  LHeight,
  Lp,
  LWidth,
  Margin,
  Name,
  NoJustify,
  Normalize,
  NodeSep,
  Orientation,
  Overlap,
  Pad,
  PenColor,
  PenWidth,
  Peripheries,
  Pos,
  Rank,
  Rankdir,
  RankSep,
  Ratio,
  Rects,
  Regular,
  RootGraphLabelLoc,
  SameHead,
  SameTail,
  Shape,
  ShowBoxes,
  Sides,
  Splines,
  Start,
  Style,
  Tail,
  TailClip,
  TailLp,
  TailPort,
  TailTarget,
  TailTooltip,
  TailURL,
  Target,
  Tooltip,
  URL,
  Vertices,
  Width
}
import org.jpablo.graphexplorer.viewer.graph.{
  AttributePlaces,
  DefaultStatement,
  RankPlacement,
  Reach,
  SourceDefaults,
  StatementId,
  StatementPlace,
  ViewerGraph,
  VizViewerGraphElements
}
import org.jpablo.graphexplorer.viewer.models.{AttributeId, Attributes, GroupId}
import org.jpablo.graphexplorer.viewer.notation.Notation

import scala.collection.immutable.VectorMap
import scala.collection.mutable

/** Each subgraph of the graph with the id of its group, in the order of the
  * source (by `_gvid`). [[GroupId.fromDotNames]] gives the ids, so two
  * subgraphs never get one id.
  *
  * `toViewerGraphElements` and `ElementNames.dotGroupNames` both use this
  * function. Thus the id of a group and the name that gx gives it agree.
  */
def dotSubgraphIds(simpleGraph: SimpleGraph): Vector[(SimpleGraphCluster, GroupId)] =
  val subgraphs = simpleGraph.objects.getOrElse(Nil).toVector
    .collect { case SimpleGraphObject.Cluster(c) => c }
    .sortBy(_._gvid)
  subgraphs.zip(GroupId.fromDotNames(subgraphs.map(_.name)))

/** The keys that take no part in the inheritance of graph attributes: the structure of a subgraph, and the keys that
  * the reader of a subgraph does not copy (`layout` and `rankdir` apply only to the root, and `bb` and `xlp` are layout
  * results, see `toAttributesFromCluster`).
  */
private val notInherited: Set[AttributeId] =
  Set(GvId.attrId, Name.attrId, Cluster.attrId, Layout.attrId, Rankdir.attrId, AttributeId("bb"), AttributeId("xlp"))

/** Graph attribute values by key, with the form of each label. An absent key has the value "", as in cgraph. */
private type GraphValues = Map[AttributeId, AttrValue]

private def graphValues(attrs: Attributes): GraphValues =
  attrs.values.filter((key, _) => !notInherited(key))

/** The own graph values of each subgraph, and the place of each own graph attribute statement.
  *
  * cgraph copies the graph attributes of a parent into a subgraph when the parser makes the subgraph. The structure
  * JSON gives the effective values of each subgraph, with the inherited values. This function finds the values that a
  * subgraph sets, and the place of each statement among the child subgraphs of its scope (see [[AttributePlaces]]).
  *
  * The walk starts at the root. For a scope S with the effective values E, the inherited values B (all "" for the
  * root), and the child subgraphs C_1..C_n in `_gvid` order:
  *   - The own values of S are the values of E that are not equal to B, and the value of each key in `setKeys`. A label
  *     with the same text and a different form (`"<b>x</b>"` and `<<b>x</b>>`) is not equal. A `kind` is an own value
  *     only when `setKeys` has it, because a notation reads no inherited `kind`.
  *   - A subgraph with no `style` resets it when the subgraph inherits one, or when `setKeys` has `style`. Its own
  *     `style` is then `solid`, not "": the two give the same drawing, and the model keeps no empty `style`.
  *   - The statement of an own key goes at the place p (0..n) that gives the fewest children with an effective value
  *     that is not equal to the inherited value. A child before p inherits B, and a child at or after p inherits E. A
  *     tie goes to the smallest p. Only a place p > 0 is recorded. Here, a child with no `style` is equal to an
  *     inherited `solid`: the writer can give `solid` to this child, and the next read must find the same p. A child
  *     with the key in its `setKeys` does not count, because it keeps its own value at each place.
  *   - Each child inherits the values of S at its place, and the walk continues into the child.
  *
  * @param rootValues
  *   the effective graph values of the root
  * @param subgraphs
  *   each subgraph with the id of its group, in `_gvid` order
  * @param effective
  *   the effective graph values of each group
  * @param setKeys
  *   the keys that each group sets itself, for a graph where an own value has an effect also when it is equal to the
  *   inherited value. A group with no entry keeps only the values that are not equal
  * @return
  *   the own values of each group that the walk found, and the places
  */
private def ownGraphValues(
    rootValues: GraphValues,
    subgraphs:  Vector[(SimpleGraphCluster, GroupId)],
    effective:  Map[GroupId, GraphValues],
    setKeys:    Map[GroupId, Set[AttributeId]]
): (Map[GroupId, GraphValues], AttributePlaces) =
  def valueOf(values: GraphValues, key: AttributeId): AttrValue = values.getOrElse(key, AttrValue.empty)

  val nested = subgraphs.iterator.flatMap(_._1.subgraphs.getOrElse(Nil)).toSet
  val byGvid = subgraphs.groupBy(_._1._gvid)
  def childrenOf(cluster: SimpleGraphCluster): Vector[(SimpleGraphCluster, GroupId)] =
    cluster.subgraphs.getOrElse(Nil).distinct.sorted.toVector.flatMap(byGvid.getOrElse(_, Vector.empty))

  val own         = mutable.Map[GroupId, GraphValues]()
  val groupPlaces = mutable.Map[GroupId, Map[AttributeId, Int]]()
  var rootPlaces  = Map.empty[AttributeId, Int]

  val solid = AttrValue(BorderStyle.default.toString)

  def valuesOf(id: GroupId): GraphValues           = effective.getOrElse(id, Map.empty)
  def sets(id: GroupId, key: AttributeId): Boolean = setKeys.get(id).exists(_(key))

  // The values of a child, with `solid` for a reset of its `style`: the child has no `style`, and its parent has one or
  // the child sets an empty one.
  def withStyleReset(id: GroupId, values: GraphValues, inherited: GraphValues): GraphValues =
    val resets = valueOf(values, Style.attrId).toString.isEmpty &&
      (valueOf(inherited, Style.attrId).toString.nonEmpty || sets(id, Style.attrId))
    if resets then values + (Style.attrId -> solid) else values

  // The place p (0..n) of the statement of `key` among the children: the place with the fewest changed children.
  // `children` has the value of each child, or None for a child that sets `key` itself.
  def placeIndex(key: AttributeId, values: GraphValues, inherited: GraphValues, children: Vector[Option[AttrValue]]): Int =
    val before = valueOf(inherited, key)
    val after  = valueOf(values, key)
    def isChanged(child: Option[AttrValue], from: AttrValue): Boolean = child.exists: value =>
      val sameDrawing = key.value == Style.attrId.value && value.toString.isEmpty && from == solid
      value != from && !sameDrawing
    val costs = children.scanLeft(children.count(isChanged(_, after))): (cost, value) =>
      cost + (if isChanged(value, before) then 1 else 0) - (if isChanged(value, after) then 1 else 0)
    costs.indices.minBy(costs)

  def walk(
      scope:     Option[GroupId],
      values:    GraphValues,
      inherited: GraphValues,
      children:  Vector[(SimpleGraphCluster, GroupId)]
  ): Unit =
    val scopeKeys = scope.flatMap(setKeys.get)
    val keys      = values.keySet ++ inherited.keySet ++ scopeKeys.getOrElse(Set.empty)
    def isOwn(key: AttributeId): Boolean =
      val isNotEqual = valueOf(values, key) != valueOf(inherited, key)
      scopeKeys match
        case Some(set) => set(key) || (isNotEqual && key.value != Notation.KindAttribute.value)
        case None      => isNotEqual
    val ownValues = keys.iterator.filter(isOwn).map(k => k -> valueOf(values, k)).toMap
    val index = ownValues.keys.map: k =>
      k -> placeIndex(k, values, inherited, children.map((_, id) => Option.unless(sets(id, k))(valueOf(valuesOf(id), k))))
    .toMap
    val places = index.collect:
      case (key, p) if p > 0 => key -> (if p == children.size then AttributePlaces.AfterAll else children(p)._1._gvid)
    scope match
      case None     => rootPlaces = places
      case Some(id) =>
        own(id) = ownValues
        if places.nonEmpty then groupPlaces(id) = places
    // The `own` check stops a walk around a cycle in malformed input.
    children.iterator.zipWithIndex.foreach:
      case ((child, id), i) if !own.contains(id) =>
        val childInherited = keys.iterator.map: k =>
          k -> (if index.get(k).exists(i < _) then valueOf(inherited, k) else valueOf(values, k))
        .toMap
        walk(Some(id), withStyleReset(id, valuesOf(id), childInherited), childInherited, childrenOf(child))
      case _ => ()

  walk(None, rootValues, Map.empty, subgraphs.filterNot((cluster, _) => nested(cluster._gvid)))
  (own.toMap, AttributePlaces(rootPlaces, groupPlaces.toMap))

/** The attributes of a group from the DOT reader: `_gvid`, `name` and the own values in the order of `effective`, then
  * the cluster flag. An own value that `effective` does not have is a reset: it removes an inherited value, or it stops
  * a value of the look of a notation. It is `solid` for `style`, and "" for each other key. With no own values (the walk
  * did not find the subgraph), the group keeps all its effective values.
  */
private def ownAttributes(effective: Attributes, own: Option[GraphValues]): Attributes =
  own.fold(effective): values =>
    val kept = effective.values.filter: (key, _) =>
      key.value != Cluster.attrId.value && (notInherited(key) || values.contains(key))
    val resets = values.toVector.filterNot((key, _) => effective.contains(key)).sortBy(_._1.value)
    Attributes.fromOrdered(
      kept ++ resets ++ effective.get(Cluster.attrId).map(Cluster.attrId -> _)
    )

def toViewerGraph(simpleGraph: SimpleGraph): ViewerGraph =
  // simpleGraph has no defaults
  // There are two variants of ViewerGraph:
  // 1. 1:1 mapping from SimpleGraph to ViewerGraph
  // The meaning of empty/missing attributes is the same as in SimpleGraph: (set defaults)
  // 2. After expanding and extracting defaults, we need to switch
  // to the meaning of regular attributes in ViewerGraph: a missing attribute means "not set",
  // and it bubbles up to the graph level.
  ViewerGraph(
    elements = toViewerGraphElements(simpleGraph).expandAndExtractDefaultAttributes,
    id = simpleGraph.name,
    tpe = GraphType.fromBoolean(simpleGraph.directed)
  )

/** Converts a given SimpleGraph instance into an equivalent VizViewerGraphElements instance with a 1:1 mapping. This method serves as a
  * base for further processing and should not be used standalone.
  *
  * @param simpleGraph
  *   The input graph of type SimpleGraph to be converted into VizViewerGraphElements.
  * @return
  *   A VizViewerGraphElements instance derived from the input SimpleGraph, containing 1:1 mappings.
  */
def toViewerGraphElements(simpleGraph: SimpleGraph): VizViewerGraphElements =
  import org.jpablo.graphexplorer.viewer.models.*

  // Helper function to sanitize labels by removing leading newlines
  // TODO: This is actually supported by that we just need to find a way to do it in this code base.
  // without getting exceptions
  def sanitizeSingleLabel(label: String): String =
    label.replaceAll("^(\\\\n)+", "")

  // The label of a node, a subgraph or an edge. A string `\N` is the default (node name), so the reader leaves it out.
  // `label=<\N>` is not the default: Graphviz draws it with the rules of an HTML-like label.
  def ownLabel(label: String, htmlKeys: Option[Set[String]]): Option[String] =
    Option.unless(label == "\\N" && !htmlKeys.exists(_(Label.attrId.value)))(sanitizeSingleLabel(label))

  // One appender per converter: adds `attrId -> value` (when present) unless the
  // attribute is excluded. Collapses the per-attribute copy lines below to
  // `add(Pos.attrId, node.pos)`. Append ORDER is preserved and significant:
  // Attributes.fromOrdered keeps insertion order, which DOT serialization relies on.
  // `htmlKeys` gives the form of each label (see LabelForms).
  def attrAppender(
      attrs:    mutable.ListBuffer[(AttributeId, AttrValue)],
      exclude:  Set[AttributeId],
      htmlKeys: Option[Set[String]]
  ): (AttributeId, Option[String]) => Unit =
    (attrId, valueOpt) =>
      valueOpt.foreach(v => if !exclude.contains(attrId) then attrs += attrId -> LabelForms.valueOf(attrId, v, htmlKeys))

  // Attributes outside the SimpleGraph schema (custom mermaid_* metadata, ...),
  // appended after the named fields in alphabetical order for determinism.
  def appendExtras(add: (AttributeId, Option[String]) => Unit, extras: Map[String, String]): Unit =
    extras.toVector.sortBy(_._1).foreach((k, v) => add(AttributeId(k), Some(v)))

  // The structure JSON of a graph with `charset=latin1` has the decoded text: Graphviz decodes each name and each value
  // (`stoj` in gvrender_core_json.c). Thus this `charset` is not true for the ViewerGraph. When the graph kept it, the
  // next reader of the printed text decoded the text again. A subgraph inherits the value, so it is not kept there.
  val decodedFromLatin1 = Entities.isLatin1(simpleGraph.extraAttrs.get("charset"))
  def withoutDecodedCharset(extras: Map[String, String]): Map[String, String] =
    if decodedFromLatin1 && Entities.isLatin1(extras.get("charset")) then extras - "charset" else extras

  // Attribute converters for case classes
  def toAttributesFromNode(node: SimpleGraphNode, exclude: Set[AttributeId]): Attributes =
    val attrs = mutable.ListBuffer[(AttributeId, AttrValue)]()
    val add   = attrAppender(attrs, exclude, node._html)

    add(GvId.attrId, Some(node._gvid.toString))
    add(Name.attrId, Some(node.name))
    add(Label.attrId, ownLabel(node.label, node._html))

    add(Pos.attrId, node.pos)
    add(Height.attrId, node.height)
    add(Width.attrId, node.width)
    add(Shape.attrId, node.shape)
    add(FontName.attrId, node.fontname)
    add(FontSize.attrId, node.fontsize)
    add(FontColor.attrId, node.fontcolor)
    add(Color.attrId, node.color)
    add(FillColor.attrId, node.fillcolor)
    add(Style.attrId, node.style)
    add(PenWidth.attrId, node.penwidth)
    add(Rects.attrId, node.rects)
    add(Sides.attrId, node.sides)
    add(Peripheries.attrId, node.peripheries)
    add(FixedSize.attrId, node.fixedsize)
    add(Regular.attrId, node.regular)
    add(Orientation.attrId, node.orientation)
    add(URL.attrId, node.URL)
    add(Area.attrId, node.area)
    add(Class.attrId, node.`class`)
    add(ColorScheme.attrId, node.colorscheme)
    add(Target.attrId, node.target)
    add(Tooltip.attrId, node.tooltip)
    add(Vertices.attrId, node.vertices)
    add(Image.attrId, node.image)
    add(ImagePath.attrId, node.imagepath)
    add(ImagePos.attrId, node.imagepos)
    add(Margin.attrId, node.margin)
    add(NoJustify.attrId, node.nojustify)
    appendExtras(add, node.extraAttrs)

    Attributes.fromOrdered(attrs)

  def toAttributesFromCluster(cluster: SimpleGraphCluster, exclude: Set[AttributeId]): Attributes =
    val attrs = mutable.ListBuffer[(AttributeId, AttrValue)]()
    val add   = attrAppender(attrs, exclude, cluster._html)

    add(GvId.attrId, Some(cluster._gvid.toString))
    add(Name.attrId, Some(cluster.name))
    add(Label.attrId, cluster.label.flatMap(ownLabel(_, cluster._html)))

    add(FontName.attrId, cluster.fontname)
    add(FontSize.attrId, cluster.fontsize)
    add(FontColor.attrId, cluster.fontcolor)
    add(Color.attrId, cluster.color)
    add(PenColor.attrId, cluster.pencolor)
    add(PenWidth.attrId, cluster.penwidth)
    add(BgColor.attrId, cluster.bgcolor)
    add(FillColor.attrId, cluster.fillcolor)
    add(Style.attrId, cluster.style)
    add(LabelJust.attrId, cluster.labeljust)
    add(ClusterLabelLoc.attrId, cluster.labelloc)
    add(LHeight.attrId, cluster.lheight)
    add(Lp.attrId, cluster.lp)
    add(LWidth.attrId, cluster.lwidth)
    // layout and rankdir are graph-only attributes: never emitted on clusters
    add(Normalize.attrId, cluster.normalize)
    add(Start.attrId, cluster.start)
    add(Overlap.attrId, cluster.overlap)
    add(Cluster.attrId, cluster.cluster)
    add(Splines.attrId, cluster.splines)
    add(Target.attrId, cluster.target)
    add(Tooltip.attrId, cluster.tooltip)
    add(URL.attrId, cluster.URL)
    add(Class.attrId, cluster.`class`)
    add(ColorScheme.attrId, cluster.colorscheme)
    // Add rank attribute for clusters/subgraphs
    add(Rank.attrId, cluster.rank)
    // Not copied: `nodes`, `edges` and `subgraphs` give the memberships, and `bb` is a layout result that the free
    // layout reads from the layout JSON (ClusterLabelRoom). TypedFieldsKeptSpec names each exclusion.
    appendExtras(add, withoutDecodedCharset(cluster.extraAttrs))

    Attributes.fromOrdered(attrs)

  def toAttributesFromGraph(simpleGraph: SimpleGraph): Attributes =
    val attrs = mutable.ListBuffer[(AttributeId, AttrValue)]()
    val add   = attrAppender(attrs, Set.empty, simpleGraph._html)

    // name/directed/strict/bb/_subgraph_cnt are intentionally not emitted (handled specially)
    add(FontName.attrId, simpleGraph.fontname)
    add(FontSize.attrId, simpleGraph.fontsize)
    add(Label.attrId, simpleGraph.label.map(sanitizeSingleLabel))
    add(RootGraphLabelLoc.attrId, simpleGraph.labelloc)
    add(Lp.attrId, simpleGraph.lp)
    add(LHeight.attrId, simpleGraph.lheight)
    add(LWidth.attrId, simpleGraph.lwidth)
    add(Rankdir.attrId, simpleGraph.rankdir)
    add(Layout.attrId, simpleGraph.layout)
    add(BgColor.attrId, simpleGraph.bgcolor)
    add(NodeSep.attrId, simpleGraph.nodesep)
    add(Pad.attrId, simpleGraph.pad)
    add(RankSep.attrId, simpleGraph.ranksep)
    add(Ratio.attrId, simpleGraph.ratio)
    add(Splines.attrId, simpleGraph.splines)
    add(Overlap.attrId, simpleGraph.overlap)
    add(Normalize.attrId, simpleGraph.normalize)
    add(Start.attrId, simpleGraph.start)
    // A key with a typed field does not go into `extraAttrs`. Thus copy each typed field here, or the setting has no
    // effect. TypedFieldsKeptSpec reads the fields of the case class and finds a field that this list does not copy.
    // The id is the DOT name: a derived `attrId` is in lower case, and Graphviz reads `K` and `URL`, not `k` and `url`.
    add(AttributeId("beautify"), simpleGraph.beautify)
    add(AttributeId("Damping"), simpleGraph.Damping)
    add(AttributeId("defaultdist"), simpleGraph.defaultdist)
    add(AttributeId("dim"), simpleGraph.dim)
    add(AttributeId("dimen"), simpleGraph.dimen)
    add(AttributeId("diredgeconstraints"), simpleGraph.diredgeconstraints)
    add(AttributeId("dpi"), simpleGraph.dpi)
    add(AttributeId("epsilon"), simpleGraph.epsilon)
    add(AttributeId("esep"), simpleGraph.esep)
    add(AttributeId("fontnames"), simpleGraph.fontnames)
    add(AttributeId("fontpath"), simpleGraph.fontpath)
    add(AttributeId("K"), simpleGraph.K)
    add(AttributeId("label_scheme"), simpleGraph.label_scheme)
    add(LabelJust.attrId, simpleGraph.labeljust)
    add(AttributeId("landscape"), simpleGraph.landscape)
    add(AttributeId("layerlistsep"), simpleGraph.layerlistsep)
    add(AttributeId("layers"), simpleGraph.layers)
    add(AttributeId("layerselect"), simpleGraph.layerselect)
    add(AttributeId("layersep"), simpleGraph.layersep)
    add(NoJustify.attrId, simpleGraph.nojustify)
    add(AttributeId("notranslate"), simpleGraph.notranslate)
    add(Target.attrId, simpleGraph.target)
    add(AttributeId("TBbalance"), simpleGraph.TBbalance)
    add(Tooltip.attrId, simpleGraph.tooltip)
    add(AttributeId("truecolor"), simpleGraph.truecolor)
    add(URL.attrId, simpleGraph.URL)
    appendExtras(add, withoutDecodedCharset(simpleGraph.extraAttrs))

    Attributes.fromOrdered(attrs)

  def toAttributesFromEdge(edge: SimpleGraphEdge, exclude: Set[AttributeId]): Attributes =
    val attrs = mutable.ListBuffer[(AttributeId, AttrValue)]()
    val add   = attrAppender(attrs, exclude, edge._html)

    add(GvId.attrId, Some(edge._gvid.toString))
    add(Tail.attrId, Some(edge.tail.toString))
    add(Head.attrId, Some(edge.head.toString))

    add(Pos.attrId, edge.pos)
    add(Id.attrId, edge.id)
    add(Label.attrId, edge.label.flatMap(ownLabel(_, edge._html)))
    add(FontName.attrId, edge.fontname)
    add(FontSize.attrId, edge.fontsize)
    add(Color.attrId, edge.color)
    add(PenWidth.attrId, edge.penwidth)
    add(Style.attrId, edge.style)
    add(Lp.attrId, edge.lp)
    add(Len.attrId, edge.len)
    add(Constraint.attrId, edge.constraint)
    add(ForceLabels.attrId, edge.forcelabels)
    add(HeadPort.attrId, edge.headport)
    add(TailPort.attrId, edge.tailport)
    add(ArrowHead.attrId, edge.arrowhead)
    add(ArrowTail.attrId, edge.arrowtail)
    add(ArrowSize.attrId, edge.arrowsize)
    add(Dir.attrId, edge.dir)
    add(Class.attrId, edge.`class`)
    add(ColorScheme.attrId, edge.colorscheme)
    add(Layer.attrId, edge.layer)
    add(NoJustify.attrId, edge.nojustify)
    add(SameHead.attrId, edge.samehead)
    add(SameTail.attrId, edge.sametail)
    add(ShowBoxes.attrId, edge.showboxes)
    add(TailLp.attrId, edge.tail_lp)
    add(TailClip.attrId, edge.tailclip)
    add(Target.attrId, edge.target)
    add(Tooltip.attrId, edge.tooltip)
    add(LabelDistance.attrId, edge.labeldistance)
    add(LabelFloat.attrId, edge.labelfloat)
    add(LabelFontColor.attrId, edge.labelfontcolor)
    add(LabelFontName.attrId, edge.labelfontname)
    add(TailTarget.attrId, edge.tailtarget)
    add(TailTooltip.attrId, edge.tailtooltip)
    add(TailURL.attrId, edge.tailURL)
    // Not copied: `xlp` and `head_lp` are layout results that the free layout reads from the layout JSON
    // (BendRender). TypedFieldsKeptSpec names each exclusion.
    appendExtras(add, edge.extraAttrs)

    Attributes.fromOrdered(attrs)

  // gvid -> node name, for resolving edge endpoints
  val gvidToNodeId = mutable.Map[Int, String]()

  // Separate nodes and clusters from objects array
  val rawNodesBuilder = VectorMap.newBuilder[NodeId, Attributes]
  val rawClusters     = mutable.Map[GroupId, (Attributes, List[Int], List[Int], Boolean)]()

  simpleGraph.objects.foreach { objectsList =>
    objectsList.foreach {
      case SimpleGraphObject.Node(node) =>
        val nodeId = NodeId(node.name)
        gvidToNodeId(node._gvid) = node.name
        // `name` becomes the NodeId; keeping it as an attribute too would duplicate it
        val attrs = toAttributesFromNode(node, Set(Name.attrId))
        rawNodesBuilder += nodeId -> attrs
      case SimpleGraphObject.Cluster(_) => () // the loop below reads the subgraphs
    }
  }
  val rawNodes = rawNodesBuilder.result()

  // The id of each subgraph comes from its name (see `dotSubgraphIds`). Each
  // subgraph gets a different id. `clusterB` and `cluster_B` gave one id
  // before, and the reader then made one group of two subgraphs.
  // The member lists of a subgraph come from the SimpleGraph fields. They do
  // not go into the attributes.
  // The group also keeps `name` as an attribute. The id has no `cluster`
  // prefix and can have a suffix `_2`. Thus the writer needs the name to print
  // `clusterB` again, and not `cluster_B` (see `dotSubgraphNames`).
  val subgraphIds  = dotSubgraphIds(simpleGraph)
  val groupIdByGvid: Map[Int, GroupId] = subgraphIds.map((cluster, groupId) => cluster._gvid -> groupId).toMap
  subgraphIds.foreach { (cluster, groupId) =>
    val wasCluster = GroupId.fromDot(cluster.name)._2
    val attrs      = toAttributesFromCluster(cluster, Set.empty)
    val nodeGvids  = cluster.nodes.getOrElse(List.empty)
    val edgeGvids  = cluster.edges.getOrElse(List.empty)
    rawClusters(groupId) = (attrs, nodeGvids, edgeGvids, wasCluster)
  }

  // Build group memberships from cluster data
  val membershipsBuilder = mutable.Map[GroupMemberId, GroupId]()

  // The effective attributes of each subgraph (with the inherited values), and the cluster attribute:
  // - If already present, preserve it
  // - If missing and was originally a cluster, set to "true"
  // - If missing and was not originally a cluster, set to "false"
  // The cluster attribute goes last. The writer always writes it, thus a second read must put it at the same place.
  val effectiveAttrs: Map[GroupId, Attributes] =
    rawClusters.iterator.map { case (groupId, (attrs, _, _, wasCluster)) =>
      val clusterFlag = attrs.get(Cluster.attrId).getOrElse(AttrValue(if wasCluster then "true" else "false"))
      groupId -> Attributes(attrs.values - Cluster.attrId + (Cluster.attrId -> clusterFlag))
    }.toMap

  // Extract graph attributes
  // No exclusions needed: name/directed/objects/edges are SimpleGraph structure, and
  // toAttributesFromGraph never emits them in the first place.
  val graphAttrs = toAttributesFromGraph(simpleGraph)

  // Under a notation, an own value has an effect also when it is equal to the inherited value: only an own value comes
  // before the look of the `kind` (ADR 0006). The test reads the attribute, and not `Notation.of`, because a newer build
  // can know a notation that this build does not know. A key that the reader does not copy is not an own value.
  val hasNotation = graphAttrs.get(Notation.NotationAttribute).exists(_.toString.nonEmpty)
  val notCopied   = if decodedFromLatin1 then notInherited + AttributeId("charset") else notInherited
  val setKeys: Map[GroupId, Set[AttributeId]] =
    if !hasNotation then Map.empty
    else subgraphIds.flatMap((cluster, id) => cluster._own.map(keys => id -> (keys.map(AttributeId(_)) -- notCopied))).toMap

  // A group keeps only its own values, with no defaults. An inherited value stays in the parent, thus a reprint
  // writes it one time, and an edit of the parent value gets to the subgraph (decision M.15, question 3).
  val (ownValues, attributePlaces) =
    ownGraphValues(graphValues(graphAttrs), subgraphIds, effectiveAttrs.view.mapValues(graphValues).toMap, setKeys)
  val groupsBuilder: Map[GroupId, ViewerGroup] =
    effectiveAttrs.map: (groupId, attrs) =>
      groupId -> ViewerGroup.groupNoDefaults(groupId, ownAttributes(attrs, ownValues.get(groupId)))

  // Cluster indexes, built once: by GroupId (each subgraph has its own id) and
  // by _gvid.
  val clusterByGroupId: Map[GroupId, SimpleGraphCluster] =
    subgraphIds.map((cluster, groupId) => groupId -> cluster).toMap
  val clusterByGvid: Map[Int, SimpleGraphCluster] =
    subgraphIds.map(_._1).distinctBy(_._gvid).map(c => c._gvid -> c).toMap

  // For each item (node or edge) gvid, find the most specific (innermost) cluster that
  // lists it — dot_json lists an item in EVERY enclosing subgraph's array, so a cluster
  // only owns the items its direct sub-clusters don't claim. Shared by the node and
  // edge ownership passes below.
  def innermostOwners(
      ownGvids:        ((Attributes, List[Int], List[Int], Boolean)) => List[Int],
      subClusterGvids: SimpleGraphCluster => List[Int],
      canOwn:          GroupId => Boolean = _ => true
  ): mutable.Map[Int, GroupId] =
    // A layout-only subgraph can reference a node in a different group. It
    // never takes ownership from that group, even inside a nested cluster.
    def owningSubgraphs(gvid: Int): List[SimpleGraphCluster] =
      clusterByGvid.get(gvid).toList.flatMap: cluster =>
        if canOwn(groupIdByGvid(gvid)) then List(cluster)
        else cluster.subgraphs.getOrElse(Nil).flatMap(owningSubgraphs)

    val owners = mutable.Map[Int, GroupId]()
    subgraphIds.iterator.map(_._2).filter(canOwn).foreach { groupId =>
      // This cluster's direct sub-clusters' item sets, resolved once per cluster
      val subItemSets: List[Set[Int]] =
        clusterByGroupId.get(groupId).toList
          .flatMap(_.subgraphs.getOrElse(Nil))
          .flatMap(owningSubgraphs)
          .map(sub => subClusterGvids(sub).toSet)
      ownGvids(rawClusters(groupId)).foreach { gvid =>
        if !subItemSets.exists(_.contains(gvid)) then owners(gvid) = groupId
      }
    }
    owners

  // For each node, find the most specific (innermost) cluster it belongs to.
  // `rank` and `cluster` come from the effective values: a nested subgraph that inherits `rank=same` is a rank
  // subgraph too.
  val rankMembers = subgraphIds.collect {
    case (cluster, groupId) if RankPlacement.fromRank(effectiveAttrs(groupId).getAs(Rank)).nonEmpty =>
      groupId -> cluster.nodes.getOrElse(Nil).iterator.flatMap(gvidToNodeId.get).map(NodeId(_)).toSet
  }.toMap
  val layoutOnly = rankMembers.keySet.filter: id =>
    val cluster = clusterByGroupId(id)
    !effectiveAttrs(id).get(Cluster).exists(_.isTrue) &&
    cluster.edges.forall(_.isEmpty) && cluster.subgraphs.forall(_.isEmpty)
  val nodeToCluster = innermostOwners(_._2, _.nodes.getOrElse(Nil), id => !layoutOnly.contains(id))

  // Build final memberships
  nodeToCluster.foreach { case (gvid, groupId) =>
    gvidToNodeId.get(gvid).foreach { nodeName =>
      membershipsBuilder(NodeId(nodeName)) = groupId
    }
  }

  // Handle group-to-group memberships (nested subgraphs)
  subgraphIds.foreach { (cluster, parentGroupId) =>
    cluster.subgraphs.foreach { subgraphGvids =>
      subgraphGvids.foreach { subgraphGvid =>
        // Find the group of the subgraph by its _gvid
        groupIdByGvid.get(subgraphGvid).foreach { subGroupId =>
          membershipsBuilder(subGroupId) = parentGroupId
        }
      }
    }
  }

  // For each EDGE, find the most specific (innermost) declaring subgraph
  val edgeToCluster = innermostOwners(_._3, _.edges.getOrElse(Nil))

  // Convert edges to arrows, keeping each edge's _gvid alongside the Arrow it produced
  // so ownership can be joined by gvid below without re-deriving ArrowIds.
  val edgeArrowPairs: List[(Int, Arrow)] =
    simpleGraph.edges.getOrElse(Nil).map { edge =>
      val sourceName = gvidToNodeId.getOrElse(edge.tail, edge.tail.toString)
      val targetName = gvidToNodeId.getOrElse(edge.head, edge.head.toString)
      // endpoints and ports are promoted to Arrow fields below, not kept as attributes
      val attrs = toAttributesFromEdge(edge, Set(Tail.attrId, Head.attrId, TailPort.attrId, HeadPort.attrId))

      edge._gvid -> Arrow(
        source = NodeId(sourceName),
        target = NodeId(targetName),
        seq = edge._gvid,
        attributes = attrs,
        sourcePort = edge.tailport,
        targetPort = edge.headport
      )
    }

  val arrows: Map[ArrowId, Arrow] = edgeArrowPairs.map((_, a) => a.id -> a).toMap

  // Arrow ownership: join each built Arrow with its innermost declaring subgraph by
  // the edge's _gvid — no throwaway Arrow reconstruction needed for the ids to match.
  val arrowMembershipsMap: Map[ArrowId, GroupId] =
    edgeArrowPairs.flatMap((gvid, a) => edgeToCluster.get(gvid).map(a.id -> _)).toMap

  // Ensure all arrow endpoints are in nodes, preserving the original order from rawNodes
  val arrowEndpoints    = arrows.values.flatMap(_.endpoints).filterNot(rawNodes.contains)
  val finalNodesBuilder = VectorMap.newBuilder[NodeId, ViewerNode]

  // First add nodes in their original order from rawNodes
  rawNodes.foreach { case (nodeId, attrs) =>
    finalNodesBuilder += nodeId -> ViewerNode.nodeNoDefaults(nodeId, attrs)
  }

  // Then add any missing nodes from arrow endpoints
  arrowEndpoints.foreach { nodeId =>
    finalNodesBuilder += nodeId -> ViewerNode.nodeNoDefaults(nodeId, Attributes.empty)
  }

  val finalNodes = finalNodesBuilder.result()

  // The default statements of the text, and the statements that reach each element (ADR 0007). The values stay as in the
  // text: `ViewerGraphElements.baseOf` changes them into the form of the values of an element.
  val memberships = VectorMap.from(membershipsBuilder)
  val statements = simpleGraph._defaults.getOrElse(Vector.empty).zipWithIndex.map: (statement, i) =>
    val values = statement.values.toVector.sortBy(_._1).map: (key, text) =>
      val attrId = AttributeId(key)
      val value  = if key == Label.attrId.value then sanitizeSingleLabel(text) else text
      attrId -> LabelForms.valueOf(attrId, value, Some(statement._html))
    StatementId(i) -> DefaultStatement(
      scope = statement.scope.flatMap(groupIdByGvid.get),
      target = statement.target,
      values = Attributes.fromOrdered(values),
      place = StatementPlace(group = statement.beforeGroup, node = statement.beforeNode)
    )
  // The reach of each element, with its scopes in the text. An element with no `_reach` has no statement.
  def reachOf[A](elements: Iterable[(A, Option[GroupId], Option[Vector[Int]])]): Map[A, Reach] =
    if statements.isEmpty then Map.empty
    else
      val scopesOf = scala.collection.mutable.Map[Option[GroupId], Vector[GroupId]]()
      elements.iterator.map: (id, parent, reach) =>
        val scopes = scopesOf.getOrElseUpdate(parent, SourceDefaults.scopesOf(parent, memberships))
        id -> Reach(scopes, reach.getOrElse(Vector.empty).map(StatementId(_)))
      .toMap
  val reachOfEdge = simpleGraph.edges.getOrElse(Nil).map(e => e._gvid -> e._reach).toMap
  val sourceDefaults = SourceDefaults(
    statements = VectorMap.from(statements),
    nodes = reachOf(simpleGraph.nodes.map: n =>
      val id = NodeId(n.name)
      (id, memberships.get(id), n._reach)),
    arrows = reachOf(edgeArrowPairs.map((gvid, arrow) => (arrow.id, edgeToCluster.get(gvid), reachOfEdge.get(gvid).flatten)))
  )

  VizViewerGraphElements(
    nodes = finalNodes,
    arrows = arrows,
    memberships = memberships,
    arrowMemberships = arrowMembershipsMap,
    groups = groupsBuilder,
    graphAttributes = graphAttrs,
    rankMembers = rankMembers,
    attributePlaces = attributePlaces,
    sourceDefaults = sourceDefaults
  )
