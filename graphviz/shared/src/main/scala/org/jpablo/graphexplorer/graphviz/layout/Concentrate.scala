package org.jpablo.graphexplorer.graphviz.layout

import org.jpablo.graphexplorer.graphviz.model.RGraph
import scala.collection.mutable

/** `concentrate=true` (lib/dotgen/conc.c `dot_concentrate`).
  *
  * `dot_position` calls `dot_concentrate` after `set_ycoords` and before the
  * x-solve. It merges the virtual nodes of chains that leave one node in the
  * same direction (the downward pass), and of chains that enter one node
  * (the upward pass). After the merge, several edges share one chain of
  * virtual nodes, so the fast graph is no longer one chain for each edge.
  *
  * This object runs the merge on a copy of the fast graph that
  * [[Order.order]] makes. The y-coords do not change (gv computes them
  * before the merge). [[XCoord]] solves the x-coords on the merged graph,
  * and [[Spline]] routes the merged chains.
  */
object Concentrate:

  /** A fast-graph edge. `owner` is the dedge index of the NORMAL edge that
    * `ED_to_orig` leads to. `tp`/`hp` are the canonical tail/head port points
    * (None when the port is not defined). `contrib` holds the parts of the
    * `ED_weight` of this edge, from the segments of [[Order.order]]:
    * `new_virtual_edge` copies the weight and `merge_oneway` adds the weight
    * of the merged edge. `clusterEdge` is true for the type CLUSTER_EDGE
    * ([[EdgeMerge.clusterSegment]]). `orig` is `ED_to_orig` when that is a
    * fast edge: only an edge that the merge made has it. */
  final class FE(val tail: LayoutNode, val head: LayoutNode, val owner: Int,
                 val tp: Option[(Double, Double)], val hp: Option[(Double, Double)],
                 val contrib: Vector[Order.WeightPart], val clusterEdge: Boolean = false,
                 val orig: Option[FE] = None):
    var merged: Vector[Order.WeightPart] = contrib
    /** `ED_to_virt`: the edge that replaced this one. */
    var virt: Option[FE] = None
    /** The last edge on the way of `ED_to_virt`: the edge that replaced this
      * one after the merge. */
    def lastVirt: FE =
      var e = this
      while e.virt.isDefined do e = e.virt.get
      e
    override def toString: String = s"FE(${tail.name}->${head.name}, owner=$owner, w=$merged)"

  /** `GD_rank(cluster)[r]`: the nodes of a cluster on the rank r are a part of
    * the row of the root. It starts at the position `from` of `row` and has
    * `size` nodes. The size can be 0, and then gv still reads the first node
    * in one place ([[XCoord]], separate_subclust). `row` has None after the
    * live nodes, then what the merge left there: gv does not clear the array.
    * A removed node is None too: a constraint on it has no meaning. */
  final case class Slice(row: Vector[Option[LayoutNode]], from: Int, size: Int):
    def first: Option[LayoutNode] = row.lift(from).flatten
    def last: Option[LayoutNode]  = row.lift(from + size - 1).flatten

  /** The fast graph after the merge: the rank arrays, `ND_out`/`ND_in` in
    * list order, and the virtual nodes that `delete_fast_node` removed.
    * `first` is the fast edge that `ED_to_virt` gives for each regular dedge
    * before the merge: the first segment of its chain. The merge can have
    * removed it. An IGNORED dedge has no value.
    * `slices` has the nodes of each cluster, by (cluster, rank), after
    * `rebuild_vlists`. It is for the fast graph before `removeFill`.
    * `clustOf` is `ND_clust` of each virtual node, also of the removed ones,
    * in the splines. A node without a value is in the root graph. */
  final case class Fast(
      order:   Map[Int, Vector[LayoutNode]],
      out:     Map[LayoutNode, Vector[FE]],
      in:      Map[LayoutNode, Vector[FE]],
      deleted: Set[LayoutNode],
      first:   Map[Int, FE],
      slices:  Map[(Int, Int), Slice],
      clustOf: Map[LayoutNode, Int]
  )

  def enabled(g: RGraph): Boolean = NodeSize.mapBool(g.rootAttrs.get("concentrate"))

  /** The opposite edge of `g.edges(ix)` when class2 gave it
    * `ED_conc_opp_flag` (arrows.c:241 `agfindedge(g, head, tail)`). */
  def opposite(g: RGraph, ix: Int): Option[org.jpablo.graphexplorer.graphviz.model.REdge] =
    if enabled(g) then oppositeMemo(g)(opposites(g)).get(ix).map(g.edges(_)) else None

  private val oppositeMemo = GraphMemo[Map[Int, Int]]()

  /** [[opposite]] of each edge that has one, as indices of `g.edges`. A
    * multi-edge has several opposite edges. Thus this function does each
    * search and each insertion of gv in the tree of the in-edges (548, 549). */
  private def opposites(g: RGraph): Map[Int, Int] =
    val concOpp = Order.order(g).concOpp
    val flagged = g.edges.indices.filter(k => g.edges(k).tail != g.edges(k).head).zipWithIndex.collect {
      case (k, d) if concOpp(d) => k
    }
    if flagged.isEmpty then Map.empty
    else
      val seq   = g.nodes.iterator.map(_.id).zipWithIndex.toMap
      val trees = mutable.HashMap.empty[String, InEdgeTree]
      def into(id: String): InEdgeTree = trees.getOrElseUpdate(id, InEdgeTree(k => seq(g.edges(k).tail)))
      // agedge: a search for the edge, and then the insertion.
      g.edges.indices.foreach { k =>
        into(g.edges(k).head).touch(k)
        into(g.edges(k).head).insert(k)
      }
      // node_induce (rank.c:172) of each top cluster: agsubedge searches the
      // root graph for each edge inside.
      val clusters = Cluster.clusters(g)
      Cluster.childrenOf(g, -1).foreach { ci =>
        val ids = clusters(ci).nodeIds.toSet
        g.edges.indices.filter(k => ids(g.edges(k).tail) && ids(g.edges(k).head))
          .sortBy(k => (seq(g.edges(k).tail), seq(g.edges(k).head), k))
          .foreach(k => into(g.edges(k).head).touch(k))
      }
      flagged.flatMap(k => into(g.edges(k).tail).find(seq(g.edges(k).head)).map(k -> _)).toMap

  /** arrow_flags (arrows.c:213): the (tail, head) arrow flags of
    * `g.edges(ix)`. An edge with `ED_conc_opp_flag` also takes the arrows of
    * the opposite edge: `eflag |= s0` and `sflag |= e0`. */
  def arrowFlags(g: RGraph, ix: Int): (Int, Int) =
    val e = g.edges(ix)
    val (s, t) = Arrow.flags(g.directed, e.attrs.get("dir"), e.attrs.get("arrowhead"), e.attrs.get("arrowtail"))
    opposite(g, ix) match
      case None => (s, t)
      case Some(f) =>
        val (s0, e0) = Arrow.flags(g.directed, f.attrs.get("dir"), f.attrs.get("arrowhead"), f.attrs.get("arrowtail"))
        (s | e0, t | s0)

  private val fastMemo   = GraphMemo[Option[Fast]]()
  private val resultMemo = GraphMemo[Order.Result]()

  /** The merged fast graph, or None when `concentrate` is off. */
  def fast(g: RGraph): Option[Fast] = fastMemo(g) {
    FillRanks.of(g) match
      case Some(filled) =>
        fast(filled.graph).map(f => f.copy(order = f.order.view.mapValues(_.filterNot(filled.added)).toMap))
      case None => if enabled(g) then Some(run(g)) else None
  }

  /** [[Order.order]] after `dot_concentrate`. Without `concentrate` it is
    * [[Order.order]] itself. The segments are the live fast edges, grouped
    * by tail in `ND_out` order, and `segContrib` gives the weights. */
  def result(g: RGraph): Order.Result = resultMemo(g) {
    FillRanks.of(g) match
      case None         => merged(Order.order(g), fast(g))
      case Some(filled) => result(filled.graph).without(filled.added)
  }

  private def merged(res: Order.Result, fast: Option[Fast]): Order.Result =
    fast match
      case None => res
      case Some(f) =>
        val tails = mutable.LinkedHashSet.empty[LayoutNode]
        res.segments.foreach((t, _) => if !f.deleted(t) then tails += t)
        f.out.keysIterator.foreach(t => tails += t)
        val segs = Vector.newBuilder[(LayoutNode, LayoutNode)]
        val own  = Vector.newBuilder[Int]
        val ctb  = Vector.newBuilder[Vector[Order.WeightPart]]
        tails.foreach { t =>
          f.out.getOrElse(t, Vector.empty).foreach { e =>
            segs += ((e.tail, e.head)); own += e.owner; ctb += e.merged
          }
        }
        res.copy(
          order      = f.order,
          segments   = segs.result(),
          segOwner   = own.result(),
          nlist      = res.nlist.filterNot(f.deleted),
          segContrib = ctb.result(),
          // These two are for the segments of `res`. The new segments have the
          // order of ND_out and the weights in `segContrib`.
          outOrder        = Map.empty,
          fastWeightParts = Map.empty
        )

  private def run(g: RGraph): Fast =
    val res    = Order.order(g)
    val dedges = g.edges.filter(e => e.tail != e.head)
    val byId   = g.nodes.iterator.map(n => n.id -> n).toMap
    val labelV = Coord.labelVnodeWidths(g).keySet
    def portP(nodeId: String, port: Option[org.jpablo.graphexplorer.graphviz.dotlang.Port]): Option[(Double, Double)] =
      port.flatMap(p => byId.get(nodeId).map { n =>
        val (x, y, _) = PortAnchor.canonical(n, g, Some(p)); (x, y)
      })

    // ── the fast graph, as mincross left it ──────────────────────────────
    val out = mutable.HashMap.empty[LayoutNode, mutable.ArrayBuffer[FE]]
    val in  = mutable.HashMap.empty[LayoutNode, mutable.ArrayBuffer[FE]]
    def outL(n: LayoutNode) = out.getOrElseUpdate(n, mutable.ArrayBuffer.empty)
    def inL(n: LayoutNode)  = in.getOrElseUpdate(n, mutable.ArrayBuffer.empty)
    def fastEdge(e: FE): FE = { outL(e.tail) += e; inL(e.head) += e; e }
    val firstOwn       = mutable.HashMap.empty[Int, FE] // by the main edge of a chain
    val clusterSegment = EdgeMerge.clusterSegment(g)
    // ND_out of each tail. With clusters, several one-rank edges can share one
    // fast edge, and only its maker makes it here (539).
    val segsByTail = mutable.LinkedHashMap.empty[LayoutNode, mutable.ArrayBuffer[Int]]
    res.segments.indices.foreach { i =>
      val d = res.segOwner(i)
      if res.fastRepOf(d) == d then segsByTail.getOrElseUpdate(res.segments(i)._1, mutable.ArrayBuffer.empty) += i
    }
    val inListOrder = segsByTail.iterator.flatMap { (t, is) =>
      res.outOrder.get(t) match
        case None      => is.toVector
        case Some(ord) =>
          val at = ord.iterator.zipWithIndex.toMap
          is.toVector.sortBy(i => at.getOrElse(i, Int.MaxValue))
    }.toVector
    inListOrder.foreach { i =>
      val (t, h) = res.segments(i)
      val d  = res.segOwner(i)
      val re = dedges(d)
      // new_virtual_edge copies the port of an end that is an end of orig.
      def portAt(n: LayoutNode): Option[(Double, Double)] = n match
        case LayoutNode.Real(id) if id == re.tail => portP(re.tail, re.tailPort)
        case LayoutNode.Real(id) if id == re.head => portP(re.head, re.headPort)
        case _                                    => None
      val top    = math.min(res.rank(re.tail), res.rank(re.head))
      val atRank = t match
        case LayoutNode.Virtual(_, r) => r
        case _                        => top
      val parts = res.fastWeightParts.getOrElse(i, Vector(Order.WeightPart.Whole(i)))
      val fe = fastEdge(FE(t, h, d, portAt(t), portAt(h), parts, clusterSegment(d, atRank - top)))
      if atRank == top then firstOwn(d) = fe
    }
    val first: Map[Int, FE] =
      dedges.indices.iterator.filterNot(res.ignored).flatMap(d => firstOwn.get(res.chainOf(d)).map(d -> _)).toMap

    // fastgr.c zapinlist: the last element fills the hole.
    def zap(l: mutable.ArrayBuffer[FE], e: FE): Unit =
      val i = l.indexWhere(_ eq e)
      if i >= 0 then
        val last = l.length - 1
        l(i) = l(last)
        l.remove(last)
    def deleteFastEdge(e: FE): Unit = { zap(outL(e.tail), e); zap(inL(e.head), e) }
    def newVirtualEdge(u: LayoutNode, v: LayoutNode, orig: FE): FE =
      val tp = if u == orig.tail then orig.tp else if u == orig.head then orig.hp else None
      val hp = if v == orig.head then orig.hp else if v == orig.tail then orig.tp else None
      val f  = FE(u, v, orig.owner, tp, hp, orig.merged, orig = Some(orig))
      if orig.virt.isEmpty then orig.virt = Some(f)
      fastEdge(f)
    def mergeOneway(e: FE, rep: FE): Unit =
      rep.merged = rep.merged ++ e.merged
      e.virt = Some(rep)

    // ── the rank arrays (flat-label vnodes come later in gv: flat_edges) ──
    val ranks = mutable.TreeMap.empty[Int, mutable.ArrayBuffer[LayoutNode]]
    res.order.foreach { (r, ns) =>
      ranks(r) = mutable.ArrayBuffer.from(ns.filter { case _: LayoutNode.FlatLabel => false; case _ => true })
    }
    def rankN(r: Int): Int = ranks.get(r).fold(0)(_.length)
    val deleted = mutable.LinkedHashSet.empty[LayoutNode]
    val clusterRows = ClusterRows(g, res, ranks.view.mapValues(_.toVector).toMap)

    def rankOf(id: String): Int = res.rank.getOrElse(id, 0)
    // conc.c samedir: the two original edges point the same way, and no one of
    // them also draws its opposite edge (`ED_conc_opp_flag`, 538).
    def samedir(e: FE, f: FE): Boolean =
      val e0 = dedges(e.owner); val f0 = dedges(f.owner)
      !res.concOpp(e.owner) && !res.concOpp(f.owner) &&
        (rankOf(f0.tail) - rankOf(f0.head)) * (rankOf(e0.tail) - rankOf(e0.head)) > 0
    def portcmp(p0: Option[(Double, Double)], p1: Option[(Double, Double)]): Int =
      (p0, p1) match
        case (_, None)                  => if p0.isDefined then 1 else 0
        case (None, _)                  => -1
        case (Some((x0, y0)), Some((x1, y1))) =>
          if x0 < x1 then -1 else if x0 > x1 then 1
          else if y0 < y1 then -1 else if y0 > y1 then 1 else 0
    def isPlainVirtual(v: LayoutNode): Boolean = v match
      case _: LayoutNode.Virtual => !labelV(v.name)
      case _                     => false
    def downcandidate(v: LayoutNode): Boolean =
      isPlainVirtual(v) && inL(v).length == 1 && outL(v).length == 1
    def upcandidate(v: LayoutNode): Boolean = downcandidate(v)
    def bothdowncandidates(u: LayoutNode, v: LayoutNode): Boolean =
      downcandidate(v) && {
        val e = inL(u)(0); val f = inL(v)(0)
        e.tail == f.tail && samedir(e, f) && portcmp(e.tp, f.tp) == 0
      }
    def bothupcandidates(u: LayoutNode, v: LayoutNode): Boolean =
      upcandidate(v) && {
        val e = outL(u)(0); val f = outL(v)(0)
        e.head == f.head && samedir(e, f) && portcmp(e.hp, f.hp) == 0
      }

    // conc.c mergevirtual
    def mergevirtual(r: Int, lpos: Int, rpos: Int, down: Boolean): Unit =
      val row  = ranks(r)
      val left = row(lpos)
      var i = lpos + 1
      while i <= rpos do
        val right = row(i)
        if down then
          while outL(right).nonEmpty do
            val e = outL(right)(0)
            val f = outL(left).find(_.head == e.head).getOrElse(newVirtualEdge(left, e.head, e))
            while inL(right).nonEmpty do
              val e0 = inL(right)(0)
              mergeOneway(e0, f)
              deleteFastEdge(e0)
            deleteFastEdge(e)
        else
          while inL(right).nonEmpty do
            val e = inL(right)(0)
            val f = inL(left).find(_.tail == e.tail).getOrElse(newVirtualEdge(e.tail, left, e))
            while outL(right).nonEmpty do
              val e0 = outL(right)(0)
              mergeOneway(e0, f)
              deleteFastEdge(e0)
            deleteFastEdge(e)
        deleted += right
        i += 1
      row.remove(lpos + 1, rpos - lpos)
      clusterRows.shrink(r, row.toVector)

    val minRank = if ranks.isEmpty then 0 else ranks.firstKey
    val maxRank = if ranks.isEmpty then 0 else ranks.lastKey
    if maxRank - minRank > 1 then
      // the downward pass: r is a candidate rank
      var r = 1
      while rankN(r + 1) > 0 do
        var leftpos = 0
        while leftpos < rankN(r) do
          val left = ranks(r)(leftpos)
          if downcandidate(left) then
            var rightpos = leftpos + 1
            while rightpos < rankN(r) && bothdowncandidates(left, ranks(r)(rightpos)) do rightpos += 1
            if rightpos - leftpos > 1 then mergevirtual(r, leftpos, rightpos - 1, down = true)
          leftpos += 1
        r += 1
      // the corresponding upward pass
      while r > 0 do
        var leftpos = 0
        while leftpos < rankN(r) do
          val left = ranks(r)(leftpos)
          if upcandidate(left) then
            var rightpos = leftpos + 1
            while rightpos < rankN(r) && bothupcandidates(left, ranks(r)(rightpos)) do rightpos += 1
            if rightpos - leftpos > 1 then mergevirtual(r, leftpos, rightpos - 1, down = false)
          leftpos += 1
        r -= 1
      clusterRows.rebuild(first.get, n => outL(n).headOption, n => inL(n).headOption)

    // gv runs flat_edges after dot_concentrate. Thus the nodes of the merged
    // ranks give the bounds of each label node (547).
    val order =
      if res.flatLabels.isEmpty then res.order.view.mapValues(_.filterNot(deleted)).toMap
      else
        val bare = res.order.view.mapValues(_.filter {
          case _: LayoutNode.FlatLabel => false
          case n                       => !deleted(n)
        }).toMap
        Order.flatLabelSlots(g, bare, res.nlist.filterNot(deleted), dedges, n => outL(n).iterator.map(_.head).toVector)._1
    // rec_reset_vlists, when flat_edges made label nodes. is_a_vnode_of_an_edge_of
    // takes only a virtual node with one way in and one way out.
    if res.flatLabels.nonEmpty then
      clusterRows.reset(order, n => if inL(n).length == 1 && outL(n).length == 1 then outL(n).headOption else None)
    Fast(order,
      out.iterator.filterNot((n, _) => deleted(n)).map((n, l) => n -> l.toVector).toMap,
      in.iterator.filterNot((n, _) => deleted(n)).map((n, l) => n -> l.toVector).toMap,
      deleted.toSet, first, clusterRows.slices(deleted), lowClusters(g, dedges, res, first, n => outL(n).headOption))

  /** `mark_lowclusters` (cluster.c:410): the cluster of each virtual node. It
    * runs before the merge, and again before the splines. The second time it
    * goes from the first segment of each edge down `ND_out`. Thus it does not
    * come to each node that the merge removed, and such a node keeps its
    * cluster. cl_bound reads these clusters (541). */
  private def lowClusters(
      g: RGraph, dedges: Vector[org.jpablo.graphexplorer.graphviz.model.REdge], res: Order.Result,
      first: Map[Int, FE], down: LayoutNode => Option[FE]
  ): Map[LayoutNode, Int] =
    val clusters = Cluster.clusters(g)
    if clusters.isEmpty then Map.empty
    else
      // The clusters in the order of the recursion: each one after its children.
      def after(ci: Int): Vector[Int] = Cluster.childrenOf(g, ci).flatMap(after) :+ ci
      val inside = Cluster.childrenOf(g, -1).flatMap(after).map(ci => ci -> clusters(ci).nodeIds.toSet)
      def holding(d: Int): Option[Int] =
        inside.collectFirst { case (ci, ids) if ids(dedges(d).tail) && ids(dedges(d).head) => ci }
      val clustOf = mutable.HashMap.empty[LayoutNode, Int]
      res.segments.indices.foreach { i =>
        val (_, h) = res.segments(i)
        if !h.isInstanceOf[LayoutNode.Real] then holding(res.segOwner(i)).foreach(clustOf(h) = _)
      }
      def walk(d: Int): Iterator[LayoutNode] =
        Iterator.unfold(first.get(d))(_.collect { case e if !e.head.isInstanceOf[LayoutNode.Real] => (e.head, down(e.head)) })
      dedges.indices.foreach(d => walk(d).foreach(clustOf.remove))
      val marked = mutable.HashSet.empty[LayoutNode]
      inside.foreach { (ci, ids) =>
        dedges.indices.foreach { d =>
          if ids(dedges(d).tail) && ids(dedges(d).head) then
            walk(d).foreach(n => if marked.add(n) then clustOf(n) = ci)
        }
      }
      clustOf.toMap

  /** The part of `GD_rank(cluster)` that `dot_concentrate` and `flat_edges`
    * change. It has an owner ([[run]]), which tells it each merge.
    *
    * @param rows the rows of the root before the merge, without the label
    *             nodes of flat edges */
  private final class ClusterRows(g: RGraph, res: Order.Result, rows: Map[Int, Vector[LayoutNode]]):
    private val clusters = Cluster.clusters(g)
    private val inside   = clusters.map(_.nodeIds.toSet)
    private val dedges   = g.edges.filter(e => e.tail != e.head)
    private val row      = mutable.HashMap.from(rows.view.mapValues(_.map(Option(_))))
    // ND_order. A removed node keeps its last position.
    private val orderOf  = mutable.HashMap.from(rows.valuesIterator.flatMap(_.zipWithIndex))
    private val spans    = mutable.HashMap.empty[(Int, Int), (Int, Int)] // (from, size)

    private def holdsEdge(ci: Int, d: Int): Boolean = inside(ci)(dedges(d).tail) && inside(ci)(dedges(d).head)

    /** rec_reset_vlists: from the first node of the cluster to the last one. */
    private def span(ids: Vector[LayoutNode], ci: Int, ownerOf: LayoutNode => Option[Int], lead: Option[Int]): Option[(Int, Int)] =
      def isInside(n: LayoutNode): Boolean = n match
        case LayoutNode.Real(id)   => inside(ci)(id)
        case _: LayoutNode.Virtual => ownerOf(n).exists(holdsEdge(ci, _))
        case _                     => false
      val at = lead.toVector ++ ids.indices.filter(i => isInside(ids(i)))
      Option.when(at.nonEmpty)((at.min, at.max - at.min + 1))

    for
      ci <- clusters.indices
      r  <- clusters(ci).minRank to clusters(ci).maxRank
    do
      span(rows.getOrElse(r, Vector.empty), ci, { case LayoutNode.Virtual(d, _) => Some(d); case _ => None }, None)
        .foreach(spans((ci, r)) = _)

    /** mergevirtual took nodes out of the row r: the nodes after them move to
      * the left, then there is a NULL. The array keeps the rest. */
    def shrink(r: Int, live: Vector[LayoutNode]): Unit =
      row(r) = live.map(Option(_)) ++ (None +: row(r).drop(live.length + 1))
      live.iterator.zipWithIndex.foreach((n, i) => orderOf(n) = i)

    /** rebuild_vlists (conc.c:125) for each cluster. It stops at the first rank
      * without a leader, and then the other ranks and clusters keep the old
      * position and size (540). That rank can have only an edge that goes up, or
      * a removed node. */
    def rebuild(first: Int => Option[FE], down: LayoutNode => Option[FE], up: LayoutNode => Option[FE]): Unit =
      def one(ci: Int): Boolean =
        val leads = mutable.HashMap.empty[Int, LayoutNode]
        def infuse(n: LayoutNode): Unit =
          val r = rankOf(n)
          if leads.get(r).forall(l => orderOf(l) > orderOf(n)) then leads(r) = n
        clusters(ci).nodeIds.foreach(id => infuse(LayoutNode.Real(id)))
        dedges.indices.filter(holdsEdge(ci, _)).foreach { d =>
          val end = res.rank(dedges(d).head)
          var rep = first(d).map(_.lastVirt)
          while rep.exists(e => rankOf(e.head) < end) do
            rep.foreach(e => infuse(e.head))
            rep = rep.flatMap(e => down(e.head))
        }
        (clusters(ci).minRank to clusters(ci).maxRank).forall { r =>
          leads.get(r).filter(l => row(r).lift(orderOf(l)).flatten.contains(l)).exists { lead =>
            val from = orderOf(lead)
            var last = -1
            var i    = 0
            val old  = spans.get((ci, r)).fold(0)(_._2)
            while i < old do
              row(r).lift(from + i).flatten match
                case None => i = old
                case Some(LayoutNode.Real(id)) =>
                  if inside(ci)(id) then { last = i; i += 1 } else i = old
                case Some(n) =>
                  if up(n).exists(e => holdsEdge(ci, e.owner)) then last = i
                  i += 1
            spans((ci, r)) = (from, last + 1)
            true
          }
        } && Cluster.childrenOf(g, ci).forall(one)
      Cluster.childrenOf(g, -1).forall(one): Unit

    /** flat_edges put label nodes into the rows: `order` is the new order. The
      * first node of each slice leads to the new slice. */
    def reset(order: Map[Int, Vector[LayoutNode]], onlyWay: LayoutNode => Option[FE]): Unit =
      spans.keysIterator.toVector.foreach { (ci, r) =>
        val ids  = order.getOrElse(r, Vector.empty)
        val lead = row(r).lift(spans((ci, r))._1).flatten.map(ids.indexOf(_)).filter(_ >= 0)
        if lead.isDefined then span(ids, ci, onlyWay(_).map(_.owner), lead).foreach(spans((ci, r)) = _)
      }
      order.foreach((r, ids) => row(r) = ids.map(Option(_)))

    private def rankOf(n: LayoutNode): Int = n match
      case LayoutNode.Virtual(_, r) => r
      case _                        => res.rank.getOrElse(n.name, 0)

    def slices(removed: collection.Set[LayoutNode]): Map[(Int, Int), Slice] =
      val rows = row.iterator.map((r, ns) => r -> ns.map(_.filterNot(removed))).toMap
      spans.iterator.map { case ((ci, r), (from, size)) => (ci, r) -> Slice(rows.getOrElse(r, Vector.empty), from, size) }.toMap
