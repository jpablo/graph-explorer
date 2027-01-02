package org.jpablo.graphexplorer.graphviz.layout

import org.jpablo.graphexplorer.graphviz.model.RGraph

/** `ED_to_virt` as it is after mincross: the edges and the chains that stand
  * for an edge of the graph. The indices `d` are dedge indices (`g.edges`
  * without the self-loops).
  */
private[graphviz] object EdgeMerge:

  /** True when `flat_rev` turned the flat edge `d`: after the mincross, the edge
    * is not in `ND_flat_out` of its tail.
    *
    * `flat_reorder` turns each edge with the wrong way: right to left, or left to
    * right under a flipped rankdir. In a graph without clusters, the last order
    * tells this. In a graph with clusters it does not, and only the lists of the
    * mincross tell it. flat_reorder of one cluster also turns an edge to a node
    * out of the cluster, if interclexp made that edge before (575). And gv can
    * restore an older order after the last flat_reorder (576). */
  def flatTurned(g: RGraph): Int => Boolean =
    val dedges = g.edges.filter(e => e.tail != e.head)
    val res    = Concentrate.result(g)
    if res.flatOut.nonEmpty then
      d =>
        val e = dedges(d)
        !res.flatOut.get(LayoutNode.Real(e.tail)).exists(_.exists(_._1 == LayoutNode.Real(e.head)))
    else
      val flip  = Rank.flip(g)
      // ND_order: the position in the rank, or an older position after removeFill.
      val place = res.order.valuesIterator.flatMap(_.zipWithIndex).toMap ++ res.orderBefore
      def at(id: String): Int = place.getOrElse(LayoutNode.Real(id), 0)
      d => (at(dedges(d).tail) < at(dedges(d).head)) == flip

  /** The way of `ED_to_virt` from a flat edge, as edges of the graph. It has
    * the edge itself, then the first edge of its direction (`merge_oneway` in
    * class2), then the first edge of the opposite direction, if `flat_rev`
    * merged the turned edge into it.
    *
    * If no opposite edge exists, flat_rev makes a virtual edge with the ports of
    * the turned edge ([[flatTurned]]), and the way ends at the turned edge. */
  def flatWay(g: RGraph): Int => Vector[Int] =
    val dedges  = g.edges.filter(e => e.tail != e.head)
    val turned  = flatTurned(g)
    val firstOf = dedges.indices.groupBy(k => (dedges(k).tail, dedges(k).head)).view.mapValues(_.min).toMap
    d =>
      val e        = dedges(d)
      val opposite = if turned(d) then firstOf.get((e.head, e.tail)) else None
      (Vector(d, firstOf((e.tail, e.head))) ++ opposite).distinct

  /** The type of the segments of the chain of a regular edge between clusters.
    * `segment(d, k)` is true when segment k (0 at the top) is a CLUSTER_EDGE.
    *
    * interclrep (class2.c:101) gives this type to each segment of an edge with
    * an end in a child cluster of the level that makes the chain. map_path
    * (cluster.c:75) then makes a new first segment, which is VIRTUAL, when the
    * cluster of the top end expands. It makes a new last segment when the
    * cluster of the bottom end expands. That one is VIRTUAL only if the top
    * end is a real node by then (the clusters expand in preorder). */
  def clusterSegment(g: RGraph): (Int, Int) => Boolean =
    val cs = Cluster.clusters(g)
    if cs.isEmpty then (_, _) => false
    else
      val dedges  = g.edges.filter(e => e.tail != e.head)
      val rank    = Order.order(g).rank
      val clustOf = Cluster.clustOf(g)
      // The clusters of a node, from the outermost one to the innermost one.
      def path(id: String): List[Int] =
        List.unfold(clustOf.getOrElse(id, -1))(c => if c < 0 then None else Some((c, cs(c).parent))).reverse
      (d, k) =>
        val e              = dedges(d)
        val (top, bottom)  = if rank(e.tail) <= rank(e.head) then (e.tail, e.head) else (e.head, e.tail)
        val (pTop, pBot)   = (path(top), path(bottom))
        val common         = pTop.zip(pBot).takeWhile(_ == _).size
        val inTop          = pTop.length > common
        val inBottom       = pBot.length > common
        val last           = rank(bottom) - rank(top) - 1
        if !inTop && !inBottom then false
        else if k == 0 then !inTop
        else if k == last && inBottom then inTop && pTop.last > pBot.last
        else true
