package org.jpablo.graphexplorer.viewer.backends.graphviz

import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{SimpleGraph, SimpleGraphObject}
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.InvisibleStyle

/** The elements styled invisible in the layout output. Their geometry is available even when the SVG has no shapes. */
final case class InvisibleElements(
    nodes:    Vector[String] = Vector.empty,
    clusters: Vector[String] = Vector.empty,
    arrows:   Vector[InvisibleElements.Arrow] = Vector.empty
)

object InvisibleElements:
  final case class Arrow(tail: String, head: String, route: Option[String])

  def from(graph: SimpleGraph): InvisibleElements =
    def invisible(style: Option[String]): Boolean = style.exists(_.split(',').exists(_.trim == InvisibleStyle.invis))

    val objects        = graph.objects.getOrElse(Nil).toVector
    val nodes          = objects.collect { case SimpleGraphObject.Node(node) if invisible(node.style) => node.name }
    val clusters       = objects.collect { case SimpleGraphObject.Cluster(cluster) if invisible(cluster.style) => cluster.name }
    lazy val nodeNames = objects.collect { case SimpleGraphObject.Node(node) => node._gvid -> node.name }.toMap
    val arrows = graph.edges.getOrElse(Nil).iterator.filter(edge => invisible(edge.style)).flatMap: edge =>
      for
        tail <- nodeNames.get(edge.tail)
        head <- nodeNames.get(edge.head)
      yield Arrow(tail, head, edge.pos)
    InvisibleElements(nodes, clusters, arrows.toVector)
