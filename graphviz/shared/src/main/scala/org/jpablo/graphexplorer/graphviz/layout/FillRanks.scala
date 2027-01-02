package org.jpablo.graphexplorer.graphviz.layout

import org.jpablo.graphexplorer.graphviz.model.{Attrs, FilledFrom, RGraph, RNode, RSubgraph}
import scala.collection.mutable

/** `fillRanks` (mincross.c:1071) and `removeFill` (dotinit.c:255, gv 13.0.1), for `newrank=true` only.
  *
  * The mincross and the position phases need a node of each cluster on each rank of the cluster. dot1 always gives one.
  * dot2 ranks all the clusters together, thus a cluster can have a rank with no node and no edge. gv then adds a small
  * node to the cluster on that rank. The node keeps a place for the cluster: a node of a different cluster cannot come
  * there. gv removes the added nodes after `dot_position`, before the splines.
  *
  * The port does the two phases on a copy of the graph that has the added nodes ([[of]]). Each public stage of the two
  * phases ([[Order.order]], [[Concentrate.fast]], [[XCoord]], [[Coord.yInfo]]) calls itself on that copy, and takes the
  * added nodes out of its result. Thus no other code sees an added node.
  */
private[layout] object FillRanks:

  /** A graph with its empty cluster ranks filled, and the added nodes. */
  final case class Filled(graph: RGraph, added: Set[LayoutNode])

  private val memo = GraphMemo[Option[Filled]]()

  /** The filled copy of `g`. None when gv adds no node, and when `g` is itself a filled copy. */
  def of(g: RGraph): Option[Filled] = memo(g)(if g.filledFrom.isEmpty && Rank.newrank(g) then fill(g) else None)

  /** An added node: `cluster` is an index into [[Cluster.clusters]]. */
  private final case class Added(cluster: Int, rank: Int)

  private def fill(g: RGraph): Option[Filled] =
    val added = emptyRanks(g)
    Option.when(added.nonEmpty) {
      // A name that no node of `g` has.
      var prefix = "%fill"
      while g.nodes.exists(_.id.startsWith(prefix)) do prefix = "%" + prefix
      val named = added.zipWithIndex.map((a, i) => (s"$prefix$i", a))

      // The sequence number identifies a cluster: two clusters with different parents can have one name.
      val clusters  = Cluster.clusters(g)
      val idsOfSeq  = named.groupMap((_, a) => clusters(a.cluster).seq)(_._1)
      def withAdded(s: RSubgraph): RSubgraph =
        s.copy(nodeIds = s.nodeIds ++ idsOfSeq.getOrElse(s.seq, Vector.empty), children = s.children.map(withAdded))

      Filled(
        g.copy(
          nodes      = g.nodes ++ named.map((id, _) => RNode(id, OnePoint)),
          subgraphs  = g.subgraphs.map(withAdded),
          filledFrom = Some(FilledFrom(g, named.iterator.map((id, a) => id -> a.rank).toMap))
        ),
        named.iterator.map((id, _) => LayoutNode.Real(id)).toSet
      )
    }

  /** A node with `ND_lw` = `ND_rw` = 0.5 and `ND_ht` = 1. */
  private val OnePoint: Attrs =
    val inch = (1.0 / 72.0).toString
    Attrs(Map("shape" -> "box", "label" -> "", "fixedsize" -> "true", "width" -> inch, "height" -> inch))

  /** `realFillRanks` (mincross.c:1030): the nodes to add, in the order in which gv makes them. */
  private def emptyRanks(g: RGraph): Vector[Added] =
    val clusters = Cluster.clusters(g)
    if clusters.isEmpty then Vector.empty
    else
      val rank     = Rank.assign(g)
      val outEdges = g.edges.groupBy(_.tail)
      // `used(c)`: the ranks of cluster c that have a node or an edge.
      val used     = Array.fill(clusters.length)(mutable.BitSet.empty)
      val added    = Vector.newBuilder[Added]
      childrenFirst(clusters).foreach { c =>
        val cluster = clusters(c)
        val inside  = cluster.nodeIds.toSet
        cluster.nodeIds.foreach { id =>
          used(c) += rank(id)
          // An edge that goes up fills no rank: the loop of gv starts at the tail and goes down. `node_induce` put each
          // edge with its two ends in the cluster into the cluster.
          outEdges.getOrElse(id, Vector.empty).foreach { e =>
            if inside(e.head) then used(c) ++= (rank(id) + 1 to rank(e.head))
          }
        }
        (cluster.minRank to cluster.maxRank).filterNot(used(c)).foreach { r =>
          added += Added(c, r)
          used(c) += r
        }
        // `agsubnode` also puts a node into the clusters around its cluster.
        if cluster.parent >= 0 then used(cluster.parent) ++= used(c)
      }
      added.result()

  /** The indices of `clusters` with each cluster after the clusters inside it. `clusters` is in preorder. */
  private def childrenFirst(clusters: Vector[Cluster.CInfo]): Vector[Int] =
    val result = Vector.newBuilder[Int]
    val open   = mutable.Stack.empty[Int] // a cluster whose inner clusters can still come, the innermost one on top
    clusters.indices.foreach { c =>
      while open.nonEmpty && open.top != clusters(c).parent do result += open.pop()
      open.push(c)
    }
    while open.nonEmpty do result += open.pop()
    result.result()

end FillRanks
