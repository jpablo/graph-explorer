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
    * (None when the port is not defined). `contrib` holds the indices of the
    * segments of [[Order.Result.segments]] whose `ED_weight` this edge
    * carries: `new_virtual_edge` copies the weight and `merge_oneway` adds
    * the weight of the merged edge. `clusterEdge` is true for the type
    * CLUSTER_EDGE ([[EdgeMerge.clusterSegment]]). */
  final class FE(val tail: LayoutNode, val head: LayoutNode, val owner: Int,
                 val tp: Option[(Double, Double)], val hp: Option[(Double, Double)],
                 val contrib: Vector[Int], val clusterEdge: Boolean = false):
    var merged: Vector[Int] = contrib
    /** `ED_to_virt`: the edge that replaced this one. */
    var virt: Option[FE] = None
    override def toString: String = s"FE(${tail.name}->${head.name}, owner=$owner, w=$merged)"

  /** The fast graph after the merge: the rank arrays, `ND_out`/`ND_in` in
    * list order, and the virtual nodes that `delete_fast_node` removed.
    * `first` is `ED_to_virt` of each dedge with a chain: the first segment
    * that class2 made. The merge can have removed it. */
  final case class Fast(
      order:   Map[Int, Vector[LayoutNode]],
      out:     Map[LayoutNode, Vector[FE]],
      in:      Map[LayoutNode, Vector[FE]],
      deleted: Set[LayoutNode],
      first:   Map[Int, FE]
  )

  def enabled(g: RGraph): Boolean = NodeSize.mapBool(g.rootAttrs.get("concentrate"))

  /** The opposite edge of `g.edges(ix)` when class2 gave it
    * `ED_conc_opp_flag` (arrows.c:241 `agfindedge(g, head, tail)`). */
  def opposite(g: RGraph, ix: Int): Option[org.jpablo.graphexplorer.graphviz.model.REdge] =
    val e = g.edges(ix)
    if !enabled(g) || e.tail == e.head then None
    else
      val d = g.edges.iterator.take(ix).count(f => f.tail != f.head)
      if Order.order(g).concOpp(d) then g.edges.find(f => f.tail == e.head && f.head == e.tail)
      else None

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
        val ctb  = Vector.newBuilder[Vector[Int]]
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
          segContrib = ctb.result()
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

    // ── the fast graph, in the order class2 built it ─────────────────────
    val out = mutable.HashMap.empty[LayoutNode, mutable.ArrayBuffer[FE]]
    val in  = mutable.HashMap.empty[LayoutNode, mutable.ArrayBuffer[FE]]
    def outL(n: LayoutNode) = out.getOrElseUpdate(n, mutable.ArrayBuffer.empty)
    def inL(n: LayoutNode)  = in.getOrElseUpdate(n, mutable.ArrayBuffer.empty)
    def fastEdge(e: FE): FE = { outL(e.tail) += e; inL(e.head) += e; e }
    val first          = mutable.HashMap.empty[Int, FE]
    val clusterSegment = EdgeMerge.clusterSegment(g)
    res.segments.indices.foreach { i =>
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
      val fe = fastEdge(FE(t, h, d, portAt(t), portAt(h), Vector(i), clusterSegment(d, atRank - top)))
      if atRank == top then first(d) = fe
    }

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
      val f  = FE(u, v, orig.owner, tp, hp, orig.merged)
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

    def rankOf(id: String): Int = res.rank.getOrElse(id, 0)
    // conc.c samedir: the two original edges point the same way.
    def samedir(e: FE, f: FE): Boolean =
      val e0 = dedges(e.owner); val f0 = dedges(f.owner)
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

    val order = res.order.view.mapValues(_.filterNot(deleted)).toMap
    Fast(order,
      out.iterator.filterNot((n, _) => deleted(n)).map((n, l) => n -> l.toVector).toMap,
      in.iterator.filterNot((n, _) => deleted(n)).map((n, l) => n -> l.toVector).toMap,
      deleted.toSet, first.toMap)
