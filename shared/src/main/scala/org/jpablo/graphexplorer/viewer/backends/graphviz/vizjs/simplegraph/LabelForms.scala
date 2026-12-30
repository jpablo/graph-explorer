package org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph

import org.jpablo.graphexplorer.viewer.formats.dot.HtmlLabels
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.models.AttributeId

/** The form of each label of a [[SimpleGraph]]: a string or an HTML-like label (see [[HtmlLabels]]).
  *
  * The structure JSON of our engine gives the forms in the field `_html` (`Output.dotJsonStructure`). The `dot_json` of
  * viz-js has no form. Then `_html` is None, and the form is not known.
  */
object LabelForms:

  /** The value of the attribute `key` with the text `text`. `htmlKeys` is the `_html` of the element. */
  def valueOf(key: AttributeId, text: String, htmlKeys: Option[Set[String]]): AttrValue =
    htmlKeys match
      case Some(keys) if HtmlLabels.acceptsHtml(key.value) => HtmlLabels.labelValue(text, html = keys(key.value))
      case _                                               => AttrValue(text)

  /** `graph` with the form of each label from `structure`: the structure that our engine reads from the same text.
    *
    * The engines other than `dot` draw with viz-js, so their graph comes from the `dot_json` of viz-js. An element gets
    * the form only from its own element in `structure`: the same `_gvid` and the same name, or for an edge the same
    * `_gvid` and the same names of its two ends. The form of each other element stays not known, because the form of a
    * different element can be wrong. A text has only one root, so the root needs no check.
    */
  def withFormsOf(graph: SimpleGraph, structure: SimpleGraph): SimpleGraph =
    val objectForms = structure.objects.getOrElse(Nil).map(o => objectKey(o) -> htmlOf(o)).toMap
    val edgeForms   = edgeKeys(structure).map((key, e) => key -> e._html).toMap
    graph.copy(
      _html = structure._html,
      objects = graph.objects.map(_.map(o => withHtml(o, objectForms.get(objectKey(o)).flatten))),
      edges = graph.edges.map(_ => edgeKeys(graph).map((key, e) => e.copy(_html = edgeForms.get(key).flatten)))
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

  private def objectKey(obj: SimpleGraphObject): (Int, String) = obj match
    case SimpleGraphObject.Node(node)       => (node._gvid, node.name)
    case SimpleGraphObject.Cluster(cluster) => (cluster._gvid, cluster.name)

  /** Each edge of `graph` with its key: its `_gvid` and the names of its two ends. */
  private def edgeKeys(graph: SimpleGraph): List[((Int, Option[String], Option[String]), SimpleGraphEdge)] =
    val names = graph.nodes.map(n => n._gvid -> n.name).toMap
    graph.edges.getOrElse(Nil).map(e => (e._gvid, names.get(e.tail), names.get(e.head)) -> e)
