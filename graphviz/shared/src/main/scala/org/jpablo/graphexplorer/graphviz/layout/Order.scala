package org.jpablo.graphexplorer.graphviz.layout

import org.jpablo.graphexplorer.graphviz.model.{RGraph, REdge}
import scala.collection.mutable

/** Phase 2 of the `dot` pipeline: within-rank ordering / crossing
  * minimisation. Faithful transcription of `lib/dotgen/mincross.c` (gv 13.0.1):
  * long-edge virtual-node chains (`class2`), the `decompose`-order (`GD_nlist`)
  * BFS initial orders (`build_ranks` pass 0 = in-free seeds/out-edges, pass 1 =
  * out-free seeds/in-edges), the `mincross` pass-0/1/2 driver (`save_best`/
  * `restore_best`), the weighted-median `reorder`, and `transpose` adjacent-swap
  * refinement.
  *
  * **Clusters** (`dot_mincross` + `class2.c`/`cluster.c`): [[orderClustered]]
  * collapses each top-level cluster to a skeleton column so the top-level
  * mincross can't interleave clusters, orders each cluster's interior
  * recursively, then expands. Byte-exact for contiguity (94), multi-rank
  * clusters with free crossing edges (95) and nesting (96, 199, 203).
  *
  * **Flat edges** (`flat_breakcycles`/`flat_reorder`/`left2right`): the
  * graph without clusters runs them in [[runMincross]]. With clusters, the
  * root pass runs them on the root flat edges, each `mincross_clust` runs
  * them on its slice, and ReMincross reads the matrix of the root pass (see
  * [[orderClustered]]).
  *
  * Deferred (⬜, PORT.md §5.2): the **rank=min/sink** within-
  * rank mirror (81/84: `minmax_edges` reverses the pinned node's edges in
  * `ND_in`-LIFO order, which my working-graph adjacency doesn't reproduce —
  * closing it needs decoupling the build_ranks seed order from `segOwner`).
  */
object Order:

  /** Per-segment port view for port-aware mincross (mincross.c `VAL`,
    * `in_cross`/`out_cross` ties, `local_cross`): each end's CANONICAL-frame
    * port `p.x` plus the MC ordinal (`port.order`, shapes.c:2863). Default =
    * gv's undefined port: p=(0,0) → order = MC_SCALE/2 = 128. */
  final case class SegPorts(tailPX: Double, tailOrd: Int, headPX: Double, headOrd: Int) derives CanEqual
  object SegPorts:
    /** gv's ZEROED `port` struct — what an edge end with no port spec carries
      * into `VAL(node, port) = MC_SCALE*ND_order + port.order`. `.order` is 0
      * there; `MC_SCALE/2` (128) is what `compassPort` assigns to a port that
      * IS specified and resolves to the node centre (shapes.c:2863), which is
      * a different thing. Using 128 for both put every mid-chain segment
      * half a rank-slot off gv whenever it competed with a real port. */
    val default: SegPorts = SegPorts(0.0, 0, 0.0, 0)

  /** The data of one fast edge that mincross reads: ED_xpenalty and the ports.
    * Each fast edge has its own record, because two fast edges can join one
    * pair of nodes with different ports: parallel edges that class2 does not
    * merge, or a 2-cycle (443). The lists of SegData have the order of ND_out
    * or of ND_in, so the node lists and the data lists share one index. */
  private final case class SegData(xpen: Long, ports: SegPorts)

  /** One part of the ED_weight of a fast edge that several edges share.
    *  - `Whole`: the weight of the edge of segment `seg` and of the edges that
    *    class2 merged into it.
    *  - `MergedOnly`: only the weight of those merged edges. The edge of `seg`
    *    itself joined with ED_count + 1, which adds no weight (map_path). */
  enum WeightPart derives CanEqual:
    case Whole(seg: Int)
    case MergedOnly(seg: Int)

  private val MaxIter     = 24    // mincross.c
  private val MinQuit     = 8
  private val Convergence = 0.995

  final case class Result(
      rank:      Map[String, Int],
      /** rank index → left-to-right node ids (real + virtual chain). */
      order:     Map[Int, Vector[LayoutNode]],
      crossings: Long,
      /** unit-span layout edges incl. virtual chains: (tail, head). */
      segments:  Vector[(LayoutNode, LayoutNode)],
      /** per-segment originating directed-edge index (into `Rank.ranked`'s
        * `dedges`, == `g.edges` minus self-loops). Lets XCoord recover each
        * segment's port x-offset (`make_edge_pairs` `ED_*_port.p.x`). */
      segOwner:  Vector[Int],
      /** class2 multi-edge merge (class2.c:207): dedge idx → its class
        * REPRESENTATIVE (identity when unmerged). Merged-away dedges have no
        * chain of their own — the rep's chain carries the summed
        * `ED_weight`/`ED_xpenalty`; splines route the rep once and install
        * copies offset by `Multisep`. */
      mergedInto: Vector[Int],
      /** dedge indices of the labelled NON-adjacent FLAT edges that got a
        * label vnode, in `flat_node` CREATION order. `make_vn_slot` calls
        * `virtual_node` → `fast_node`, which PREPENDS, so `GD_nlist` — and
        * therefore `make_edge_pairs` — sees them at the head REVERSED. */
      flatLabels: Vector[Int],
      /** `GD_nlist` as `dot_position` sees it (the flat-label vnodes excluded —
        * they head the list and [[flatLabels]] carries them). `make_edge_pairs`
        * walks this, and the walk fixes the slack nodes' creation order and so
        * the aux network simplex's node indices. With clusters it is NOT the
        * decompose order: `merge_ranks` PREPENDS each expanded cluster's block. */
      nlist: Vector[LayoutNode],
      /** concentrate=true only ([[Concentrate.result]]): for each segment,
        * the parts of its `ED_weight` after `dot_concentrate`. The parts have
        * indices of the [[Order.order]] segments. Empty without concentrate:
        * then [[fastWeightParts]] has the weights. */
      segContrib: Vector[Vector[WeightPart]] = Vector.empty,
      /** concentrate=true only: the dedges that class2 marks IGNORED (a
        * multi-edge, or a back edge with an opposite forward edge). They
        * have no chain and no spline. */
      ignored: Set[Int] = Set.empty,
      /** concentrate=true only: the dedges with `ED_conc_opp_flag` (the
        * forward edge of an IGNORED back edge). They also draw the arrows of
        * the opposite edge (arrows.c arrow_flags). */
      concOpp: Set[Int] = Set.empty,
      /** With clusters only: for each real node, its out-segments (indices
        * into [[segments]]) in the order of `ND_out` when `dot_position`
        * runs. The cluster passes change that order (see
        * `orderClustered`), and `make_edge_pairs` walks it. */
      outOrder: Map[LayoutNode, Vector[Int]] = Map.empty,
      /** With clusters only, by dedge: the dedge that made the final fast
        * edge of a one-rank cluster edge (`map_path` merges the edges of one
        * pair of live ends into one fast edge, see `orderClustered`). The
        * dedge itself when its fast edge has no other edge. Empty means the
        * identity. Splines draw the edges of one fast edge as one bundle
        * (getmainedge), the maker first. */
      fastRep: Vector[Int] = Vector.empty,
      /** With clusters only, by segment: for the segment of the maker of a
        * fast edge with more than one edge, the parts of the ED_weight of
        * the fast edge (the maker, then each edge that joined it).
        * `make_edge_pairs` makes one slack pair for the fast edge. */
      fastWeightParts: Map[Int, Vector[WeightPart]] = Map.empty,
      /** With clusters or concentrate=true only: ND_flat_out of each real node
        * after mincross, in list order, with the ED_weight of each flat edge.
        * `flat_rev` in the mincross passes reverses and merges flat edges, and
        * the interclexp of a cluster adds a root flat edge for each flat edge
        * with an end outside the cluster (two opposite edges of such a pair
        * stay two edges). `make_LR_constraints` walks these lists. */
      flatOut: Map[LayoutNode, Vector[(LayoutNode, Double)]] = Map.empty,
      /** `ND_order` of each node on a rank that lost a node to `removeFill`
        * ([[without]]). `remove_from_rank` closes the gap in the rank array,
        * but `ND_order` keeps the old position, and the splines read it. On
        * each other rank, `ND_order` is the position in [[order]]. */
      orderBefore: Map[LayoutNode, Int] = Map.empty
  ) derives CanEqual:
    /** [[fastRep]] with the identity default. */
    def fastRepOf(d: Int): Int = if d >= 0 && d < fastRep.length then fastRep(d) else d
    /** The main edge of the chain that `ED_to_virt` gives for the regular
      * dedge d: the rep of its class2 multi-edge class, then the maker of the
      * fast edge of that rep (with clusters, `map_path` puts the one-rank edges
      * of one pair of live ends into one fast edge). */
    def chainOf(d: Int): Int = fastRepOf(mergedInto.lift(d).getOrElse(d))
    /** `removeFill` (dotinit.c:255): the result with no node of `gone`. Such a node has no edge. */
    private[layout] def without(gone: Set[LayoutNode]): Result =
      copy(
        rank  = rank.filterNot((id, _) => gone(LayoutNode.Real(id))),
        order = order.view.mapValues(_.filterNot(gone)).toMap,
        nlist = nlist.filterNot(gone),
        orderBefore = order.valuesIterator.filter(_.exists(gone))
          .flatMap(_.iterator.zipWithIndex.filterNot((n, _) => gone(n))).toMap
      )
    /** rank index → real-node ids (Strings), preserving left-to-right order. */
    def realOrder: Map[Int, Vector[String]] =
      order.view.mapValues(_.collect { case LayoutNode.Real(id) => id }).toMap

  /** `GD_nlist` as it stands when `dot_position` runs. `merge_ranks`
    * PREPENDS (`fast_node`) each expanded cluster's nodes in (rank asc,
    * within-rank asc) order, and `expand_cluster` runs clusters in
    * declaration order — so the head of the list is the LAST cluster's
    * block, itself reversed. Only `flat_edges` reads it. */
  private val orderMemo = GraphMemo[Result]()
  def order(g: RGraph): Result = orderMemo(g) {
    FillRanks.of(g) match
      case None         => orderImpl(g)
      case Some(filled) => order(filled.graph).without(filled.added)
  }
  private def orderImpl(g: RGraph): Result =
    val (rank0, dedges) = Rank.ranked(g)

    // ── class2: replace long edges with unit-span virtual-node chains ──────
    val rankOf = mutable.HashMap.from(
      rank0.iterator.map((s, r) => (LayoutNode.Real(s): LayoutNode) -> r)
    )
    val out    = mutable.LinkedHashMap.empty[LayoutNode, mutable.ArrayBuffer[LayoutNode]]
    val in     = mutable.LinkedHashMap.empty[LayoutNode, mutable.ArrayBuffer[LayoutNode]]
    def node(id: LayoutNode): Unit =
      out.getOrElseUpdate(id, mutable.ArrayBuffer.empty)
      in.getOrElseUpdate(id, mutable.ArrayBuffer.empty)
    g.nodes.foreach(n => node(LayoutNode.Real(n.id)))
    val segs   = mutable.ArrayBuffer.empty[(LayoutNode, LayoutNode)]
    val segOwn = mutable.ArrayBuffer.empty[Int]
    val segPts = mutable.ArrayBuffer.empty[SegPorts]
    var curOwner = -1
    def connect(t: LayoutNode, h: LayoutNode, ports: SegPorts): Unit =
      out(t) += h
      in(h) += t
      segs += ((t, h))
      segOwn += curOwner
      segPts += ports

    // gv iterates class2 per NODE (cgraph creation order), and each node's
    // out-edges in the cgraph edge-set order: (HEAD-node seq, edge seq) — NOT
    // edge-declaration order (edge.c `agedgeseqcmpf`: the out-half's key node
    // is the head). This decides ND_out append order and hence build_ranks'
    // BFS enqueue order — with pre-declared nodes (e.g. cluster members before
    // the edges, groups.dot) it differs from edge order and fixes the
    // left-right mirror. Reversed (acyclic) edges are iterated at their
    // ORIGINAL tail, sorted by their ORIGINAL head (class2 walks the cgraph
    // edges and swaps ends by rank), while the chain itself uses the working
    // (post-reversal) direction.
    val nodeSeq: Map[String, Int] = g.nodes.iterator.map(_.id).zipWithIndex.toMap
    val origEnds: Vector[(String, String)] =
      g.edges.filter(e => e.tail != e.head).map(e => (e.tail, e.head))
    val byOrigTail: Map[String, Vector[Int]] =
      dedges.indices.toVector.groupBy(i => origEnds(i)._1)
    // Canonical-frame ports per segment (mincross VAL / cross ties /
    // local_cross): a chain's FIRST segment carries the working tail's port,
    // the LAST the working head's; middles default. Reversed (acyclic)
    // dedges swap ends wholesale, so the working tail port = the ORIGINAL
    // head port (observed in gv: `node1->%0 px=40.80` for a reversed edge).
    val byIdN = g.nodes.iterator.map(n => n.id -> n).toMap
    val realEdges = g.edges.filter(e => e.tail != e.head)
    def canonOf(nodeId: String, port: Option[org.jpablo.graphexplorer.graphviz.dotlang.Port]): (Double, Int) =
      if port.isEmpty then (0.0, 0) // no port spec ⇒ gv's zeroed struct
      else byIdN.get(nodeId) match
        case Some(n) => val (px, _, ord) = PortAnchor.canonical(n, g, port); (px, ord)
        case None    => (0.0, 0)

    val flatReps = mutable.ArrayBuffer.empty[(LayoutNode, LayoutNode, Int)]
    def emit(idx: Int): Unit =
      val e    = dedges(idx)
      curOwner = idx
      val tail = LayoutNode.Real(e.tail)
      val head = LayoutNode.Real(e.head)
      val rt = rankOf(tail)
      val rh = rankOf(head)
      val re = realEdges(idx)
      val reversed = e.tail != re.tail
      val (wtPort, whPort) = if reversed then (re.headPort, re.tailPort) else (re.tailPort, re.headPort)
      lazy val (wtPX, wtOrd) = canonOf(e.tail, wtPort)
      lazy val (whPX, whOrd) = canonOf(e.head, whPort)
      if rh - rt <= 1 then
        if rh != rt then
          connect(tail, head, SegPorts(wtPX, wtOrd, whPX, whOrd))
        else
          // flat edge (class2.c:246 flat_edge): same-rank rep — feeds the
          // mincross flat machinery (flat_breakcycles/flat_reorder/left2right)
          flatReps += ((tail, head, idx))
      else
        var prev: LayoutNode = tail
        var r    = rt + 1
        while r < rh do
          val v = LayoutNode.Virtual(idx, r)
          node(v)
          rankOf(v) = r
          connect(prev, v, if r == rt + 1 then SegPorts(wtPX, wtOrd, 0.0, 0) else SegPorts.default)
          prev = v
          r += 1
        connect(prev, head, SegPorts(0.0, 0, whPX, whOrd))
    // class2 multi-edge merge (class2.c:207): CONSECUTIVE out-edges (in the
    // agfstout iteration) with the SAME original endpoints merge — flat
    // parallels via merge_oneway, inter-rank parallels via merge_chain when
    // both are unlabeled with equal ports (ED_weight/ED_xpenalty accumulate
    // on the rep's chain; the merged edge gets NO chain). `prev` stays the
    // rep after a merge, so a 3rd duplicate joins the same class.
    val mergedInto = Array.tabulate(dedges.length)(identity)
    def unlabeled(i: Int): Boolean =
      realEdges(i).attrs.get("label").forall(_.isEmpty)
    // ports_eq (position.c:1008) compares the points of the ports, not their
    // names. Thus a:s and b:s are equal only when the two nodes have the same
    // height.
    val portsOf = PortAnchor.edgePorts(g, realEdges)
    def portsEq(i: Int, j: Int): Boolean = portsOf(i).portsEq(portsOf(j))
    // concentrate=true (class2.c:216/271): an unlabelled multi-edge with
    // equal ports is IGNORED instead of merged. A back edge whose opposite
    // forward edge is unlabelled with equal ports is IGNORED too, and the
    // forward edge gets ED_conc_opp_flag. class2 makes the chain of each
    // opposite edge that it looks at (make_chain), so that chain comes
    // first in ND_out. Without concentrate, a multi-edge and a back edge
    // with such an opposite edge merge into its class (`mergedInto`).
    // An edge with an end in a child cluster of its graph goes to
    // `interclrep` before the two tests. Thus concentrate does not change
    // such an edge: it is never IGNORED, and its multi-edges merge (536, 537).
    val conc     = Concentrate.enabled(g)
    val clustOfN = Cluster.clustOf(g) // node name → innermost cluster
    val ignoredA = mutable.Set.empty[Int]
    val concOppA = mutable.Set.empty[Int]
    val emitted  = Array.fill(dedges.length)(false)
    def cgraphOut(id: String): Vector[Int] =
      byOrigTail.getOrElse(id, Vector.empty)
        .sortBy(i => (nodeSeq.getOrElse(origEnds(i)._2, Int.MaxValue), i))
    def rank0Of(id: String): Int = rankOf(LayoutNode.Real(id))
    /** The two ends are direct members of one graph. Any other edge has an end
      * in a child cluster of its graph (`is_cluster_edge`). */
    def sameGraph(i: Int): Boolean =
      clustOfN.get(origEnds(i)._1) == clustOfN.get(origEnds(i)._2)
    // ports_eq is not symmetric, and class2 calls it with the later edge first.
    // For a cluster edge, `mergeable(prev, e)` has the earlier edge first.
    def samePortsAsPrev(i: Int, prev: Int): Boolean =
      if sameGraph(i) then portsEq(i, prev) else portsEq(prev, i)
    g.nodes.foreach { n =>
      var prev = -1
      cgraphOut(n.id)
        .foreach { idx =>
          val flat = rankOf(LayoutNode.Real(dedges(idx).tail)) == rankOf(LayoutNode.Real(dedges(idx).head))
          if emitted(idx) then prev = idx // "already processed" (ED_to_virt)
          else if prev >= 0 && origEnds(idx) == origEnds(prev) &&
             (flat || (unlabeled(idx) && unlabeled(prev) && samePortsAsPrev(idx, prev))) then
            if conc && !flat && sameGraph(idx) then ignoredA += idx // IGNORED; prev unchanged
            else mergedInto(idx) = mergedInto(prev) // merge_oneway / merge_chain; prev unchanged
          else
            val (ot, oh) = origEnds(idx)
            var found = false
            // class2.c:256, a back edge: the opposite edges (agfstout of the
            // head) get their chain now, and the first one that is
            // unlabelled with equal ports takes the edge: concentrate makes
            // the edge IGNORED, else `merge_chain` merges it into that chain
            // (ED_count, ED_xpenalty and ED_weight add, incr_width on each
            // vnode). An edge with an end in a child cluster of its graph
            // goes to `interclrep` before this test, so it never merges here.
            if sameGraph(idx) && rank0Of(oh) < rank0Of(ot) then
              val it = cgraphOut(oh).iterator
              while !found && it.hasNext do
                val opp = it.next()
                if origEnds(opp)._2 == ot && !ignoredA(opp) then
                  // ED_to_virt(opp) == NULL: no chain, and not merged into one
                  if !emitted(opp) && mergedInto(opp) == opp then { emit(opp); emitted(opp) = true }
                  if unlabeled(idx) && unlabeled(opp) && portsEq(idx, opp) then
                    if conc then { ignoredA += idx; concOppA += opp }
                    else mergedInto(idx) = mergedInto(opp)
                    found = true
            if !found then
              emit(idx)
              emitted(idx) = true
              prev = idx
        }
    }

    // gv `build_ranks` iterates GD_nlist for its BFS seeds — the `decompose`
    // (decomp.c) DFS order over the class2 real+virtual graph: from declaration-
    // order real seeds. search_component walks FOUR lists per node — ND_out,
    // ND_in, ND_flat_out, ND_flat_in (in that pop order) — flat (same-rank)
    // edges carry the DFS across rank=same siblings (sdh: spiTTP_1_2's flat
    // chain pulls spiTTP_2_1/me_2 in before the next declared seed).
    val flatOutAdj = mutable.HashMap.empty[LayoutNode, mutable.ArrayBuffer[LayoutNode]]
    val flatInAdj  = mutable.HashMap.empty[LayoutNode, mutable.ArrayBuffer[LayoutNode]]
    flatReps.foreach { (t, h, _) =>
      flatOutAdj.getOrElseUpdate(t, mutable.ArrayBuffer.empty) += h
      flatInAdj.getOrElseUpdate(h, mutable.ArrayBuffer.empty) += t
    }
    val gdNlist: Vector[LayoutNode] =
      val done = mutable.Set.empty[LayoutNode]
      val res  = mutable.ArrayBuffer.empty[LayoutNode]
      val emptyAdj = mutable.ArrayBuffer.empty[LayoutNode]
      def visit(seed: LayoutNode): Unit =
        val stk = mutable.Stack(seed)
        while stk.nonEmpty do
          val n = stk.pop()
          if !done(n) then
            done += n; res += n
            flatInAdj.getOrElse(n, emptyAdj).reverseIterator.foreach(w => if !done(w) then stk.push(w))
            flatOutAdj.getOrElse(n, emptyAdj).reverseIterator.foreach(w => if !done(w) then stk.push(w))
            in(n).reverseIterator.foreach(w => if !done(w) then stk.push(w))
            out(n).reverseIterator.foreach(w => if !done(w) then stk.push(w))
      g.nodes.foreach { nn => val s: LayoutNode = LayoutNode.Real(nn.id); if !done(s) then visit(s) }
      (g.nodes.map(n => LayoutNode.Real(n.id): LayoutNode) ++
        rankOf.keysIterator.collect { case v: LayoutNode.Virtual => v }
          .toVector.sortBy(v => (v.edgeIdx, v.rank)))
        .foreach(n => if !done(n) then { done += n; res += n }) // stable append for unreached
      res.toVector

    // merged-class sizes → per-segment ED_xpenalty (merge_chain sums the
    // members' xpenalty=1 on every rep segment).
    // dot_init_edge: a same-group edge has xpenalty CL_CROSS, and a
    // constraint=false edge has xpenalty 0.
    val classSize = Array.fill(dedges.length)(0L)
    mergedInto.indices.foreach(m => classSize(mergedInto(m)) += Rank.initXpenalty(realEdges(m), g))
    val segData: Vector[SegData] =
      segOwn.iterator.zip(segPts).map((o, p) => SegData(classSize(o), p)).toVector

    // flat rep weight = Σ member `weight` attrs (merge_oneway accumulates
    // ED_weight on the rep) — only zero/non-zero gates `constraining`.
    val flatPairs: Vector[(LayoutNode, LayoutNode, Double)] =
      flatReps.iterator.map { (t, h, rep) =>
        val w = mergedInto.indices.iterator.filter(mergedInto(_) == rep)
          .map(j => realEdges(j).attrs.get("weight").flatMap(_.toDoubleOption).getOrElse(1.0) *
            Rank.initWeightFactor(realEdges(j), g)).sum
        (t, h, w)
      }.toVector

    val flip = Rank.flip(g)
    val (order, cross, posNlist, outOrder, fastInfo, flatOutF) =
      if Cluster.clusters(g).isEmpty then
        // ND_has_port: any edge (incl. self-loops) naming a port on the node.
        val ported: Set[LayoutNode] =
          g.edges.iterator.flatMap { e =>
            (if e.tailPort.isDefined then Iterator(LayoutNode.Real(e.tail): LayoutNode) else Iterator.empty) ++
              (if e.headPort.isDefined then Iterator(LayoutNode.Real(e.head): LayoutNode) else Iterator.empty)
          }.toSet
        // `connect` appends to the lists of a node in the order of `segs`.
        val outD = segs.indices.groupMap(i => segs(i)._1)(segData)
        val inD  = segs.indices.groupMap(i => segs(i)._2)(segData)
        // Without clusters, only the order of the splines of concentrate=true
        // reads the flat lists.
        val sink = Option.when(conc && flatPairs.nonEmpty)(FlatSink[LayoutNode]())
        val (o, c) = runMincross(out, in, outD, inD, rankOf, gdNlist, flip,
          hasPort  = ported.contains,
          flatPairs = flatPairs, flatSink = sink)
        val flatLists = sink.fold(Map.empty[LayoutNode, Vector[(LayoutNode, Double)]])(s =>
          s.out.iterator.map((n, hs) => n -> hs.iterator.map(h => (h, s.wt.getOrElse((n, h), 0.0))).toVector).toMap)
        // no clusters ⇒ no merge_ranks ⇒ GD_nlist is still the decompose order
        (o, c, gdNlist, Map.empty[LayoutNode, Vector[Int]], (Vector.empty[Int], Map.empty[Int, Vector[WeightPart]]),
          flatLists)
      else
        val portedC: Set[LayoutNode] =
          g.edges.iterator.flatMap { e =>
            (if e.tailPort.isDefined then Iterator(LayoutNode.Real(e.tail): LayoutNode) else Iterator.empty) ++
              (if e.headPort.isDefined then Iterator(LayoutNode.Real(e.head): LayoutNode) else Iterator.empty)
          }.toSet
        orderClustered(g, out, in, rankOf, flip, segs.toVector, segOwn.toVector,
          segData, portsOf, portedC.contains, flatPairs)
    val (order2, flatCreation) =
      flatLabelSlots(g, order, posNlist, g.edges.filter(e => e.tail != e.head),
        n => out.getOrElse(n, Seq.empty).toSeq)
    Result(rank0, order2, cross, segs.toVector, segOwn.toVector, mergedInto.toVector,
      flatCreation, posNlist, ignored = ignoredA.toSet, concOpp = concOppA.toSet,
      outOrder = outOrder, fastRep = fastInfo._1, fastWeightParts = fastInfo._2, flatOut = flatOutF)

  /** `flat_edges` + `flat_node` (flat.c), the step `dot_position` runs after
    * `set_ycoords` and before `create_aux_edges`.
    *
    * A labelled flat (same-rank) edge whose endpoints are ADJACENT is handled
    * by widening the pair's separation (`ED_dist`, see [[XCoord]]). A labelled
    * flat edge whose endpoints are NOT adjacent instead gets a real slot: a
    * virtual node carrying the label is spliced into rank `rank(tail) - 1` at
    * the index `flat_limits` picks, and everything to its right shifts over.
    * That vnode is a full participant in the LR chain, so omitting it loses
    * the label's width from the rank — 108pt on 191's widest rank.
    *
    * "Adjacent" is gv's notion, not ours: `checkFlatAdjacent` scans the slots
    * BETWEEN the endpoints and stops only at a NORMAL node or a LABELLED
    * virtual. Plain chain vnodes are transparent, so two real nodes with three
    * chain vnodes between them still count as adjacent. */
  private[layout] def flatLabelSlots(
      g:      RGraph,
      order:  Map[Int, Vector[LayoutNode]],
      /** `GD_nlist` at `dot_position` time — the walk order of `flat_edges`,
        * and thus the order competing flat labels claim their slots. */
      nlist:  Vector[LayoutNode],
      dedges: Vector[REdge],
      outOf:  LayoutNode => Seq[LayoutNode]
  ): (Map[Int, Vector[LayoutNode]], Vector[Int]) =
    // Candidate edges: flat (same rank), non-self, labelled.
    val pos: Map[LayoutNode, (Int, Int)] =
      order.iterator.flatMap((r, ids) => ids.zipWithIndex.map((n, p) => n -> (r, p))).toMap
    val labelled = Coord.labelVnodeWidths(g).keySet // chain LABEL vnodes, by name
    val cand = dedges.indices.filter { i =>
      val e = dedges(i)
      e.tail != e.head && e.attrs.get("label").exists(_.nonEmpty) && {
        (pos.get(LayoutNode.Real(e.tail)), pos.get(LayoutNode.Real(e.head))) match
          case (Some((rt, _)), Some((rh, _))) => rt == rh
          case _                              => false
      }
    }
    if cand.isEmpty then return (order, Vector.empty)

    val ranks   = mutable.Map.from(order.view.mapValues(_.toBuffer))
    val created = mutable.ArrayBuffer.empty[Int]
    def ordOf(n: LayoutNode): Int = ranks(pos(n)._1).indexOf(n)

    /** `checkFlatAdjacent` (flat.c:208): only a NORMAL node or a LABELLED
      * virtual blocks; plain chain vnodes are see-through. */
    def adjacent(e: REdge): Boolean =
      val t   = LayoutNode.Real(e.tail); val h = LayoutNode.Real(e.head)
      val row = ranks(pos(t)._1)
      val (lo, hi) = { val a = row.indexOf(t); val b = row.indexOf(h); (math.min(a, b), math.max(a, b)) }
      !(lo + 1 until hi).exists { i =>
        row(i) match
          case _: LayoutNode.Real     => true
          case v: LayoutNode.Virtual  => labelled(v.name)
          case _: LayoutNode.FlatLabel => true // a placed flat label IS labelled
          case _                      => false
      }

    // ── flat_limits (flat.c:101) ──────────────────────────────────────────
    // Four bounds over rank r-1: hard/soft left/right. Each VIRTUAL slot
    // votes: a FLAT-label vnode (no in-edges, two out-edges) by where its own
    // endpoints sit; a forward chain vnode by which side its heads are on.
    val HLB = 0; val HRB = 1; val SLB = 2; val SRB = 3
    def flatLimits(rPrev: Int, lpos: Int, rpos: Int): Int =
      val row = ranks.getOrElse(rPrev, mutable.Buffer.empty[LayoutNode])
      val b   = Array(-1, row.length, -1, row.length)
      def setbounds(v: LayoutNode, ord: Int): Unit = v match
        case f: LayoutNode.FlatLabel =>
          // ND_in.size == 0 ⇒ the two out-edges point at the flat endpoints
          val fe = dedges(f.dedgeIdx)
          val (l0, r0) =
            val a = ordOf(LayoutNode.Real(fe.tail)); val c = ordOf(LayoutNode.Real(fe.head))
            (math.min(a, c), math.max(a, c))
          if r0 <= lpos then { b(SLB) = ord; b(HLB) = ord }
          else if l0 >= rpos then { b(SRB) = ord; b(HRB) = ord }
          else if l0 < lpos && r0 > rpos then () // spans this one: ignore
          else
            if l0 < lpos || (l0 == lpos && r0 < rpos) then b(SLB) = ord
            if r0 > rpos || (r0 == rpos && l0 > lpos) then b(SRB) = ord
        case v: LayoutNode.Virtual =>
          var onleft = false; var onright = false
          outOf(v).foreach { hd =>
            val o = pos.get(hd).map(_._2).getOrElse(-1)
            if o <= lpos then onleft = true else if o >= rpos then onright = true
          }
          if onleft && !onright then b(HLB) = ord + 1
          if onright && !onleft then b(HRB) = ord - 1
        case _ => ()
      var lnode = 0
      var rnode = row.length - 1
      while lnode <= rnode do
        setbounds(row(lnode), lnode)
        if lnode != rnode then setbounds(row(rnode), rnode)
        lnode += 1; rnode -= 1
        if b(HRB) - b(HLB) <= 1 then { lnode = rnode + 1 }
      if b(HLB) <= b(HRB) then (b(HLB) + b(HRB) + 1) / 2
      else (b(SLB) + b(SRB) + 1) / 2

    // gv walks GD_nlist and, per node, that node's ND_flat_out list (class2
    // emit order: out-edges by (head node seq, decl index)).
    val nodeSeq = g.nodes.iterator.map(_.id).zipWithIndex.toMap
    val byTail  = cand.groupBy(i => dedges(i).tail)
    nlist.foreach { ln =>
      val nid = ln match { case LayoutNode.Real(id) => id; case _ => "" }
      byTail.getOrElse(nid, Vector.empty[Int])
        .sortBy(i => (nodeSeq.getOrElse(dedges(i).head, Int.MaxValue), i))
        .foreach { i =>
          val e = dedges(i)
          if !adjacent(e) then
            val r     = pos(LayoutNode.Real(e.tail))._1
            val lpos  = math.min(ordOf(LayoutNode.Real(e.tail)), ordOf(LayoutNode.Real(e.head)))
            val rpos  = math.max(ordOf(LayoutNode.Real(e.tail)), ordOf(LayoutNode.Real(e.head)))
            val place = flatLimits(r - 1, lpos, rpos)
            val row   = ranks.getOrElseUpdate(r - 1, mutable.Buffer.empty[LayoutNode])
            row.insert(math.max(0, math.min(place, row.length)), LayoutNode.FlatLabel(i))
            created += i
        }
    }
    if created.nonEmpty then
      checkLabelOrder(ranks, i => (ordOf(LayoutNode.Real(dedges(i).tail)), ordOf(LayoutNode.Real(dedges(i).head))))
    (ranks.view.mapValues(_.toVector).toMap, created.toVector)

  /** `checkLabelOrder` and `fixLabelOrder` (mincross.c:342, 283). `flat_edges`
    * calls them after it makes the label nodes.
    *
    * XCoord puts a label node between the two ends of its flat edge. When the
    * ends of edge A are all at the left of the ends of edge B, the label of A
    * must also be at the left of the label of B. Otherwise the constraints of
    * the x solve make a cycle. Then the nodes of the rank overlap, and the
    * `splines=ortho` router stops. For each group of labels with such an order,
    * this step sorts the labels into the slots of the group.
    *
    * One difference from gv: `isBackedge` (mincross.c) has the wrong sign, so
    * gv skips a group in which EACH pair of labels is in the wrong order. gv
    * then reports "trouble in init_rank", and its nodes overlap. This step sorts
    * that group too. It skips the group, as gv does, when the only wrong pairs
    * share an end node: gv then leaves one constraint out and makes no cycle.
    *
    * @param endsOf the two ND_order values of the ends of the flat edge `i`. */
  private def checkLabelOrder(ranks: mutable.Map[Int, mutable.Buffer[LayoutNode]], endsOf: Int => (Int, Int)): Unit =
    /** One node of the graph `lg`: a label, its slot, and the span of its ends. */
    final case class Label(node: LayoutNode, slot: Int, lo: Int, hi: Int)
    ranks.valuesIterator.foreach { row =>
      val labels = row.iterator.zipWithIndex.collect { case (n @ LayoutNode.FlatLabel(i), slot) =>
        val (a, b) = endsOf(i)
        Label(n, slot, math.min(a, b), math.max(a, b))
      }.toVector
      // before(a)(b): the label a must be at the left of the label b. For the
      // pair (i, k) with i < k, gv tests the wrong order first.
      val K = labels.length
      val before = Array.fill(K)(mutable.BitSet.empty)
      for i <- 0 until K; k <- i + 1 until K do
        if labels(k).hi <= labels(i).lo then before(k) += i
        else if labels(i).hi <= labels(k).lo then before(i) += k
      // getComp: the groups of labels that have an order.
      val group = Array.fill(K)(-1)
      (0 until K).foreach { seed =>
        if group(seed) < 0 then
          val todo = mutable.Stack(seed)
          group(seed) = seed
          while todo.nonEmpty do
            val a = todo.pop()
            (0 until K).foreach { b =>
              if group(b) < 0 && (before(a)(b) || before(b)(a)) then { group(b) = seed; todo.push(b) }
            }
      }
      (0 until K).groupBy(group(_)).valuesIterator.foreach { members =>
        val inOrder = members.exists(a => before(a).exists(_ > a))
        val crossed = members.exists(a => before(a).exists(b => b < a && labels(a).hi < labels(b).lo))
        if inOrder || crossed then
          // topsort: take the first label, in slot order, with no label before it.
          // `waits` counts the labels that are still before a label.
          val slots = members.map(labels(_).slot).sorted
          val left  = mutable.ArrayBuffer.from(members.sorted)
          val waits = Array.fill(K)(0)
          members.foreach(a => before(a).foreach(b => waits(b) += 1))
          slots.foreach { slot =>
            // `before` has no cycle: each step goes to a span that is more to the right.
            val a = left.remove(left.indexWhere(waits(_) == 0))
            before(a).foreach(b => waits(b) -= 1)
            row(slot) = labels(a).node
          }
      }
    }

  /** Local collapsed-graph node: either a free (root-level) layout node passed
    * through, or a cluster **skeleton** rankleader `Sk(cluster, rank)` standing
    * in for the whole cluster column (gv `build_skeleton`). */
  private enum CNode derives CanEqual:
    case Nd(n: LayoutNode)
    case Sk(clust: Int, rank: Int)
    // The same hash cache as in LayoutNode: the value is the synthesized
    // case-class hash, kept after the first call. 0 means "not computed".
    private var cachedHash: Int = 0
    override def hashCode: Int =
      if cachedHash == 0 then cachedHash = scala.runtime.ScalaRunTime._hashCode(this)
      cachedHash
    /** The last live record that `adjOf` found for this object, or null.
      * Only a cache: equality and the hash do not read it. */
    var rec: CAdj = null
    /** The cluster of an `Nd` (see `clustOfC`), or -3 when not known yet.
      * Only a cache, like `rec`. */
    var ndClust: Int = -3
    /** `hasPort` of an `Nd` as 1 or 0, or -1 when not known yet. */
    var ndPorted: Int = -1

  /** `decompose`-order (decomp.c) over a class2 graph: DFS from declaration-
    * order real `seeds` following in- then out-edges, then a stable append of
    * any unreached nodes (`others`). Shared by the cluster collapse + interiors
    * (the flat graph keeps its own inline copy so its bytes never move). */
  private def decomposeOrder[N](
      seeds: Vector[N], others: Vector[N],
      out: collection.Map[N, mutable.ArrayBuffer[N]],
      in:  collection.Map[N, mutable.ArrayBuffer[N]],
      /** ND_flat_out / ND_flat_in. `search_component` walks them after
        * ND_out and ND_in (the pop order is out, in, flat out, flat in). */
      flatOut: collection.Map[N, mutable.ArrayBuffer[N]] = collection.Map.empty[N, mutable.ArrayBuffer[N]],
      flatIn:  collection.Map[N, mutable.ArrayBuffer[N]] = collection.Map.empty[N, mutable.ArrayBuffer[N]]
  )(using CanEqual[N, N]): Vector[N] =
    val done = mutable.Set.empty[N]
    val res  = mutable.ArrayBuffer.empty[N]
    val none = mutable.ArrayBuffer.empty[N]
    def visit(seed: N): Unit =
      val stk = mutable.Stack(seed)
      while stk.nonEmpty do
        val n = stk.pop()
        if !done(n) then
          done += n; res += n
          flatIn.getOrElse(n, none).reverseIterator.foreach(w => if !done(w) then stk.push(w))
          flatOut.getOrElse(n, none).reverseIterator.foreach(w => if !done(w) then stk.push(w))
          in(n).reverseIterator.foreach(w => if !done(w) then stk.push(w))
          out(n).reverseIterator.foreach(w => if !done(w) then stk.push(w))
    seeds.foreach(s => if !done(s) then visit(s))
    (seeds ++ others).foreach(n => if !done(n) then { done += n; res += n })
    res.toVector

  /** `postorder` (mincross.c:1403): append each node that `v` reaches through
    * constraining flat edges to `temp`, after the nodes that it points to. It
    * is a loop, because one rank can have a path of all the nodes. */
  private def postorder[N](
      v: N, out: N => mutable.ArrayBuffer[N], constraining: (N, N) => Boolean,
      mark: mutable.Set[N], temp: mutable.ArrayBuffer[N]): Unit =
    val path = mutable.Stack.empty[DfsFrame[N, N]]
    def enter(n: N): Unit =
      mark += n
      path.push(DfsFrame(n, out(n)))
    enter(v)
    while path.nonEmpty do
      val f = path.top
      if f.i < f.items.length then
        val h = f.items(f.i)
        f.i += 1
        if constraining(f.node, h) && !mark(h) then enter(h)
      else
        temp += f.node
        path.pop()

  /** `zapinlist` (fastgr.c): remove `x` from an edge list. gv moves the LAST
    * item into the free slot, so the list order changes. A caller that walks
    * the list by index examines the same index again after the removal. */
  private def zap[N](buf: mutable.ArrayBuffer[N], x: N)(using CanEqual[N, N]): Unit =
    val i = buf.indexOf(x)
    if i >= 0 then
      val last = buf.length - 1
      buf(i) = buf(last)
      buf.remove(last)

  /** The flat-edge state that the root pass of [[runMincross]] leaves for the
    * passes after it ([[orderClustered]] only). `out`/`in`/`wt` are
    * ND_flat_out, ND_flat_in and ED_weight after each `flat_rev`. `low` is
    * ND_low (the `flatindex` of `flat_breakcycles`). `mx` is
    * `GD_rank(root)[r].flat`. Each component writes its own matrices, so a
    * rank keeps the matrix of the LAST component that made one there. `mval`
    * is ND_mval as the last `medians` or `flat_mval` of the root pass left
    * it. `nc` is the crossing cache of `ncross` (GD_rank(root)[r].cache_nc
    * of each valid rank) after the last component, or None when each rank
    * is invalid. */
  private final class FlatSink[N]:
    val out  = mutable.HashMap.empty[N, mutable.ArrayBuffer[N]]
    val in   = mutable.HashMap.empty[N, mutable.ArrayBuffer[N]]
    val wt   = mutable.HashMap.empty[(N, N), Double]
    val low  = mutable.HashMap.empty[N, Int]
    val mx   = mutable.HashMap.empty[Int, mutable.HashSet[(Int, Int)]]
    val mval = mutable.HashMap.empty[N, Double]
    var nc: Option[Map[Int, Long]] = None

  /** Counts the weighted crossings between two adjacent ranks: gv `rcross`
    * without the `local_cross` term. `add` takes each segment (the order of
    * its tail, the order of its head, its ED_xpenalty) in the order of the
    * upper rank. `count` gives the sum of xi * xj over each pair of segments
    * whose tails and whose heads are in the opposite order.
    *
    * When the tails come in order (the normal case), a Fenwick tree adds,
    * for each segment, the weight of the earlier segments whose head is to
    * its right. gv's Count array does the same. Otherwise each pair is
    * compared. Both give the same sum. The arrays stay between calls, so a
    * count makes no garbage. */
  private final class SegCross:
    private var segT = new Array[Int](64)
    private var segH = new Array[Int](64)
    private var segX = new Array[Long](64)
    private var fenw = new Array[Long](64)
    private var n    = 0
    def reset(): Unit = n = 0
    def add(t: Int, h: Int, x: Long): Unit =
      if n == segT.length then
        segT = java.util.Arrays.copyOf(segT, 2 * n)
        segH = java.util.Arrays.copyOf(segH, 2 * n)
        segX = java.util.Arrays.copyOf(segX, 2 * n)
      segT(n) = t; segH(n) = h; segX(n) = x
      n += 1
    def count(): Long =
      val segT = this.segT; val segH = this.segH; val segX = this.segX; val n = this.n
      var tailsInOrder = true; var maxH = -1; var minH = 0
      var q = 0
      while q < n do
        if q > 0 && segT(q) < segT(q - 1) then tailsInOrder = false
        if segH(q) > maxH then maxH = segH(q)
        if segH(q) < minH then minH = segH(q)
        q += 1
      var c = 0L
      if tailsInOrder && minH >= 0 then
        val size = maxH + 2
        if fenw.length < size then fenw = new Array[Long](math.max(size, 2 * fenw.length))
        val fw = fenw
        java.util.Arrays.fill(fw, 0, size, 0L)
        var total = 0L
        var i = 0
        while i < n do
          // the segments of one tail do not cross each other
          var j = i
          while j < n && segT(j) == segT(i) do
            // the weight of the earlier segments with a head order <= segH(j)
            var atOrBelow = 0L
            var f = segH(j) + 1
            while f > 0 do { atOrBelow += fw(f); f -= f & -f }
            c += segX(j) * (total - atOrBelow)
            j += 1
          var k = i
          while k < j do
            var f = segH(k) + 1
            while f < size do { fw(f) += segX(k); f += f & -f }
            total += segX(k)
            k += 1
          i = j
      else
        var i = 0
        while i < n do
          var j = i + 1
          while j < n do
            if (segT(i) - segT(j)) * (segH(i) - segH(j)) < 0 then c += segX(i) * segX(j)
            j += 1
          i += 1
      c

  /** The live fast-graph record of one collapsed node: ND_order, ND_out and
    * ND_in. The record of the other end, the weight (ED_xpenalty) and the
    * ports of each edge are at the same index as that other end in `out`
    * (or `in`), so the crossing loops read them without a hash lookup. The
    * arrays can be longer than the lists: only the first `out.length` (or
    * `in.length`) items are in use. */
  private final class CAdj:
    /** False after `rebuildAdjacency` replaced this record. */
    var live: Boolean = true
    /** ND_order, or -1 when the node is in no rank row. */
    var pos: Int = -1
    /** ND_mval, when `mvOwner` is the Mval object of the current pass. */
    var mv: Double = 0.0
    var mvOwner: AnyRef = null
    val out = mutable.ArrayBuffer.empty[CNode]
    val in  = mutable.ArrayBuffer.empty[CNode]
    var outA: Array[CAdj]     = new Array[CAdj](2)
    var outW: Array[Long]     = new Array[Long](2)
    var outP: Array[SegPorts] = new Array[SegPorts](2)
    var inA:  Array[CAdj]     = new Array[CAdj](2)
    var inW:  Array[Long]     = new Array[Long](2)
    var inP:  Array[SegPorts] = new Array[SegPorts](2)
    def addOut(h: CNode, ha: CAdj, w: Long, p: SegPorts): Unit =
      val k = out.length
      if k == outA.length then
        outA = java.util.Arrays.copyOf(outA, 2 * k)
        outW = java.util.Arrays.copyOf(outW, 2 * k)
        outP = java.util.Arrays.copyOf(outP, 2 * k)
      out += h; outA(k) = ha; outW(k) = w; outP(k) = p
    def addIn(t: CNode, ta: CAdj, w: Long, p: SegPorts): Unit =
      val k = in.length
      if k == inA.length then
        inA = java.util.Arrays.copyOf(inA, 2 * k)
        inW = java.util.Arrays.copyOf(inW, 2 * k)
        inP = java.util.Arrays.copyOf(inP, 2 * k)
      in += t; inA(k) = ta; inW(k) = w; inP(k) = p

  /** `dot_mincross` with clusters (mincross.c:381 + class2.c/cluster.c):
    * collapse each top-level cluster to a skeleton column so the top-level
    * mincross physically can't interleave clusters, order the collapsed graph,
    * then expand and refine the clusters one at a time in preorder
    * (`mincross_clust`).
    *
    * Nested clusters follow the same rule at each level. The root pass sees
    * only the TOP-LEVEL clusters, and each of them is one column for all its
    * nodes, nested ones too. When cluster K expands, each child cluster of K
    * is a skeleton column in K's interior, and the child expands only after
    * the refine of K. So a node outside K can never land between two child
    * clusters of K. */
  private def orderClustered(
      g: RGraph,
      nodeOut: collection.Map[LayoutNode, mutable.ArrayBuffer[LayoutNode]],
      nodeIn:  collection.Map[LayoutNode, mutable.ArrayBuffer[LayoutNode]],
      rankOf: collection.Map[LayoutNode, Int],
      flip: Boolean,
      /** every class2 segment in EMISSION order (per tail node in declaration
        * order, per out-edge by (head seq, idx), then rank-ascending within a
        * chain) — the order gv's `class2` creates its virtual edges in. */
      segsInOrder: Vector[(LayoutNode, LayoutNode)],
      /** The index of the original (non-loop) edge of each segment, in the
        * order of `segsInOrder`. */
      segOwner: Vector[Int],
      /** `ED_xpenalty` and the ports of each segment, in the order of
        * `segsInOrder` — the cluster-interior and ReMincross passes count
        * crossings over the whole root graph with gv's `ncross`, so they need
        * the same weights and `local_cross` port term the flat path uses. */
      segData: Vector[SegData],
      /** The ports of each original (non-loop) edge, for `ports_eq`. */
      portsOf:   Int => PortAnchor.EdgePorts,
      hasPort:   LayoutNode => Boolean,
      /** flat (same-rank) edge reps `(tail, head, ED_weight)` in class2
        * order. The root pass gets the edges between two root nodes; each
        * cluster expansion adds the edges of its cluster. They drive
        * flat_breakcycles, flat_reorder, left2right and `flat_mval`. */
      flatPairs: Vector[(LayoutNode, LayoutNode, Double)]
  ): (Map[Int, Vector[LayoutNode]], Long, Vector[LayoutNode], Map[LayoutNode, Vector[Int]],
      (Vector[Int], Map[Int, Vector[WeightPart]]), Map[LayoutNode, Vector[(LayoutNode, Double)]]) =
    val cinfos   = Cluster.clusters(g)
    // `GD_nlist` as `dot_position` sees it: `merge_ranks` PREPENDS
    // (`fast_node`) each expanded cluster's nodes walking ranks ascending and
    // each rank left-to-right, so every block lands at the head reversed and
    // the last cluster expanded ends up first. `flat_edges` walks this.
    val mergedNlist = mutable.ListBuffer.empty[LayoutNode]
    val clustOf  = Cluster.clustOf(g) // node NAME → innermost cluster idx
    // The cluster tree. `pathOf(c)` is the list of clusters from the
    // top-level cluster down to c (c is the last item).
    val pathOf: Vector[Vector[Int]] = cinfos.indices.map { ci =>
      var p = List(ci); var c = cinfos(ci).parent
      while c >= 0 do { p = c :: p; c = cinfos(c).parent }
      p.toVector
    }.toVector
    /** True when cluster `c` is cluster `k` or is nested in `k`. The path of
      * `c` holds `k` only at the depth of `k`, so one index read is enough. */
    def inside(c: Int, k: Int): Boolean =
      val pc = pathOf(c); val dk = pathOf(k).length
      pc.length >= dk && pc(dk - 1) == k
    /** The child of `k` that is on the path from `k` down to `c`. */
    def childOnPath(k: Int, c: Int): Int = pathOf(c)(pathOf(k).length)
    // A chain vnode belongs to the DEEPEST cluster that holds both ORIGINAL
    // endpoints of its edge. The default ranker (`node_induce`) puts each
    // edge into every cluster that holds its two ends, and `class2` of a
    // cluster ignores an edge whose two ends are in one child cluster. So
    // the chain comes from the `class2` of that deepest cluster, and that
    // cluster's interior mincross orders its vnodes (e.g. a reversed back
    // edge like groups.dot's a3->a0). `mark_lowclusters` gives the vnodes
    // the same cluster later, for ReMincross.
    val vOrigEnds: Vector[(String, String)] =
      g.edges.filter(e => e.tail != e.head).map(e => (e.tail, e.head))
    // The answers of `cIdx` never change, and the passes below ask for them
    // very often. So each answer is computed once and kept: by node for a
    // real node, by edge for a chain vnode. -1 is the root graph, and -2 in
    // `vClust` means "not computed yet".
    val realClust = mutable.HashMap.empty[LayoutNode, Int]
    val vClust    = Array.fill(vOrigEnds.length)(-2)
    /** The cluster that holds `n` as a DIRECT member: the innermost cluster
      * of a real node, the deepest common cluster of a chain vnode's two
      * ends. -1 is the root graph. */
    def cIdx(n: LayoutNode): Int = n match
      case LayoutNode.Real(id) => realClust.getOrElseUpdate(n, clustOf.getOrElse(id, -1))
      case LayoutNode.Virtual(idx, _) =>
        var c = vClust(idx)
        if c == -2 then
          val (t, h) = vOrigEnds(idx)
          c = (clustOf.get(t), clustOf.get(h)) match
            case (Some(a), Some(b)) =>
              pathOf(a).zip(pathOf(b)).takeWhile((x, y) => x == y).lastOption.fold(-1)(_._1)
            case _ => -1
          vClust(idx) = c
        c
      // The class2 adjacency this walks is keyed by SEGMENT endpoints, so it
      // holds real nodes and chain vnodes and nothing else. The other kinds
      // arrive later or elsewhere: Slack/ClusterLn/ClusterRn are XCoord's aux
      // graph, and a FlatLabel (inserted into a RANK row a few lines above)
      // carries no segments, so it is never a key here. Fail loudly rather
      // than answering None — guessing "no cluster" for a node that reached
      // this by mistake would bend the layout silently, which is the one
      // failure mode a byte-exact port cannot afford.
      case other =>
        sys.error(s"Order.cOf: $other is not a mincross node (class2 holds Real/Virtual only)")
    /** `cIdx` as an option: `None` is the root graph. */
    def cOf(n: LayoutNode): Option[Int] =
      val c = cIdx(n)
      if c < 0 then None else Some(c)
    val allNodes = nodeOut.keysIterator.toVector

    // Each cluster's occupied rank band (over the class2 nodes actually
    // present). The band of a cluster covers the nodes of its nested
    // clusters too (GD_minrank/GD_maxrank).
    val clRanks: Map[Int, (Int, Int)] =
      val band = mutable.HashMap.empty[Int, (Int, Int)]
      allNodes.foreach { n =>
        cOf(n).foreach { c =>
          val r = rankOf(n)
          pathOf(c).foreach { k =>
            band(k) = band.get(k).fold((r, r)) { (lo, hi) =>
              (math.min(lo, r), math.max(hi, r))
            }
          }
        }
      }
      band.toMap
    /** The child clusters of `k` that have nodes, in `GD_clust` order. */
    def childrenOf(k: Int): Vector[Int] =
      cinfos.indices.filter(c => cinfos(c).parent == k && clRanks.contains(c)).toVector
    def skColumn(c: Int): Vector[CNode] =
      val (lo, hi) = clRanks(c)
      (lo to hi).map(r => CNode.Sk(c, r): CNode).toVector
    def rankOfC(x: CNode): Int = x match
      case CNode.Nd(n)    => rankOf(n)
      case CNode.Sk(_, r) => r

    // ── each cluster's interior INSTALL: `expand_cluster` → build_ranks(subg,
    //    0) — a single pass-0 BFS over the intra-cluster segments, roots
    //    scanned in REVERSE nlist order (build_ranks `walkbackwards` for
    //    g != root, "to preserve input node order"). NO local iterations —
    //    the refinement happens afterwards against the GLOBAL order
    //    (`mincross(subg, 2)`), where crossings/medians see the whole graph. ──
    //
    // `class2(subg)` collapses each CHILD cluster of subg to a skeleton
    // column (`build_skeleton`), and `interclrep` maps an edge end in a
    // child cluster to the child's rankleader at that rank. An edge with
    // both ends in one child cluster is ignored here: the child's own
    // expansion handles it later.
    def internalInstall(ci: Int): Map[Int, Vector[CNode]] =
      val kids = childrenOf(ci)
      // The interior node that stands for `n`, or None if `n` is outside ci.
      def leaderIn(n: LayoutNode): Option[CNode] =
        val c = cIdx(n)
        if c == ci then Some(CNode.Nd(n))
        else if c >= 0 && inside(c, ci) then Some(CNode.Sk(childOnPath(ci, c), rankOf(n)))
        else None
      val iOut  = mutable.LinkedHashMap.empty[CNode, mutable.ArrayBuffer[CNode]]
      val iIn   = mutable.LinkedHashMap.empty[CNode, mutable.ArrayBuffer[CNode]]
      def touch(x: CNode): Unit =
        iOut.getOrElseUpdate(x, mutable.ArrayBuffer.empty)
        iIn.getOrElseUpdate(x, mutable.ArrayBuffer.empty)
      def link(a: CNode, b: CNode): Unit =
        touch(a); touch(b); iOut(a) += b; iIn(b) += a
      // build_skeleton runs before the node loop of class2, so the chain
      // edge is the first out-edge of each rankleader.
      kids.foreach { c =>
        val col = skColumn(c)
        col.foreach(touch)
        col.iterator.zip(col.iterator.drop(1)).foreach((a, b) => link(a, b))
      }
      allNodes.foreach(n => if cOf(n).contains(ci) then touch(CNode.Nd(n)))
      segsInOrder.foreach { (t, h) =>
        (leaderIn(t), leaderIn(h)) match
          case (Some(lt), Some(lh)) =>
            val intra = (lt, lh) match
              case (CNode.Sk(c1, _), CNode.Sk(c2, _)) => c1 == c2
              case _                                  => lt == lh
            if !intra then link(lt, lh)
          case _ => ()
      }
      val declared = cinfos(ci).nodeIds.iterator.map(id => LayoutNode.Real(id): LayoutNode)
        .filter(n => cOf(n).contains(ci)).map(n => CNode.Nd(n): CNode).toVector
      // interior chain vnodes in class2(subg) creation order: per owning edge
      // (in the per-tail, head-seq emission order the global chains used),
      // min→max rank within a chain.
      val virtuals = allNodes.iterator
        .collect { case v: LayoutNode.Virtual if cOf(v).contains(ci) => v }
        .toVector.sortBy(v => (v.edgeIdx, v.rank)).map(v => CNode.Nd(v): CNode)
      // build_skeleton calls virtual_node(subg) for each child before the
      // node loop, so the rankleaders come first in creation order.
      val nlist = kids.flatMap(skColumn) ++ declared ++ virtuals
      val rows  = mutable.HashMap.empty[Int, mutable.ArrayBuffer[CNode]]
      val mark  = mutable.Set.empty[CNode]
      val q     = mutable.Queue.empty[CNode]
      val colInstalled = mutable.Set.empty[Int] // GD_installed guard
      def install(x: CNode): Unit =
        rows.getOrElseUpdate(rankOfC(x), mutable.ArrayBuffer.empty) += x
      def enq(x: CNode): Unit =
        iOut(x).foreach(w => if !mark(w) then { mark += w; q.enqueue(w) })
      // install_cluster: a dequeued rankleader installs the whole column of
      // its cluster once, then enqueues the neighbours of each column node.
      def handle(x: CNode): Unit = x match
        case CNode.Sk(c, _) =>
          if !colInstalled(c) then
            colInstalled += c
            val col = skColumn(c)
            col.foreach(install)
            col.foreach(enq)
        case _ => install(x); enq(x)
      // build_ranks `walkbackwards`: the cluster nlist is built by fast_node
      // PREPENDS (reverse insertion), and the backward walk restores insertion
      // order — which is exactly this list's forward order (the child
      // rankleaders, then reals in declaration order, then chain vnodes in
      // creation order).
      nlist.foreach { root =>
        if iIn(root).isEmpty && !mark(root) then
          mark += root; q.enqueue(root)
          while q.nonEmpty do handle(q.dequeue())
      }
      nlist.foreach { n => // safety net
        if !mark(n) then
          mark += n; handle(n)
          while q.nonEmpty do handle(q.dequeue())
      }
      // NO per-rank flip reversal here. build_ranks guards it on `GD_flip(g)`
      // = `GD_rankdir(g) & 1`, and `graph_init` (input.c:586) — the only place
      // rankdir is parsed — runs on the ROOT alone, so a cluster subgraph's
      // rankdir is always 0 and `expand_cluster`'s `build_ranks(subg, 0)`
      // never reverses. Only the root's build_ranks does. Reversing here too
      // un-mirrored each cluster's interior relative to the rank around it.
      rows.iterator.map((r, b) => r -> b.toVector).toMap

    // ── collapse: free nodes pass through, each TOP-LEVEL cluster → a
    //    skeleton chain. `class2(root)` collapses only the top-level clusters,
    //    and `mark_clusters(root)` gives each node of such a cluster (nested
    //    members too) that cluster as ND_clust. ──
    def leaderC(n: LayoutNode): CNode = cOf(n) match
      case Some(ci) => CNode.Sk(pathOf(ci).head, rankOf(n))
      case None     => CNode.Nd(n)
    def isLeader(x: CNode): Boolean = x match
      case CNode.Sk(_, _) => true
      case _              => false
    /** The ports of a fast edge between the live ends `t` and `h` of a segment
      * with the ports `p`. new_virtual_edge (fastgr.c) copies the port of an
      * end only when that end is an end of the edge, so a rankleader has the
      * zero port. */
    def livePorts(t: CNode, h: CNode, p: SegPorts): SegPorts =
      if !isLeader(t) && !isLeader(h) then p
      else SegPorts(if isLeader(t) then 0.0 else p.tailPX, if isLeader(t) then 0 else p.tailOrd,
                    if isLeader(h) then 0.0 else p.headPX, if isLeader(h) then 0 else p.headOrd)
    val cOut  = mutable.LinkedHashMap.empty[CNode, mutable.ArrayBuffer[CNode]]
    val cIn   = mutable.LinkedHashMap.empty[CNode, mutable.ArrayBuffer[CNode]]
    val cOutD = mutable.HashMap.empty[CNode, mutable.ArrayBuffer[SegData]]
    val cInD  = mutable.HashMap.empty[CNode, mutable.ArrayBuffer[SegData]]
    val cRank = mutable.HashMap.empty[CNode, Int]
    def cInit(x: CNode, r: Int): Unit =
      cOut.getOrElseUpdate(x, mutable.ArrayBuffer.empty)
      cIn.getOrElseUpdate(x, mutable.ArrayBuffer.empty)
      cOutD.getOrElseUpdate(x, mutable.ArrayBuffer.empty)
      cInD.getOrElseUpdate(x, mutable.ArrayBuffer.empty)
      cRank(x) = r
    def cLink(t: CNode, h: CNode, d: SegData): Unit =
      cOut(t) += h; cOutD(t) += d
      cIn(h) += t; cInD(h) += d
    allNodes.foreach(n => if cOf(n).isEmpty then cInit(CNode.Nd(n), rankOf(n)))
    childrenOf(-1).foreach { ci =>
      val (lo, hi) = clRanks(ci)
      (lo to hi).foreach(r => cInit(CNode.Sk(ci, r), r))
      (lo until hi).foreach { r => // build_skeleton chain (keeps the column together)
        cLink(CNode.Sk(ci, r), CNode.Sk(ci, r + 1), SegData(1000L, SegPorts.default)) // CL_CROSS
      }
    }
    // redirect every class2 segment to its leaders; drop intra-cluster ones
    // (interclrep: `else ignore intra-cluster edges` — the recursion owns them).
    // Walk the segments in gv's class2 EMISSION order, not per-node: gv builds
    // an inter-cluster chain while processing the ORIGINAL edge (interclrep),
    // and `make_chain` appends the first virtual edge to the leader's ND_out
    // right then. Iterating the finished chains node-by-node instead orders a
    // leader's adjacency by which member happens to own each chain's first
    // segment — and since interclrep SWAPS a backward edge so the chain always
    // runs low-rank → high-rank, that member is often the *head*'s cluster.
    // (191: RuntimeContext→PredictType is chain #1 but hangs off PredictType,
    // declared 11th, so it sank below three later chains — one crossing, which
    // steered the whole collapsed search to a different optimum.)
    //
    // `interclrep` (class2.c:112) first calls `find_fast_edge(t, h)` on the
    // two leaders. If the leaders have a fast edge already, gv merges the edge
    // into it (`merge_chain`): the ED_xpenalty of the edge adds to that edge,
    // and gv makes no second edge. Only an edge with an end in a cluster goes
    // through interclrep, and only an edge that spans one rank can find a
    // fast edge between its leaders. In the port, such an edge is a segment
    // with two real ends. Example: `b1 -> d1` and `b1 -> d2`, with d1 and d2
    // in one cluster, give ONE edge with xpenalty 2. Two parallel edges give
    // another median: [d, d, e] has the median d, and [d, e] has the mean.
    // A new fast edge has the ED_xpenalty of its original edge (virtual_edge).
    // A root edge with two root ends does not go through interclrep, so a
    // parallel root edge stays a second edge.
    segsInOrder.iterator.zip(segData).foreach { case ((t, h), d) =>
      val lt = leaderC(t); val lh = leaderC(h)
      val intra = (lt, lh) match
        case (CNode.Sk(c1, _), CNode.Sk(c2, _)) => c1 == c2
        case _                                  => lt == lh
      if !intra then
        val oneRankClusterEdge = (t, h) match
          case (_: LayoutNode.Real, _: LayoutNode.Real) => cOf(t).isDefined || cOf(h).isDefined
          case _                                        => false
        val k = if oneRankClusterEdge then cOut(lt).indexOf(lh) else -1
        if k < 0 then cLink(lt, lh, d.copy(ports = livePorts(lt, lh, d.ports)))
        else // merge_chain
          val merged = cOutD(lt)(k).copy(xpen = cOutD(lt)(k).xpen + d.xpen)
          cOutD(lt)(k) = merged
          cInD(lh)(cIn(lh).indexOf(lt)) = merged
    }

    // decompose(g, 1) seeds from agfstnode = EVERY node in declaration
    // order, a cluster member standing in as its rankleader at that node's
    // rank (decomp.c: `v = GD_rankleader(subg)[ND_rank(v)]`). Filtering to
    // free nodes made skeleton-only components install LAST (pprof's
    // isolated File cluster belongs at order 0 on rank 0 — comp0).
    val cSeeds = g.nodes.iterator
      .map(n => LayoutNode.Real(n.id): LayoutNode)
      .filter(rankOf.contains)
      .map(leaderC).distinct.toVector
    val cOthers = cOut.keysIterator.filterNot(cSeeds.contains).toVector
    // class2(root) makes a flat edge only when its two ends are root nodes.
    // `interclrep` drops a flat edge that has an end in a cluster. The
    // expansion of that cluster makes the edge later: `class2(subg)` when
    // the two ends are direct members of one cluster, else `interclexp`.
    val rootFlat: Vector[(CNode, CNode, Double)] = flatPairs.collect {
      case (t, h, w) if cOf(t).isEmpty && cOf(h).isEmpty => (CNode.Nd(t): CNode, CNode.Nd(h): CNode, w)
    }
    val rootFlatOut = mutable.HashMap.empty[CNode, mutable.ArrayBuffer[CNode]]
    val rootFlatIn  = mutable.HashMap.empty[CNode, mutable.ArrayBuffer[CNode]]
    rootFlat.foreach { (t, h, _) =>
      rootFlatOut.getOrElseUpdate(t, mutable.ArrayBuffer.empty) += h
      rootFlatIn.getOrElseUpdate(h, mutable.ArrayBuffer.empty) += t
    }
    // decompose(g, 1) also follows the flat edges of the root.
    val cSeed = decomposeOrder(cSeeds, cOthers, cOut, cIn, rootFlatOut, rootFlatIn)
    // skeleton chain edges carry ED_xpenalty = CL_CROSS (1000, build_skeleton);
    // a skeleton node stands for its whole rankleader column (install_cluster).
    val skColOf: CNode => Option[Int] =
      case CNode.Sk(ci, _) => Some(ci)
      case _               => None
    val skColNodes: Int => Vector[CNode] = ci =>
      val (lo, hi) = clRanks(ci)
      (lo to hi).map(r => CNode.Sk(ci, r): CNode).toVector
    // The root pass runs flat_breakcycles, flat_reorder and left2right on the
    // root flat edges. Its flat state stays for the passes that follow.
    val rootSink = FlatSink[CNode]()
    val (cOrder, cCross) = runMincross(cOut, cIn, cOutD, cInD, cRank, cSeed, flip,
      columnOf = skColOf, columnNodes = skColNodes,
      hasPort = { case CNode.Nd(n) => hasPort(n); case _ => false },
      flatPairs = rootFlat, flatSink = Some(rootSink))

    // ── merge2 (mincross.c:1023): the component rank arrays merge into the
    //    root's, but the CLUSTERS STAY COLLAPSED — each is still one rankleader
    //    per rank. gv expands them one at a time inside the mincross_clust loop
    //    below, so while cluster c is refined, c+1.. are still single nodes.
    val rows = mutable.HashMap.from(cOrder.map((r, row) => r -> mutable.ArrayBuffer.from(row)))
    // `allocate_ranks` (mincross.c) sizes GD_rank over the WHOLE span
    // GD_minrank..GD_maxrank, so a rank with no nodes still exists, just with
    // `n == 0`; every mincross loop then walks the span and does nothing for
    // those. Ours only had the ranks that actually carry nodes, so a graph with
    // a GAP crashed on the first `rows(r)` — `key not found: 1`.
    //
    // A gap is ordinary: `dot` ranks each connected component separately and
    // offsets them, so a graph whose isolated nodes land at rank 0 while its
    // connected body starts at rank 8 leaves 1..7 empty. (A call graph with a
    // legend cluster and a couple of unreferenced tables is exactly that shape.)
    if rankOf.nonEmpty then
      (rankOf.valuesIterator.min to rankOf.valuesIterator.max)
        .foreach(r => rows.getOrElseUpdate(r, mutable.ArrayBuffer.empty))
    val gMinR = if rankOf.isEmpty then 0 else rankOf.valuesIterator.min
    val gMaxR = if rankOf.isEmpty then 0 else rankOf.valuesIterator.max

    // ── the root fast graph AS IT STANDS RIGHT NOW ────────────────────────
    // An unexpanded cluster is its skeleton column: one CL_CROSS-weighted
    // chain edge per rank step (`build_skeleton`), and every edge touching it
    // lands on the rankleader — that is `map_interclust_node` (cluster.c:18):
    // "if the node has no cluster, or its cluster is EXPANDED, use the node;
    // else use its cluster's rankleader at that rank". Expanding a cluster
    // swaps its skeleton chain for its own interior segments and rewires the
    // inter-cluster chain ENDPOINTS onto the real nodes
    // (`interclexp`/`make_interclust_chain`/`map_path`), leaving the
    // intermediate chain vnodes alone — which is exactly what re-deriving the
    // adjacency from the class2 segments under `liveEnd` reproduces.
    val expanded = new Array[Boolean](cinfos.length)
    // The live record of each node (see CAdj).
    val hAdj = mutable.HashMap.empty[CNode, CAdj]
    // One CNode for each rankleader, so that the same leader is the same
    // object (a hash lookup then finds it by reference first).
    // `skCols(c)` holds the leaders of cluster c from its lowest rank
    // `skLo(c)` down; it is empty for a cluster with no nodes.
    val skLo   = Array.tabulate(cinfos.length)(c => clRanks.get(c).fold(0)(_._1))
    val skCols = Array.tabulate(cinfos.length) { c =>
      clRanks.get(c) match
        case Some((lo, hi)) => Array.tabulate[CNode](hi - lo + 1)(k => CNode.Sk(c, lo + k))
        case None           => Array.empty[CNode]
    }
    def skNode(c: Int, r: Int): CNode =
      val col = skCols(c); val k = r - skLo(c)
      if k >= 0 && k < col.length then col(k) else CNode.Sk(c, r)
    // The two ends of each segment, computed once: end 2i is the tail of
    // segment i and end 2i + 1 its head. `endNd` is the plain node, `endCl`
    // its cluster (-1 is the root) and `endRk` its rank (read only for an
    // end in a cluster). `segW`/`segP` are the weight and the ports.
    val segArr = segsInOrder.toArray
    val nSegs  = segArr.length
    val endNd  = new Array[CNode](2 * nSegs)
    val endCl  = new Array[Int](2 * nSegs)
    val endRk  = new Array[Int](2 * nSegs)
    val segW   = new Array[Long](nSegs)
    val segP   = new Array[SegPorts](nSegs)
    locally {
      val ndCache = mutable.HashMap.empty[LayoutNode, CNode]
      var i = 0
      while i < nSegs do
        val (t, h) = segArr(i)
        var e = 0
        while e < 2 do
          val n  = if e == 0 then t else h
          val ix = 2 * i + e
          endNd(ix) = ndCache.getOrElseUpdate(n, CNode.Nd(n))
          endCl(ix) = cIdx(n)
          if endCl(ix) >= 0 then endRk(ix) = rankOf(n)
          e += 1
        segW(i) = segData(i).xpen
        segP(i) = segData(i).ports
        i += 1
    }
    // With nested clusters, the walk goes down the cluster path of the node:
    // the first cluster on the path that is not expanded gives the
    // rankleader. Its parent is the root or is expanded, so its skeleton
    // chain is live. A deeper cluster has no skeleton yet.
    def liveEnd(ix: Int): CNode =
      val ci = endCl(ix)
      if ci < 0 then endNd(ix)
      else
        val p = pathOf(ci)
        var i = 0
        while i < p.length && expanded(p(i)) do i += 1
        if i < p.length then skNode(p(i), endRk(ix)) else endNd(ix)
    def skeletonLive(ci: Int): Boolean =
      !expanded(ci) && { val p = cinfos(ci).parent; p < 0 || expanded(p) }

    // ── the fast edges of the one-rank cluster edges ──────────────────────
    // A segment with two real ends and an end in a cluster is one fast edge
    // in gv, and gv keeps one fast edge for each pair of live ends:
    //  - `interclrep` (class2.c:112), in the class2 of the deepest cluster
    //    that holds the two ends (or of the root), merges each such edge
    //    into the fast edge of its leader pair (`merge_chain`: ED_count + 1,
    //    ED_xpenalty + the xpenalty of the edge).
    //  - `map_path` (cluster.c:75), in the interclexp of each cluster that
    //    expands, moves each edge of that fast edge F to the new pair of
    //    live ends, in the interclexp order. While ED_count(F) > 1, an edge
    //    makes a new fast edge (and ED_count(F) − 1), or `merge_oneway` adds
    //    it to the fast edge of the new pair (ED_xpenalty + the xpenalty of
    //    the edge, F keeps its count). When ED_count(F) is 1, an edge makes
    //    a new fast edge, or it adds 1 to the ED_count of the fast edge of
    //    the new pair, and the xpenalty stays.
    //  - An edge that class2 merged into the edge before it does not go
    //    through map_path. interclexp calls `merge_chain` for it, which adds
    //    its ED_xpenalty and its ED_weight in each case (447).
    //  - `remove_rankleaders` deletes F.
    // So two edges that go to one new pair give ONE fast edge with xpenalty
    // 1, and three or more give one fast edge with the sum. A median reads
    // the node of the pair once, and a crossing counts once.
    // `ports_eq(orig, F)` of map_path has the ports of the edge in its own
    // direction and the ports of F in the direction of the ranks. Thus a
    // back edge compares its tail port (at the lower node) with the port of
    // F at the upper node (442, 443).
    final class FastE(val t: CNode, val h: CNode, var count: Int, var xpen: Long, val ports: SegPorts,
                      /** ED_tail_port and ED_head_port of the fast edge. */
                      val gvPorts: PortAnchor.EdgePorts):
      var live = true
      /** The segment whose edge made this fast edge (ED_to_orig). */
      var creator: Int = -1
      /** The parts of the ED_weight of this fast edge. */
      val wParts = mutable.ArrayBuffer.empty[WeightPart]
      /** The fast edge in the list model (below). */
      var sim: SimE = null

    // ── the order of the fast-edge lists ND_out and ND_in ─────────────────
    // `make_edge_pairs` (position.c) walks ND_out of each node, so the order
    // of that list decides the order of the slack nodes of the x solve. In
    // a graph with clusters the list changes in the cluster passes, so this
    // model does the list operations of gv on its fast edges:
    //  - each class2 (the root, then each cluster when it expands) appends
    //    the skeleton edges of its child clusters, then its own edges in the
    //    class2 order;
    //  - `map_path` appends a new first (or last) segment of a chain and
    //    deletes the old one, and it appends each new one-rank fast edge;
    //  - `remove_rankleaders` deletes each edge of each rankleader of the
    //    cluster (`ND_out(v).list[0]` until the list is empty, then ND_in).
    // A delete is `zapinlist`: the last edge of the list takes the place of
    // the deleted edge. Thus when a one-rank edge x -> rankleader moves to
    // x -> y, the new edge takes the slot of the old one only when it is the
    // last edge of ND_out(x) at that time.
    final class SimE(val t: CNode, val h: CNode)
    val sOut   = mutable.HashMap.empty[CNode, mutable.ArrayBuffer[SimE]]
    val sIn    = mutable.HashMap.empty[CNode, mutable.ArrayBuffer[SimE]]
    val segSim = new Array[SimE](nSegs)
    def sMake(t: CNode, h: CNode): SimE =
      val e = SimE(t, h)
      sOut.getOrElseUpdate(t, mutable.ArrayBuffer.empty) += e
      sIn.getOrElseUpdate(h, mutable.ArrayBuffer.empty) += e
      e
    def sZap(l: mutable.ArrayBuffer[SimE], e: SimE): Unit =
      var j = 0
      while j < l.length && !(l(j) eq e) do j += 1
      if j < l.length then { l(j) = l(l.length - 1); l.remove(l.length - 1) }
    def sDelete(e: SimE): Unit =
      sOut.get(e.t).foreach(sZap(_, e))
      sIn.get(e.h).foreach(sZap(_, e))
    val segFE    = new Array[FastE](nSegs)
    val feByPair = mutable.HashMap.empty[(CNode, CNode), FastE]
    /** The graph whose class2 makes the fast edge of segment i: the deepest
      * cluster that holds its two ends, or -1 for the root. -2 when the
      * segment is not a one-rank cluster edge (a chain segment, or two ends
      * that are direct members of one graph). */
    val feLevel: Array[Int] = Array.tabulate(nSegs) { i =>
      val (t, h) = segArr(i)
      (t, h) match
        case (_: LayoutNode.Real, _: LayoutNode.Real) =>
          val a = endCl(2 * i); val b = endCl(2 * i + 1)
          val lvl =
            if a < 0 || b < 0 then -1
            else pathOf(a).zip(pathOf(b)).takeWhile((x, y) => x == y).lastOption.fold(-1)(_._1)
          if a == lvl && b == lvl then -2 else lvl
        case _ => -2
    }
    /** A new fast edge for segment i between `t` and `h` (virtual_edge: an
      * end at a rankleader has no port). */
    def newFE(t: CNode, h: CNode, i: Int): FastE =
      val own = portsOf(segOwner(i))
      val fwd = segArr(i)._1 == LayoutNode.Real(vOrigEnds(segOwner(i))._1)
      def endPort(x: CNode, p: PortAnchor.GvPort) = if isLeader(x) then PortAnchor.GvPort.center else p
      val gv  = PortAnchor.EdgePorts(endPort(t, if fwd then own.tail else own.head),
                                     endPort(h, if fwd then own.head else own.tail))
      val f = FastE(t, h, 1, segW(i), livePorts(t, h, segP(i)), gv)
      f.sim = sMake(t, h)
      f.creator = i; f.wParts += WeightPart.Whole(i)
      if !feByPair.contains((t, h)) then feByPair((t, h)) = f
      f
    /** The graph whose class2 makes the fast edges of segment i: the deepest
      * cluster that holds the two ends of its edge, or -1 for the root. */
    val segLevel: Array[Int] = Array.tabulate(nSegs) { i =>
      val (t, h) = vOrigEnds(segOwner(i))
      (clustOf.get(t), clustOf.get(h)) match
        case (Some(a), Some(b)) =>
          pathOf(a).zip(pathOf(b)).takeWhile((x, y) => x == y).lastOption.fold(-1)(_._1)
        case _ => -1
    }
    /** class2 of graph `lvl` (-1 is the root): build_skeleton for each child
      * cluster, then the edges in the class2 order. A one-rank cluster edge
      * goes through `interclrep` (`find_fast_edge` does not compare ports
      * here); each other segment is a new fast edge between its live ends. */
    def class2Level(lvl: Int): Unit =
      childrenOf(lvl).foreach { c =>
        val (lo, hi) = clRanks(c)
        (lo until hi).foreach(r => sMake(skNode(c, r), skNode(c, r + 1)))
      }
      var i = 0
      while i < nSegs do
        if feLevel(i) >= -1 then
          if feLevel(i) == lvl then
            val lt = liveEnd(2 * i); val lh = liveEnd(2 * i + 1)
            feByPair.get((lt, lh)) match
              case Some(f) => f.count += 1; f.xpen += segW(i); f.wParts += WeightPart.Whole(i); segFE(i) = f
              case None    => segFE(i) = newFE(lt, lh, i)
            segSim(i) = segFE(i).sim
        else if segLevel(i) == lvl then
          segSim(i) = sMake(liveEnd(2 * i), liveEnd(2 * i + 1))
        i += 1
    class2Level(-1)
    /** The segments of each original edge, in rank order. */
    val segsOfEdge: Map[Int, Vector[Int]] = (0 until nSegs).toVector.groupBy(segOwner(_))
    // The segment of each one-rank cluster edge, by original edge index.
    val feSegOfEdge: Map[Int, Int] =
      (0 until nSegs).iterator.filter(feLevel(_) >= -1).map(i => segOwner(i) -> i).toMap
    // The original (non-loop) edges at each node in cgraph order: the
    // out-edges by (head seq, edge seq), the in-edges by (tail seq, edge seq).
    val nodeSeqC: Map[String, Int] = g.nodes.iterator.map(_.id).zipWithIndex.toMap
    val origOut: Map[String, Vector[Int]] = vOrigEnds.indices.toVector.groupBy(j => vOrigEnds(j)._1)
      .map((n, js) => n -> js.sortBy(j => (nodeSeqC.getOrElse(vOrigEnds(j)._2, Int.MaxValue), j)))
    val origIn: Map[String, Vector[Int]] = vOrigEnds.indices.toVector.groupBy(j => vOrigEnds(j)._2)
      .map((n, js) => n -> js.sortBy(j => (nodeSeqC.getOrElse(vOrigEnds(j)._1, Int.MaxValue), j)))
    /** ED_xpenalty of each original (non-loop) edge, without merged edges. */
    val ownXpen: Vector[Long] = g.edges.filter(e => e.tail != e.head).map(Rank.initXpenalty(_, g)).toVector
    /** `map_path` for the fast edge of segment i, after its cluster expanded. */
    def mapPathFE(i: Int): Unit =
      val f    = segFE(i)
      val from = liveEnd(2 * i); val to = liveEnd(2 * i + 1)
      if !(f.t == from && f.h == to) then
        val ex = feByPair.get((from, to)).filter(e => e.live && portsOf(segOwner(i)).portsEq(e.gvPorts))
        if f.count > 1 then
          ex match
            case Some(e) => e.count += 1; e.xpen += segW(i); e.wParts += WeightPart.Whole(i); segFE(i) = e // merge_oneway
            case None    => segFE(i) = newFE(from, to, i); f.count -= 1
        else
          ex match
            case Some(e) => // only the edges that merge_chain adds bring a weight
              e.count += 1; e.xpen += segW(i) - ownXpen(segOwner(i)); e.wParts += WeightPart.MergedOnly(i); segFE(i) = e
            case None    => segFE(i) = newFE(from, to, i)
        segSim(i) = segFE(i).sim
    /** `map_path` for a chain of two or more segments (ED_count 1): a new
      * first segment from the live tail, then a new last segment to the live
      * head, each one before the delete of the old one. A new segment has the
      * ED_xpenalty of its own edge. Then `merge_chain` adds the edges that
      * class2 merged into this one to EACH segment, once for each interclexp.
      * So the segments of one chain can have different xpenalties (448). */
    def mapPathChain(segs: Vector[Int]): Unit =
      val own = ownXpen(segOwner(segs.head))
      val i0 = segs.head; val e0 = segSim(i0)
      val from = liveEnd(2 * i0)
      if e0 != null && e0.t != from then
        segSim(i0) = sMake(from, e0.h); sDelete(e0); segW(i0) = own
      val iL = segs.last; val eL = segSim(iL)
      val to = liveEnd(2 * iL + 1)
      if eL != null && eL.h != to then
        segSim(iL) = sMake(eL.t, to); sDelete(eL); segW(iL) = own
      segs.foreach(i => segW(i) += segData(i).xpen - own)
    /** interclexp(K) for the fast edges, then remove_rankleaders(K): each
      * node of K (nested members too) in node order walks its edges of the
      * root (out-edges, then in-edges) that have an end outside K. */
    def splitFEs(k: Int): Unit =
      def insideK(id: String): Boolean =
        val c = clustOf.getOrElse(id, -1)
        c >= 0 && inside(c, k)
      def mapPath(j: Int): Unit =
        feSegOfEdge.get(j) match
          case Some(i) => if segFE(i) != null then mapPathFE(i)
          case None    => segsOfEdge.get(j).foreach(ss => if ss.length > 1 then mapPathChain(ss))
      g.nodes.foreach { n =>
        if insideK(n.id) then
          origOut.getOrElse(n.id, Vector.empty).foreach(j => if !insideK(vOrigEnds(j)._2) then mapPath(j))
          origIn.getOrElse(n.id, Vector.empty).foreach(j => if !insideK(vOrigEnds(j)._1) then mapPath(j))
      }
      // remove_rankleaders(K)
      clRanks.get(k).foreach { (lo, hi) =>
        (lo to hi).foreach { r =>
          val v = skNode(k, r)
          sOut.get(v).foreach(l => while l.nonEmpty do sDelete(l(0)))
          sIn.get(v).foreach(l => while l.nonEmpty do sDelete(l(0)))
        }
      }
      def ofK(x: CNode): Boolean = x match
        case CNode.Sk(c, _) => c == k
        case _              => false
      val dead = feByPair.valuesIterator.filter(f => ofK(f.t) || ofK(f.h)).toVector
      dead.foreach { f => f.live = false; feByPair.remove((f.t, f.h)) }
      // A pair can hold a second fast edge (other ports): it takes the place.
      var i = 0
      while i < nSegs do
        val f = segFE(i)
        if f != null && f.live && !feByPair.contains((f.t, f.h)) then feByPair((f.t, f.h)) = f
        i += 1

    def rebuildAdjacency(): Unit =
      // ND_mval stays on the node: the new record takes it from the old one.
      val keepMv = mutable.ArrayBuffer.empty[(CNode, Double, AnyRef)]
      hAdj.foreach((x, a) => if a.mvOwner != null then keepMv += ((x, a.mv, a.mvOwner)))
      hAdj.valuesIterator.foreach(_.live = false)
      hAdj.clear()
      def touch(x: CNode): CAdj = hAdj.getOrElseUpdate(x, CAdj())
      rows.valuesIterator.foreach(_.foreach(touch))
      clRanks.foreach { case (ci, (lo, hi)) =>
        if skeletonLive(ci) then
          (lo until hi).foreach { r =>
            val a = skNode(ci, r); val b = skNode(ci, r + 1)
            val ra = touch(a); val rb = touch(b)
            // CL_CROSS (build_skeleton)
            ra.addOut(b, rb, 1000L, SegPorts.default); rb.addIn(a, ra, 1000L, SegPorts.default)
          }
      }
      // A fast edge of a one-rank cluster edge goes in at its first segment.
      val feDone = mutable.HashSet.empty[FastE]
      var i = 0
      while i < nSegs do
        val lt = liveEnd(2 * i); val lh = liveEnd(2 * i + 1)
        // a segment INSIDE a still-collapsed cluster IS the skeleton chain
        val collapsedIntra = (lt, lh) match
          case (CNode.Sk(c1, _), CNode.Sk(c2, _)) => c1 == c2
          case _                                  => false
        val f = segFE(i)
        if f != null then
          if !f.live then sys.error(s"Order: segment ${segArr(i)} has a deleted fast edge")
          if !collapsedIntra && feDone.add(f) then
            val ra = touch(f.t); val rb = touch(f.h)
            ra.addOut(f.h, rb, f.xpen, f.ports); rb.addIn(f.t, ra, f.xpen, f.ports)
        else if !collapsedIntra && lt != lh then
          val ra = touch(lt); val rb = touch(lh)
          val p  = livePorts(lt, lh, segP(i))
          ra.addOut(lh, rb, segW(i), p); rb.addIn(lt, ra, segW(i), p)
        i += 1
      keepMv.foreach { (x, v, o) =>
        hAdj.get(x).foreach { a => a.mv = v; a.mvOwner = o }
      }
    rebuildAdjacency()
    val emptyRow = mutable.ArrayBuffer.empty[CNode]
    val emptyAdj = CAdj() // never changed: a node with no entry reads it
    /** The live record of `x`. A CNode object keeps the last record found
      * for it, so a second call needs no hash lookup. */
    def adjOf(x: CNode): CAdj =
      val r = x.rec
      if r != null && r.live then r
      else
        val r2 = hAdj.getOrElse(x, null)
        if r2 == null then emptyAdj else { x.rec = r2; r2 }
    /** ND_order of the installed nodes. The order of a node lives in its
      * CAdj record (`pos`). Each node of a rank row has a record, because
      * `rebuildAdjacency` makes one for each of them. A node in no row has
      * no order: `apply` fails for it, and `getOrElse` gives the default. */
    object gpos:
      def apply(x: CNode): Int =
        val p = adjOf(x).pos
        if p < 0 then throw java.util.NoSuchElementException(s"key not found: $x") else p
      def getOrElse(x: CNode, default: Int): Int =
        val p = adjOf(x).pos
        if p < 0 then default else p
      def update(x: CNode, i: Int): Unit =
        val r = adjOf(x)
        if r eq emptyAdj then throw java.util.NoSuchElementException(s"key not found: $x")
        r.pos = i
    /** The order of the node `x` whose record is `a`. */
    inline def posOf(a: CAdj, x: CNode): Int =
      val p = a.pos
      if p >= 0 then p else gpos(x)
    def reindex(): Unit =
      hAdj.valuesIterator.foreach(_.pos = -1)
      rows.valuesIterator.foreach(rb => rb.iterator.zipWithIndex.foreach((n, i) => gpos(n) = i))
    reindex()
    /** ND_mval of the nodes for one mincross pass: a map from node to value
      * that starts empty. The value of a node with a record lives in the
      * record (no rebuild happens during a pass); the value of another
      * node lives in a hash map. */
    final class Mval:
      private val other = mutable.HashMap.empty[CNode, Double]
      def getOrElse(x: CNode, default: Double): Double =
        val a = adjOf(x)
        if a eq emptyAdj then other.getOrElse(x, default)
        else if a.mvOwner eq this then a.mv
        else default
      def update(x: CNode, v: Double): Unit =
        val a = adjOf(x)
        if a eq emptyAdj then other(x) = v
        else { a.mvOwner = this; a.mv = v }
    // ND_mval is a field of the node, so the passes after the root pass
    // share one Mval. It starts with the values that the root pass left.
    // A cluster pass sets the values of its own slice only, and `flat_mval`
    // of a node in the slice can read a flat neighbour outside it: that
    // neighbour has the value of the last pass that covered it (0 when no
    // pass did, as calloc gives).
    val mvalG = Mval()
    rootSink.mval.foreach((x, v) => mvalG(x) = v)
    def out(x: CNode): mutable.ArrayBuffer[CNode] = adjOf(x).out
    def in(x: CNode): mutable.ArrayBuffer[CNode]  = adjOf(x).in
    def portedC(x: CNode): Boolean = x match
      case nd @ CNode.Nd(n) =>
        if nd.ndPorted == -1 then nd.ndPorted = if hasPort(n) then 1 else 0
        nd.ndPorted == 1
      case _ => false
    /** The cluster of `x`: -1 is the root graph. */
    def clustOfC(x: CNode): Int = x match
      case nd @ CNode.Nd(n) =>
        if nd.ndClust == -3 then nd.ndClust = cIdx(n)
        nd.ndClust
      case CNode.Sk(ci, _) => ci
    /** True when `x` is inside cluster `k` (a rankleader of a child of `k`
      * is inside `k`). The slice of `k` on a rank is the run of these. */
    def insideC(x: CNode, k: Int): Boolean =
      val c = clustOfC(x)
      c >= 0 && inside(c, k)

    // ── the flat (same-rank) edges, in the CNode domain ───────────────────
    // ND_flat_out, ND_flat_in and ED_weight change during dot_mincross. The
    // root pass starts them with the root flat edges and changes them with
    // flat_rev. Each expand_cluster adds the edges of its cluster
    // (class2(subg), then interclexp). The flat_breakcycles and flat_reorder
    // of each cluster change them again with flat_rev.
    val flOut = rootSink.out
    val flIn  = rootSink.in
    val flWt  = rootSink.wt
    def fOut(n: CNode): mutable.ArrayBuffer[CNode] = flOut.getOrElse(n, emptyRow)
    def fIn(n: CNode): mutable.ArrayBuffer[CNode]  = flIn.getOrElse(n, emptyRow)
    /** ND_low (`flatindex`). The root pass sets it on its nodes; the
      * flat_breakcycles of a cluster sets it again on the nodes of its slice. */
    val ndLow = rootSink.low
    /** GD_rank(g)[r].flat, keyed by (graph, rank). Graph -1 is the root. */
    val flatMx = mutable.HashMap.empty[(Int, Int), mutable.HashSet[(Int, Int)]]
    rootSink.mx.foreach((r, m) => flatMx((-1, r)) = m)
    /** GD_has_flat_edges of each cluster: `flat_edge(subg, e)` sets it. */
    val hasFlatEdges = mutable.Set.empty[Int]
    // The flat edges at a node, in the cgraph order: the out-edges by head
    // seq (the `flatPairs` order), the in-edges by tail seq.
    val flatByTail: Map[LayoutNode, Vector[(LayoutNode, LayoutNode, Double)]] =
      flatPairs.groupBy(_._1)
    val flatByHead: Map[LayoutNode, Vector[(LayoutNode, LayoutNode, Double)]] =
      val seq = g.nodes.iterator.map(_.id).zipWithIndex.toMap
      def seqOf(n: LayoutNode): Int = n match
        case LayoutNode.Real(id) => seq.getOrElse(id, Int.MaxValue)
        case _                   => Int.MaxValue
      flatPairs.zipWithIndex.groupBy(_._1._2).view
        .mapValues(_.sortBy((p, i) => (seqOf(p._1), i)).map(_._1)).toMap
    /** `flat_edge(g, e)` (fastgr.c): append the edge to the two lists. The
      * graph `g` is a cluster index, or -1 for the root. */
    def flatEdge(gi: Int, t: CNode, h: CNode, w: Double): Unit =
      flOut.getOrElseUpdate(t, mutable.ArrayBuffer.empty) += h
      flIn.getOrElseUpdate(h, mutable.ArrayBuffer.empty) += t
      flWt((t, h)) = w
      if gi >= 0 then hasFlatEdges += gi
    /** `delete_flat_edge` + `flat_rev` (mincross.c): the reversed edge merges
      * into an edge h -> t that exists (`merge_oneway` adds the weight), else
      * it is a new edge of graph `gi` (`new_virtual_edge` copies the weight). */
    def flatRev(gi: Int, t: CNode, h: CNode): Unit =
      val w = flWt.remove((t, h)).getOrElse(0.0)
      zap(fOut(t), h); zap(fIn(h), t)
      if fOut(h).contains(t) then flWt((h, t)) = flWt.getOrElse((h, t), 0.0) + w
      else flatEdge(gi, h, t, w)
    /** `inside_cluster(g, v)` for the flat machinery: a NORMAL node that
      * `agcontains(g, v)`. A flat edge has two real ends during mincross, so
      * the VIRTUAL branch of gv never applies here. */
    def insideReal(x: CNode, k: Int): Boolean = x match
      case CNode.Nd(LayoutNode.Real(_)) => insideC(x, k)
      case _                            => false

    // A node whose only neighbours share its rank has EMPTY in/out fast
    // lists, so `medians` records no median for it and `flat_mval`
    // (mincross.c:1706) is the only thing that seats it — 191's
    // PredictorView/PredictorState reach their cluster only through flat
    // edges to ProgramPredictorsGiven. `flat_mval` reads the lists as they
    // are now, with the weight-0 edges too.
    /** `flat_mval` — seat an edgeless node beside its flat neighbour: one to
      * the RIGHT of its highest-order flat-in tail, else one to the LEFT of
      * its lowest-order flat-out head. Returns true when it could not (⇒
      * `hasfixed`, which stops `reorder` shrinking its window).
      *
      * A cluster's own `medians` only walks its OWN slice, so a flat
      * neighbour outside the cluster has the value of the last pass that
      * covered it (see `mvalG`), or 0.0 when no pass did (gv's ND_mval is
      * calloc'd). */
    def flatMvalOf(mval: Mval, n: CNode): Boolean =
      def mvalOf(x: CNode): Double = mval.getOrElse(x, 0.0)
      // `ordOf` tolerates a flat neighbour that is not installed right now:
      // interclexp wires a flat edge to the REAL node even while that node's
      // cluster is still collapsed, and gv just reads its stale ND_order.
      def ordOf(x: CNode): Int = gpos.getOrElse(x, 0)
      val fin = fIn(n)
      if fin.nonEmpty then
        var nn = fin(0)
        fin.foreach(t => if ordOf(t) > ordOf(nn) then nn = t)
        if mvalOf(nn) >= 0 then { mval(n) = mvalOf(nn) + 1; false } else true
      else
        val fout = fOut(n)
        if fout.nonEmpty then
          var nn = fout(0)
          fout.foreach(h => if ordOf(h) < ordOf(nn) then nn = h)
          if mvalOf(nn) > 0 then { mval(n) = mvalOf(nn) - 1; false } else true
        else true

    // The crossing cache of gv's `ncross` (mincross.c:1645): one count for
    // each rank (`cache_nc`, the crossings between r and r + 1) and a flag
    // (`valid`). gv clears a flag only at these places: `build_ranks` and
    // `merge_ranks` (expandCluster), `flat_reorder` (rank r only), `reorder`
    // (r and r − 1 when it changed the order), `transpose_step` (r, and r − 1
    // and r + 1 inside the ranks of the graph of the pass) and `restore_best`
    // (the ranks of the graph of the pass). So in a cluster pass a count can
    // be stale: a swap on the top rank of the cluster does not clear the
    // count between that rank and the rank above it. The cache starts with
    // the state that the root pass left (the counts of its LAST component).
    val ncSpan  = math.max(0, gMaxR - gMinR + 1)
    val ncValid = new Array[Boolean](ncSpan)
    val ncVal   = new Array[Long](ncSpan)
    rootSink.nc.foreach(_.foreach { (r, v) =>
      if r >= gMinR && r <= gMaxR then { ncValid(r - gMinR) = true; ncVal(r - gMinR) = v }
    })
    /** `GD_rank(Root)[r].valid = false`. */
    def ncClear(r: Int): Unit = if r >= gMinR && r <= gMaxR then ncValid(r - gMinR) = false
    /** `expand_cluster` + `merge_ranks` (cluster.c:288): the cluster's
      * rankleaders are replaced IN PLACE by its own `build_ranks(subg, 0)`
      * install, then the surrounding graph is rewired around it. */
    // The real node of each graph node, in node order. One object for
    // each node keeps its hash, so a lookup does not hash the id again.
    val realNodes: Vector[LayoutNode] = g.nodes.map(nn => LayoutNode.Real(nn.id): LayoutNode).toVector
    def expandCluster(ci: Int): Unit =
      val interior = internalInstall(ci)
      // merge_ranks: fast_node PREPENDS each node, walking ranks ascending and
      // each rank left-to-right, so this block lands at the head reversed.
      // The rankleaders of the child clusters go into GD_nlist too, but
      // `remove_rankleaders` deletes them when the child expands, so they
      // never reach `dot_position`.
      mergedNlist.prependAll(
        (clRanks(ci)._1 to clRanks(ci)._2)
          .flatMap(r => interior.getOrElse(r, Vector.empty))
          .collect { case CNode.Nd(n) => n }.reverse)
      val (lo, hi) = clRanks(ci)
      (lo to hi).foreach { r =>
        val rb   = rows.getOrElseUpdate(r, mutable.ArrayBuffer.empty)
        val repl = interior.getOrElse(r, Vector.empty)
        val idx  = rb.indexOf(CNode.Sk(ci, r): CNode)
        if idx >= 0 then { rb.remove(idx); rb.insertAll(idx, repl) }
        else rb ++= repl
      }
      expanded(ci) = true
      // build_ranks(subg, 0) clears the ranks of ci, and merge_ranks also
      // clears the rank above ci and the rank below it (when that rank is
      // above the last rank of the root).
      (lo to hi).foreach(ncClear)
      if lo - 1 >= gMinR then ncClear(lo - 1)
      if hi + 1 < gMaxR then ncClear(hi + 1)
      class2Level(ci) // class2(subg)
      splitFEs(ci)    // interclexp(subg), remove_rankleaders(subg)
      rebuildAdjacency()
      reindex()
      // class2(subg): a flat edge between two DIRECT members of ci is a flat
      // edge of ci. `flatPairs` has the class2 order (each tail in node
      // order, its out-edges by head seq), and it merged the parallels.
      flatPairs.foreach { (t, h, w) =>
        if cOf(t).contains(ci) && cOf(h).contains(ci) then
          flatEdge(ci, CNode.Nd(t), CNode.Nd(h), w)
      }
      // interclexp(subg): each node of ci (nested members too), in node
      // order, walks its root edges (out-edges, then in-edges). A flat edge
      // with one end outside ci becomes a ROOT flat edge, unless
      // `find_flat_edge(tail, head)` finds one. An edge that a flat_rev
      // reversed is not found, so gv makes the original edge again.
      def insideCi(n: LayoutNode): Boolean =
        val c = cIdx(n)
        c >= 0 && inside(c, ci)
      realNodes.foreach { n =>
        if insideCi(n) then
          val outs = flatByTail.getOrElse(n, Vector.empty).filter(p => !insideCi(p._2))
          val ins  = flatByHead.getOrElse(n, Vector.empty).filter(p => !insideCi(p._1))
          (outs ++ ins).foreach { (t, h, w) =>
            val (ct, ch) = (CNode.Nd(t): CNode, CNode.Nd(h): CNode)
            if !fOut(ct).contains(ch) then flatEdge(-1, ct, ch, w)
          }
      }


    // ── per-cluster refinement: `mincross_clust` → mincross(subg, 2). The
    //    cluster's rank arrays are SLICES of the root's (contiguous by
    //    construction); medians use GLOBAL neighbor positions and `ncross`
    //    counts over the WHOLE root graph (gv ncross reads the Root globals),
    //    so the unavoidable cross-cluster crossings keep the iterations alive
    //    and reverse-pass tie-swaps can flip equal-median pairs. ──
    // gv `ncross` (mincross.c:1626) over the root graph — the cluster-interior
    // and ReMincross drivers both read this global count. It is WEIGHTED by
    // ED_xpenalty and carries the `local_cross` term for ported nodes;
    // counting raw inversions instead optimises a different objective.
    def localOutG(v: CNode): Long =
      val a  = adjOf(v)
      val os = a.out
      var c = 0L; var i = 0
      while i < os.length do
        var j = i + 1
        while j < os.length do
          val e = os(i); val f = os(j)
          if (posOf(a.outA(j), f) - posOf(a.outA(i), e)).sign *
             (a.outP(j).tailPX - a.outP(i).tailPX).sign < 0 then
            c += a.outW(i) * a.outW(j)
          j += 1
        i += 1
      c
    def localInG(v: CNode): Long =
      val a   = adjOf(v)
      val is0 = a.in
      var c = 0L; var i = 0
      while i < is0.length do
        var j = i + 1
        while j < is0.length do
          val e = is0(i); val f = is0(j)
          if (posOf(a.inA(j), f) - posOf(a.inA(i), e)).sign *
             (a.inP(j).headPX - a.inP(i).headPX).sign < 0 then
            c += a.inW(i) * a.inW(j)
          j += 1
        i += 1
      c
    // The scratch array of `ordersOf`. It sits in an object, not in a local
    // `var`, because a `var` that a local def captures is boxed, and each
    // read goes through the box.
    final class Scratch:
      var pos = new Array[Int](16)
    val scratch  = Scratch()
    val segCross = SegCross()
    /** The weighted crossings of the segments between rank r and r + 1. */
    def rankCross(r: Int): Long =
      val row = rows.getOrElse(r, emptyRow)
      val sc  = segCross
      sc.reset()
      var q = 0
      while q < row.length do
        val u  = row(q)
        val a  = adjOf(u)
        val os = a.out
        if os.nonEmpty then
          val pu = posOf(a, u)
          var k = 0
          while k < os.length do
            sc.add(pu, posOf(a.outA(k), os(k)), a.outW(k))
            k += 1
        q += 1
      sc.count()
    def ncrossGlobal(): Long =
      var c = 0L
      var r = gMinR
      while r < gMaxR do
        val k = r - gMinR
        if ncValid(k) then c += ncVal(k)
        else
          var x = rankCross(r)
          rows.getOrElse(r, emptyRow).foreach(v => if portedC(v) then x += localOutG(v))
          rows.getOrElse(r + 1, emptyRow).foreach(v => if portedC(v) then x += localInG(v))
          ncVal(k) = x; ncValid(k) = true
          c += x
        r += 1
      c

    /** The sorted median keys VAL(node, port) = MC_SCALE * ND_order +
      * port.order of `n`: of its out-edges when `down`, else of its in-edges.
      * `medians` skips an edge with xpenalty 0 (constraint=false,
      * mincross.c:1705). */
    def medianKeys(n: CNode, down: Boolean): Array[Int] =
      val a  = adjOf(n)
      val ns = if down then a.out else a.in
      val ws = if down then a.outW else a.inW
      var cnt = 0; var i = 0
      while i < ns.length do { if ws(i) > 0 then cnt += 1; i += 1 }
      val keys = new Array[Int](cnt)
      var k = 0; i = 0
      while i < ns.length do
        if ws(i) > 0 then
          keys(k) = 256 * posOf(if down then a.outA(i) else a.inA(i), ns(i)) +
            (if down then a.outP(i).headOrd else a.inP(i).tailOrd)
          k += 1
        i += 1
      scala.util.Sorting.quickSort(keys)
      keys
    // in_cross/out_cross (mincross.c:620): WEIGHTED by ED_xpenalty on both
    // edges, and an equal-order tie breaks on the endpoints' canonical port
    // p.x — two record/HTML ports on one node still cross. Counting raw
    // unweighted inversions makes transpose swap pairs gv leaves alone. The
    // cluster-interior pass and the ReMincross pass both use these.
    /** The orders of the ends of `n` edges of a node: `ends` are their
      * records and `nodes` their CNodes. The result is valid until the next
      * call. */
    def ordersOf(ends: Array[CAdj], nodes: mutable.ArrayBuffer[CNode]): Array[Int] =
      val n = nodes.length
      if scratch.pos.length < n then scratch.pos = new Array[Int](2 * n)
      val buf = scratch.pos
      var j = 0
      while j < n do { buf(j) = posOf(ends(j), nodes(j)); j += 1 }
      buf
    def crossIn(v: CNode, w: CNode): Long =
      val av = adjOf(v); val aw = adjOf(w)
      val iv = av.in; val iw = aw.in
      var c = 0L
      if iv.nonEmpty && iw.nonEmpty then
        val py = ordersOf(aw.inA, iw)
        var i = 0
        while i < iv.length do
          val px = posOf(av.inA(i), iv(i))
          var j = 0
          while j < iw.length do
            if px > py(j) || (px == py(j) && av.inP(i).tailPX > aw.inP(j).tailPX) then
              c += av.inW(i) * aw.inW(j)
            j += 1
          i += 1
      c
    def crossOut(v: CNode, w: CNode): Long =
      val av = adjOf(v); val aw = adjOf(w)
      val ov = av.out; val ow = aw.out
      var c = 0L
      if ov.nonEmpty && ow.nonEmpty then
        val py = ordersOf(aw.outA, ow)
        var i = 0
        while i < ov.length do
          val px = posOf(av.outA(i), ov(i))
          var j = 0
          while j < ow.length do
            if px > py(j) || (px == py(j) && av.outP(i).headPX > aw.outP(j).headPX) then
              c += av.outW(i) * aw.outW(j)
            j += 1
          i += 1
      c

    def refineCluster(ci: Int): Unit =
      val (cLo, cHi) = clRanks(ci)
      def slice(r: Int): (Int, Int) = // [from, until) of this cluster's members
        val rb   = rows(r)
        var from = 0
        while from < rb.length && !insideC(rb(from), ci) do from += 1
        var until = from
        while until < rb.length && insideC(rb(until), ci) do until += 1
        (from, until)
      def exchange(r: Int, i: Int, j: Int): Unit =
        val rb = rows(r); val a = rb(i); val b = rb(j)
        rb(i) = b; rb(j) = a; gpos(a) = j; gpos(b) = i

      // ── flat_breakcycles(subg) (mincross.c) ────────────────────────────
      // Per rank of ci: ND_low = the index in the cluster's slice, for every
      // node. A rank gets a new matrix only when a node of the slice has a
      // flat out-edge. `flat_search` skips an edge with an end outside ci
      // (`hascl` is true) and an edge of weight 0.
      def flatBreakcycles(): Unit =
        (cLo to cHi).foreach { r =>
          val (from, until) = slice(r)
          val rb  = rows(r)
          var any = false
          (from until until).foreach { k =>
            ndLow(rb(k)) = k - from
            if fOut(rb(k)).nonEmpty then any = true
          }
          if any then
            val m = mutable.HashSet.empty[(Int, Int)] // new_matrix
            flatMx((ci, r)) = m
            val mark    = mutable.Set.empty[CNode]
            val onstack = mutable.Set.empty[CNode]
            val path    = mutable.Stack.empty[DfsFrame[CNode, CNode]]
            def enter(v: CNode): Unit =
              if !mark(v) then
                mark += v; onstack += v
                path.push(DfsFrame(v, fOut(v)))
            (from until until).foreach { k =>
              enter(rb(k))
              // flat_search: a loop, because a path can have all the nodes of the rank
              while path.nonEmpty do
                val f = path.top
                val v = f.node
                if f.i >= f.items.length then { onstack -= v; path.pop() }
                else
                  val h = f.items(f.i)
                  if !(insideReal(v, ci) && insideReal(h, ci)) then f.i += 1 // agcontains
                  else if flWt.getOrElse((v, h), 0.0) == 0.0 then f.i += 1
                  else if onstack(h) then
                    m += ((ndLow(h), ndLow(v)))
                    flatRev(ci, v, h) // the last item moves to items(i): do not advance
                  else
                    m += ((ndLow(v), ndLow(h)))
                    f.i += 1
                    enter(h)
            }
        }

      // ── flat_reorder(subg) (mincross.c) ────────────────────────────────
      // The same reverse-topological sort as the root pass, on the slice of
      // each rank. An edge is constraining only when its weight is not 0 and
      // its two ends are inside ci. GD_flip(subg) is always 0 (see
      // internalInstall), so the scan goes right to left and the result is
      // reversed. Then each flat out-edge of the slice that points right to
      // left gets flat_rev: the head can be outside ci, and then its order
      // is its order in the root rank.
      def flatReorder(): Unit =
        if hasFlatEdges(ci) then
          (cLo to cHi).foreach { r =>
            val (from, until) = slice(r)
            val n  = until - from
            val rb = rows(r)
            if n > 0 then
              ncClear(r)
              def constraining(t: CNode, h: CNode): Boolean =
                flWt.getOrElse((t, h), 0.0) != 0.0 && insideReal(t, ci) && insideReal(h, ci)
              val fmark = mutable.Set.empty[CNode]
              val temp  = mutable.ArrayBuffer.empty[CNode]
              def post(v: CNode): Unit = postorder(v, fOut, constraining, fmark, temp)
              var i = 0
              while i < n do
                val v      = rb(until - 1 - i)
                val inCnt  = fIn(v).count(t => constraining(t, v))
                val outCnt = fOut(v).count(h => constraining(v, h))
                if inCnt == 0 && outCnt == 0 then temp += v
                else if !fmark(v) && inCnt == 0 then post(v)
                i += 1
              if temp.length == n then
                val sorted = temp.reverse
                (0 until n).foreach { j => rb(from + j) = sorted(j); gpos(sorted(j)) = from + j }
                (from until until).foreach { k =>
                  val v   = rb(k)
                  val lst = fOut(v)
                  var j = 0
                  while j < lst.length do
                    val h = lst(j)
                    if gpos.getOrElse(h, 0) < gpos(v) then
                      flatRev(ci, v, h) // the last item moves to lst(j): do not advance
                    else j += 1
                }
          }

      flatBreakcycles()
      flatReorder()

      // Only flatBreakcycles above makes a matrix of ci, so this tells if
      // any rank of ci has one for the rest of the pass.
      val ciHasMx = flatMx.keysIterator.exists(_._1 == ci)
      /** `left2right(subg, v, w)` with ReMincross off. Two rankleaders of
        * different child clusters may swap (the ND_clust rule gives false).
        * Other pairs read the matrix of ci at ND_low. A rankleader has no
        * flat edge, so the matrix never holds it. */
      def left2right(v: CNode, w: CNode): Boolean =
        if !ciHasMx then false
        else flatMx.get((ci, rankOfC(v))) match
          case None    => false
          case Some(m) => m.contains((ndLow.getOrElse(v, -1), ndLow.getOrElse(w, -1)))

      val mval = mvalG
      def medians(r0: Int, r1: Int): Boolean =
        val (from, until) = slice(r0)
        val rb = rows(r0)
        var k = from
        while k < until do
          val n    = rb(k)
          // VAL(node, port) = MC_SCALE*ND_order + port.order (mincross.c:1709)
          // — the same integer median key the root pass uses. Dropping the
          // port term makes two edges into the same node tie when gv orders
          // them, so a rank full of ported HTML nodes never reorders.
          val nbrs = medianKeys(n, r1 > r0)
          mval(n) = nbrs.length match
            case 0 => -1.0
            case 1 => nbrs(0).toDouble
            case 2 => ((nbrs(0) + nbrs(1)) / 2).toDouble // C int division
            case j =>
              val rm = j / 2
              if j % 2 == 1 then nbrs(rm).toDouble
              else
                val lm    = rm - 1
                val rspan = nbrs(j - 1) - nbrs(rm)
                val lspan = nbrs(lm) - nbrs(0)
                if lspan == rspan then ((nbrs(lm) + nbrs(rm)) / 2).toDouble // int div
                else (nbrs(lm).toDouble * rspan + nbrs(rm).toDouble * lspan) / (lspan + rspan)
          k += 1
        // medians' tail (mincross.c:1745): a node with NO fast edges at all is
        // seated from its FLAT neighbours instead, and `hasfixed` reports the
        // ones that could not be — that stops reorder shrinking its window.
        var hasfixed = false
        k = from
        while k < until do
          val n = rb(k)
          if out(n).isEmpty && in(n).isEmpty then hasfixed = flatMvalOf(mval, n) || hasfixed
          k += 1
        hasfixed
      def reorder(r: Int, reverse: Boolean, hasfixed: Boolean): Unit =
        val (from, until) = slice(r)
        val rb = rows(r)
        var changed = false
        var ep = until
        var nelt = until - from - 1
        while nelt >= 0 do
          var lp = from
          while lp < ep do
            while lp < ep && mval.getOrElse(rb(lp), -1.0) < 0 do lp += 1
            if lp < ep then
              // The `###` rule keys off ND_clust, and `expand_cluster` runs
              // `class2(subg)` → `mark_clusters(subg)`, whose first loop sets
              // `ND_clust(n) = NULL` for every node of subg. Its second loop
              // marks only the nodes of subg's OWN child clusters, and these
              // are not in the slice: their rankleaders are. So in this pass
              // ND_clust is set exactly on the child rankleaders (`Sk`), and
              // the rule applies to them. `left2right` reads the flat matrix
              // of ci: a constraining flat edge from lp to a scanned node
              // pins lp (muststay).
              var rp = lp + 1
              var muststay = false
              var found    = false
              var sawclust = false
              while rp < ep && !muststay && !found do
                val isSk = rb(rp) match
                  case _: CNode.Sk => true
                  case _           => false
                if sawclust && isSk then rp += 1 // ###
                else if left2right(rb(lp), rb(rp)) then muststay = true
                else if mval.getOrElse(rb(rp), -1.0) >= 0 then found = true
                else
                  if isSk then sawclust = true // ###
                  rp += 1
              if rp < ep then
                if !muststay then
                  val p1 = mval.getOrElse(rb(lp), -1.0)
                  val p2 = mval.getOrElse(rb(rp), -1.0)
                  val doSwap = p1 > p2 || (p1 >= p2 && reverse)
                  if doSwap then { exchange(r, lp, rp); changed = true }
                lp = rp
              else lp = ep
            else lp = ep
          if !hasfixed && !reverse then ep -= 1
          nelt -= 1
        if changed then { ncClear(r); if r > 0 then ncClear(r - 1) }
      // transpose_step (mincross.c:700) is PER RANK and carries gv's
      // `candidate` gating: a rank clears its own flag on entry and re-arms
      // itself and its two neighbours whenever it swaps. Sweeping every rank
      // on every pass instead visits swaps in a different order, which decides
      // the ties — 191's programs_para ended with ParaCategoryGiven and
      // ProgramPredictorsGiven the wrong way round.
      val candidate = mutable.HashMap.from((cLo to cHi).map(r => r -> true))
      def transposeStep(r: Int, reverse: Boolean): Long =
        var delta = 0L
        candidate(r) = false
        val (from, until) = slice(r)
        val rb = rows(r)
        // out_cross is gated on `GD_rank(g)[r + 1].n > 0`, and for a CLUSTER
        // that array is its own slice — zero past its maxrank, so the
        // cluster's bottom rank contributes in_cross only.
        val hasBelow = r < cHi
        var i = from
        while i < until - 1 do
          val v = rb(i); val w = rb(i + 1)
          // a constraining flat edge v -> w pins the pair
          if !left2right(v, w) then
            val c0 = crossIn(v, w) + (if hasBelow then crossOut(v, w) else 0L)
            val c1 = crossIn(w, v) + (if hasBelow then crossOut(w, v) else 0L)
            if c1 < c0 || (c0 > 0 && reverse && c1 == c0) then
              exchange(r, i, i + 1)
              delta += c0 - c1
              candidate(r) = true
              ncClear(r)
              if r > cLo then { candidate(r - 1) = true; ncClear(r - 1) }
              if r < cHi then { candidate(r + 1) = true; ncClear(r + 1) }
          i += 1
        delta
      def transpose(reverse: Boolean): Unit =
        (cLo to cHi).foreach(r => candidate(r) = true)
        var delta = 0L
        while {
          delta = 0L
          (cLo to cHi).foreach(r => if candidate(r) then delta += transposeStep(r, reverse))
          delta >= 1
        } do ()
      def mincrossStep(pass: Int): Unit =
        val reverse = pass % 4 < 2
        // mincross_step (mincross.c:1252): the down pass normally starts one
        // rank INSIDE (the topmost rank has nothing above to take medians
        // from) — but a cluster whose minrank is below the root's DOES have a
        // rank above it, so `first--` puts the sweep on the cluster's own top
        // rank. Symmetrically for the up pass at the bottom. Starting one rank
        // in regardless leaves the cluster's boundary ranks unordered.
        val (first, last, dir) =
          if pass % 2 == 0 then ((if cLo > gMinR then cLo else cLo + 1), cHi, 1)
          else ((if cHi < gMaxR then cHi else cHi - 1), cLo, -1)
        var r = first
        while r != last + dir do
          val hasfixed = medians(r, r - dir)
          reorder(r, reverse, hasfixed)
          r += dir
        transpose(!reverse)
      // Each rank is its own row, so the order in which `restore` walks
      // the rows does not matter.
      def snapshot(): Array[(Int, Array[CNode])] =
        rows.iterator.map((r, b) => (r, b.toArray)).toArray
      def restore(s: Array[(Int, Array[CNode])]): Unit =
        s.foreach { (r, v) =>
          val rb = rows(r); rb.clear(); rb ++= v
          var i = 0
          while i < v.length do { gpos(v(i)) = i; i += 1 }
        }
      // mincross(subg, startpass=2) driver
      var cur  = ncrossGlobal()
      var best = cur
      var bst  = snapshot()
      var trying = 0; var iter = 0; var brk = false
      while iter < MaxIter && !brk do
        if trying >= MinQuit then brk = true
        else
          trying += 1
          if cur == 0 then brk = true
          else
            mincrossStep(iter)
            cur = ncrossGlobal()
            if cur <= best then
              bst = snapshot()
              if cur < Convergence * best then trying = 0
              best = cur
            iter += 1
      if cur > best then { restore(bst); (cLo to cHi).foreach(ncClear) } // restore_best(subg)
      if best > 0 then { transpose(false); ncrossGlobal() } // driver tail (slice-constrained)

    // mincross_clust, cluster by cluster: expand THIS one (the rest stay
    // collapsed to their rankleaders) and immediately refine it against the
    // graph as it now stands — gv's loop, not expand-everything-then-refine.
    clRanks.keysIterator.toVector.sorted.foreach { ci =>
      expandCluster(ci)
      refineCluster(ci)
    }

    // ── ReMincross (dot_mincross tail, mincross.c:381): after the interior
    //    passes, a FINAL mincross(g, 2) runs over the whole EXPANDED graph.
    //    left2right in this phase (ReMincross=true) pins any adjacent pair
    //    with DIFFERING clusters (free↔cluster or two clusters), so free
    //    nodes weave between cluster columns while boundaries hold. ──
    locally {
      // left2right(root, v, w) with ReMincross on. A pair in one graph reads
      // GD_rank(root)[r].flat: the matrix of the ROOT pass, which holds only
      // the root flat edges. gv reads it at ND_low, and the flat_breakcycles
      // of a cluster set ND_low again on the nodes of its slice. So a pair of
      // one cluster reads the root matrix at its slice indices: a flat edge
      // of a cluster does not pin its ends here, and a root flat edge at the
      // same indices pins them. An index out of range reads false.
      // No pass after the root pass makes a matrix of the root graph.
      val rootHasMx = flatMx.keysIterator.exists(_._1 == -1)
      def pinned(v0: CNode, w0: CNode): Boolean =
        if clustOfC(v0) != clustOfC(w0) then true
        else if !rootHasMx then false
        else flatMx.get((-1, rankOfC(v0))) match
          case None    => false
          case Some(m) =>
            val (v, w) = if flip then (w0, v0) else (v0, w0)
            m.contains((ndLow.getOrElse(v, -1), ndLow.getOrElse(w, -1)))
      def exchange(r: Int, i: Int, j: Int): Unit =
        val rb = rows(r); val a = rb(i); val b = rb(j)
        rb(i) = b; rb(j) = a; gpos(a) = j; gpos(b) = i
      val mval = mvalG
      def medians(r0: Int, r1: Int): Boolean =
        rows.getOrElse(r0, mutable.ArrayBuffer.empty).foreach { n =>
          // VAL(node, port) = MC_SCALE*ND_order + port.order, and C INTEGER
          // division in the even-median cases — the same key the root and
          // cluster-interior passes use.
          val nbrs = medianKeys(n, r1 > r0)
          mval(n) = nbrs.length match
            case 0 => -1.0
            case 1 => nbrs(0).toDouble
            case 2 => ((nbrs(0) + nbrs(1)) / 2).toDouble
            case j =>
              val rm = j / 2
              if j % 2 == 1 then nbrs(rm).toDouble
              else
                val lm    = rm - 1
                val rspan = nbrs(j - 1) - nbrs(rm)
                val lspan = nbrs(lm) - nbrs(0)
                if lspan == rspan then ((nbrs(lm) + nbrs(rm)) / 2).toDouble
                else (nbrs(lm).toDouble * rspan + nbrs(rm).toDouble * lspan) / (lspan + rspan)
        }
        var hasfixed = false
        rows.getOrElse(r0, mutable.ArrayBuffer.empty).foreach { n =>
          if out(n).isEmpty && in(n).isEmpty then hasfixed = flatMvalOf(mval, n) || hasfixed
        }
        hasfixed
      def reorder(r: Int, reverse: Boolean, hasfixed: Boolean): Unit =
        // gv reorder (mincross.c:1473) with the `sawclust ###` rule: in the
        // rp scan, once a CLUSTERED node is passed, later clustered nodes
        // are skipped. Pre-ReMincross only real cluster members are marked;
        // but mark_lowclusters (run right before ReMincross) stamps EVERY
        // node with its lowest cluster OR THE ROOT — so here every node is
        // "clustered", and any fixed (mval<0) node between two comparables
        // blocks their exchange (pprof r14: V–N5(fixed)–N9 stays put).
        val rb = rows(r)
        var changed = false
        var ep = rb.length
        var nelt = rb.length - 1
        while nelt >= 0 do
          var lp = 0
          while lp < ep do
            while lp < ep && mval.getOrElse(rb(lp), -1.0) < 0 do lp += 1
            if lp < ep then
              var rp = lp + 1
              var muststay = false; var found = false
              var sawclust = false
              while rp < ep && !muststay && !found do
                if sawclust then rp += 1 // ###: ND_clust set on ALL nodes here
                else if pinned(rb(lp), rb(rp)) then muststay = true
                else if mval.getOrElse(rb(rp), -1.0) >= 0 then found = true
                else { sawclust = true; rp += 1 }
              if rp < ep then
                if !muststay then
                  val p1 = mval.getOrElse(rb(lp), -1.0)
                  val p2 = mval.getOrElse(rb(rp), -1.0)
                  if p1 > p2 || (p1 >= p2 && reverse) then { exchange(r, lp, rp); changed = true }
                lp = rp
              else lp = ep
            else lp = ep
          if !hasfixed && !reverse then ep -= 1
          nelt -= 1
        if changed then { ncClear(r); if r > 0 then ncClear(r - 1) }
      // crossIn/crossOut: the same weighted, port-aware in_cross/out_cross
      // as the interior pass (defined above, over the root graph).
      val candidate = mutable.HashMap.from((gMinR to gMaxR).map(r => r -> true))
      def transposeStep(r: Int, reverse: Boolean): Long =
        var delta = 0L
        candidate(r) = false
        val rb = rows.getOrElse(r, mutable.ArrayBuffer.empty)
        var i = 0
        while i < rb.length - 1 do
          val v = rb(i); val w = rb(i + 1)
          if !pinned(v, w) then
            var c0 = 0L; var c1 = 0L
            if r > gMinR then { c0 += crossIn(v, w); c1 += crossIn(w, v) }
            if r < gMaxR && rows.getOrElse(r + 1, mutable.ArrayBuffer.empty).nonEmpty then
              c0 += crossOut(v, w); c1 += crossOut(w, v)
            if c1 < c0 || (c0 > 0 && reverse && c1 == c0) then
              exchange(r, i, i + 1)
              delta += c0 - c1
              candidate(r) = true
              ncClear(r)
              if r > gMinR then { candidate(r - 1) = true; ncClear(r - 1) }
              if r < gMaxR then { candidate(r + 1) = true; ncClear(r + 1) }
          i += 1
        delta
      def transpose(reverse: Boolean): Unit =
        (gMinR to gMaxR).foreach(r => candidate(r) = true)
        var delta = 0L
        while {
          delta = 0L
          (gMinR to gMaxR).foreach(r => if candidate(r) then delta += transposeStep(r, reverse))
          delta >= 1
        } do ()
      def mincrossStep(pass: Int): Unit =
        val reverse = pass % 4 < 2
        val (first, last, dir) =
          if pass % 2 == 0 then (gMinR + 1, gMaxR, 1) else (gMaxR - 1, gMinR, -1)
        var r = first
        while r != last + dir do
          val hasfixed = medians(r, r - dir)
          reorder(r, reverse, hasfixed)
          r += dir
        transpose(!reverse)
      // Each rank is its own row, so the order in which `restore` walks
      // the rows does not matter.
      def snapshot(): Array[(Int, Array[CNode])] =
        rows.iterator.map((r, b) => (r, b.toArray)).toArray
      def restore(s: Array[(Int, Array[CNode])]): Unit =
        s.foreach { (r, v) =>
          val rb = rows(r); rb.clear(); rb ++= v
          var i = 0
          while i < v.length do { gpos(v(i)) = i; i += 1 }
        }
      var cur  = ncrossGlobal()
      var best = cur
      var bst  = snapshot()
      var trying = 0; var iter = 0; var brk = false
      while iter < MaxIter && !brk do
        if trying >= MinQuit then brk = true
        else
          trying += 1
          if cur == 0 then brk = true
          else
            mincrossStep(iter)
            cur = ncrossGlobal()
            if cur <= best then
              bst = snapshot()
              if cur < Convergence * best then trying = 0
              best = cur
            iter += 1
      if cur > best then { restore(bst); (gMinR to gMaxR).foreach(ncClear) } // restore_best(root)
      if best > 0 then { transpose(false); ncrossGlobal() }
    }

    // ND_out of each real node, as segment indices (see the list model).
    val outOrder: Map[LayoutNode, Vector[Int]] =
      val segsOfSim = mutable.HashMap.empty[SimE, mutable.ArrayBuffer[Int]]
      (0 until nSegs).foreach { i =>
        val e = segSim(i)
        if e != null then segsOfSim.getOrElseUpdate(e, mutable.ArrayBuffer.empty) += i
      }
      sOut.iterator.collect { case (CNode.Nd(n: LayoutNode.Real), l) =>
        n -> l.iterator.flatMap(e => segsOfSim.getOrElse(e, Nil)).toVector
      }.toMap

    // The edges of each final fast edge of the one-rank cluster edges.
    val fastInfo: (Vector[Int], Map[Int, Vector[WeightPart]]) =
      val nEdges = vOrigEnds.length
      val rep    = Array.tabulate(nEdges)(identity)
      val parts  = Map.newBuilder[Int, Vector[WeightPart]]
      val byFE   = (0 until nSegs).filter(segFE(_) != null).groupBy(segFE(_))
      byFE.foreach { (f, ss) =>
        if ss.length > 1 then
          ss.foreach(s => rep(segOwner(s)) = segOwner(f.creator))
          parts += f.creator -> f.wParts.toVector
      }
      (rep.toVector, parts.result())

    // every cluster is expanded by now, so every CNode is a plain layout node
    // GD_nlist as `dot_position` finds it: the merge_ranks blocks (prepended,
    // so last-expanded first) followed by whatever `decompose(g, 1)` left —
    // which is the COLLAPSED graph's DFS order, `cSeed`, minus the rankleaders
    // `remove_rankleaders` deletes. `CNode.Nd` is precisely the non-rankleader
    // part: every cluster member collapsed to an `Sk`, so what stays is the
    // root-level real nodes and the inter-cluster chains' vnodes.
    (rows.iterator.map((r, b) => r -> b.toVector.collect { case CNode.Nd(n) => n }).toMap,
      ncrossGlobal(),
      mergedNlist.toVector ++ cSeed.collect { case CNode.Nd(n) => n },
      outOrder, fastInfo,
      // ND_flat_out after mincross (the flat state of the passes above).
      flOut.iterator.collect { case (t @ CNode.Nd(tn: LayoutNode.Real), l) if l.nonEmpty =>
        (tn: LayoutNode) -> l.iterator.collect { case h @ CNode.Nd(hn) => (hn, flWt.getOrElse((t, h), 0.0)) }.toVector
      }.toMap)

  /** The `mincross` driver proper (mincross.c:745) over a class2 graph given as
    * adjacency maps + a `GD_nlist` seed order. Extracted so both the flat graph
    * ([[orderImpl]]) and — in the cluster path — the collapsed top-level graph
    * and each cluster's recursion can share one solver. Reads `out`/`in`/
    * `rankOf` (never mutates them); returns the per-rank order + crossing count.
    */
  private def runMincross[N](
      out:     collection.Map[N, mutable.ArrayBuffer[N]],
      in:      collection.Map[N, mutable.ArrayBuffer[N]],
      /** The data of each segment, with the index of `out` (`outD`) and of
        * `in` (`inD`). Crossings count `xpen(e1)*xpen(e2)` (mincross.c
        * in_cross/out_cross), and the ports feed the median `VAL`, the
        * in/out_cross order-ties and `local_cross`. The collapsed cluster pass
        * gives skeleton chain edges CL_CROSS=1000 (build_skeleton). */
      outD:    collection.Map[N, collection.IndexedSeq[SegData]],
      inD:     collection.Map[N, collection.IndexedSeq[SegData]],
      rankOf:  collection.Map[N, Int],
      gdNlist: Vector[N],
      flip:    Boolean,
      /** `install_cluster` (cluster.c): dequeuing a skeleton node installs the
        * cluster's ENTIRE rankleader column (min→max rank) at once, then
        * enqueues every column node's neighbors in rank order — once per pass
        * (GD_installed guard). `columnOf(n)` = the column id; `columnNodes(id)`
        * = the rank-ordered column. */
      columnOf:    N => Option[Int]  = (_: N) => None,
      columnNodes: Int => Vector[N]  = (_: Int) => Vector.empty,
      /** `g == dot_root(g)`: only the root graph's build_ranks runs the tail
        * transpose (mincross.c:1343) — cluster interiors (mincross_clust,
        * startpass 2) never do. */
      rootGraph:   Boolean = true,
      /** ND_has_port: some edge names a port on this node — gates the
        * `local_cross` term of ncross (rcross, mincross.c:1626). */
      hasPort:     N => Boolean = (_: N) => false,
      /** Flat (same-rank) edge reps `(tail, head, ED_weight)` in class2
        * order — drives flat_breakcycles / flat_reorder / left2right. */
      flatPairs:   Vector[(N, N, Double)] = Vector.empty[(N, N, Double)],
      /** When set, each component writes its final flat state here. */
      flatSink:    Option[FlatSink[N]] = None
  )(using CanEqual[N, N]): (Map[Int, Vector[N]], Long) =
    // dot_mincross runs the FULL driver PER CONNECTED COMPONENT: decompose
    // splits the fast graph (out/in + FLAT adjacency, decomp.c) and
    // init_mccomp slices the rank arrays, so passes/iterations/save_best —
    // and the LR per-rank flip reversal — are all per component; the final
    // per-rank order is the concatenation in component (decompose) order.
    // Cluster interiors (rootGraph=false, mincross_clust) run unsliced.
    val comps: Vector[Vector[N]] =
      if !rootGraph then Vector(gdNlist)
      else
        val adj = mutable.HashMap.empty[N, mutable.ArrayBuffer[N]]
        def link(a: N, b: N): Unit =
          adj.getOrElseUpdate(a, mutable.ArrayBuffer.empty) += b
          adj.getOrElseUpdate(b, mutable.ArrayBuffer.empty) += a
        out.foreach { (n, ws) => ws.foreach(w => link(n, w)) }
        flatPairs.foreach { (t, h, _) => link(t, h) }
        val compOf = mutable.HashMap.empty[N, Int]
        var ci = 0
        gdNlist.foreach { seed =>
          if !compOf.contains(seed) then
            val stk = mutable.Stack(seed); compOf(seed) = ci
            while stk.nonEmpty do
              val n = stk.pop()
              adj.getOrElse(n, mutable.ArrayBuffer.empty).foreach { w =>
                if !compOf.contains(w) then { compOf(w) = ci; stk.push(w) }
              }
            ci += 1
        }
        (0 until ci).iterator.map(k => gdNlist.filter(n => compOf(n) == k)).toVector

    def runOne(nlist: Vector[N], fps: Vector[(N, N, Double)]): (Map[Int, Vector[N]], Long) =
      val minR  = if rankOf.isEmpty then 0 else rankOf.values.min
      val maxR  = if rankOf.isEmpty then 0 else rankOf.values.max
      val ranks = mutable.HashMap.from((minR to maxR).map(r => r -> mutable.ArrayBuffer.empty[N]))
      val pos   = mutable.HashMap.empty[N, Int]
      val mark  = mutable.Set.empty[N]
      def install(n: N): Unit =
        val rb = ranks(rankOf(n)); pos(n) = rb.length; rb += n

      // ── flat-edge machinery (mincross.c flat_breakcycles/flat_reorder) ────
      // ND_flat_out/ND_flat_in lists (class2 append order) + per-edge weight;
      // flat_rev mutates them (cycle break / non-constraining LR restore).
      val hasFlat = fps.nonEmpty
      val flOut = mutable.HashMap.empty[N, mutable.ArrayBuffer[N]]
      val flIn  = mutable.HashMap.empty[N, mutable.ArrayBuffer[N]]
      val flWt  = mutable.HashMap.empty[(N, N), Double]
      fps.foreach { (t, h, w) =>
        flOut.getOrElseUpdate(t, mutable.ArrayBuffer.empty) += h
        flIn.getOrElseUpdate(h, mutable.ArrayBuffer.empty) += t
        flWt((t, h)) = flWt.getOrElse((t, h), 0.0) + w
      }
      def fOut(n: N): mutable.ArrayBuffer[N] = flOut.getOrElse(n, mutable.ArrayBuffer.empty)
      def fIn(n: N):  mutable.ArrayBuffer[N] = flIn.getOrElse(n, mutable.ArrayBuffer.empty)
      /** fastgr.c flat_rev: delete (t,h); the reversed edge merges into an
        * existing (h,t) (merge_oneway sums weight) or appends as a new one. */
      def flatRev(t: N, h: N): Unit =
        val w = flWt.remove((t, h)).getOrElse(0.0)
        zap(fOut(t), h); zap(fIn(h), t) // delete_flat_edge
        if fOut(h).contains(t) then flWt((h, t)) = flWt.getOrElse((h, t), 0.0) + w
        else
          flOut.getOrElseUpdate(h, mutable.ArrayBuffer.empty) += t
          flIn.getOrElseUpdate(t, mutable.ArrayBuffer.empty) += h
          flWt((h, t)) = w
      // per-rank flat adjacency matrix (GD_rank[r].flat) + flatindex — assigned
      // ONCE (flat_breakcycles, pass 0) and consulted by left2right thereafter.
      val flatIdx = mutable.HashMap.empty[N, Int]
      val flatMx  = mutable.HashMap.empty[Int, mutable.HashSet[(Int, Int)]]
      def left2right(v: N, w: N): Boolean =
        flatMx.get(rankOf(v)) match
          case None    => false
          case Some(m) =>
            val (a, b) = if flip then (w, v) else (v, w)
            (flatIdx.get(a), flatIdx.get(b)) match
              case (Some(ia), Some(ib)) => m.contains((ia, ib))
              case _                    => false
      // gv sets ND_low on EVERY node of every rank, also on a rank (or in a
      // component) with no flat edges. Only a later pass with clusters
      // (ReMincross) reads the ND_low of such a node.
      def flatBreakcycles(): Unit =
        val fmark   = mutable.Set.empty[N]
        val onstack = mutable.Set.empty[N]
        (minR to maxR).foreach { r =>
          val rb  = ranks(r)
          var any = false
          rb.iterator.zipWithIndex.foreach { (v, i) =>
            flatIdx(v) = i
            if fOut(v).nonEmpty then any = true
          }
          if any then
            val m = mutable.HashSet.empty[(Int, Int)] // new_matrix
            flatMx(r) = m
            val path = mutable.Stack.empty[DfsFrame[N, N]]
            def enter(v: N): Unit =
              if !fmark(v) then
                fmark += v; onstack += v
                path.push(DfsFrame(v, fOut(v)))
            rb.foreach { seed =>
              enter(seed)
              // flat_search (mincross.c:1148): a loop, because a path can have all
              // the nodes of the rank
              while path.nonEmpty do
                val f = path.top
                val v = f.node
                if f.i >= f.items.length then { onstack -= v; path.pop() }
                else
                  val h = f.items(f.i)
                  if flWt.getOrElse((v, h), 0.0) == 0.0 then f.i += 1
                  else if onstack(h) then
                    m += ((flatIdx(h), flatIdx(v)))
                    flatRev(v, h) // the last item moves to items(i): do not advance
                  else
                    m += ((flatIdx(v), flatIdx(h)))
                    f.i += 1
                    enter(h)
            }
        }
      /** flat_reorder (mincross.c:1420): per rank, reverse-topological sort of
        * the constraining flat DAG (postorder DFS from constraint-free seeds,
        * scanned right-to-left for TB), then the reversed result becomes the
        * rank order; non-constraining flat edges pointing right-to-left get
        * flat_rev'd. */
      def flatReorder(): Unit =
        if hasFlat then
          (minR to maxR).foreach { r =>
            val rb = ranks(r)
            if rb.nonEmpty then
              val fmark = mutable.Set.empty[N]
              val temp  = mutable.ArrayBuffer.empty[N]
              def constraining(t: N, h: N): Boolean = flWt.getOrElse((t, h), 0.0) != 0.0
              def post(v: N): Unit = postorder(v, fOut, constraining, fmark, temp)
              val n = rb.length
              var i = 0
              while i < n do
                val v = if flip then rb(i) else rb(n - 1 - i)
                val inCnt  = fIn(v).count(t => constraining(t, v))
                val outCnt = fOut(v).count(h => constraining(v, h))
                if inCnt == 0 && outCnt == 0 then temp += v
                else if !fmark(v) && inCnt == 0 then post(v)
                i += 1
              if temp.nonEmpty && temp.length == rb.length then
                if !flip then
                  var a = 0; var b = temp.length - 1
                  while a < b do { val t = temp(a); temp(a) = temp(b); temp(b) = t; a += 1; b -= 1 }
                rb.indices.foreach { j => rb(j) = temp(j); pos(rb(j)) = j }
                // non-constraining flat edges must be made LR
                var vi = 0
                while vi < rb.length do
                  val v   = rb(vi)
                  val lst = fOut(v)
                  var j = 0
                  while j < lst.length do
                    val h = lst(j)
                    if (!flip && pos(h) < pos(v)) || (flip && pos(h) > pos(v)) then
                      flatRev(v, h) // the last item moves to lst(j): do not advance
                    else j += 1
                  vi += 1
          }

      // build_ranks(pass) (mincross.c:1273): BFS installing each rank left-to-
      // right. pass 0 seeds from in-edge-free nodes and follows out-edges; pass 1
      // seeds from out-edge-free nodes and follows in-edges (`enqueue_neighbors`)
      // — the two initial orderings the driver picks the better of. Seeds are
      // iterated in GD_nlist order. Then, for a flipped graph (rankdir LR/RL),
      // EVERY rank is reversed (mincross.c:1334) — the LR order-axis mirror.
      def buildRanks(pass: Int): Unit =
        ranks.valuesIterator.foreach(_.clear()); pos.clear(); mark.clear()
        val colInstalled = mutable.Set.empty[Int] // GD_installed guard (per pass)
        val q = mutable.Queue.empty[N]
        def enq(n0: N): Unit =
          (if pass == 0 then out(n0) else in(n0)).foreach(w => if !mark(w) then { mark += w; q.enqueue(w) })
        def handle(n0: N): Unit = columnOf(n0) match
          case Some(ci) => // install_cluster: whole column once, then its neighbors
            if !colInstalled(ci) then
              colInstalled += ci
              val col = columnNodes(ci)
              col.foreach(install)
              col.foreach(enq)
          case None =>
            install(n0); enq(n0)
        nlist.foreach { root =>
          val rootFree = if pass == 0 then in(root).isEmpty else out(root).isEmpty
          if rootFree && !mark(root) then
            mark += root; q.enqueue(root)
            while q.nonEmpty do handle(q.dequeue())
        }
        nlist.foreach { n => // unreached safety net (gv components always have roots)
          if !mark(n) then
            mark += n; handle(n)
            while q.nonEmpty do handle(q.dequeue())
        }
        if flip then
          ranks.valuesIterator.foreach { rb =>
            val n = rb.length; var i = 0
            while i < n / 2 do { val t = rb(i); rb(i) = rb(n - 1 - i); rb(n - 1 - i) = t; i += 1 }
            rb.iterator.zipWithIndex.foreach { case (nd, idx) => pos(nd) = idx }
          }

      // ── crossing counting (weighted: ED_xpenalty(e1)*ED_xpenalty(e2)) ─────
      val segCross = SegCross()
      def bilayer(r: Int): Long =
        val sc = segCross
        sc.reset()
        ranks.getOrElse(r, mutable.ArrayBuffer.empty).foreach { u =>
          val os = out(u)
          if os.nonEmpty then
            val ds = outD(u); val pu = pos(u)
            os.indices.foreach(k => sc.add(pu, pos(os(k)), ds(k).xpen)) // (pos up, pos down, xpenalty)
        }
        sc.count()
      // local_cross (mincross.c:1573): crossings among a SAME node's out (or
      // in) edges caused by PORT ordering — (Δ far-order) · (Δ NEAR-side port
      // p.x) < 0. rcross adds it for every ported node of the rank pair.
      def localOut(v: N): Long =
        val os = out.getOrElse(v, mutable.ArrayBuffer.empty)
        val ds = outD.getOrElse(v, Vector.empty)
        var c = 0L; var i = 0
        while i < os.length do
          var j = i + 1
          while j < os.length do
            val e = os(i); val f = os(j)
            if (pos(f) - pos(e)).sign * (ds(j).ports.tailPX - ds(i).ports.tailPX).sign < 0 then
              c += ds(i).xpen * ds(j).xpen
            j += 1
          i += 1
        c
      def localIn(v: N): Long =
        val is0 = in.getOrElse(v, mutable.ArrayBuffer.empty)
        val ds  = inD.getOrElse(v, Vector.empty)
        var c = 0L; var i = 0
        while i < is0.length do
          var j = i + 1
          while j < is0.length do
            val e = is0(i); val f = is0(j)
            if (pos(f) - pos(e)).sign * (ds(j).ports.headPX - ds(i).ports.headPX).sign < 0 then
              c += ds(i).xpen * ds(j).xpen
            j += 1
          i += 1
        c
      def ncross: Long =
        (minR until maxR).iterator.map { r =>
          var c = bilayer(r)
          ranks.getOrElse(r, mutable.ArrayBuffer.empty).foreach(v => if hasPort(v) then c += localOut(v))
          ranks.getOrElse(r + 1, mutable.ArrayBuffer.empty).foreach(v => if hasPort(v) then c += localIn(v))
          c
        }.sum

      def exchange(r: Int, i: Int, j: Int): Unit =
        val rb = ranks(r)
        val a  = rb(i); val b = rb(j)
        rb(i) = b; rb(j) = a
        pos(a) = j; pos(b) = i

      // ── weighted-median values + reorder (mincross.c medians/reorder) ─────
      val mval = mutable.HashMap.empty[N, Double]
      // flat_mval (mincross.c:1706): a CHAIN-ISOLATED node (no in/out chain
      // segments — e.g. LKD's usr_/D0 spacers whose only edge went flat) gets
      // seated next to its flat neighbour: mval = mval(max-order flat-in
      // tail)+1, else mval(min-order flat-out head)−1. Returns true (⇒
      // hasfixed) when it could NOT assign one — reorder then keeps its
      // right-edge window (`ep--` is skipped).
      def flatMval(n: N): Boolean =
        val fin = fIn(n)
        if fin.nonEmpty then
          var nn = fin(0)
          fin.foreach(t => if pos(t) > pos(nn) then nn = t)
          if mval.getOrElse(nn, -1.0) >= 0 then { mval(n) = mval(nn) + 1; false }
          else true
        else
          val fout = fOut(n)
          if fout.nonEmpty then
            var nn = fout(0)
            fout.foreach(h => if pos(h) < pos(nn) then nn = h)
            if mval.getOrElse(nn, -1.0) > 0 then { mval(n) = mval(nn) - 1; false }
            else true
          else true
      def medians(r0: Int, r1: Int): Boolean =
        val rb = ranks.getOrElse(r0, mutable.ArrayBuffer.empty)
        rb.foreach { n =>
          // VAL(node, port) = MC_SCALE·ND_order + port.order (mincross.c:1709):
          // the median list is INTEGER; the down pass keys each out-neighbour
          // with the segment's HEAD port ordinal, the up pass with the TAIL's.
          val nbrs =
            // medians skips an edge with xpenalty 0 (constraint=false, mincross.c:1705)
            (if r1 > r0 then
               out(n).indices.filter(k => outD(n)(k).xpen > 0).map(k => 256 * pos(out(n)(k)) + outD(n)(k).ports.headOrd)
             else
               in(n).indices.filter(k => inD(n)(k).xpen > 0).map(k => 256 * pos(in(n)(k)) + inD(n)(k).ports.tailOrd)
            ).sorted
          mval(n) = nbrs.length match
            case 0 => -1.0
            case 1 => nbrs(0).toDouble
            case 2 => ((nbrs(0) + nbrs(1)) / 2).toDouble // C int division
            case j =>
              val rm = j / 2
              if j % 2 == 1 then nbrs(rm).toDouble
              else
                val lm    = rm - 1
                val rspan = nbrs(j - 1) - nbrs(rm)
                val lspan = nbrs(lm) - nbrs(0)
                if lspan == rspan then ((nbrs(lm) + nbrs(rm)) / 2).toDouble // int div
                else (nbrs(lm).toDouble * rspan + nbrs(rm).toDouble * lspan) / (lspan + rspan)
        }
        var hasfixed = false
        rb.foreach { n =>
          if out(n).isEmpty && in(n).isEmpty then hasfixed = flatMval(n) || hasfixed
        }
        hasfixed

      def reorder(r: Int, reverse: Boolean, hasfixed: Boolean): Unit =
        val rb = ranks(r)
        var ep = rb.length
        var nelt = rb.length - 1
        while nelt >= 0 do
          var lp = 0
          while lp < ep do
            while lp < ep && mval.getOrElse(rb(lp), -1.0) < 0 do lp += 1
            if lp < ep then
              // find the node that can be compared; a left2right hit on ANY
              // scanned node (incl. the comparable one) pins lp (muststay).
              // gv's `###` sawclust rule (mincross.c:1487): once an UNSEATED
              // (mval < 0) node with ND_clust is passed, every later clustered
              // node is SKIPPED outright — it can neither pin lp nor become
              // the comparison partner. In the collapsed pass ND_clust is set
              // exactly on the cluster skeleton leaders (build_skeleton), so
              // `columnOf` is the predicate; with no clusters it is never set
              // and the rule is inert, matching gv.
              var rp = lp + 1
              var muststay = false
              var found    = false
              var sawclust = false
              while rp < ep && !muststay && !found do
                if sawclust && columnOf(rb(rp)).isDefined then rp += 1
                else if left2right(rb(lp), rb(rp)) then muststay = true
                else if mval.getOrElse(rb(rp), -1.0) >= 0 then found = true
                else
                  if columnOf(rb(rp)).isDefined then sawclust = true
                  rp += 1
              if rp < ep then
                if !muststay then
                  val p1 = mval.getOrElse(rb(lp), -1.0)
                  val p2 = mval.getOrElse(rb(rp), -1.0)
                  if p1 > p2 || (p1 >= p2 && reverse) then exchange(r, lp, rp)
                lp = rp
              else lp = ep
            else lp = ep
          // gv: `if (!hasfixed && !reverse) ep--` — an unseated fixed node
          // keeps the full window so it can still drift right.
          if !hasfixed && !reverse then ep -= 1
          nelt -= 1

      // ── transpose (adjacent swaps; in_cross/out_cross xpenalty products) ──
      // The orders of the edge ends of the second node: read once for each
      // call, not once for each pair. An object holds the array, because a
      // `var` that a local def captures is boxed.
      final class PosBuf:
        var a = new Array[Int](16)
      val posBuf = PosBuf()
      def ordersOf(ns: mutable.ArrayBuffer[N]): Array[Int] =
        if posBuf.a.length < ns.length then posBuf.a = new Array[Int](2 * ns.length)
        val a = posBuf.a
        var j = 0
        while j < ns.length do { a(j) = pos(ns(j)); j += 1 }
        a
      def crossIn(v: N, w: N): Long = // in_cross(v, w): v's in-tails right of w's
        var c = 0L
        val iv = in(v)
        if iv.nonEmpty then
          val iw = in(w)
          if iw.nonEmpty then
            val py = ordersOf(iw)
            val dv = inD(v); val dw = inD(w)
            var i = 0
            while i < iv.length do
              val x = iv(i); val px = pos(x)
              var j = 0
              while j < iw.length do
                // equal tail ORDER ties break on the tails' canonical port p.x
                // (mincross.c:648): two record ports on one node still cross.
                if px > py(j) ||
                   (px == py(j) && dv(i).ports.tailPX > dw(j).ports.tailPX) then
                  c += dv(i).xpen * dw(j).xpen
                j += 1
              i += 1
        c
      def crossOut(v: N, w: N): Long =
        var c = 0L
        val ov = out(v)
        if ov.nonEmpty then
          val ow = out(w)
          if ow.nonEmpty then
            val py = ordersOf(ow)
            val dv = outD(v); val dw = outD(w)
            var i = 0
            while i < ov.length do
              val x = ov(i); val px = pos(x)
              var j = 0
              while j < ow.length do
                if px > py(j) ||
                   (px == py(j) && dv(i).ports.headPX > dw(j).ports.headPX) then
                  c += dv(i).xpen * dw(j).xpen
                j += 1
              i += 1
        c
      // transpose (mincross.c:728): candidate flags — a sweep visits only
      // flagged ranks; a swap re-flags the rank and its neighbours. The final
      // orders can differ from an all-ranks sweep, so transcribe the flags.
      val candidate = mutable.HashMap.from((minR to maxR).map(r => r -> true))
      def transposeStep(r: Int, reverse: Boolean): Long =
        var delta = 0L
        candidate(r) = false
        val rb = ranks(r)
        var i = 0
        while i < rb.length - 1 do
          val v = rb(i); val w = rb(i + 1)
          // a constraining flat edge v→w pins the pair (left2right, mincross.c:740)
          if !left2right(v, w) then
            var c0 = 0L; var c1 = 0L
            if r > minR then { c0 += crossIn(v, w); c1 += crossIn(w, v) }
            if r < maxR && ranks(r + 1).nonEmpty then { c0 += crossOut(v, w); c1 += crossOut(w, v) }
            val doSwap = c1 < c0 || (c0 > 0 && reverse && c1 == c0)
            if doSwap then
              exchange(r, i, i + 1)
              delta += c0 - c1
              candidate(r) = true
              if r > minR then candidate(r - 1) = true
              if r < maxR then candidate(r + 1) = true
          i += 1
        delta
      def transpose(reverse: Boolean): Unit =
        (minR to maxR).foreach(r => candidate(r) = true)
        var delta = 0L
        while {
          delta = 0L
          (minR to maxR).foreach(r => if candidate(r) then delta += transposeStep(r, reverse))
          delta >= 1
        } do ()

      def mincrossStep(pass: Int): Unit =
        val reverse = pass % 4 < 2
        val (first, last, dir) =
          if pass % 2 == 0 then (minR + 1, maxR, 1) else (maxR - 1, minR, -1)
        var r = first
        while r != last + dir do
          val hasfixed = medians(r, r - dir)
          reorder(r, reverse, hasfixed)
          r += dir
        transpose(!reverse)

      // ── mincross driver (mincross.c:745) ─────────────────────────────────
      // Passes 0 and 1 each rebuild the whole order from a different initial BFS
      // (in-free vs out-free seeds) + ≤min(4,MaxIter) refinement iters; pass 2
      // refines the best of those for up to MaxIter. `save_best`/`restore_best`
      // keep the min-crossing order seen; a final `transpose(false)` polishes it.
      def snapshot(): Map[Int, Vector[N]] =
        ranks.iterator.map { case (r, b) => r -> b.toVector }.toMap
      def restore(s: Map[Int, Vector[N]]): Unit =
        s.foreach { case (r, v) =>
          val rb = ranks(r); rb.clear(); rb ++= v
          v.iterator.zipWithIndex.foreach { case (n, i) => pos(n) = i }
        }

      var best      = Map.empty[Int, Vector[N]]
      var bestCross = Long.MaxValue
      var cur       = Long.MaxValue
      var pass      = 0
      var stop      = false
      while pass <= 2 && !stop do
        val maxthispass = if pass <= 1 then math.min(4, MaxIter) else MaxIter
        if pass <= 1 then
          buildRanks(pass)
          // build_ranks tail (mincross.c:1349): the fresh BFS install can leave
          // crossings that a single transpose pass removes; gv polishes the initial
          // order here — inside build_ranks, before the driver computes cur_cross.
          // Omitting it seeds the driver with a mirror-equivalent order whose later
          // median/transpose passes settle to the opposite tie-break (06's X-mirror).
          // Root graph only (`g == dot_root(g)`); with CL_CROSS weights this is
          // also what floats free vnode chains outside cluster skeleton columns.
          if rootGraph && ncross > 0 then transpose(false)
          // flat_breakcycles (pass 0 only) + flat_reorder (both passes) run
          // AFTER build_ranks' internal transpose (mincross.c:776).
          if pass == 0 then flatBreakcycles()
          flatReorder()
          cur = ncross
          if cur <= bestCross then { best = snapshot(); bestCross = cur }
        else
          if cur > bestCross then restore(best)
          cur = bestCross
        var trying = 0; var iter = 0; var brk = false
        while iter < maxthispass && !brk do
          if trying >= MinQuit then brk = true
          else
            trying += 1
            if cur == 0 then brk = true
            else
              mincrossStep(iter)
              cur = ncross
              if cur <= bestCross then
                best = snapshot()
                if cur < Convergence * bestCross then trying = 0
                bestCross = cur
              iter += 1
        if cur == 0 then stop = true
        pass += 1
      val restored = cur > bestCross
      if restored then restore(best)
      if bestCross > 0 then { transpose(false); bestCross = ncross }
      // The components have no common nodes, so a union keeps each list.
      // A matrix replaces the matrix of an earlier component on its rank,
      // as `new_matrix` replaces the pointer in GD_rank(g)[r].flat.
      flatSink.foreach { s =>
        flOut.foreach((n, l) => s.out(n) = l)
        flIn.foreach((n, l) => s.in(n) = l)
        s.wt ++= flWt
        s.low ++= flatIdx
        flatMx.foreach((r, m) => s.mx(r) = m)
        s.mval ++= mval
        // The crossing cache of gv after this component. In the root pass
        // each change clears the right ranks, so a valid rank holds the
        // count of the final order of this component (a rank with no node
        // of it counts 0). `restore_best` clears each rank, and only when
        // the best count is above 0 does a last `ncross` fill them again.
        s.nc =
          if restored && bestCross == 0 then None
          else Some((minR until maxR).iterator.map { r =>
            var c = bilayer(r)
            ranks.getOrElse(r, mutable.ArrayBuffer.empty).foreach(v => if hasPort(v) then c += localOut(v))
            ranks.getOrElse(r + 1, mutable.ArrayBuffer.empty).foreach(v => if hasPort(v) then c += localIn(v))
            r -> c
          }.toMap)
      }
      (snapshot(), bestCross)

    if comps.length == 1 then runOne(comps.head, flatPairs)
    else
      var totalCross = 0L
      val finalRanks = mutable.HashMap.empty[Int, Vector[N]]
      comps.foreach { comp =>
        val cset = comp.toSet
        val (ord, c) = runOne(comp, flatPairs.filter(p => cset.contains(p._1)))
        totalCross += c
        ord.foreach { (r, v) =>
          if v.nonEmpty then finalRanks(r) = finalRanks.getOrElse(r, Vector.empty[N]) ++ v
        }
      }
      (finalRanks.toMap.withDefaultValue(Vector.empty[N]), totalCross)

end Order
