package org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph

import org.jpablo.graphexplorer.viewer.formats.dot.HtmlLabels
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.models.AttributeId

/** The form of each label of a [[SimpleGraph]]: a string or an HTML-like label (see [[HtmlLabels]]).
  *
  * The structure JSON of our engine gives the forms in the field `_html` (`Output.dotJsonStructure`). The `dot_json` of
  * viz-js has no form. Then `_html` is None, and the form is not known.
  *
  * The own keys of a subgraph (`_own`), the name of an edge (`key`) and the default statements (`_defaults` and `_reach`)
  * have the same source and the same limit. Thus [[withFormsOf]] merges them too.
  */
object LabelForms:

  /** The value of the attribute `key` with the text `text`. `htmlKeys` is the `_html` of the element. */
  def valueOf(key: AttributeId, text: String, htmlKeys: Option[Set[String]]): AttrValue =
    htmlKeys match
      case Some(keys) if HtmlLabels.acceptsHtml(key.value) => HtmlLabels.labelValue(text, html = keys(key.value))
      case _                                               => AttrValue(text)

  /** `graph` with the form of each label, the own keys of each subgraph, the name of each edge, and the default statements
    * from `structure`: the structure that our engine reads from the same text.
    *
    * The engines other than `dot` draw with viz-js, so their graph comes from the `dot_json` of viz-js. An element gets
    * this data only from its own element in `structure`: the same `_gvid` and the same name, or for an edge the same
    * `_gvid` and the same names of its two ends. For each other element the data stays not known, because the data of a
    * different element can be wrong. A text has only one root, so the root needs no check.
    *
    * The default statements name their subgraphs by `_gvid`. Thus `graph` gets them only when each of these subgraphs has
    * the same key in the two graphs. Else the statements stay not known, and no element has a reach.
    */
  def withFormsOf(graph: SimpleGraph, structure: SimpleGraph): SimpleGraph =
    val objects   = structure.objects.getOrElse(Nil).map(o => objectKey(o) -> o).toMap
    val edges     = edgePositions(structure).toMap
    val names     = subgraphNames(graph)
    val sameNames = subgraphNames(structure)
    val defaults  = structure._defaults.filter(_.flatMap(_.scope).forall(gvid => names.get(gvid) == sameNames.get(gvid)))
    def known(reach: Option[Vector[Int]]): Option[Vector[Int]] = reach.filter(_ => defaults.isDefined)
    graph.copy(
      _html = structure._html,
      _defaults = defaults,
      objects = graph.objects.map(_.map: o =>
        val source = objects.get(objectKey(o))
        withReach(withOwn(withHtml(o, source.flatMap(htmlOf)), source.flatMap(ownOf)), known(source.flatMap(reachOf)))),
      edges = graph.edges.map(_ => edgePositions(graph).map: (position, e) =>
        val source = edges.get(position)
        withName(e.copy(_html = source.flatMap(_._html), _reach = known(source.flatMap(_._reach))), source.flatMap(nameOf)))
    )

  /** `graph`, where an element with no `_html` has no HTML-like value. */
  private[simplegraph] def absentIsString(graph: SimpleGraph): SimpleGraph =
    val none = Some(Set.empty[String])
    graph.copy(
      objects = graph.objects.map(_.map(o => withHtml(o, htmlOf(o).orElse(none)))),
      edges = graph.edges.map(_.map(e => e.copy(_html = e._html.orElse(none))))
    )

  private def htmlOf(obj: SimpleGraphObject): Option[Set[String]] = obj match
    case SimpleGraphObject.Node(node)       => node._html
    case SimpleGraphObject.Cluster(cluster) => cluster._html

  private def withHtml(obj: SimpleGraphObject, html: Option[Set[String]]): SimpleGraphObject = obj match
    case SimpleGraphObject.Node(node)       => SimpleGraphObject.Node(node.copy(_html = html))
    case SimpleGraphObject.Cluster(cluster) => SimpleGraphObject.Cluster(cluster.copy(_html = html))

  private def ownOf(obj: SimpleGraphObject): Option[Set[String]] = obj match
    case SimpleGraphObject.Node(_)          => None
    case SimpleGraphObject.Cluster(cluster) => cluster._own

  private def withOwn(obj: SimpleGraphObject, own: Option[Set[String]]): SimpleGraphObject = obj match
    case SimpleGraphObject.Node(_)          => obj
    case SimpleGraphObject.Cluster(cluster) => SimpleGraphObject.Cluster(cluster.copy(_own = own))

  /** The name of an edge. It has no typed field in [[SimpleGraphEdge]]. */
  private def nameOf(edge: SimpleGraphEdge): Option[String] = edge.extraAttrs.get(HtmlLabels.arrowName)

  private def withName(edge: SimpleGraphEdge, name: Option[String]): SimpleGraphEdge =
    edge.copy(extraAttrs = edge.extraAttrs - HtmlLabels.arrowName ++ name.map(HtmlLabels.arrowName -> _))

  private def reachOf(obj: SimpleGraphObject): Option[Vector[Int]] = obj match
    case SimpleGraphObject.Node(node)  => node._reach
    case SimpleGraphObject.Cluster(_) => None

  private def withReach(obj: SimpleGraphObject, reach: Option[Vector[Int]]): SimpleGraphObject = obj match
    case SimpleGraphObject.Node(node)  => SimpleGraphObject.Node(node.copy(_reach = reach))
    case SimpleGraphObject.Cluster(_) => obj

  /** The name of each subgraph of `graph`, by `_gvid`. */
  private def subgraphNames(graph: SimpleGraph): Map[Int, String] =
    graph.objects.getOrElse(Nil).collect { case SimpleGraphObject.Cluster(c) => c._gvid -> c.name }.toMap

  private def objectKey(obj: SimpleGraphObject): (Int, String) = obj match
    case SimpleGraphObject.Node(node)       => (node._gvid, node.name)
    case SimpleGraphObject.Cluster(cluster) => (cluster._gvid, cluster.name)

  /** Each edge of `graph` with its position: its `_gvid` and the names of its two ends. */
  private def edgePositions(graph: SimpleGraph): List[((Int, Option[String], Option[String]), SimpleGraphEdge)] =
    val names = graph.nodes.map(n => n._gvid -> n.name).toMap
    graph.edges.getOrElse(Nil).map(e => (e._gvid, names.get(e.tail), names.get(e.head)) -> e)
