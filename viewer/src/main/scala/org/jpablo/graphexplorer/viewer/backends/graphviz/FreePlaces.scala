package org.jpablo.graphexplorer.viewer.backends.graphviz

import org.jpablo.graphexplorer.gxcore.layout.FreePlacement
import org.jpablo.graphexplorer.gxcore.layout.FreePlacement.{Box, Groups, Label, Pending}
import org.jpablo.graphexplorer.gxcore.model.{DiagramLayout, LayoutPoint}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.state.ManualLayoutOps

/** The places that a free layout computes for the drawn nodes with no stored position (ADR 0004).
  *
  * The drawing of neato gives the start of each search, the size of each node, and the groups: the clusters of
  * `json0`, with their nodes and their labels (`SvgWithPositions.groupLabels`). A place of the drawing goes into the
  * frame of the layout with the offset of a pinned node. With no pinned node, the frame of the drawing is the frame
  * of the layout, as in `ManualLayoutOps.layoutOffsetNow`.
  */
object FreePlaces:

  /** The size of a node with no size in the drawing: the default node of Graphviz, in points. */
  private val DefaultSize = (54.0, 36.0)

  /** The place of each drawn node of `graph` with no position in `layout`, by its id, in the frame of the layout. */
  def computed(graph: ViewerGraph, layout: DiagramLayout, drawn: SvgWithPositions): Map[String, LayoutPoint] =
    val ids     = graph.nodeIds.map(_.value)
    val shown   = drawn.nodePositions.filter((id, _) => ids.contains(id))
    val pending = graph.nodeIds.toVector.map(_.value).filter(id => shown.contains(id) && layout.point(id).isEmpty)
    if pending.isEmpty then Map.empty
    else
      val (dx, dy) = BendRender.offset(drawn.nodePositions, layout).getOrElse((0.0, 0.0))
      def size(id: String) = drawn.nodeSizes.getOrElse(id, DefaultSize)
      def place(id: String): LayoutPoint =
        layout.point(id).getOrElse(LayoutPoint(shown(id).x + dx, shown(id).y + dy))
      val pendingSet = pending.toSet
      // Each drawn node with a place: the pinned nodes, and a drawn node that the graph does not have (a collapsed
      // group). A drawn node with no place of the layout keeps the place of neato.
      val placed = drawn.nodePositions.collect:
        case (id, p) if !pendingSet.contains(id) =>
          val (w, h) = size(id)
          id -> Box.around(layout.point(id).getOrElse(LayoutPoint(p.x + dx, p.y + dy)), w, h)
      val starts = pending.map: id =>
        val (w, h) = size(id)
        Pending(id, place(id), w, h)
      FreePlacement.placeNew(placed, groupsOf(drawn), starts, ManualLayoutOps.GridPt)

  /** The clusters of a drawing with a node: the innermost cluster of each node, the parent of each cluster, and the
    * labels.
    */
  def groupsOf(drawn: SvgWithPositions): Groups =
    val labels   = drawn.groupLabels
    val clusters = labels.filter((_, l) => l.cluster && !l.empty)
    // The clusters that a subgraph holds: a subgraph that is not a cluster gives its own children.
    def clusterChildren(name: String, depth: Int): Vector[String] =
      if depth > 64 then Vector.empty
      else
        labels.get(name).fold(Vector.empty)(_.children).flatMap: child =>
          if clusters.contains(child) then Vector(child) else clusterChildren(child, depth + 1)
    val parent = clusters.keys.flatMap(g => clusterChildren(g, 0).map(_ -> g)).toMap
    def depth(g: String): Int = Iterator.iterate(parent.get(g))(_.flatMap(parent.get)).take(64).takeWhile(_.isDefined).size
    val groupOf =
      clusters.toVector
        .flatMap((g, l) => l.nodes.toVector.map(_ -> g))
        .groupMap(_._1)(_._2)
        .map((node, gs) => node -> gs.maxBy(g => (depth(g), g)))
    val bands = clusters.flatMap((g, l) => l.size.map((w, h) => g -> Label(w, h, l.top)))
    Groups(groupOf, parent, bands)
