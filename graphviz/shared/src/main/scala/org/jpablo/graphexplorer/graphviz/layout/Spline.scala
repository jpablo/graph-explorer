package org.jpablo.graphexplorer.graphviz.layout

import org.jpablo.graphexplorer.graphviz.model.{RGraph, REdge}
import org.jpablo.graphexplorer.graphviz.units.Length.Pt
import org.jpablo.graphexplorer.graphviz.html.{HtmlLabel, HtmlTableLayout}
import scala.collection.mutable

/** Phase 4 of the `dot` pipeline: edge spline routing — full box-fit port.
  *
  * Faithful reimplementation of Graphviz 13.0.1's regular-edge router
  * (`lib/dotgen/dotsplines.c` `make_regular_edge`/`completeregularpath` +
  * `lib/common/routespl.c` `routesplines` + `lib/pathplan` `Proutespline`),
  * scoped to label-free TB graphs with `NORMAL` real endpoints (no ports,
  * flat edges, clusters, or `pboxfn` shapes — those remain M6 deferrals).
  *
  * Pipeline, per declared edge:
  *  1. build the **box channel** (tail half-box, per-rank `rank_box`, per
  *     virtual-node `maximal_bbox`, head half-box) — `completeregularpath`;
  *  2. `adjustregularpath` + `checkpath` repair (degenerate/overlap/clamp);
  *  3. build the channel **polygon** (`routesplines_` outline walk);
  *  4. **shortest path** through the polygon (`Pshortestpath`: a
  *     triangulation, then a funnel over the triangles);
  *  5. **`Proutespline`**: recursive least-squares cubic-Bézier fit kept
  *     inside the polygon barriers (unconstrained endpoint slopes);
  *  6. clip the end segments to the node ellipse boundary + `ARROW_LENGTH`
  *     gap at a directed head (de Casteljau split — `clip_and_install`).
  *
  * Derived and verified against an instrumented gv-13.0.1 build (PORT.md
  * §2.5): the box channel, shortest path, and spline reproduce the dumps
  * for 01/06/07; gated on dense-sample Hausdorff vs the `plain` golden.
  */
object Spline:

  private val MINW        = 16.0           // dotsplines.c min box width
  private val HALFMINW    = 8.0
  private val FUDGE        = 4.0           // maximal_bbox FUDGE

  /** 2D point in the layout coordinate system. The `x`/`y` fields are
    * raw Doubles for the in-kernel arithmetic (math.hypot, tuple math,
    * box clipping); Spline's external surface — the ESpline below —
    * always carries pt-scale coordinates by construction. */
  final case class XY(x: Double, y: Double)

  /** Installed edge spline: piecewise-cubic control points plus the arrow
    * attach points Graphviz records on the `bezier` struct — `ep` (head, set
    * iff a head arrow is drawn) / `sp` (tail). These drive json0's
    * `e,EX,EY`/`s,SX,SY` `pos` prefixes. All coordinates are in points.
    *
    * `swapped` is true when swap_bezier turned the bezier after the arrow
    * clip, so `sp` is the head arrow and `ep` is the tail arrow (bz.sflag and
    * bz.eflag change places, dotsplines.c:154). Only make_flat_adj_edges
    * under GD_flip makes such a spline. */
  final case class ESpline(pts: Vector[XY], ep: Option[XY], sp: Option[XY],
                           rest: Vector[ESpline] = Vector.empty, swapped: Boolean = false):
    /** All the beziers of `ED_spl(e)->list`, in list order. With
      * `concentrate=true`, an edge that shares a merged virtual chain gets
      * one bezier for each piece that it routes, and `rest` holds the
      * beziers after the first one. Each element of `rest` has an empty
      * `rest`. */
    def beziers: Vector[ESpline] = if rest.isEmpty then Vector(this) else this +: rest
  private final case class Box(var llx: Double, var lly: Double, var urx: Double, var ury: Double)

  /** The way of a flat edge that passes a node: above the rank (makeFlatEnd,
    * `sidemask = TOP`) or below it (makeBottomFlatEnd, `sidemask = BOTTOM`). */
  private enum FlatVia derives CanEqual:
    case Above, Below

  /** Declared-edge index (position in `g.edges`) → piecewise-cubic control
    * points. Keyed by edge **identity**, not `(tail,head)`, so parallel /
    * port-distinguished multi-edges (04's two `struct1→struct2`) do not
    * collapse — every consumer correlates by the `g.edges` index. */
  def splines(g: RGraph): Map[Int, Vector[XY]] =
    splinesEx(g).view.mapValues(_.pts).toMap

  /** Declared-edge index (position in `g.edges`) → installed spline + arrow
    * attaches. See [[splines]] for why the key is the edge index. The second
    * map is the edge-label positions (`lp`), produced by the same pass because
    * gv's `place_vnlabel` reads the label vnode's *post-routing* x — after
    * `recover_slack` snaps it to its channel box (dotsplines.c:498/2126). */
  private val splinesMemo = GraphMemo[(Map[Int, ESpline], Map[Int, XY], Set[Int])]()
  private val compoundMemo = GraphMemo[Map[Int, ESpline]]()
  def splinesEx(g: RGraph): Map[Int, ESpline] = compoundMemo(g)(Compound(g, splinesRouted(g)))

  /** The splines as clip_and_install makes them, before dot_compoundEdges
    * clips them at the `lhead`/`ltail` clusters. The graph bb grows with
    * these splines (update_bb_bz in clip_and_install). */
  def splinesRouted(g: RGraph): Map[Int, ESpline] = splinesMemo(g)(splinesExImpl(g))._1

  /** Edge-label position `lp` (json0 `lp` / svg text), keyed by g.edges index —
    * `lp = routedLabelVnode.x + labelWidth/2` (place_vnlabel), where the vnode x
    * is the RIGHT edge of the box the labelled edge threads (recover_slack). */
  def labelPositions(g: RGraph): Map[Int, XY] = splinesMemo(g)(splinesExImpl(g))._2

  /** The g.edges indices of the flat edge labels that grow GD_bb when they
    * get their position: make_flat_adj_edges calls updateBB for each label
    * that it copies from the auxiliary graph (dotsplines.c:1332). */
  private[graphviz] def bbFlatLabels(g: RGraph): Set[Int] = splinesMemo(g)(splinesExImpl(g))._3

  /** setEdgeType (utils.c): `splines=""` or `splines=none` (no case) give
    * EDGETYPE_NONE. */
  private[graphviz] def edgeTypeNone(g: RGraph): Boolean =
    g.rootAttrs.get("splines").exists(s => s.isEmpty || s.equalsIgnoreCase("none"))

  /** setEdgeType (utils.c): `splines=curved` (no case) gives EDGETYPE_CURVED. */
  private[graphviz] def edgeTypeCurved(g: RGraph): Boolean =
    g.rootAttrs.get("splines").exists(_.equalsIgnoreCase("curved"))

  /** `splines=polyline` (EDGETYPE_PLINE). */
  private[graphviz] def edgeTypePolyline(g: RGraph): Boolean =
    g.rootAttrs.get("splines").map(_.trim).contains("polyline")

  /** `splines=false|line|no|"0…"` (EDGETYPE_LINE, utils.c edgeType). */
  private[graphviz] def edgeTypeLine(g: RGraph): Boolean =
    g.rootAttrs.get("splines").map(_.trim.toLowerCase).exists(s =>
      s == "false" || s == "line" || s == "no" || s.headOption.contains('0'))

  /** The self-loop space that make_LR_constraints (position.c) adds to ND_rw
    * of each node with self-loops: the sum of selfRightSpace. */
  private def selfLoopSpace(g: RGraph): Map[String, Double] =
    g.edges.filter(e => e.tail == e.head).groupBy(_.tail).view
      .mapValues(_.map(Coord.selfRightSpace(_, g)).sum).filter(_._2 != 0.0).toMap

  /** The nodes whose ND_rw keeps the self-loop space after the layout, and
    * that space. With splines=none, dot_splines_ returns before the swap that
    * restores ND_rw. With splines=curved, resetRW and the edge collection
    * both swap ND_rw and ND_mval, so the inflated value stays.
    * translate_drawing resets ND_rw (gv_nodesize) for a rankdir other than
    * TB. The json0 `width` (PS2INCH(ND_lw + ND_rw), output.c) and the
    * poly_gencode xsize (shapes.c:2948) read it. */
  private[graphviz] def keptSelfRw(g: RGraph): Map[String, Double] =
    if Rank.rankdir(g) != RankDir.TB || !(edgeTypeNone(g) || edgeTypeCurved(g)) then Map.empty
    else selfLoopSpace(g)

  /** The json0 `width` and the poly_gencode `xsize` of a node with the
    * [[keptSelfRw]] space `sw` and the width `w` (pt): ND_lw = ND_rw = w/2
    * (gv_nodesize), then ND_rw += sw. */
  private[graphviz] def keptWidthIn(w: Double, sw: Double): Double = (w / 2.0 + (w / 2.0 + sw)) / 72.0
  private[graphviz] def keptXsize(w: Double, sw: Double): Double = (w / 2.0 + (w / 2.0 + sw)) / w

  private def splinesExImpl(g: RGraph): (Map[Int, ESpline], Map[Int, XY], Set[Int]) =
    // dot_splines_ (dotsplines.c:249): EDGETYPE_NONE returns at once. No edge
    // gets a spline, and no edge label gets a position.
    if edgeTypeNone(g) then (Map.empty, Map.empty, Set.empty) else splinesExRoute(g)

  /** The "reposition" step of make_flat_adj_edges (dotsplines.c:1265). After
    * dot_position of the auxiliary graph, gv moves its two real nodes and
    * gives each rank one y value. Then dot_splines_ routes the edges on these
    * coordinates. `x` holds the new x of the real nodes (by node name), and
    * `rankY` holds the y of each rank. */
  private final case class Reposition(x: Map[String, Double], rankY: Map[Int, Double])

  private def splinesExRoute(g: RGraph, repos: Option[Reposition] = None)
      : (Map[Int, ESpline], Map[Int, XY], Set[Int]) =
    val res          = Concentrate.result(g)
    val (_, allXNode0) = XCoord.solveAll(g)
    val (_, yOf0)    = Coord.rankY(g)
    // Only the auxiliary graph of make_flat_adj_edges has a Reposition.
    val allXNode = repos.fold(allXNode0)(rp =>
      allXNode0.map((k, v) => k -> rp.x.get(k.name).fold(v)(Pt(_))))
    val yOf: Map[Int, Pt] = repos.fold(yOf0)(rp => yOf0.map((r, v) => r -> rp.rankY.get(r).fold(v)(Pt(_))))
    val byId         = g.nodes.iterator.map(n => n.id -> n).toMap
    // GD_nodesep (attr-driven), the spline channel separation (nodesep/4),
    // and a plain virtual node's half width (1 + nodesep/2). Default 18/4.5/10.
    val NodeSep     = Coord.nodeSepPt(g)
    // dot_splines_ (dotsplines.c:275): `.Splinesep = GD_nodesep(g) / 4` — with
    // GD_nodesep an *int* (types.h), this is C INTEGER division: 18/4 = 4, not
    // 4.5. (Contrast maximal_bbox's `GD_nodesep(g) / 2.` — the trailing dot
    // makes that one floating division.) The 0.5pt matters: a cluster-wall
    // clamp `round(bb.urx + Splinesep)` lands at 82 vs 83 (162-cluster-style).
    val Splinesep   = (NodeSep.toInt / 4).toDouble
    val VirtualHalf = Coord.virtualHalfPt(g)
    // The Order/XCoord migration to LayoutNode preserves all type-safety at
    // construction. Spline's internals stay String-keyed for its 50+ lookup
    // sites (no unit-mixing risk inside a pure-numerical kernel — see the
    // "type the boundaries, leave the kernels" principle in the Phase 3
    // Pt-flow commit). Convert at the consumption boundary:
    val allX: Map[String, Pt] = allXNode.iterator.map((k, v) => k.name -> v).toMap
    // Reverse index of the same conversion: String key → the ORIGINAL typed
    // node, so recovering a Virtual's owning edge is a lookup of the upstream
    // value, not a re-parse of the name it was erased to.
    val nodeOf: Map[String, LayoutNode] = allXNode.keysIterator.map(k => k.name -> k).toMap
    val orderByRank: Map[Int, Vector[String]] =
      res.order.view.mapValues(_.map(_.name)).toMap
    val rankOf       = orderByRank.iterator.flatMap { case (r, ids) => ids.map(_ -> r) }.toMap
    // ND_order: the position in the rank, or an older position after removeFill.
    val orderIdx: Map[String, Int] =
      orderByRank.iterator.flatMap((_, ids) => ids.zipWithIndex).toMap ++
        res.orderBefore.iterator.map((n, i) => n.name -> i)

    def isV(id: String): Boolean = LayoutNode.isVirtualName(id)
    // recover_slack (dotsplines.c:2126) mutates virtual-node x/lw/rw after each
    // edge routes, so later edges see the shifted neighbours. These overrides
    // hold those in-flight resizes; absent an override the static solve wins.
    val cxOv = mutable.HashMap.empty[String, Double]
    val lwOv = mutable.HashMap.empty[String, Double]
    val rwOv = mutable.HashMap.empty[String, Double]
    val labelPos = mutable.HashMap.empty[Int, XY] // origIdx → lp (place_vnlabel)
    val bbLabels = mutable.HashSet.empty[Int]     // origIdx: see bbFlatLabels
    def cx(id: String): Double   = cxOv.getOrElse(id, allX(id).value)
    def cy(id: String): Double   = yOf(rankOf(id)).value
    val labelW = Coord.labelVnodeWidths(g) // class2 label_vnode: lw=nodesep, rw=labelWidth
    def isLabelV(id: String): Boolean = labelW.contains(id)
    /** dedge index → its label node, when the drawing has that node. */
    val labelNodeOf: Map[Int, String] =
      labelW.keysIterator.flatMap(vn => LayoutNode.fromName(vn) match
        case LayoutNode.Virtual(d, _) if allX.contains(vn) => Some(d -> vn)
        case _                                             => None).toMap
    // ND_rw of a label vnode: 1 for a floating label (ED_label_ontop).
    val labelRw = Coord.labelVnodeRw(g)
    // gv quirk (as in XCoord): intra-cluster chain vnodes are created by
    // class2(subg), and incr_width reads GD_nodesep(subg) — unset (0) on
    // cluster subgraphs — so they keep lw=rw=1, not 1 + nodesep/2.
    val intraVEdge: Set[Int] = Cluster.chainInCluster(g)
    val mergeExtra = Coord.mergeExtra(g, res.mergedInto)
    def vHalf(id: String): Double = nodeOf.get(id) match
      case Some(LayoutNode.Virtual(d, _)) if intraVEdge(d) => 1.0
      case Some(LayoutNode.Virtual(d, _))                  => VirtualHalf + mergeExtra(d)
      case _                                               => VirtualHalf
    // a flat-edge label vnode is symmetric: lw = rw = dimen.x/2 (flat.c:165)
    val flatLabelHalf: Map[String, Double] =
      val fd = g.edges.filter(e => e.tail != e.head)
      fd.indices.iterator
        .map(d => LayoutNode.FlatLabel(d).name -> Coord.flatLabelDim(fd(d), g)._1)
        .toMap
    def lw0(id: String): Double =
      if labelW.contains(id) then NodeSep
      else if flatLabelHalf.contains(id) then flatLabelHalf(id)
      else if isV(id) then vHalf(id)
      else byId.get(id).flatMap(n => NodeSize.layoutSize(n, g)).map(_.halfWidthPt.value).getOrElse(1.0)
    def lw(id: String): Double  = lwOv.getOrElse(id, lw0(id))
    def rw(id: String): Double  = rwOv.getOrElse(id, labelRw.getOrElse(id, lw0(id)))
    // gv `ND_mval`: the PRE-spline rw (set at set_xcoords, before recover_slack
    // narrows a virtual). `rw` without the `rwOv` snap override. For a
    // SELF-LOOP node the dot_splines swap leaves mval holding the
    // selfRightSpace-INFLATED rw (position parked the original in mval and
    // inflated rw; dot_splines swaps them back for routing) — so maximal_bbox
    // sees the loop+label space when the node is a neighbour.
    val selfRwSpl: Map[String, Double] =
      g.edges.filter(e => e.tail == e.head).groupBy(_.tail).view
        .mapValues(_.map(Coord.selfRightSpace(_, g)).sum).toMap
    def mvalRw(id: String): Double =
      labelRw.getOrElse(id, lw0(id) + selfRwSpl.getOrElse(id, 0.0))

    // ht1/ht2 (GD_rank[r] half-heights): rank_box/maximal_bbox use the
    // CLUSTER-INFLATED per-rank values (clust_ht adds label bands + margins
    // at a cluster's extreme ranks) — spline channels stop at cluster
    // borders. Coord.yInfo owns the set_ycoords node scan + inflation;
    // without clusters these equal the plain node-scan half-heights.
    val yiHt = Coord.yInfo(g)
    def ht1(r: Int): Double = yiHt.ht1.getOrElse(r, 0.0)
    def ht2(r: Int): Double = yiHt.ht2.getOrElse(r, 0.0)

    // ── LeftBound / RightBound (dot_splines_) ───────────────────────────────
    val ranksSorted = orderByRank.keys.toVector.sorted
    var leftBound   = 0.0
    var rightBound  = 0.0
    ranksSorted.foreach { r =>
      val row = orderByRank(r)
      if row.nonEmpty then
        leftBound  = math.min(leftBound, cx(row.head) - lw(row.head))
        rightBound = math.max(rightBound, cx(row.last) + rw(row.last))
      leftBound  -= MINW
      rightBound += MINW
    }

    // neighbor(vn, dir): nearest rank-order node in dir not on `path`'s own
    // virtual chain (the legacy approximation, kept for the HTML port branch
    // and flat ends — equivalent to gv's when no chains cross).
    def neighbor(vn: String, dir: Int, ownPath: Set[String]): Option[String] =
      val row = orderByRank(rankOf(vn))
      var i   = orderIdx(vn) + dir
      var ans: Option[String] = None
      while ans.isEmpty && i >= 0 && i < row.length do
        val n = row(i)
        // After removeFill, the old position can lead to vn itself.
        if n == vn || !ownPath.contains(n) then ans = Some(n)
        i += dir
      ans

    // cl_bound (dotsplines.c:2198): the REAL cluster of `adj` that interferes
    // with vn's channel — distinct from vn's own (or its original edge's
    // endpoints') clusters; a virtual adj must actually lie inside the box
    // (cl_vninside). The channel then stops at that cluster's border
    // ± Splinesep instead of at the neighbour node itself.
    val concF  = Concentrate.fast(g)
    val cluBBs = Cluster.bbs(g)
    val cluOf  = if cluBBs.isEmpty then Map.empty[String, Int] else Cluster.clustOf(g)
    val dedges = g.edges.filter(e => e.tail != e.head)
    /** The clusters of the two ends of `ED_to_orig` of the first out-edge of a
      * virtual node. With concentrate=true, that edge can be a segment that the
      * merge removed, and its ends can be virtual nodes (541). */
    def origEnds(vname: String): Option[(Option[Int], Option[Int])] =
      def ends(d: Int) = dedges.lift(d).map(e => (cluOf.get(e.tail), cluOf.get(e.head)))
      def cluOfNode(f: Concentrate.Fast, n: LayoutNode): Option[Int] = n match
        case LayoutNode.Real(id) => cluOf.get(id)
        case _                   => f.clustOf.get(n)
      (nodeOf.get(vname), concF) match
        case (Some(v: LayoutNode.Virtual), Some(f)) =>
          f.out.get(v).flatMap(_.headOption).flatMap(e => e.orig match
            case Some(o) => Some((cluOfNode(f, o.tail), cluOfNode(f, o.head)))
            case None    => ends(e.owner))
        case (Some(LayoutNode.Virtual(d, _)), None) => ends(d)
        case _                                      => None
    def clBound(n: String, adj: String): Option[Int] =
      if cluBBs.isEmpty then None
      else
        val (tcl, hcl) =
          if !isV(n) then { val c = cluOf.get(n); (c, c) }
          else
            origEnds(n).getOrElse((None, None))
        def foreign(c: Int): Boolean = !tcl.contains(c) && !hcl.contains(c)
        def vninside(ci: Int, m: String): Boolean =
          val bb = cluBBs(ci)
          bb.llx <= cx(m) && cx(m) <= bb.urx && bb.lly <= cy(m) && cy(m) <= bb.ury
        if !isV(adj) then cluOf.get(adj).filter(foreign)
        else
          origEnds(adj).flatMap { (t2, h2) =>
            t2.filter(c => foreign(c) && vninside(c, adj))
              .orElse(h2.filter(c => foreign(c) && vninside(c, adj)))
          }

    // ── gv's real neighbor rule (dotsplines.c:2310) ─────────────────────────
    // A plain virtual in-rank neighbour is SKIPPED when its chain CROSSES
    // vn's (pathscross) — the channel then extends past it to the next
    // normal/labelled/non-crossing node (ds: node7's box reaches past the
    // crossing V(4,*) chains). Needs the fast-graph chain topology.
    // working ends + rank span per dedge (segments run working tail → head)
    val workEnds: Vector[(String, String, Int, Int)] = dedges.map { e =>
      val rt = rankOf.getOrElse(e.tail, 0); val rh = rankOf.getOrElse(e.head, 0)
      if rt <= rh then (e.tail, e.head, rt, rh) else (e.head, e.tail, rh, rt)
    }
    // fast in/out degrees (chain segments only; flat edges live elsewhere)
    val outDeg = mutable.HashMap.empty[String, Int].withDefaultValue(0)
    val inDeg  = mutable.HashMap.empty[String, Int].withDefaultValue(0)
    workEnds.foreach { case (wt, wh, lo, hi) =>
      if lo != hi then { outDeg(wt) += 1; inDeg(wh) += 1 }
    }
    // concentrate=true: the chains are the merged fast graph of
    // dot_concentrate, so the topology comes from its ND_out/ND_in lists.
    val fOut: Map[String, Vector[Concentrate.FE]] =
      concF.fold(Map.empty)(_.out.iterator.map((k, v) => k.name -> v).toMap)
    val fIn: Map[String, Vector[Concentrate.FE]] =
      concF.fold(Map.empty)(_.in.iterator.map((k, v) => k.name -> v).toMap)
    def outSize(n: String): Int =
      if concF.isDefined then fOut.get(n).fold(0)(_.length) else if isV(n) then 1 else outDeg(n)
    def inSize(n: String): Int =
      if concF.isDefined then fIn.get(n).fold(0)(_.length) else if isV(n) then 1 else inDeg(n)
    // a real node's UNIQUE out/in segment (only queried when the degree is 1)
    val realOutSeg: Map[String, (String, String)] =
      workEnds.zipWithIndex.collect { case ((wt, wh, lo, hi), d) if lo != hi =>
        wt -> (wt, if lo + 1 <= hi - 1 then LayoutNode.Virtual(d, lo + 1).name else wh)
      }.toMap
    val realInSeg: Map[String, (String, String)] =
      workEnds.zipWithIndex.collect { case ((wt, wh, lo, hi), d) if lo != hi =>
        wh -> (if hi - 1 >= lo + 1 then LayoutNode.Virtual(d, hi - 1).name else wt, wh)
      }.toMap
    def chainNextOf(vn: String): String = if concF.isDefined then fOut(vn)(0).head.name else nodeOf(vn) match
      case LayoutNode.Virtual(d, r) =>
        val (_, wh, _, hi) = workEnds(d)
        if r + 1 <= hi - 1 then LayoutNode.Virtual(d, r + 1).name else wh
      case _ => vn
    def chainPrevOf(vn: String): String = if concF.isDefined then fIn(vn)(0).tail.name else nodeOf(vn) match
      case LayoutNode.Virtual(d, r) =>
        val (wt, _, lo, _) = workEnds(d)
        if r - 1 >= lo + 1 then LayoutNode.Virtual(d, r - 1).name else wt
      case _ => vn
    def outSegOf(n: String): Option[(String, String)] =
      if concF.isDefined then fOut.get(n).flatMap(_.headOption).map(e => (e.tail.name, e.head.name))
      else if isV(n) then Some((n, chainNextOf(n))) else realOutSeg.get(n)
    def inSegOf(n: String): Option[(String, String)] =
      if concF.isDefined then fIn.get(n).flatMap(_.headOption).map(e => (e.tail.name, e.head.name))
      else if isV(n) then Some((chainPrevOf(n), n)) else realInSeg.get(n)

    /** pathscross (dotsplines.c:2334): do n0's and n1's chains cross within
      * two steps up/down? `ie1`/`oe1` are n1's own in/out segments. */
    def pathscross(n0: String, n1: String,
                   ie1: Option[(String, String)], oe1: Option[(String, String)]): Boolean =
      val order = orderIdx(n0) > orderIdx(n1)
      if outSize(n0) != 1 && outSize(n1) != 1 then return false
      var e1 = oe1
      if outSize(n0) == 1 && e1.isDefined then
        var e0 = outSegOf(n0)
        var cnt = 0
        var stop = false
        while !stop && cnt < 2 do
          val na = e0.get._2; val nb = e1.get._2
          if na == nb then stop = true
          else if order != (orderIdx(na) > orderIdx(nb)) then return true
          else if outSize(na) != 1 || !isV(na) then stop = true
          else
            e0 = Some((na, chainNextOf(na)))
            if outSize(nb) != 1 || !isV(nb) then stop = true
            else e1 = Some((nb, chainNextOf(nb)))
          cnt += 1
      e1 = ie1
      if inSize(n0) == 1 && e1.isDefined then
        var e0 = inSegOf(n0)
        var cnt = 0
        var stop = false
        while !stop && cnt < 2 do
          val na = e0.get._1; val nb = e1.get._1
          if na == nb then stop = true
          else if order != (orderIdx(na) > orderIdx(nb)) then return true
          else if inSize(na) != 1 || !isV(na) then stop = true
          else
            e0 = Some((chainPrevOf(na), na))
            if inSize(nb) != 1 || !isV(nb) then stop = true
            else e1 = Some((chainPrevOf(nb), nb))
          cnt += 1
      false

    /** neighbor (dotsplines.c:2310): the first normal or labelled-virtual
      * node in `dir`, or the first plain virtual whose chain does NOT cross. */
    def neighborGv(vn: String, dir: Int,
                   ie: Option[(String, String)], oe: Option[(String, String)]): Option[String] =
      val row = orderByRank(rankOf(vn))
      var i   = orderIdx(vn) + dir
      var ans: Option[String] = None
      while ans.isEmpty && i >= 0 && i < row.length do
        val n = row(i)
        if isLabelV(n) then ans = Some(n)
        else if !isV(n) then ans = Some(n)
        else if !pathscross(n, vn, ie, oe) then ans = Some(n)
        i += dir
      ans

    import XLabels.cRound // gv makes the layout around x = 0, so an x can be negative

    // maximal_bbox(vn): widest box up to in-rank neighbours (legacy
    // ownPath-neighbour form — HTML branch, topBoxes, flat ends).
    def maximalBbox(vn: String, ownPath: Set[String]): Box =
      maximalBboxCore(vn, neighbor(vn, -1, ownPath), neighbor(vn, 1, ownPath))

    /** maximal_bbox with gv's pathscross-aware neighbours (dotsplines.c:2251)
      * — `ie`/`oe` are vn's own in/out segments as gv passes them. */
    def maximalBboxGv(vn: String, ie: Option[(String, String)], oe: Option[(String, String)]): Box =
      maximalBboxCore(vn, neighborGv(vn, -1, ie, oe), neighborGv(vn, 1, ie, oe))

    // `ND_node_type(n) == NORMAL` — a flat-edge label vnode is VIRTUAL, so it
    // separates by Splinesep, not nodesep/2. Its name has no `__v` prefix, so
    // `isV` alone would mis-file it as a real node (worth 6.5pt on 191's
    // neighbouring label vnodes: nodesep/2 = 12 vs Splinesep = 6).
    def isVirtualN(id: String): Boolean = isV(id) || flatLabelHalf.contains(id)

    def maximalBboxCore(vn: String, leftNb: Option[String], rightNb: Option[String]): Box =
      val r = rankOf(vn)
      val labelVn = isLabelV(vn)
      var b = cx(vn) - lw(vn) - FUDGE
      val llx =
        leftNb match
          case Some(left) =>
            val nb = clBound(vn, left) match
              case Some(cl) => cluBBs(cl).urx + Splinesep
              case None =>
                // gv `maximal_bbox` clamps by `ND_coord(left).x + ND_mval(left)`
                // — `ND_mval` is the PRE-spline rw (a safe copy from set_xcoords),
                // NOT the recover_slack-snapped `ND_rw`. So a snapped left-vnode
                // still reserves its ORIGINAL half-width here (else a narrowed
                // neighbour would let this box creep in, shortening the spline).
                cx(left) + mvalRw(left) + (if isVirtualN(left) then Splinesep else NodeSep / 2.0)
            if nb < b then b = nb
            cRound(b)
          case None => math.min(cRound(b), leftBound)
      // "we have to leave room for our own label" (maximal_bbox, dotsplines.c:
      // 2276): a label vnode routes its edge to the LEFT of the label text, so
      // the right bound starts at x+10 (not x+rw) and — after the neighbour
      // clamp — the label width is subtracted, leaving the label its own strip.
      var b2 = if labelVn then cx(vn) + 10.0 else cx(vn) + rw(vn) + FUDGE
      var urx =
        rightNb match
          case Some(right) =>
            val nb = clBound(vn, right) match
              case Some(cl) => cluBBs(cl).llx - Splinesep
              case None =>
                cx(right) - lw(right) - (if isVirtualN(right) then Splinesep else NodeSep / 2.0)
            if nb > b2 then b2 = nb
            cRound(b2)
          case None => math.max(cRound(b2), rightBound)
      if labelVn then
        urx -= rw(vn)
        if urx < llx then urx = cx(vn)
      Box(llx, cy(vn) - ht1(r), urx, cy(vn) + ht2(r))

    // rank_box(r): full-width inter-rank gap between rank r (upper) and r+1.
    def rankBox(rUpper: Int, rLower: Int): Box =
      Box(leftBound, yOf(rLower).value + ht2(rLower), rightBound, yOf(rUpper).value - ht1(rUpper))

    // limitBoxes (routespl.c:242): after routesplines fits the spline, gv resets
    // every channel box's x-range and re-fills it by finely sampling the spline
    // (INIT_DELTA·boxn points/segment) — each box's [LL.x, UR.x] becomes the
    // min/max spline x among samples whose y lands in the box. This is the
    // corridor-collapse that recover_slack then reads. `ctrl` is the *unclipped*
    // spline; boxes keep their y-ranges (only x is re-derived).
    def limitBoxes(boxes: mutable.ArrayBuffer[Box], ctrl: Vector[XY]): Unit =
      val pts =
        if ctrl.length >= 4 && (ctrl.length - 1) % 3 == 0 then ctrl
        else
          val s = ctrl.head; val t = ctrl.last
          Vector(s, XY(s.x + (t.x - s.x) / 3, s.y + (t.y - s.y) / 3),
                 XY(s.x + 2 * (t.x - s.x) / 3, s.y + 2 * (t.y - s.y) / 3), t)
      var delta = 10.0 // INIT_DELTA
      var tries = 0
      var done  = false
      while !done && tries < 15 do // LOOP_TRIES
        boxes.foreach { b => b.llx = Double.MaxValue; b.urx = -Double.MaxValue }
        val numDiv = delta * boxes.length
        var pi = 0
        while pi + 3 < pts.length do
          var si = 0.0
          while si <= numDiv do
            val t = si / numDiv
            var ax = pts(pi).x;     var ay = pts(pi).y
            var bx = pts(pi + 1).x; var by = pts(pi + 1).y
            var cx2 = pts(pi + 2).x; var cy2 = pts(pi + 2).y
            val dx = pts(pi + 3).x; val dy = pts(pi + 3).y
            ax += t * (bx - ax); ay += t * (by - ay)
            bx += t * (cx2 - bx); by += t * (cy2 - by)
            cx2 += t * (dx - cx2); cy2 += t * (dy - cy2)
            ax += t * (bx - ax); ay += t * (by - ay)
            bx += t * (cx2 - bx); by += t * (cy2 - by)
            ax += t * (bx - ax); ay += t * (by - ay)
            boxes.foreach { b =>
              if ay <= b.ury + 0.0001 && ay >= b.lly - 0.0001 then // FUDGE
                b.llx = math.min(b.llx, ax); b.urx = math.max(b.urx, ax)
            }
            si += 1
          pi += 3
        if boxes.forall(b => b.llx != Double.MaxValue && b.urx != -Double.MaxValue) then done = true
        else { delta *= 2; tries += 1 }

    // recover_slack (dotsplines.c:2126): after an edge routes, snap each of its
    // virtual nodes to the (limitBoxes-narrowed) corridor box it threads — a
    // LABEL vnode to the box's RIGHT edge (the label then extends rw further
    // right; place_vnlabel puts lp at x+labelWidth/2; lw = full box width),
    // plain vnodes to the box centre. Mutates the shared x/lw/rw so later edges
    // see the shift (15: a→b's snap makes a→c start past the label; 02: the
    // label vnode's narrowed lw is what clamps the long start→end edge's box).
    def recoverSlack(vns: Vector[String], boxes: mutable.ArrayBuffer[Box], origIdx: Int): Unit =
      var b = 0
      vns.foreach { vn =>
        val vy = cy(vn)
        while b < boxes.length && boxes(b).lly > vy do b += 1
        if b < boxes.length && boxes(b).ury >= vy then
          val bx = boxes(b)
          if isLabelV(vn) then
            // resize_vn keeps ND_rw. place_vnlabel reads the label width,
            // which differs from ND_rw for a floating label.
            val r  = rw(vn) // ND_rw (unchanged by resize)
            val wl = labelW(vn)
            cxOv(vn) = bx.urx; lwOv(vn) = bx.urx - bx.llx; rwOv(vn) = r
            labelPos(origIdx) = XY(bx.urx + wl / 2.0, vy)
          else
            val c = (bx.llx + bx.urx) / 2.0
            cxOv(vn) = c; lwOv(vn) = c - bx.llx; rwOv(vn) = bx.urx - c
      }

    // beginpath TOP (splines.c:419) — three boxes that route the spline up out
    // of the node then down its go-left/right side: b0 (above the node from the
    // port height up), b (down the chosen side), bc (maximal_bbox clamped to the
    // side box's y). `portY` = the un-nudged cell-top world y.
    // GD_ranksep as dotsplines sees it (box top only; not path-critical) —
    // derived, not the hardcoded 36.0 default, so non-default `ranksep` graphs
    // stay faithful here too.
    val TopRankSep = Coord.flatVspaceTopRank(g)
    def topBoxes(id: String, portY: Double, goLeft: Boolean, ownPath: Set[String]): Vector[Box] =
      val nb   = maximalBbox(id, ownPath)
      val ncx  = cx(id); val ncy = cy(id); val r = rankOf(id)
      val bTop = ncy + ht2(r) + TopRankSep / 2.0
      val yLo  = ncy - ht2(r)
      if goLeft then
        Vector(
          Box(nb.llx - 1, portY, nb.urx, bTop),          // b0: above the node
          Box(nb.llx - 1, yLo, ncx - lw(id), portY),     // b : down the left side
          Box(nb.llx, yLo, nb.urx, portY)                // bc: maximal_bbox clamped
        )
      else
        Vector(
          Box(nb.llx, portY, nb.urx + 1, bTop),
          Box(ncx + rw(id), yLo, nb.urx + 1, portY),
          Box(nb.llx, yLo, nb.urx, portY)
        )

    // installed spline keyed by the declared-edge index (position in
    // g.edges) — parallel/port-distinguished multi-edges must NOT collapse.
    val out = mutable.LinkedHashMap.empty[Int, ESpline]

    def halfH(id: String): Double =
      byId.get(id).flatMap(n => NodeSize.layoutSize(n, g)).map(_.halfHeightPt.value).getOrElse(0.0)
    val centerOf: String => XY = id => XY(cx(id), cy(id))

    // dot_sameports (sameport.c): it runs after dot_position and before
    // dot_splines. SamePort gives the groups and the ends that get a port.
    // The port of a group is on the node boundary, in the average direction
    // to the far ends of its edges.
    val sameGroups: Vector[(SamePort.Group, PortAnchor.GvPort)] =
      // sameport (sameport.c:91)
      SamePort.groups(g, concF).map { group =>
        val u = group.node
        var x = 0.0; var y = 0.0
        group.edges.foreach { ix =>
          val e  = g.edges(ix)
          val v  = if e.head == u then e.tail else e.head
          val x1 = cx(v) - cx(u); val y1 = cy(v) - cy(u)
          val r  = math.hypot(x1, y1)
          x += x1 / r; y += y1 / r
        }
        val r0 = math.hypot(x, y)
        x /= r0; y /= r0
        val x1 = cx(u); val y1 = cy(u)
        val r  = math.max(lw(u) + mvalRw(u), 2.0 * halfH(u) + Coord.gdRanksep(g)) // far away
        val x2 = x * r + cx(u); val y2 = y * r + cy(u)
        // shape_clip: move (x1,y1) to the node boundary. clipInstall with
        // only the tail clip and no arrow is the same bezier_clip. shape_clip0
        // clips in the coordinates of the node: a cut can fall exactly on a
        // vertex, and then the last bit decides.
        val curve = Vector(XY(x1, y1), XY((2 * x1 + x2) / 3, (2 * y1 + y2) / 3),
                           XY((2 * x2 + x1) / 3, (2 * y2 + y1) / 3), XY(x2, y2))
          .map(p => XY(p.x - x1, p.y - y1))
        val probe = org.jpablo.graphexplorer.graphviz.model.REdge(u, u,
          org.jpablo.graphexplorer.graphviz.model.Attrs(Map("dir" -> "none")))
        val c0 = clipInstall(g, curve, probe, byId, _ => XY(0, 0), headClip = false).pts.head
        group -> PortAnchor.GvPort(cRound(c0.x + x1 - x1), cRound(c0.y + y1 - y1), 0.0,
          constrained = false, clip = false, side = 0, defined = true, dyna = false, bp = None, nan = r0 == 0)
      }
    /** The ports that dot_sameports puts on the ends of the edges. The key is
      * (g.edges index, node id). A later group replaces the port. */
    val samePorts: Map[(Int, String), PortAnchor.GvPort] =
      sameGroups.iterator.flatMap((gr, p) => gr.ends.iterator.map(i => (i, gr.node) -> p)).toMap
    /** The same for the chains. The key is (main dedge, node id). */
    val chainPorts: Map[(Int, String), PortAnchor.GvPort] =
      sameGroups.iterator.flatMap((gr, p) => gr.chains.iterator.map(d => (d, gr.node) -> p)).toMap
    /** The same for the fast edges of concentrate=true. */
    val mergedPorts: Map[(Concentrate.FE, String), PortAnchor.GvPort] =
      sameGroups.iterator.flatMap((gr, p) => gr.merged.iterator.map(fe => (fe, gr.node) -> p)).toMap

    // ── beginpath/endpath port branch (record field ports, TB) ────────────
    // Returns the per-end channel box, aim point and constrained tangent for
    // a record-port endpoint, or None to fall back to the node-centred path.
    // `top`/`portY`/`goLeft`: an against-grain TOP-side port (tail exits the
    // cell top toward a lower head) → the port route builds the go-left/right
    // box channel that loops around the node (beginpath TOP, splines.c:419).
    final case class End(box: Box, p: XY, theta: Double, constrained: Boolean, clip: Boolean,
                         top: Boolean = false, portY: Double = 0.0, goLeft: Boolean = true)

    def recRoot(id: String): Option[RecordLabel.Field] =
      byId.get(id).flatMap(n => NodeSize.recordLayout(n, g))

    // ── canonical-frame port machinery (splines.c beginpath/endpath) ────────
    // gv resolves record `:fN` ports AT ROUTE TIME: the stored port is `dyna`
    // (compass `_`), and beginpath/endpath call resolvePort/closestSide with
    // the segment's OTHER endpoint — so the same declared port lands on a
    // different field side per edge. The resolved port then shapes the end's
    // channel boxes (side branches / record_path corridor) and start point.
    val rd   = Rank.rankdir(g)
    val flip = Rank.flip(g)
    // The height of the box that beginpath and endpath put above or below a
    // node: `GD_ranksep(agraphof(n))/2`, an integer division (splines.c:426,
    // 439, 497, 629, 642, 695). When the graph has edge labels,
    // edgelabel_ranks (rank.c:100) makes GD_ranksep smaller first.
    val halfRanksep = (Coord.gdRanksep(g) / 2).toDouble
    // splines=polyline (utils.c edgeType → routespl.c:471): the installed
    // route is the Pshortestpath POLYLINE run through make_polyline
    // (pathplan/util.c:59 — endpoints doubled, interior corners tripled into
    // degenerate cubics); Proutespline never runs, endpoint slopes ignored.
    val polylineMode = edgeTypePolyline(g)
    // EDGETYPE_LINE: routes use routePOLYLINES, a routed chunk longer than 4
    // points is STRAIGHTENED to [p0,p0,pN,pN], and a >1-rank-span edge (unless
    // delr==2 with edge labels) skips routing entirely (makeLineEdge,
    // dotsplines.c:1700).
    val lineMode = edgeTypeLine(g)
    def makePolyline(pl: Vector[XY]): Vector[XY] =
      if pl.length < 2 then pl
      else
        val out = Vector.newBuilder[XY]
        out += pl.head; out += pl.head
        var i = 1
        while i < pl.length - 1 do { out += pl(i); out += pl(i); out += pl(i); i += 1 }
        out += pl.last; out += pl.last
        out.result()

    /** routesplines / routepolylines (routespl.c:289) for a complete list of
      * boxes. checkpath repairs `boxes`, `st` and `en` in place: limitBoxes
      * and recoverSlack read the repaired boxes after the route. `ev0` and
      * `ev1` are the end slopes for Proutespline. `polyline` selects
      * routepolylines. None when Pshortestpath fails: then gv draws no line.
      *
      * When checkpath fails, the route is a straight line. gv draws no line
      * there. */
    def routeBoxes(boxes: mutable.ArrayBuffer[Box], st: Array[Double], en: Array[Double], ev0: XY, ev1: XY,
                   polyline: Boolean = polylineMode || lineMode): Option[Vector[XY]] =
      if checkpath(boxes, st, en) then Some(Vector(XY(st(0), st(1)), XY(en(0), en(1))))
      else
        val poly = buildPolygon(boxes)
        pshortestpath(poly, XY(st(0), st(1)), XY(en(0), en(1))).map(pl =>
          if polyline then makePolyline(pl) else proutespline(poly, pl, ev0, ev1))

    val BpFudge   = 2.0 // splines.c FUDGE (≠ dotsplines.c FUDGE=4)

    /** Route-time port resolution (beginpath:395 / endpath:592): initial
      * `record_port` struct, dyna re-resolved against `otherCanon`. Portless
      * or unresolvable ⇒ gv's `Center` (clip to the node, p = centre).
      * clip_and_install does NOT read the clip of this port: a dyna's
      * route-time side resolution lives only on the working copy. It reads
      * the port of the ORIGINAL edge (`portAt`). */
    /** The port struct as `shapes.c` built it, BEFORE beginpath/endpath's dyna
      * resolution narrows `side` to one bit. `makeSelfEdge` runs off this —
      * self-edges never go through beginpath — so its dispatch sees the raw
      * mask (a full-width cell is LEFT|RIGHT = 10, not the single side a
      * regular edge would resolve it to). */
    def rawPort(id: String, portOpt: Option[org.jpablo.graphexplorer.graphviz.dotlang.Port])
        : Option[PortAnchor.GvPort] =
      portOpt.flatMap(pp => byId.get(id).flatMap(n =>
        PortAnchor.gvRecordPort(n, g, pp)
          .orElse(PortAnchor.gvHtmlPort(n, g, pp))
          .orElse(PortAnchor.gvPolyPort(n, g, pp))))

    def endPort(id: String, portOpt: Option[org.jpablo.graphexplorer.graphviz.dotlang.Port],
                otherCanon: XY): PortAnchor.GvPort =
      portOpt.flatMap(pp => byId.get(id).flatMap(n =>
        PortAnchor.gvRecordPort(n, g, pp)
          .orElse(PortAnchor.gvHtmlPort(n, g, pp))
          .orElse(PortAnchor.gvPolyPort(n, g, pp)))) match
        case None => PortAnchor.GvPort.center
        case Some(gp0) =>
          if gp0.dyna then PortAnchor.resolveDyna(gp0, rd, (cx(id), cy(id)), (otherCanon.x, otherCanon.y))
          else gp0

    /** The port structs of the edge i (g.edges index) after dot_sameports:
      * the tail, then the head. */
    def endPorts(i: Int): (Option[PortAnchor.GvPort], Option[PortAnchor.GvPort]) =
      val e = g.edges(i)
      (samePorts.get((i, e.tail)).orElse(rawPort(e.tail, e.tailPort)),
       samePorts.get((i, e.head)).orElse(rawPort(e.head, e.headPort)))

    // splines=ortho (dotsplines.c:259): dot_splines_ gives all the edges to
    // the orthogonal router of lib/ortho and does nothing else.
    // setEdgeLabelPos (dotsplines.c:208) runs first if the graph has edge
    // labels: a regular label vnode gives lp = (x + width/2, y) (place_vnlabel)
    // and a flat label vnode gives lp = its own position. No recover_slack
    // runs, so the vnode positions are the ones that position.c gave.
    if isOrtho(g) then
      val origOf = g.edges.zipWithIndex.collect { case (e, oi) if e.tail != e.head => oi }
      labelW.foreach { (vn, w) =>
        LayoutNode.fromName(vn) match
          case LayoutNode.Virtual(d, _) if allX.contains(vn) => labelPos(origOf(d)) = XY(cx(vn) + w / 2.0, cy(vn))
          case _ => ()
      }
      origOf.indices.foreach { d =>
        val ln = LayoutNode.FlatLabel(d).name
        if rankOf.contains(ln) && allX.contains(ln) then labelPos(origOf(d)) = XY(cx(ln), cy(ln))
      }
      return (orthoSplines(g, byId, centerOf, endPorts), labelPos.toMap, bbLabels.toSet)

    /** record_path (shapes.c:3817), canonical: the top-level field whose
      * canonical-x slice holds the port x, as a full-node-height corridor
      * (`flip_rec_boxf` for LR/RL is the transpose of the true-frame box). */
    def recordPathBox(id: String, px: Double): Option[Box] =
      recRoot(id).flatMap { root =>
        root.flds.find { f =>
          val (ls, rs) = if flip then (f.lly, f.ury) else (f.llx, f.urx)
          ls <= px && px <= rs
        }.map { f =>
          val hh = halfH(id)
          if flip then Box(cx(id) + f.lly, cy(id) + f.llx, cx(id) + f.ury, cy(id) + hh)
          else Box(cx(id) + f.llx, cy(id) - hh, cx(id) + f.urx, cy(id) + hh)
        }
      }

    /** beginpath (splines.c:387), REGULAREDGE: P.start (post-nudge), the
      * constrained tangent, the tail-end channel boxes, and whether the side
      * branch cleared the orig port's clip flag. `nb` = maximal_bbox. */
    def beginPathR(id: String, gp: PortAnchor.GvPort, nb: Box): (XY, Option[Double], Vector[Box], Boolean) =
      var sx = cx(id) + gp.px
      var sy = cy(id) + gp.py
      val hh = halfH(id)
      val th = if gp.constrained then Some(gp.theta) else None
      if gp.side != 0 then
        val ncx = cx(id); val ncy = cy(id)
        val boxes =
          if (gp.side & RecordLabel.Top) != 0 then
            val bs =
              if sx < ncx then // go left
                Vector(
                  Box(nb.llx - 1, sy, nb.urx, ncy + hh + halfRanksep),
                  Box(nb.llx - 1, ncy - hh, ncx - lw(id) - (BpFudge - 2), sy))
              else
                Vector(
                  Box(nb.llx, sy, nb.urx + 1, ncy + hh + halfRanksep),
                  Box(ncx + rw(id) + (BpFudge - 2), ncy - hh, nb.urx + 1, sy))
            sy += 1
            bs
          else if (gp.side & RecordLabel.Bottom) != 0 then
            val b = Box(nb.llx, nb.lly, nb.urx, math.max(nb.ury, sy))
            sy -= 1
            Vector(b)
          else if (gp.side & RecordLabel.Left) != 0 then
            val b = Box(nb.llx, ncy - hh, sx, sy)
            sx -= 1
            Vector(b)
          else
            val b = Box(sx, ncy - hh, nb.urx, sy)
            sx += 1
            Vector(b)
        (XY(sx, sy), th, boxes, true)
      else
        val corridor = if gp.defined then recordPathBox(id, gp.px) else None
        corridor match
          case Some(cb) => (XY(sx, sy), th, Vector(cb), false)
          case None =>
            val b = Box(nb.llx, nb.lly, nb.urx, sy) // UR.y = start.y
            sy -= 1
            (XY(sx, sy), th, Vector(b), false)

    /** `makeFlatEnd` / `makeBottomFlatEnd` (dotsplines.c:1340) and the FLATEDGE
      * branch of `beginpath`/`endpath` (splines.c:483 / 681). `via` gives the
      * `sidemask`. `pathStart` is None for beginpath. For endpath it is
      * `P->start.p`, which beginpath has set. Returns the end point after its
      * move of 1 pt, and the box list of the end. The last box of the list
      * comes from `makeregularend`: it goes up to the rank top or down to the
      * rank bottom, and it is dropped when it has no area. */
    def flatEnd(id: String, gp: PortAnchor.GvPort, via: FlatVia, pathStart: Option[XY],
                oe: Option[(String, String)]): (XY, Vector[Box]) =
      // gv passes `maximal_bbox(g, sp, n, NULL, e)` — the flat edge itself as
      // `oe`, so `neighbor`'s pathscross can see past a virtual whose chain
      // crosses this one. SignatureIO's right neighbour is such a vnode: gv
      // skips it, finds nothing beyond, and falls back to `sp->RightBound`.
      val nb    = maximalBboxGv(id, None, oe)
      val ncx   = cx(id); val ncy = cy(id)
      val hh    = halfH(id) // HT2(n)
      val above = via == FlatVia.Above
      var ex    = ncx + gp.px
      var ey    = ncy + gp.py
      val boxes: Vector[Box] =
        if gp.side == 0 then
          // record_path gives the field of a record port. Without it,
          // boxes[0] = nb, and its inner side moves to the end point.
          (if gp.defined then recordPathBox(id, gp.px) else None) match
            case Some(field) => Vector(field)
            case None =>
              if above then Vector(Box(nb.llx, ey, nb.urx, nb.ury))
              else Vector(Box(nb.llx, nb.lly, nb.urx, ey))
        else if (gp.side & RecordLabel.Top) != 0 then
          val b = Box(nb.llx, math.min(nb.lly, ey), nb.urx, nb.ury); ey += 1; Vector(b)
        else if (gp.side & RecordLabel.Bottom) != 0 then
          val bs =
            if above then
              // The path goes round the node: out at the bottom, then up on
              // the far side of the other end.
              val cut = ncy - hh
              if pathStart.isEmpty then Vector(
                Box(ex, cut - halfRanksep, nb.urx + 1, cut),
                Box(ncx + rw(id) + (BpFudge - 2), cut, nb.urx + 1, ncy + hh))
              else Vector(
                Box(nb.llx - 1, cut - halfRanksep, ex, cut),
                Box(nb.llx - 1, cut, ncx - lw(id) - 2, ncy + hh))
            else
              // endpath reads P->start.p here, not P->end.p (splines.c:694).
              Vector(Box(nb.llx, nb.lly, nb.urx, math.max(nb.ury, pathStart.fold(ey)(_.y))))
          ey -= 1; bs
        else if (gp.side & RecordLabel.Left) != 0 then
          val b =
            if above then Box(nb.llx, ey - 1, ex + 1, ncy + hh)
            else Box(nb.llx, ncy - hh, ex + 1, ey + 1)
          ex -= 1; Vector(b)
        else
          val b = (above, pathStart.isEmpty) match
            case (true, true)   => Box(ex, ey, nb.urx, ncy + hh)
            case (true, false)  => Box(ex - 1, ey - 1, nb.urx, ncy + hh)
            case (false, true)  => Box(ex, ncy - hh, nb.urx, ey + 1)
            case (false, false) => Box(ex - 1, ncy - hh, nb.urx, ey)
          ex += 1; Vector(b)
      // makeregularend over the x-range of nb, from the last box. Both cases
      // read ht2 of the rank, also the one at the rank bottom.
      val lastB = boxes.last
      val fill  =
        if above then Box(nb.llx, lastB.ury, nb.urx, ncy + ht2(rankOf(id)))
        else Box(nb.llx, ncy - ht2(rankOf(id)), nb.urx, lastB.lly)
      (XY(ex, ey), if hasArea(fill) then boxes :+ fill else boxes)

    /** `add_box` (splines.c:345) keeps only such a box. */
    def hasArea(b: Box): Boolean = b.llx < b.urx && b.lly < b.ury

    /** The tangent of the route at an end (routespl.c:470): `evs[0]` is the
      * direction of a constrained port, and `evs[1]` is its opposite. */
    def flatTangent(gp: PortAnchor.GvPort, sign: Double): XY =
      if gp.constrained then XY(sign * math.cos(gp.theta), sign * math.sin(gp.theta)) else XY(0, 0)

    /** endpath (splines.c:584), REGULAREDGE — the head-side mirror. */
    def endPathR(id: String, gp: PortAnchor.GvPort, nb: Box): (XY, Option[Double], Vector[Box], Boolean) =
      var ex = cx(id) + gp.px
      var ey = cy(id) + gp.py
      val hh = halfH(id)
      val th = if gp.constrained then Some(gp.theta) else None
      if gp.side != 0 then
        val ncx = cx(id); val ncy = cy(id)
        val boxes =
          if (gp.side & RecordLabel.Top) != 0 then
            val b = Box(nb.llx, math.min(nb.lly, ey), nb.urx, nb.ury)
            ey += 1
            Vector(b)
          else if (gp.side & RecordLabel.Bottom) != 0 then
            val bs =
              if ex < ncx then // go left
                Vector(
                  Box(nb.llx - 1, ncy - hh - halfRanksep, nb.urx, ey),
                  Box(nb.llx - 1, ey, ncx - lw(id) - (BpFudge - 2), ncy + hh))
              else
                Vector(
                  Box(nb.llx, ncy - hh - halfRanksep, nb.urx + 1, ey),
                  Box(ncx + rw(id) + (BpFudge - 2), ey, nb.urx + 1, ncy + hh))
            ey -= 1
            bs
          else if (gp.side & RecordLabel.Left) != 0 then
            val b = Box(nb.llx, ey, ex, ncy + hh)
            ex -= 1
            Vector(b)
          else
            val b = Box(ex, ey, nb.urx, ncy + hh)
            ex += 1
            Vector(b)
        (XY(ex, ey), th, boxes, true)
      else
        val corridor = if gp.defined then recordPathBox(id, gp.px) else None
        corridor match
          case Some(cb) => (XY(ex, ey), th, Vector(cb), false)
          case None =>
            val b = Box(nb.llx, ey, nb.urx, nb.ury) // LL.y = end.y
            ey += 1
            (XY(ex, ey), th, Vector(b), false)

    /** HTML `<td port[:compass]>` endpoint. A compass forces the exact cell
      * point + outward tangent (compassPort); no compass ⇒ the record *dyna*
      * port (aim at the cell side closest to the other endpoint). Either way the
      * endpoint carries the ±1 begin/endpath nudge and a constrained tangent
      * (clip=false — the point IS the endpoint). TB scope. */
    def htmlPortEnd(id: String, other: String, port: org.jpablo.graphexplorer.graphviz.dotlang.Port, isTail: Boolean): Option[End] =
      import org.jpablo.graphexplorer.graphviz.dotlang.Compass.*
      val name = port.name.map(_.value).filter(_.nonEmpty)
      val cell =
        for
          node <- byId.get(id) if node.attrs.isHtml("label")
          nm   <- name
          tbl  <- NodeSize.htmlLabel(node.attrs.getOrElse("label", ""), NodeSize.LabelCtx.of(g, Some(id)))
                    .collect { case HtmlLabel.Table(t) => t }
          box  <- HtmlTableLayout.cellPortBox(tbl, nm, 14.0, "Times")
        yield box
      cell.flatMap { box =>
        val nc  = centerOf(id)
        val oc  = centerOf(other)
        val bcx = (box.llx + box.urx) / 2.0; val bcy = (box.lly + box.ury) / 2.0
        val hp  = math.Pi / 2.0
        // compass → (cell point (node-local), outward tangent)
        val compassPt = port.compass.flatMap {
          case N  => Some((XY(bcx, box.ury), hp))
          case S  => Some((XY(bcx, box.lly), -hp))
          case E  => Some((XY(box.urx, bcy), 0.0))
          case W  => Some((XY(box.llx, bcy), math.Pi))
          case NE => Some((XY(box.urx, box.ury), hp / 2))
          case NW => Some((XY(box.llx, box.ury), 3 * hp / 2))
          case SE => Some((XY(box.urx, box.lly), -hp / 2))
          case SW => Some((XY(box.llx, box.lly), -3 * hp / 2))
          case C | Underscore => None // centre / dyna
        }
        compassPt match
          case Some((pl, theta)) =>
            // beginpath/endpath nudge: 1 unit outward along the tangent.
            val aim = XY(nc.x + pl.x + math.cos(theta), nc.y + pl.y + math.sin(theta))
            // A TOP-side TAIL port exits away from the (lower) head ⇒ loop.
            val topLoop = isTail && port.compass.contains(N)
            val portY   = nc.y + box.ury
            val goLeft  = (nc.x + bcx) < nc.x
            Some(End(maximalBbox(id, Set(id)), aim, theta, constrained = true, clip = false,
                     top = topLoop, portY = portY, goLeft = goLeft))
          case None =>
            // dyna: closest side midpoint to `other`; ±1 nudge (TB scope only).
            val sides = Seq(
              (0, XY(bcx, box.lly), -hp),      // bottom
              (1, XY(box.urx, bcy), 0.0),      // right
              (2, XY(bcx, box.ury), hp),       // top
              (3, XY(box.llx, bcy), math.Pi)   // left
            )
            val (side, pl, theta) = sides.minBy { case (_, mp, _) =>
              val ax = nc.x + mp.x - oc.x; val ay = nc.y + mp.y - oc.y; ax * ax + ay * ay
            }
            val aim = XY(nc.x + pl.x, nc.y + pl.y)
            if isTail && side == 0 then
              Some(End(maximalBbox(id, Set(id)), XY(aim.x, aim.y - 1.0), theta, constrained = true, clip = false))
            else if !isTail && side == 2 then
              Some(End(maximalBbox(id, Set(id)), XY(aim.x, aim.y + 1.0), theta, constrained = true, clip = false))
            else None
      }

    /** The rep of the bundle of dedge d (`getmainedge`). */
    def bundleRep(d: Int): Int = res.chainOf(d)

    // dot_splines_ routes edges in `edgecmp` order (dotsplines.c:551), NOT
    // declaration order: edge type DESCENDING (self 8 > flat 2 > regular 1),
    // then |Δrank| of the ORIGINAL endpoints (shortest spans first), then
    // |Δx| of the solved coords (straightest first), then AGSEQ. The order is
    // load-bearing: recover_slack moves vnodes as each edge routes, so later
    // routes see different neighbour geometry (fsm's 0.03pt drifts).
    // class2-merged multi-edges: only the REP routes (its chain is the only
    // one that exists); members install Multisep-offset copies at the rep's
    // position (dotsplines.c:1948).
    val dedgeOrigIdx: Vector[Int] =
      g.edges.zipWithIndex.collect { case (e, oi) if e.tail != e.head => oi }
    // `merge_oneway` folds parallel FLAT edges onto the first-declared one, and
    // `make_flat_labeled_edge` reaches its label vnode by chasing `ED_to_virt`
    // — which for a merged member lands on the REP. So every member of a flat
    // class labels the rep's vnode and they share an `lp`.
    val flatDedges = g.edges.filter(e => e.tail != e.head)
    /** The port struct that dedge d declares at its end `id`. */
    def declaredPort(d: Int, id: String): PortAnchor.GvPort =
      val e = flatDedges(d)
      rawPort(id, if e.tail == id then e.tailPort else e.headPort).getOrElse(PortAnchor.GvPort.center)
    /** The port struct of dedge d at its end `id`, after dot_sameports. */
    def portAt(d: Int, id: String): PortAnchor.GvPort =
      samePorts.getOrElse((dedgeOrigIdx(d), id), declaredPort(d, id))
    /** `ED_tail_port(e).defined || ED_head_port(e).defined`, after
      * dot_sameports. */
    def portsDefined(d: Int): Boolean =
      portAt(d, flatDedges(d).tail).defined || portAt(d, flatDedges(d).head).defined
    def hasLabel(e: REdge): Boolean = e.attrs.get("label").exists(_.nonEmpty)
    /** The self-loops of the graph, in the groups of dot_splines_. */
    def selfGroups: Vector[SelfArrow.Group] =
      def port(e: REdge, p: Option[org.jpablo.graphexplorer.graphviz.dotlang.Port]) =
        rawPort(e.tail, p).getOrElse(PortAnchor.GvPort.center)
      val loops = g.edges.zipWithIndex.collect {
        case (e, i) if e.tail == e.head && rankOf.contains(e.tail) =>
          e.tail -> SelfArrow.Arrow(i, PortAnchor.EdgePorts(port(e, e.tailPort), port(e, e.headPort)))
      }
      SelfArrow.groups(loops.groupMap(_._1)(_._2).values)
    def hasPorts(e: REdge): Boolean = e.tailPort.isDefined || e.headPort.isDefined
    def isFlatE(e: REdge): Boolean =
      e.tail != e.head && rankOf.get(e.tail).exists(rt => rankOf.get(e.head).contains(rt))
    def isLabelledFlat(e: REdge): Boolean = hasLabel(e) && isFlatE(e)
    // flat_rev merges a flat edge into the opposite edge of its pair only
    // when the two ends have the same innermost cluster (no cluster is also
    // the same). class2 of that graph makes both edges, and its
    // flat_breakcycles/flat_reorder turn one of them. An edge between two
    // different clusters (or a cluster and the root) is made by interclexp
    // when the cluster expands, after these passes, so the two directions
    // stay apart (237, 238, 191). interclexp still merges a same-direction
    // duplicate into the first edge (240).
    val flatClustOf = Cluster.clustOf(g)
    def flatSameClust(a: String, b: String): Boolean = flatClustOf.get(a) == flatClustOf.get(b)

    /** checkFlatAdjacent (flat.c:209) for two nodes of one rank. It ran before
      * removeFill, when a removed node between the two was still there. Then
      * the two are farther apart in ND_order than in `row`. */
    def flatAdjacent(row: Vector[String], tail: String, head: String): Boolean =
      val ti = row.indexOf(tail); val hi = row.indexOf(head)
      val (lo, hi2) = if ti < hi then (ti, hi) else (hi, ti)
      lo >= 0 && math.abs(orderIdx(tail) - orderIdx(head)) == hi2 - lo &&
        (lo + 1 until hi2).forall(k => isV(row(k)) && !isLabelV(row(k)))

    // The label node of a labelled non-adjacent flat edge.
    // make_flat_labeled_edge follows ED_to_virt from the edge, so the label
    // goes on the node of the last edge of that way (235 and 239: b -> a uses
    // the label node of a -> b).
    val flatWay = EdgeMerge.flatWay(g)
    def flatLabelRep(d: Int): Int = flatWay(d).last

    // ── flat edge groups (the dot_splines_ group loop) ──────────────────────
    // The flat edges of one main edge (getmainedge) are one group. If the
    // two ends have the same innermost cluster, all flat edges between them
    // in the two directions have one main edge: the class2 merge and
    // flat_rev fold them into the first edge of the kept direction. Else
    // only the edges of one direction share a main edge. edgecmp sorts the
    // edges of one main edge by AGSEQ (its label test compares the graph
    // type with FLATEDGE, so it has no effect). Thus a group is a set of
    // edges of one pair in declaration order.
    def flatGroupKey(d: Int): (String, String, Boolean) =
      val e = flatDedges(d)
      if !flatSameClust(e.tail, e.head) then (e.tail, e.head, true)
      else if e.tail < e.head then (e.tail, e.head, false)
      else (e.head, e.tail, false)
    val flatByPair: Map[(String, String, Boolean), Vector[Int]] =
      flatDedges.indices.toVector.groupBy(flatGroupKey).view.mapValues(_.sorted).toMap
    def pairOf(d: Int): Vector[Int] = flatByPair(flatGroupKey(d))
    // A non-adjacent group stops at an edge with a different label pointer.
    // Each labelled edge is alone, and each run of unlabelled edges is one
    // group.
    def unlabelledRun(d: Int, pair: Vector[Int]): Vector[Int] =
      val pos = pair.indexOf(d)
      var a = pos
      while a > 0 && !hasLabel(flatDedges(pair(a - 1))) do a -= 1
      var b = pos
      while b + 1 < pair.length && !hasLabel(flatDedges(pair(b + 1))) do b += 1
      pair.slice(a, b + 1)
    def isRecordShape(id: String): Boolean =
      byId.get(id).exists(n =>
        Set("record", "mrecord").contains(n.attrs.get("shape").getOrElse("").toLowerCase))
    /** The edges `ks` in the order of `cmp`; equal edges keep their order. It
      * uses the sort of gv, because portcmp is not a total order when a port
      * is `nan`, and a sort of the JDK can then throw. */
    def edgeSort(ks: Vector[Int], cmp: (Int, Int) => Int): Vector[Int] =
      val a = ks.indices.toArray
      MuslSort.sort(a, (i, j) => { val c = cmp(ks(i), ks(j)); if c != 0 then c else i.compare(j) })
      a.iterator.map(ks).toVector
    // dedges that a flat group has routed already
    val flatDone = mutable.HashSet.empty[Int]

    val flatTurned: Int => Boolean = EdgeMerge.flatTurned(g)

    /** The port test of edgecmp (dotsplines.c:629) for the flat edges `pair`
      * of one main edge, between the nodes ln (left) and rn (right): portcmp
      * of the left end, then of the right end. */
    def flatPortcmp(ln: String, rn: String, pair: Vector[Int]): (Int, Int) => Int =
      val main = pair.find(!flatTurned(_)).getOrElse(pair.head)
      val me   = flatDedges(main)
      def cmpPorts(k: Int): (PortAnchor.GvPort, PortAnchor.GvPort) =
        if portsDefined(k) then (portAt(k, ln), portAt(k, rn))
        // An edge without ports compares the ports of the main edge. A main
        // edge that flat_rev turned is not in the list, so it has no BWDEDGE
        // flag, and its ports stay in its own direction.
        else if flatTurned(main) then (portAt(main, me.tail), portAt(main, me.head))
        else (portAt(main, ln), portAt(main, rn))
      val ports = pair.iterator.map(k => k -> cmpPorts(k)).toMap
      (a, b) =>
        val c = PortAnchor.portcmp(ports(a)._1, ports(b)._1)
        if c != 0 then c else PortAnchor.portcmp(ports(a)._2, ports(b)._2)

    /** The tail, head and ports of `edges[ind]`, the first edge of a flat
      * group, as gv has it after flat_reorder. class2 merges the edges of one
      * direction into the first one, and flat_rev turns that first edge
      * (flatTurned): if the two nodes have no edge in the kept direction, a new
      * virtual edge goes in the kept direction, with the ports of its own ends.
      * Each other wrong-way edge stays as it is (in ND_other). */
    def flatIndEdge(d: Int): (String, String, Option[org.jpablo.graphexplorer.graphviz.dotlang.Port],
                              Option[org.jpablo.graphexplorer.graphviz.dotlang.Port]) =
      val e = flatDedges(d)
      val turned = pairOf(d).head == d && pairOf(d).forall(flatTurned) &&
        !flatByPair.contains((e.head, e.tail, true))
      if turned then (e.head, e.tail, e.headPort, e.tailPort)
      else (e.tail, e.head, e.tailPort, e.headPort)

    /** makeSimpleFlat (dotsplines.c:1137): `cnt` edges between the nodes tn
      * (left) and hn (right), without labels. The edges make a spindle. The
      * middle control points of edge i are at
      * y = tp.y - ND_ht(tn)/2 + i·ND_ht(tn)/(cnt-1). ND_ht is the height in
      * the layout frame. Each edge goes through clip_and_install from left to
      * right, and swap_spline turns a right-to-left edge at install. */
    def makeSimpleFlat(tn: String, hn: String, group: Vector[Int]): Unit =
      // tp and hp add the ports of `edges[ind]` (dotsplines.c:1142), not the
      // ports of its forward copy. When edges[ind] goes from hn to tn, gv
      // thus puts the port of hn at tn. Without ports, p is (0, 0).
      val (eT, eH, eTPort, eHPort) = flatIndEdge(group.head)
      // dot_sameports puts its port on every edge of the chain, so the port
      // at a node is the sameport of the orig edge at that node.
      val sameIx = dedgeOrigIdx(group.head)
      val tpp   = samePorts.get((sameIx, eT)).orElse(rawPort(eT, eTPort)).getOrElse(PortAnchor.GvPort.center)
      val hpp   = samePorts.get((sameIx, eH)).orElse(rawPort(eH, eHPort)).getOrElse(PortAnchor.GvPort.center)
      val tp    = XY(cx(tn) + tpp.px, cy(tn) + tpp.py)
      val hp    = XY(cx(hn) + hpp.px, cy(hn) + hpp.py)
      val cnt   = group.length
      val ht    = 2.0 * halfH(tn)
      val stepy = if cnt > 1 then ht / (cnt - 1).toDouble else 0.0
      var dy    = tp.y - (if cnt > 1 then ht / 2.0 else 0.0)
      group.foreach { k =>
        val ek = flatDedges(k)
        val ax = (2 * tp.x + hp.x) / 3
        val bx = (2 * hp.x + tp.x) / 3
        val ctrl =
          if polylineMode then
            Vector(tp, tp, XY(ax, dy), XY(ax, dy), XY(ax, dy),
                   XY(bx, dy), XY(bx, dy), XY(bx, dy), hp, hp)
          else Vector(tp, XY(ax, dy), XY(bx, dy), hp)
        dy += stepy
        // clip_and_install (splines.c:249) reads the clip flag and the bp
        // of each end from the port of the original edge at that node. A
        // compass port has clip = false: the edge starts at the port point.
        val (wtPort, whPort) =
          if ek.tail == tn then (ek.tailPort, ek.headPort) else (ek.headPort, ek.tailPort)
        val wt = samePorts.get((dedgeOrigIdx(k), tn)).orElse(rawPort(tn, wtPort))
        val wh = samePorts.get((dedgeOrigIdx(k), hn)).orElse(rawPort(hn, whPort))
        out(dedgeOrigIdx(k)) = clipInstall(g, ctrl, ek, byId, centerOf,
          tailClip = wt.forall(_.clip), headClip = wh.forall(_.clip),
          reversedWork = ek.tail != tn,
          tailBp = wt.filter(_.defined).flatMap(_.bp),
          headBp = wh.filter(_.defined).flatMap(_.bp))
      }

    /** simpleSplineRoute (routespl.c:173): the shortest path from tp to hp in
      * the polygon, then Proutespline with free end slopes over the polygon
      * edges. None when Pshortestpath fails. */
    def simpleSplineRoute(tp: XY, hp: XY, poly: Array[XY]): Option[Vector[XY]] =
      pshortestpath(poly, tp, hp).map(pl =>
        if polylineMode then makePolyline(pl) else proutespline(poly, pl))

    /** makeSimpleFlatLabels (dotsplines.c:1012): adjacent edges without ports,
      * one or more with a label. edgelblcmpfn sorts the edges (the widest
      * label first, the unlabelled edges last) with musl qsort. The first edge
      * is straight with its label above it. Then the edges go down and up in
      * turn: each one goes round the labels that are already placed (an
      * 8-point polygon with a notch) and puts its own label on the far side. */
    def makeSimpleFlatLabels(tn: String, hn: String, group: Vector[Int]): Unit =
      val LblSpace = 6.0 // LBL_SPACE
      def dim(k: Int): Option[(Double, Double)] =
        val ek = flatDedges(k)
        if hasLabel(ek) then Some(Coord.edgeLabelDim(ek, g)) else None
      val earr = group.toArray
      MuslSort.sort(earr, (x, y) =>
        (dim(x), dim(y)) match
          case (Some((x0, y0)), Some((x1, y1))) =>
            if x0 > x1 then -1 else if x0 < x1 then 1
            else if y0 > y1 then -1 else if y0 < y1 then 1 else 0
          case (Some(_), None) => -1
          case (None, Some(_)) => 1
          case _               => 0)
      val cnt      = earr.length
      val nLbls    = earr.count(k => dim(k).isDefined)
      val tp       = XY(cx(tn), cy(tn))
      val hp       = XY(cx(hn), cy(hn))
      val leftend  = tp.x + rw(tn)
      val rightend = hp.x - lw(hn)
      val ctrx     = (leftend + rightend) / 2.0
      def install(k: Int, pts: Vector[XY]): Unit =
        val ek = flatDedges(k)
        out(dedgeOrigIdx(k)) = clipInstall(g, pts, ek, byId, centerOf, reversedWork = ek.tail != tn)
      val (w0, h0) = dim(earr(0)).getOrElse((0.0, 0.0))
      install(earr(0), Vector(tp, tp, hp, hp))
      labelPos(dedgeOrigIdx(earr(0))) = XY(ctrx, tp.y + (h0 + LblSpace) / 2.0)
      var miny  = tp.y + LblSpace / 2.0
      var maxy  = miny + h0
      val uminx = ctrx - w0 / 2.0
      val umaxx = ctrx + w0 / 2.0
      var lminx = 0.0
      var lmaxx = 0.0
      var i      = 1
      var failed = false
      while !failed && i < cnt do
        val k        = earr(i)
        val labelled = i < nLbls
        val (wk, hk) = dim(k).getOrElse((0.0, 0.0))
        val (poly, ctry) =
          if i % 2 == 1 then // down
            if i == 1 then
              if labelled then
                lminx = ctrx - wk / 2.0; lmaxx = ctrx + wk / 2.0
              else
                lminx = (2 * leftend + rightend) / 3.0; lmaxx = (leftend + 2 * rightend) / 3.0
            miny -= (if labelled then LblSpace + hk else LblSpace)
            val p = Array(tp, XY(tp.x, miny - LblSpace), XY(hp.x, miny - LblSpace), hp,
                          XY(lmaxx, hp.y), XY(lmaxx, miny), XY(lminx, miny), XY(lminx, tp.y))
            (p, miny + hk / 2.0)
          else // up
            val p = Array(tp, XY(uminx, tp.y), XY(uminx, maxy), XY(umaxx, maxy),
                          XY(umaxx, hp.y), hp, XY(hp.x, maxy + LblSpace), XY(tp.x, maxy + LblSpace))
            val c = maxy + hk / 2.0 + LblSpace
            maxy += (if labelled then hk + LblSpace else LblSpace)
            (p, c)
        simpleSplineRoute(tp, hp, poly) match
          case None => failed = true // gv routes none of the remaining edges
          case Some(ps) =>
            if labelled then labelPos(dedgeOrigIdx(k)) = XY(ctrx, ctry)
            install(k, ps)
        i += 1

    /** make_flat_adj_edges (dotsplines.c:1184): the group `pair` of flat
      * edges between the adjacent nodes ln (left) and rn (right), when one
      * edge or more has a port. gv lays out an auxiliary graph with dot:
      * rankdir=LR, the two nodes, the edges and one heavy edge. It routes the
      * edges there and moves the splines back into this graph. The record
      * ends do not come here (the caller routes them, see PORT.md §0). */
    def makeFlatAdjPorts(ln: String, rn: String, pair: Vector[Int]): Unit =
      import org.jpablo.graphexplorer.graphviz.model.{Attrs, RSubgraph}
      // edgecmp (dotsplines.c:551) gives the order of the edges in the
      // group. The edges have one main edge, so the order comes from the
      // ports, then from AGSEQ.
      val cmp   = flatPortcmp(ln, rn, pair)
      val group = edgeSort(pair, (a, b) => { val c = cmp(a, b); if c != 0 then c else a.compare(b) })
      val gEdges = group.map(flatDedges)
      if !group.exists(portsDefined) then
        // No port is defined: the simple flat edges, as in the caller.
        if gEdges.exists(hasLabel) then makeSimpleFlatLabels(ln, rn, pair)
        else makeSimpleFlat(ln, rn, pair)
      else
        // cloneGraph: the auxiliary graph "auxg". It has rankdir=LR (TB when
        // this graph is flipped), and the int GD_nodesep and GD_ranksep of
        // this graph. GD_ranksep is the value after edgelabel_ranks halved
        // it. The global settings `splines` (setEdgeType), `concentrate` and
        // the charset also stay.
        val rightx = cx(rn)
        val leftx  = cx(ln)
        val (tn, hn) = if flip then (rn, ln) else (ln, rn) // SWAP under GD_flip
        val rootA = Attrs(
          Map("rankdir" -> (if flip then "TB" else "LR"),
              "nodesep" -> (NodeSep / 72.0).toString,
              "ranksep" -> (Coord.gdRanksep(g) / 72.0).toString) ++
            Seq("splines", "concentrate", "charset").flatMap(k => g.rootAttrs.get(k).map(k -> _)))
        // setState sets these attribute symbols to NULL, so the auxiliary
        // graph does not read them.
        val dropN = Set("style", "fontcolor", "xlabel", "showboxes", "nojustify", "group")
        val dropE = Set("constraint", "minlen", "fontcolor", "headlabel", "taillabel", "xlabel",
                        "labelfontcolor")
        def drop(a: Attrs, ks: Set[String]): Attrs = Attrs(a.toMap -- ks, a.htmlKeys -- ks)
        // cloneNode: auxt (the clone of tn) is in the subgraph "xxx" with
        // rank=source. The clones keep the names, so a cloned edge keeps
        // its tail and head (cloneEdge).
        val auxNodes = Vector(tn, hn).map(id => byId(id).copy(attrs = drop(byId(id).attrs, dropN)))
        val clones   = gEdges.map(e => e.copy(attrs = drop(e.attrs, dropE)))
        // hvye: the first edge without ports, or a new edge auxt -> auxh. It
        // gets weight=10000.
        val heavy  = Attrs(Map("weight" -> "10000"))
        val hvyeIx = group.indexWhere(k => !portsDefined(k))
        val auxEdges =
          if hvyeIx >= 0 then clones.updated(hvyeIx, clones(hvyeIx).copy(attrs = clones(hvyeIx).attrs ++ heavy))
          else clones :+ REdge(tn, hn, heavy)
        val sub = RSubgraph("xxx", "", isCluster = false, rank = Some("source"),
          nodeIds = Vector(tn), edgeIdxs = Vector.empty, children = Vector.empty,
          attrs = Map("rank" -> "source"), seq = 1)
        val aux = RGraph(strict = false, directed = g.directed, name = Some("auxg"),
          rootAttrs = rootA, nodes = auxNodes, edges = auxEdges, subgraphs = Vector(sub),
          graphAttrKeys = Vector("rank"), images = g.images)
        // dot_rank, dot_mincross, dot_position of the auxiliary graph.
        val (_, auxX)          = XCoord.solveAll(aux)
        val (auxRanks, auxYOf) = Coord.rankY(aux)
        def auxCx(id: String): Double =
          auxX.iterator.collectFirst { case (k, v) if k.name == id => v.value }.getOrElse(0.0)
        // reposition: auxt goes to y = rightx and auxh to y = leftx, both at
        // the middle x of the two. All other nodes go to y = midx, the middle
        // of the gap between tn and hn in this graph.
        val midx = (cx(tn) - rw(tn) + cx(hn) + lw(hn)) / 2
        val midy = (auxCx(tn) + auxCx(hn)) / 2
        val rAuxt = auxRanks(tn); val rAuxh = auxRanks(hn)
        val rankY = auxYOf.keys.map(r =>
          r -> (if r == rAuxt then rightx else if r == rAuxh then leftx else midx)).toMap
        // dot_sameports and dot_splines_(auxg, 0): no edge_normalize.
        val (auxSpl, auxLp, _) =
          splinesExRoute(aux, Some(Reposition(Map(tn -> midy, hn -> midy), rankY)))
        // dotneato_postprocess (postproc.c translate_drawing): map_point
        // turns the auxiliary drawing by rankdir and subtracts Offset. gv
        // takes Offset from GD_bb(auxg), which is the dot_compute_bb box
        // before the reposition, grown by the splines. The port uses the
        // box without the splines. The transform below removes Offset again,
        // so only the last bit of a double can change.
        val (bllx, blly, _, bury) = GraphBB.computeBB(aux)
        def mapPoint(p: XY): XY =
          if flip then XY(p.x - bllx, p.y - blly)    // TB: Offset = bb.LL
          else XY(-p.y - (-bury), p.x - bllx)        // LR: ccwrotate 90°, Offset = (-UR.y, LL.x)
        // copy splines: transformf (dotsplines.c:918) with del, the offset
        // from auxt to tn.
        val auxtF = mapPoint(XY(midy, rightx))
        val del =
          if flip then XY(cx(tn) - auxtF.y, cy(tn) + auxtF.x)
          else XY(cx(tn) - auxtF.x, cy(tn) - auxtF.y)
        def transformf(p0: XY): XY =
          val p = mapPoint(p0)
          if flip then XY(p.y + del.x, -p.x + del.y) else XY(p.x + del.x, p.y + del.y)
        def mapSpline(s: ESpline): ESpline =
          ESpline(s.pts.map(transformf), s.ep.map(transformf), s.sp.map(transformf),
                  s.rest.map(mapSpline), s.swapped)
        // swap_spline (dotsplines.c:158).
        def swapSpline(s: ESpline): ESpline =
          val bz = s.beziers.reverse.map(b =>
            ESpline(b.pts.reverse, ep = b.sp, sp = b.ep, swapped = !b.swapped))
          bz.head.copy(rest = bz.tail)
        // The direction of the spline. dot_splines_(auxg, 0) does not call
        // edge_normalize, so in gv each auxiliary spline goes from auxt to
        // auxh (a turned edge keeps its working direction). Then the
        // edge_normalize of this graph turns the spline when swap_ends_p
        // is true (the head is to the left of the tail). The port installs
        // each auxiliary spline from the tail to the head. That is the gv
        // result when auxt is the left node. Under GD_flip, auxt is the
        // right node, and gv's result goes from the head to the tail.
        // The new edge hvye has the last index, so the loop skips it.
        group.indices.foreach { j =>
          val oi = dedgeOrigIdx(group(j))
          auxSpl.get(j).foreach { s =>
            val m = mapSpline(s)
            out(oi) = if flip then swapSpline(m) else m
          }
          auxLp.get(j).foreach { p =>
            labelPos(oi) = transformf(p)
            bbLabels += oi // updateBB(g, ED_label(e)) (dotsplines.c:1332)
          }
        }

    /** The flat group of dedge d when its two nodes are not adjacent
      * (dotsplines.c:358). `pair` holds the edges of one main edge
      * (getmainedge), by AGSEQ. edgecmp sorts them by the ports (portcmp of
      * the left end, then of the right end), and the loop stops at an edge
      * with other ports or with another label pointer. Thus each labelled edge
      * is alone, and a run of equal unlabelled edges is one group. */
    def flatGroup(d: Int, ln: String, rn: String, pair: Vector[Int]): Vector[Int] =
      val cmp = flatPortcmp(ln, rn, pair)
      unlabelledRun(d, pair.filter(cmp(_, d) == 0))

    /** make_flat_edge and make_flat_bottom_edges (dotsplines.c:1478): the
      * unlabelled group `group` between the nodes tn (left) and hn (right),
      * with a node between them on rank r. The ports of the first edge give
      * the way: a bottom port without a top port at the other end goes below
      * the rank, and all others go above it. Edge i gets the boxes of the two
      * ends plus three boxes. The side boxes become wider by
      * (i+1)·Multisep/(cnt+1), and the middle box moves away from the rank by
      * (i+1)·vspace/(cnt+1). */
    def makeFlatRoute(tn: String, hn: String, group: Vector[Int], r: Int): Unit =
      val (tRaw, hRaw) = (portAt(group.head, tn), portAt(group.head, hn))
      // make_flat_edge reads the sides before beginpath resolves a `dyna` port.
      val via =
        import RecordLabel.{Bottom, Top}
        if (tRaw.side == Bottom && hRaw.side != Top) || (hRaw.side == Bottom && tRaw.side != Top)
        then FlatVia.Below else FlatVia.Above
      // resolvePort, as in beginpath and endpath
      def resolved(p: PortAnchor.GvPort, id: String, other: String): PortAnchor.GvPort =
        if p.dyna then PortAnchor.resolveDyna(p, rd, (cx(id), cy(id)), (cx(other), cy(other))) else p
      val tp     = resolved(tRaw, tn, hn)
      val hp     = resolved(hRaw, hn, tn)
      val cnt    = group.length
      val vspace = via match
        case FlatVia.Below =>
          if r < ranksSorted.last then
            yOf(r).value - yiHt.pht(r) - (yOf(r + 1).value + yiHt.pht(r + 1))
          else Coord.flatVspaceTopRank(g)
        case FlatVia.Above =>
          // dotsplines.c:1610. gv tests `r > 0`, not the lowest rank: a rank 0
          // under the `abomination` rank −1 also takes GD_ranksep (288). With
          // edge labels, gv measures vspace to rank r−2 (prevr), not to r−1.
          if r > 0 then
            val pr0 = if Rank.hasEdgeLabel(g) then r - 2 else r - 1
            // For r = 1 with edge labels, gv reads GD_rank(g)[-1]. That rank
            // exists only after `abomination` (282). Without it, gv reads out
            // of bounds: viz-js drops the edge or stops with "memory access
            // out of bounds". No golden can pin that value, so keep rank r−1.
            val pr = if orderByRank.contains(pr0) then pr0 else r - 1
            (yOf(pr).value - ht1(pr)) - (yOf(r).value + ht2(r))
          else Coord.flatVspaceTopRank(g)
      val stepx = NodeSep / (cnt + 1) // sp->Multisep / (cnt + 1)
      val stepy = vspace / (cnt + 1)
      val oe    = Some((tn, hn))
      val (start, tBoxes) = flatEnd(tn, tp, via, None, oe)
      val (end, hBoxes)   = flatEnd(hn, hp, via, Some(start), oe)
      // P->start.p and P->end.p: checkpath can move them, and the next edge of
      // the group then uses the moved points.
      val st = Array(start.x, start.y)
      val en = Array(end.x, end.y)
      group.iterator.zipWithIndex.foreach { (k, i) =>
        val (t, h)   = (tBoxes.last, hBoxes.last)
        val (dx, dy) = ((i + 1) * stepx, (i + 1) * stepy)
        val middle = via match
          case FlatVia.Above =>
            val b0 = Box(t.llx, t.ury, t.urx + dx, t.ury + dy)
            val b1 = Box(t.llx, b0.ury, h.urx, b0.ury + stepy)
            Vector(b0, b1, Box(h.llx - dx, h.ury, h.urx, b1.lly))
          case FlatVia.Below =>
            val b0 = Box(t.llx, t.lly - dy, t.urx + dx, t.lly)
            val b1 = Box(t.llx, b0.lly - stepy, h.urx, b0.lly)
            Vector(b0, b1, Box(h.llx - dx, b1.ury, h.urx, h.lly))
        val ek = flatDedges(k)
        val (tc, hc) = (portAt(k, tn), portAt(k, hn))
        routeFlat(tBoxes ++ middle ++ hBoxes.reverse, st, en, flatTangent(tp, 1), flatTangent(hp, -1))
          .foreach { ctrl =>
            // gv routes AND clips tn→hn (left→right, the working direction)
            // and swap_spline's at install — clipInstall(reversedWork) does
            // both. Each edge has the clip flag and the box of its own ports.
            // beginpath and endpath clear the flag of a side port, but only
            // on the first edge of the group.
            out(dedgeOrigIdx(k)) = clipInstall(g, ctrl, ek, byId, centerOf,
              tailClip = tc.clip && !(i == 0 && tp.side != 0),
              headClip = hc.clip && !(i == 0 && hp.side != 0),
              reversedWork = ek.tail != tn,
              tailBp = if tc.defined then tc.bp else None,
              headBp = if hc.defined then hc.bp else None)
          }
      }

    /** The route of a flat edge through the boxes that have an area. None
      * when Pshortestpath fails: then gv draws no line. */
    def routeFlat(parts: Vector[Box], st: Array[Double], en: Array[Double], ev0: XY, ev1: XY): Option[Vector[XY]] =
      // add_box copies each box, so checkpath does not change `parts`.
      routeBoxes(mutable.ArrayBuffer.from(parts.iterator.filter(hasArea).map(_.copy())), st, en, ev0, ev1)

    // ── concentrate=true: the pieces of the merged chains ─────────────────
    // dot_splines_ collects the ND_out edges of every real node and of every
    // spline_merge virtual node (in > 1 or out > 1). make_regular_edge then
    // walks each one down to the next real or spline_merge node. Each piece
    // installs one more bezier on its main edge (new_spline follows
    // ED_to_orig). The edges sort with edgecmp in a qsort that is not
    // stable, so the pieces of one main edge keep musl's permutation.
    // `first` and `last` are the fast edges at the two ends of `path`.
    final case class Piece(path: Vector[String], first: Concentrate.FE, last: Concentrate.FE,
                           tMerge: Boolean, hMerge: Boolean)
    val concBeziers = mutable.LinkedHashMap.empty[Int, mutable.ArrayBuffer[ESpline]]
    def splineMerge(n: String): Boolean = isV(n) && (inSize(n) > 1 || outSize(n) > 1)
    // conc_slope (splines.c:325): the mean of the in and out slopes.
    def concSlope(n: String): Double =
      val ins = fIn.getOrElse(n, Vector.empty); val outs = fOut.getOrElse(n, Vector.empty)
      val sIn  = ins.iterator.map(e => cx(e.tail.name)).sum
      val sOut = outs.iterator.map(e => cx(e.head.name)).sum
      val mIn  = math.atan2(cy(n) - cy(ins(0).tail.name), cx(n) - sIn / ins.length)
      val mOut = math.atan2(cy(outs(0).head.name) - cy(n), sOut / outs.length - cx(n))
      (mIn + mOut) / 2.0
    /** One element of the edges array of dot_splines_. */
    enum It:
      case PieceIt(fe: Concentrate.FE)
      case FlatIt(d: Int) // also a merged flat edge of ND_other (543)
      case SelfIt(k: Int) // k is a g.edges index
      // A regular edge of ND_other: class2 or map_path merged it into the
      // chain of another edge. Only edges with an end in a cluster are here.
      case MergedIt(d: Int)
    import It.*
    /** One group of the loop of dot_splines_. `main` is the main edge
      * (getmainedge), a g.edges index. */
    final case class ConcGroup(main: Int, items: Vector[It])
    def mainD(fast: Concentrate.Fast, d: Int): Int = // getmainedge of a regular edge
      fast.first.get(d).fold(d)(_.lastVirt.owner)
    def concGroups(fast: Concentrate.Fast): Vector[ConcGroup] =
      // the edges array of dot_splines_, in its collection order
      val items = mutable.ArrayBuffer.empty[It]
      val nodeSeq = g.nodes.iterator.map(_.id).zipWithIndex.toMap
      val mergedOf: Map[String, Vector[(Int, It)]] =
        flatDedges.indices.toVector
          .flatMap { d =>
            val it =
              if isFlatE(flatDedges(d)) then Option.when(flatWay(d).last != d)(FlatIt(d))
              else Option.when(!res.ignored(d) && res.chainOf(d) != d)(MergedIt(d))
            it.map(i => flatDedges(d).tail -> (dedgeOrigIdx(d), i))
          }.groupMap(_._1)(_._2)
      // ND_flat_out: flat_rev puts a turned edge at the other node. The last
      // order does not show it, because gv can restore an older order (544).
      def flatList(n: String): Vector[String] = res.flatOut.getOrElse(LayoutNode.Real(n), Vector.empty).map(_._1.name)
      def turned(d: Int): Boolean =
        val e = flatDedges(d)
        !flatList(e.tail).contains(e.head)
      val flatOutOf: Map[String, Vector[Int]] =
        flatDedges.indices.toVector.filter(d => isFlatE(flatDedges(d)) && flatWay(d).last == d)
          .groupBy(d => if turned(d) then flatDedges(d).head else flatDedges(d).tail)
          .map { (n, ds) =>
            val list = flatList(n)
            n -> ds.sortBy { d =>
              val e = flatDedges(d)
              (list.indexOf(if e.tail == n then e.head else e.tail), d)
            }
          }
      val selfOf: Map[String, Vector[(Int, It)]] =
        g.edges.indices.toVector.filter(k => g.edges(k).tail == g.edges(k).head)
          .map(k => g.edges(k).tail -> (k, SelfIt(k))).groupMap(_._1)(_._2)
      ranksSorted.foreach { r =>
        orderByRank(r).foreach { n =>
          val real = !isV(n) && !flatLabelHalf.contains(n)
          if real || splineMerge(n) then
            fOut.getOrElse(n, Vector.empty).foreach(fe => items += PieceIt(fe))
            if real then
              flatOutOf.getOrElse(n, Vector.empty).foreach(d => items += FlatIt(d))
              // ND_other has the order of agfstout.
              items ++= (mergedOf.getOrElse(n, Vector.empty) ++ selfOf.getOrElse(n, Vector.empty))
                .sortBy((k, _) => (nodeSeq(g.edges(k).head), k)).map(_._2)
        }
      }
      // class2 merges the self-loops of a node into the first one.
      val firstLoop: Map[String, Int] = selfOf.view.mapValues(_.map(_._1).min).toMap
      def mainOf(it: It): Int = it match // AGSEQ of the main edge (g.edges index)
        case PieceIt(fe)   => dedgeOrigIdx(fe.owner)
        case MergedIt(d)   => dedgeOrigIdx(mainD(fast, d))
        case FlatIt(d)     => dedgeOrigIdx(flatWay(d).last)
        case SelfIt(k)     => firstLoop(g.edges(k).tail)
      def spanDx(it: It): (Int, Double) =
        val me = g.edges(mainOf(it))
        (math.abs(rankOf.getOrElse(me.tail, 0) - rankOf.getOrElse(me.head, 0)),
         math.abs(allX.get(me.tail).fold(0.0)(_.value) - allX.get(me.head).fold(0.0)(_.value)))
      def loopPorts(k: Int): Vector[PortAnchor.GvPort] =
        val e = g.edges(k)
        Vector(e.tailPort, e.headPort).map(rawPort(e.tail, _).getOrElse(PortAnchor.GvPort.center))
      def tpOf(it: It): Int = it match
        case PieceIt(_) | MergedIt(_) => 1
        case FlatIt(_)                => 2
        case SelfIt(k)                => if loopPorts(k).exists(_.defined) then 4 else 8
      // The ports that edgecmp compares, after dot_sameports. A piece or an
      // edge without a port compares the ports of its main edge, in the
      // direction of that edge: setflags does not see it, so it has no BWDEDGE
      // flag.
      def portsOf(it: It): (PortAnchor.GvPort, PortAnchor.GvPort) = it match
        case MergedIt(d) =>
          val (low, high) = workingEnds(flatDedges(d))
          val (t, h)      = (portAt(d, low), portAt(d, high))
          val main        = mainD(fast, d)
          val me          = flatDedges(main)
          if t.defined || h.defined then (t, h) else (portAt(main, me.tail), portAt(main, me.head))
        case PieceIt(fe) =>
          def end(n: LayoutNode, declared: Option[?]): PortAnchor.GvPort =
            mergedPorts.getOrElse((fe, n.name),
              if declared.isDefined then declaredPort(fe.owner, n.name) else PortAnchor.GvPort.center)
          val (t, h) = (end(fe.tail, fe.tp), end(fe.head, fe.hp))
          val me     = flatDedges(fe.owner)
          if t.defined || h.defined then (t, h) else (portAt(fe.owner, me.tail), portAt(fe.owner, me.head))
        case FlatIt(d) =>
          // In the direction from left to right. A turned main edge is not in
          // the list, so it has no flag and keeps its own direction.
          def leftRight(k: Int) =
            val e = flatDedges(k)
            if orderIdx(e.tail) < orderIdx(e.head) then (portAt(k, e.tail), portAt(k, e.head))
            else (portAt(k, e.head), portAt(k, e.tail))
          val main = flatWay(d).last
          if portsDefined(d) then leftRight(d)
          else if turned(main) then (portAt(main, flatDedges(main).tail), portAt(main, flatDedges(main).head))
          else leftRight(main)
        case SelfIt(k) =>
          val own = loopPorts(k)
          val ps  = if own.exists(_.defined) then own else loopPorts(mainOf(it))
          (ps(0), ps(1))
      // edgecmp (dotsplines.c:551)
      def cmp(a: It, b: It): Int =
        val ta = tpOf(a); val tb = tpOf(b)
        if ta != tb then return if ta < tb then 1 else -1
        val (ra, xa) = spanDx(a); val (rb, xb) = spanDx(b)
        if ra != rb then return Integer.compare(ra, rb)
        if xa != xb then return if xa < xb then -1 else 1
        val sa = mainOf(a); val sb = mainOf(b)
        if sa != sb then return Integer.compare(sa, sb)
        val c1 = cmpPorts(a, b)
        if c1 != 0 then return c1
        (a, b) match // MAINGRAPH (a piece) before AUXGRAPH, then AGSEQ
          case (MergedIt(x), MergedIt(y)) => Integer.compare(x, y)
          case (FlatIt(x), FlatIt(y))     => Integer.compare(x, y)
          case (MergedIt(_), _)           => 1
          case (_, MergedIt(_))           => -1
          case _                          => 0
      def cmpPorts(a: It, b: It): Int =
        val (pa, qa) = portsOf(a); val (pb, qb) = portsOf(b)
        val c1 = PortAnchor.portcmp(pa, pb)
        if c1 != 0 then c1 else PortAnchor.portcmp(qa, qb)
      val arr = Array.tabulate(items.length)(identity)
      MuslSort.sort(arr, (x, y) => cmp(items(x), items(y)))
      // The loop of dot_splines_ (dotsplines.c:376): a group is the edges of
      // one main edge with the same ports. It stops at a piece (`MAINGRAPH`).
      // Thus the last piece of a main edge takes the merged edges, and each
      // other piece is alone (542). Two flat edges with different labels are
      // in one group only when their nodes are adjacent.
      def stays(head: It, it: It): Boolean = mainOf(head) == mainOf(it) && ((head, it) match
        case (FlatIt(a), _) if isAdjacent(a) => true
        case (_, PieceIt(_))                 => false
        case (FlatIt(a), FlatIt(b)) if hasLabel(flatDedges(a)) || hasLabel(flatDedges(b)) => false
        case _                               => cmpPorts(head, it) == 0)
      arr.iterator.map(items).foldLeft(Vector.empty[ConcGroup]) { (groups, it) =>
        groups.lastOption match
          case Some(group) if stays(group.items.head, it) => groups.init :+ group.copy(items = group.items :+ it)
          case _                                          => groups :+ ConcGroup(mainOf(it), Vector(it))
      }
    def isAdjacent(d: Int): Boolean = // ED_adjacent
      val e = flatDedges(d)
      flatAdjacent(orderByRank.getOrElse(rankOf(e.tail), Vector.empty), e.tail, e.head)
    def concJobs(fast: Concentrate.Fast): Vector[Job] =
      // make_regular_edge goes down from the fast edge `fe`.
      def wayDown(fe: Concentrate.FE): (Vector[String], Concentrate.FE) =
        val path = mutable.ArrayBuffer(fe.head.name)
        var last = fe
        while isV(path.last) && !splineMerge(path.last) do
          last = fOut(path.last)(0)
          path += last.head.name
        (path.toVector, last)
      concGroups(fast).flatMap { group =>
        val merged = group.items.collect { case MergedIt(d) => d }
        group.items.head match
          case PieceIt(fe) =>
            val (path, last) = wayDown(fe)
            Some(Job(fe.owner, fe.owner +: merged, path.init,
              Some(Piece(fe.tail.name +: path, fe, last, splineMerge(fe.tail.name), splineMerge(path.last)))))
          case MergedIt(d) =>
            // `hackflag`: the edge itself, then the chain of its main edge. The
            // merge can have removed the first node of that chain. makeLineEdge
            // does not read the chain (564). For the other routes, gv reads an
            // edge that is not there and stops. The port then uses no virtual
            // node.
            fast.first.get(d).map { fe =>
              val first = fe.lastVirt
              val mids  = if fast.deleted(first.head) then Vector.empty else wayDown(first)._1.init
              Job(mainD(fast, d), merged, mids, None)
            }
          case _: FlatIt | _: SelfIt => None
      }

    /** All the groups of the flat edges `edges` of one main edge, in the order of
      * the dot_splines_ loop: one group when the two nodes are adjacent, else the
      * groups of [[flatGroup]]. */
    def flatGroups(edges: Vector[Int]): Vector[Vector[Int]] =
      val e        = flatDedges(edges.head)
      val (ln, rn) = if orderIdx(e.tail) < orderIdx(e.head) then (e.tail, e.head) else (e.head, e.tail)
      val cmp      = flatPortcmp(ln, rn, edges)
      val sorted   = edgeSort(edges, (a, b) => { val c = cmp(a, b); if c != 0 then c else a.compare(b) })
      if isAdjacent(edges.head) then Vector(sorted)
      else
        sorted.foldLeft(Vector.empty[Vector[Int]]) { (groups, d) =>
          groups.lastOption match
            case Some(group) if cmp(group.head, d) == 0 &&
              !hasLabel(flatDedges(group.head)) && !hasLabel(flatDedges(d)) => groups.init :+ (group :+ d)
            case _ => groups :+ Vector(d)
        }

    // ── splines=curved (dot_splines_, dotsplines.c:397) ─────────────────────
    // Each group of equivalent edges goes to makeStraightEdges (routespl.c:945)
    // before the self-loop, flat and regular branches. No channel is routed.
    if edgeTypeCurved(g) then
      val orderOf: Map[String, Int] =
        orderByRank.valuesIterator.flatMap(_.zipWithIndex).toMap
      // dotsplines.c:399: C puts the main edge (getmainedge) in the place of
      // the first edge of each group. So a main edge with two groups gets two
      // curves, and the first edge of the other group gets none (572).
      def inPlace(main: Int, group: Vector[Int]): Vector[Int] = main +: group.tail
      def dedgeCurves(mains: Vector[Int], groups: Int => Vector[Vector[Int]]): Vector[Vector[Int]] =
        // The order of edgecmp: |Δrank| and |Δx| of the main edge, then its AGSEQ.
        mains.sortBy { main =>
          val e = flatDedges(main)
          (math.abs(rankOf(e.tail) - rankOf(e.head)), math.abs(cx(e.tail) - cx(e.head)), main)
        }.flatMap(main => groups(main).map(inPlace(main, _).map(dedgeOrigIdx)))
      // With concentrate=true, each piece of a merged edge is a group too, and
      // each group draws only its main edge (makeStraightEdges).
      val curves = concF match
        case Some(fast) => concGroups(fast).map(group => Vector(group.main))
        case None =>
          val (flat, regular) = flatDedges.indices.toVector.partition(d => isFlatE(flatDedges(d)))
          val flatOfMain      = flat.groupBy(flatWay(_).last)
          // The order of edgecmp: the self-loops, the flat edges, the regular edges.
          selfGroups.map(group => inPlace(group.main, group.arrows.map(_.edge))) ++
            dedgeCurves(flatOfMain.keys.toVector, main => flatGroups(flatOfMain(main))) ++
            dedgeCurves(regular.filter(d => bundleRep(d) == d), main => regularGroups(bundleOf(main)))
      routeCurved(g, curves, byId, centerOf, rankOf, orderOf, endPorts, out)
      // place_vnlabel (dotsplines.c:437) for the label vnodes of regular
      // edges, and the copy of a flat-label vnode position (dotsplines.c:296).
      labelW.foreach { (vn, w) =>
        LayoutNode.fromName(vn) match
          case LayoutNode.Virtual(d, _) if allX.contains(vn) =>
            labelPos(dedgeOrigIdx(d)) = XY(cx(vn) + w / 2.0, cy(vn))
          case _ => ()
      }
      flatDedges.indices.foreach { d =>
        // ND_alg of a label node is the edge itself, not its main edge (565).
        val ln = LayoutNode.FlatLabel(d).name
        if isLabelledFlat(flatDedges(d)) && rankOf.contains(ln) && allX.contains(ln) then
          labelPos(dedgeOrigIdx(d)) = XY(cx(ln), cy(ln))
      }
      return (out.toMap, labelPos.toMap, bbLabels.toSet)

    // ── splines=line with a label ───────────────────────────────────────────
    /** The label of a regular edge in the layout frame: the center and the size.
      * dot_splines_ calls place_vnlabel for splines=line before the loop
      * (dotsplines.c:365). */
    final case class LineLabel(center: XY, width: Double, height: Double)
    def lineLabel(d: Int): Option[LineLabel] =
      labelNodeOf.get(d).map { vn =>
        val (w, h) = Coord.edgeLabelDim(flatDedges(d), g)
        val (width, height) = if flip then (h, w) else (w, h)
        LineLabel(XY(cx(vn) + width / 2.0, cy(vn)), width, height)
      }
    /** Two lines with a corner, as 7 points. */
    def cornerLine(start: XY, corner: XY, end: XY): Vector[XY] =
      Vector(start, start, corner, corner, corner, end, end)
    /** makeLineEdge with a label: the corner is at the corner of the label box
      * that is near the line from `start` to `end` (leftOf, dotsplines.c:1682). */
    def lineAround(start: XY, end: XY, label: LineLabel): Vector[XY] =
      val c    = label.center
      val left = (end.y - start.y) * (c.x - start.x) - (c.y - start.y) * (end.x - start.x) > 0
      val corner =
        if left then XY(c.x + label.width / 2.0, c.y - label.height / 2.0)
        else XY(c.x - label.width / 2.0, c.y + label.height / 2.0)
      cornerLine(start, corner, end)

    /** The ends of a regular edge in the direction of the layout. */
    def workingEnds(e: REdge): (String, String) =
      if rankOf(e.tail) < rankOf(e.head) then (e.tail, e.head) else (e.head, e.tail)

    // ── regular edge groups (the dot_splines_ group loop) ───────────────────
    /** The groups of the edges of one main edge (getmainedge): `cls` has the
      * main edge first, which stands for its chain, then the edges that
      * class2 or map_path merged into that chain, by AGSEQ. edgecmp
      * (dotsplines.c:629) sorts them by the ports (portcmp of the tail, then
      * of the head), and the loop (dotsplines.c:386) stops at a different
      * port. Both compare after MAKEFWDEDGE, so the ports of a back edge
      * change places. Thus `b:s -> a:n` is in another group than its main
      * edge `a:s -> b:n` (429), and each group takes the route of the chain
      * from the ports of its own first edge. */
    def regularGroups(cls: Vector[Int]): Vector[Vector[Int]] =
      if cls.length == 1 then Vector(cls)
      else
        val main = cls.head
        val e    = flatDedges(main)
        val (low, high) = workingEnds(e)
        // The chain is in the list as its first virtual edge: it has the head
        // port only when it spans one rank (new_virtual_edge). sameport
        // (sameport.c) sets the port of each edge on its chain too.
        def chainPort(id: String): PortAnchor.GvPort =
          chainPorts.getOrElse((main, id), declaredPort(main, id))
        def cmpPorts(d: Int): (PortAnchor.GvPort, PortAnchor.GvPort) =
          val (t, h) =
            if d != main then (portAt(d, low), portAt(d, high))
            else (chainPort(low), if rankOf(high) - rankOf(low) == 1 then chainPort(high) else PortAnchor.GvPort.center)
          // An edge without ports compares the ports of the main edge. The
          // main edge has no BWDEDGE flag (setflags does not see it), so its
          // ports stay in its own direction.
          if t.defined || h.defined then (t, h) else (portAt(main, e.tail), portAt(main, e.head))
        val ports = cls.iterator.map(d => d -> cmpPorts(d)).toMap
        def cmp(a: Int, b: Int): Int =
          val c = PortAnchor.portcmp(ports(a)._1, ports(b)._1)
          if c != 0 then c else PortAnchor.portcmp(ports(a)._2, ports(b)._2)
        // Equal ports keep the main edge first, then AGSEQ.
        edgeSort(cls, cmp).foldLeft(Vector.empty[Vector[Int]]) { (gs, d) =>
          gs.lastOption match
            case Some(g0) if cmp(g0.head, d) == 0 => gs.init :+ (g0 :+ d)
            case _                                => gs :+ Vector(d)
        }

    /** One route of the dot_splines_ loop: the main edge (its chain gives the
      * path), and the group (the first edge gives the ports, then the edges
      * that get a copy). `mids` is the virtual nodes on the path. A flat edge
      * is alone here: the flat groups below route all the edges of one pair
      * together, and "edges with labels aren't multi-edges" (make_flat_edge).
      * 191's two ProgramPredictorsGiven→PredictorView edges are that case. */
    final case class Job(main: Int, group: Vector[Int], mids: Vector[String], piece: Option[Piece])
    def bundleOf(main: Int): Vector[Int] =
      main +: res.mergedInto.indices.filter(d => d != main && bundleRep(d) == main).toVector
    // A class2-merged edge has no chain, so only the main edges sort here.
    val dedgeJobs = flatDedges.indices.toVector
      .filter(d => bundleRep(d) == d || isFlatE(flatDedges(d)))
      .sortBy { d =>
        val e  = flatDedges(d)
        val rt = rankOf.getOrElse(e.tail, 0); val rh = rankOf.getOrElse(e.head, 0)
        val typeKey = if rt == rh then -2 else -1 // descending type via negation
        val dx = math.abs(allX.get(e.tail).fold(0.0)(_.value) - allX.get(e.head).fold(0.0)(_.value))
        (typeKey, math.abs(rt - rh), dx, d)
      }
    val (flatJobs, regularJobs) = dedgeJobs.partition(d => isFlatE(flatDedges(d)))
    val jobs: Vector[Job] =
      flatJobs.map(d => Job(d, Vector(d), Vector.empty, None)) ++ (concF match
        case Some(fast) => concJobs(fast)
        case None =>
          regularJobs.flatMap { d =>
            val (low, high) = workingEnds(flatDedges(d))
            // virtual chain ids of the main edge (Order's Virtual scheme)
            val mids = (rankOf(low) + 1 until rankOf(high)).map(r => LayoutNode.Virtual(d, r).name).toVector
            regularGroups(bundleOf(d)).map(Job(d, _, mids, None))
          })
    jobs.foreach { case Job(main, group, mids, piece) =>
      val i       = group.head
      val e       = flatDedges(i)
      val origIdx = dedgeOrigIdx(i)
      val rt = rankOf(e.tail)
      val rh = rankOf(e.head)
      if rt != rh then
        val lo = piece.fold(math.min(rt, rh))(p => rankOf(p.path.head))
        val hi = piece.fold(math.max(rt, rh))(p => rankOf(p.path.last))
        val tM = piece.exists(_.tMerge); val hM = piece.exists(_.hMerge)
        if mids.forall(m => rankOf.contains(m) && allX.contains(m)) then
          // path nodes top→bottom (rank lo .. hi)
          val low  = if rt < rh then e.tail else e.head
          val high = if rt < rh then e.head else e.tail
          val pathTopDown: Vector[String] = piece.fold((low +: mids) :+ high)(_.path)
          val ownPath = pathTopDown.toSet
          val tn0   = pathTopDown.head
          val hn0   = pathTopDown.last

          // Working-orientation ports (make_regular_edge MAKEFWDEDGE /
          // fwdedgea, dotsplines.c:1789: a BWDEDGE's working tail takes the
          // original HEAD's port).
          val (wtPort, whPort) =
            if rt < rh then (e.tailPort, e.headPort) else (e.headPort, e.tailPort)
          // HTML cell ports route through the SAME unified gv channel as
          // records (poly_port html branch → compassPort → endPort); the
          // legacy adjacent-rank port channel is retired.
          val tEnd: Option[End] = None
          val hEnd: Option[End] = None
          val portRoute = mids.isEmpty && (tEnd.isDefined || hEnd.isDefined)

          // A group without the chain starts with an original edge. Over more
          // than one rank `hackflag` is then true (dotsplines.c:1784).
          val hack = i != main && mids.nonEmpty

          /** The end of make_regular_edge: clip_and_install for each edge of
            * the group. `routed` is the route of the first edge, a channel
            * route or a line of makeLineEdge, and `hn` is the node where it
            * ends. `tCleared` and `hCleared` say that beginpath or endpath
            * cleared the clip flag of that edge. */
          def installGroup(routed: Vector[XY], hn: String, tCleared: Boolean, hCleared: Boolean): Unit =
            // gv clips in the WORKING (top-down) parameterization and only
            // swap_spline's at install — clipInstall(reversedWork) does both.
            /** clip_and_install walks ED_to_orig, so the clip flag and the
              * box come from the port of the edge ITSELF (`portAt`): false for
              * a compass port, true without a port. An edge without ports can
              * be in the group of an edge with ports (441), and only its own
              * copy is clipped. The flag is the one of the initial resolution:
              * a centre-resolved record port still clips, against its FIELD
              * box (port.bp).
              *
              * Only the FIRST edge of the group (`isRep`) went through
              * beginpath/endpath — and their side branches clear
              * `clip` by walking `ED_to_orig` and writing to that edge
              * (splines.c:489/691). With `hackflag`, a forward edge gives
              * endpath a copy with edge_type NORMAL, so its head port does not
              * change. A later edge of the group takes a copy of the route, so
              * nothing ever cleared ITS port: `clip_and_install` reads the
              * member's own `ED_head_port(orig).clip`, still true, and the copy
              * is clipped against the port box where the rep's is not. 192's
              * two `start_worker_if_fits -> worker_table:build_inference`
              * declarations end 0.27pt apart for exactly this reason. */
            def install(d: Int, pts: Vector[XY], isRep: Boolean): Unit =
              val oIx = dedgeOrigIdx(d)
              val me  = g.edges(oIx)
              // A piece is the first edge of its group. A copy for a merged edge
              // has the two real ends of that edge, also when the piece has not.
              val isPiece       = isRep && piece.isDefined
              val (mT, mH)      = (isPiece && tM, isPiece && splineMerge(hn))
              val (wLow, wHigh) = if isPiece then (tn0, hn) else workingEnds(me)
              val turned        = rankOf(me.tail) > rankOf(me.head)
              val tp  = portAt(d, wLow)
              // clip_and_install (splines.c:262) compares the tail of the piece
              // with the tail of the edge. A piece that starts at a merge vnode
              // looks turned, so its head end reads the tail port of the edge.
              // The flag that endpath cleared is the one of the head port (546).
              val hp  = portAt(d, if mT then me.tail else wHigh)
              // a merge vnode end has no shape (no clip) and no arrow
              val sp = clipInstall(g, pts, me, byId, centerOf,
                tailClip = tp.clip && !(isRep && tCleared) && !mT,
                headClip = hp.clip && !(isRep && hCleared && !mT && !(hack && rt < rh)) && !mH,
                // A member of the bundle is reversed when its own ranks are:
                // the back edge of a 2-cycle that class2 merged into the
                // chain of its opposite edge (MAKEFWDEDGE in
                // make_regular_edge) runs against the route.
                // The line of a piece can end at the tail of a forward edge.
                reversedWork = turned || wHigh == me.tail, swapEnds = Some(turned),
                tailBp = if tp.defined then tp.bp else None,
                headBp = if hp.defined then hp.bp else None,
                startMerge = mT, endMerge = mH, oppE = Concentrate.opposite(g, oIx))
              if concF.isDefined then concBeziers.getOrElseUpdate(oIx, mutable.ArrayBuffer.empty) += sp
              else out(oIx) = sp
            if group.length <= 1 then install(i, routed, isRep = true)
            else
              // multi-edge install (dotsplines.c:1948): interior points of
              // the shared route shift by −Multisep·(cnt−1)/2, then
              // +Multisep per member copy — members in group order (see
              // regularGroups), each clipped with its own attrs.
              val base =
                (if routed.length >= 4 then routed
                 else
                   val s = routed.head; val t = routed.last
                   Vector(s, XY(s.x + (t.x - s.x) / 3, s.y + (t.y - s.y) / 3),
                          XY(s.x + 2 * (t.x - s.x) / 3, s.y + 2 * (t.y - s.y) / 3), t)
                ).toArray
              val dxm = NodeSep * (group.length - 1) / 2.0
              var k = 1
              while k < base.length - 1 do { base(k) = XY(base(k).x - dxm, base(k).y); k += 1 }
              group.zipWithIndex.foreach { (dj, mi) =>
                if mi > 0 then
                  var q = 1
                  while q < base.length - 1 do { base(q) = XY(base(q).x + NodeSep, base(q).y); q += 1 }
                install(dj, base.toVector, isRep = mi == 0)
              }

          if portRoute then
            // ── port box channel: [tail band(s)] [rank gap] [head band] ──────
            // An against-grain TOP-side tail port expands into 3 boxes that loop
            // up out of the node and down its side.
            val tBoxes =
              if tEnd.exists(_.top) then topBoxes(tn0, tEnd.get.portY, tEnd.get.goLeft, ownPath)
              else Vector(tEnd.map(_.box).getOrElse(maximalBbox(tn0, ownPath)))
            val hBox  = hEnd.map(_.box).getOrElse(maximalBbox(hn0, ownPath))
            val boxes = mutable.ArrayBuffer.from(tBoxes)
            boxes += rankBox(rankOf(tn0), rankOf(hn0))
            boxes += hBox
            val start = tEnd.map(_.p).getOrElse(XY(cx(tn0), cy(tn0) - 1.0))
            val end   = hEnd.map(_.p).getOrElse(XY(cx(hn0), cy(hn0) + 1.0))
            val ev0   =
              if tEnd.exists(_.constrained) then
                val th = tEnd.get.theta; XY(math.cos(th), math.sin(th))
              else XY(0, 0)
            val ev1 =
              if hEnd.exists(_.constrained) then
                val th = hEnd.get.theta; XY(-math.cos(th), -math.sin(th))
              else XY(0, 0)
            adjustRegularPath(boxes)
            val st = Array(start.x, start.y); val en = Array(end.x, end.y)
            routeBoxes(boxes, st, en, ev0, ev1).foreach(ctrl0 => out(origIdx) = clipInstall(
              g, ctrl0, e, byId, centerOf,
              tailClip = tEnd.forall(_.clip), headClip = hEnd.forall(_.clip),
              reversedWork = rt > rh
            ))
          else if lineMode && math.abs(rt - rh) > 1 && !(math.abs(rt - rh) == 2 && Rank.hasEdgeLabel(g)) then
            // makeLineEdge (dotsplines.c:1700): a line-mode edge spanning >1
            // rank bypasses routing — a straight centre(+static port) line
            // [startp, startp, endp, endp], then the normal clip+install. A
            // label adds a corner (lineAround).
            // `e` is the original edge of the first edge of the group, so the
            // line starts and ends at the ports of that edge. A piece of a
            // merged edge gets the full line too. The line goes from the tail
            // of `e` only when the piece starts there. Else it goes from the
            // head of `e` to its tail, also for a forward edge (561).
            val (from, to) = if tn0 == e.tail then (e.tail, e.head) else (e.head, e.tail)
            val tp = portAt(i, from)
            val hp = portAt(i, to)
            val startp = XY(cx(from) + tp.px, cy(from) + tp.py)
            val endp   = XY(cx(to) + hp.px, cy(to) + hp.py)
            val line   = lineLabel(i).fold(Vector(startp, startp, endp, endp))(lineAround(startp, endp, _))
            installGroup(line, to, tCleared = false, hCleared = false)
          else
            // ── unified make_regular_edge channel (dotsplines.c:1820) ─────
            // Ported or portless, adjacent or chained. Both ends resolve their
            // dyna port against the ADJACENT NODE ON THE CHAIN, not the far
            // real endpoint: `closestSide` is handed `agtail(e)`/`aghead(e)` of
            // the segment beginpath/endpath is given, and dot_splines_ hands
            // make_regular_edge the chain's FIRST SEGMENT — so `hackflag`
            // (|Δrank| > 1 on edges[ind]) is false and the walk down
            // `ND_out(hn).list[0]` leaves `e` at the LAST segment. gv's own
            // probe on 192: every `endpath` into a table node reports
            // `tailtype=VIRTUAL`, one rank above, never the real tail.
            // Comparing against the real tail picks the wrong side whenever the
            // chain has drifted past the node's centre — 27 of 192's edges
            // entered `db_table`/`ws_table`/… from the left where gv enters
            // from the right. HTML cell ports resolve exactly like record ports
            // (poly_port html branch → compassPort inside endPort).
            val tOther = mids.headOption.map(m => XY(cx(m), cy(m))).getOrElse(XY(cx(hn0), cy(hn0)))
            // With `hackflag`, endpath gets a copy of the original edge
            // (fwdedgeb, dotsplines.c:1787): its tail is the far node.
            val hOther = mids.lastOption.filter(_ => !hack).map(m => XY(cx(m), cy(m))).getOrElse(XY(cx(tn0), cy(tn0)))
            // A dot_sameports port replaces the port of that end. The first
            // edge of the group is the chain or an original edge. The clip
            // flag always comes from the original edge (installGroup).
            def samePort(id: String, fe: Piece => Concentrate.FE): Option[PortAnchor.GvPort] =
              if i != main then samePorts.get((origIdx, id))
              else piece.fold(chainPorts.get((main, id)))(p => mergedPorts.get((fe(p), id)))
            val tGp = samePort(tn0, _.first).getOrElse(endPort(tn0, wtPort, tOther))
            val hGp = samePort(hn0, _.last).getOrElse(endPort(hn0, whPort, hOther))

            // gv's maximal_bbox (ie, oe) threading: tail (NULL, first seg),
            // chain vnode (in seg, out seg), head (last seg, NULL).
            def segAt(i: Int): (String, String) = (pathTopDown(i), pathTopDown(i + 1))
            val nbT = maximalBboxGv(tn0, None, Some(segAt(0)))
            val (start, thT0, tB0, tCleared) = beginPathR(tn0, tGp, nbT)
            // beginpath with merge: P->start.theta = conc_slope, constrained
            val thT = if tM then Some(concSlope(tn0)) else thT0
            // makeregularend BOTTOM: nb's x-range from the rank bottom up to
            // the last tail box (degenerate — dropped — in the portless case
            // where maximal_bbox already reaches the rank bottom).
            val fillT  = Box(nbT.llx, cy(tn0) - ht1(lo), nbT.urx, tB0.last.lly)
            val tBoxes = if fillT.llx < fillT.urx && fillT.lly < fillT.ury then tB0 :+ fillT else tB0

            // ── chain driver with smode straight-splits (dotsplines.c:1836) ─
            // straight_len ≥ (EDGE_LABEL ? 4+1 : 2+1) x-aligned vnodes splits
            // the route: route to a vnode two past detection (endpath default
            // + θ=π/2 constrained), emit the straight stretch as DUPLICATED
            // last points (straight_path), resume from the stretch end
            // (beginpath default + θ=−π/2 constrained). Each segment routes,
            // limit-boxes and recover_slacks separately; the concatenated
            // point list installs once.
            val threshold = if Rank.hasEdgeLabel(g) then 4 + 1 else 2 + 1
            def straightLen(v0: String): Int =
              var cnt = 0; var v = v0; var go = true
              while go do
                val w = chainNextOf(v)
                if !isV(w) || outSize(w) != 1 || inSize(w) != 1 || cx(w) != cx(v0) then go = false
                else { cnt += 1; v = w }
              cnt

            val pointfs  = mutable.ArrayBuffer.empty[XY]
            var curTend  = tBoxes
            var curStart = start
            var curEv0   = thT.map(t => XY(math.cos(t), math.sin(t))).getOrElse(XY(0, 0))
            var segStart = 0 // pathTopDown idx of the current segment-run tail
            val boxesBuf = mutable.ArrayBuffer.empty[Box]
            var tnI = 0; var hnI = 1
            var smode = false; var si = -1; var sl = 0

            /** Routes one segment and adds its points to `pointfs`. False when
              * Pshortestpath fails. gv then returns from make_regular_edge: it
              * routes no more segments and draws no edge of the group. */
            def routeSeg(hend: Vector[Box], endPt: XY, ev1: XY): Boolean =
              val boxes = mutable.ArrayBuffer.empty[Box]
              def addBox(b: Box): Unit = if b.llx < b.urx && b.lly < b.ury then boxes += b
              curTend.foreach(addBox)
              val fb = boxes.length + 1
              val lb = fb + boxesBuf.length - 3
              boxesBuf.foreach(addBox)
              hend.reverse.foreach(addBox)
              adjustRegularPath(boxes, fb, lb)
              val st = Array(curStart.x, curStart.y)
              val en = Array(endPt.x, endPt.y)
              val route = routeBoxes(boxes, st, en, curEv0, ev1)
              route.foreach { seg =>
                // EDGETYPE_LINE straighten (dotsplines.c:1865/1915): a routed
                // polyline chunk longer than 4 points collapses to
                // [p0, p0, pN, pN]; limitBoxes still sees the PRE-straighten
                // route (routepolylines limits internally before the caller
                // straightens).
                if lineMode && seg.length > 4 then
                  pointfs += seg.head; pointfs += seg.head
                  pointfs += seg.last; pointfs += seg.last
                else pointfs ++= seg
                limitBoxes(boxes, seg)
                recoverSlack(pathTopDown.slice(segStart + 1, pathTopDown.length - 1).toVector, boxes, origIdx)
              }
              route.isDefined

            var drawn = true // false after a segment without a route
            while drawn && hnI < pathTopDown.length - 1 do // hn is a chain vnode
              val tn = pathTopDown(tnI); val hn = pathTopDown(hnI)
              boxesBuf += rankBox(rankOf(tn), rankOf(hn))
              if !smode && { sl = straightLen(hn); sl >= threshold } then
                smode = true; si = 1; sl -= 2
              if !smode || si > 0 then
                si -= 1
                boxesBuf += maximalBboxGv(hn, Some(segAt(hnI - 1)), Some(segAt(hnI)))
                tnI = hnI; hnI += 1
              else
                // split at hn: endpath default (portless vnode) + TOP fill
                val nbS   = maximalBboxGv(hn, Some(segAt(hnI - 1)), Some(segAt(hnI)))
                val hb0   = Box(nbS.llx, cy(hn), nbS.urx, nbS.ury) // LL.y = end.y
                val fillS = Box(nbS.llx, hb0.ury, nbS.urx, cy(hn) + ht2(rankOf(hn)))
                val hend  = if fillS.llx < fillS.urx && fillS.lly < fillS.ury then Vector(hb0, fillS) else Vector(hb0)
                drawn = routeSeg(hend, XY(cx(hn), cy(hn) + 1.0), XY(0, -1)) // P.end θ=π/2 constrained
                if drawn then
                  // straight_path: skip sl segments; duplicate the last point ×2
                  val lastPt = pointfs.last
                  pointfs += lastPt; pointfs += lastPt
                  tnI = hnI + sl; hnI = tnI + 1; segStart = tnI
                  boxesBuf.clear()
                  val tnN  = pathTopDown(tnI)
                  val nbT2 = maximalBboxGv(tnN, Some(segAt(tnI - 1)), Some(segAt(tnI)))
                  curTend  = Vector(Box(nbT2.llx, nbT2.lly, nbT2.urx, cy(tnN))) // UR.y = start.y
                  curStart = XY(cx(tnN), cy(tnN) - 1.0)
                  curEv0   = XY(0, -1) // P.start θ=−π/2 constrained
                  smode = false

            // final segment into the real head
            boxesBuf += rankBox(rankOf(pathTopDown(tnI)), rankOf(hn0))
            val nbH = maximalBboxGv(hn0, Some(segAt(pathTopDown.length - 2)), None)
            val (end, thH0, hB0, hCleared) = endPathR(hn0, hGp, nbH)
            // endpath with merge: P->end.theta = conc_slope + pi, constrained
            val thH = if hM then Some(concSlope(hn0) + math.Pi) else thH0
            val fillH  = Box(nbH.llx, hB0.last.ury, nbH.urx, cy(hn0) + ht2(hi)) // makeregularend TOP
            val hBoxes = if fillH.llx < fillH.urx && fillH.lly < fillH.ury then hB0 :+ fillH else hB0
            val ev1    = thH.map(t => XY(-math.cos(t), -math.sin(t))).getOrElse(XY(0, 0))
            if drawn && routeSeg(hBoxes, end, ev1) then installGroup(pointfs.toVector, hn0, tCleared, hCleared)
      else
        // ── flat edge (rt == rh): same-rank edge (rank=same / minlen=0) ─────
        // make_flat_edge gets a group of edges of one pair. Adjacent nodes
        // without ports: makeSimpleFlat (no labels) or makeSimpleFlatLabels.
        // Non-adjacent nodes: a route above or below the rank for each
        // unlabelled edge (makeFlatRoute), or make_flat_labeled_edge for a
        // labelled edge. Adjacent nodes with ports: the auxiliary graph
        // (makeFlatAdjPorts).
        val row      = orderByRank.getOrElse(rt, Vector.empty)
        // checkFlatAdjacent (flat.c:209): the endpoints count as ADJACENT
        // when every node strictly between them in the rank order is a
        // plain (unlabeled) VIRTUAL — chain vnodes don't block the straight
        // rank-level route (sdh's trail edges span 3-4 chain vnodes); a
        // NORMAL node or a label vnode does.
        val adjacent  = flatAdjacent(row, e.tail, e.head)
        val ports     = hasPorts(e)
        val labelled  = hasLabel(e)
        val pair      = pairOf(i)
        val pairPorts = pair.exists(portsDefined)
        // make_flat_edge forward-normalizes by within-rank ORDER (the
        // swap_ends_p tie-break for equal ranks): the WORKING direction is
        // left→right; the clip runs in it and swap_spline restores the
        // declared direction at install. bezier_clip is not direction-
        // symmetric, so clipping tail→head put the two cuts on the wrong
        // ends (logo's b->h was off ±0.14pt, mirrored).
        val (ln, rn) =
          if row.indexOf(e.tail) < row.indexOf(e.head) then (e.tail, e.head) else (e.head, e.tail)
        val member = res.mergedInto.lift(i).exists(_ != i)
        if flatDone(i) then () // its group routed it
        else if adjacent && !pairPorts && !isRecordShape(ln) && !isRecordShape(rn) then
          // make_flat_adj_edges: "all flat adjacent edges at once" — every
          // edge of the main edge (see flatGroupKey) is one group.
          flatDone ++= pair
          if pair.exists(k => hasLabel(flatDedges(k))) then makeSimpleFlatLabels(ln, rn, pair)
          else makeSimpleFlat(ln, rn, pair)
        else if adjacent && !isRecordShape(ln) && !isRecordShape(rn) then
          // make_flat_adj_edges with ports: gv routes the group in an
          // auxiliary graph. This test comes before all other flat tests
          // (make_flat_edge), also before the bottom-port test.
          flatDone ++= pair
          makeFlatAdjPorts(ln, rn, pair)
        else if !adjacent && !labelled then
          // make_flat_edge: the edges skip one node or more of the rank, so
          // they cannot run straight. EDGETYPE_LINE makes a straight spindle
          // (makeSimpleFlat, dotsplines.c:1599). This test comes before the
          // test for a bottom port.
          val group = flatGroup(i, ln, rn, pair)
          flatDone ++= group
          if lineMode then makeSimpleFlat(ln, rn, group) else makeFlatRoute(ln, rn, group, rt)
        else if member && !labelled then
          () // the post-pass gives it the spline of its rep (no corpus)
        else if adjacent && !ports then
          // A record end with a ported sibling. gv routes nothing for the
          // group. The port does not copy this, so the edge routes alone.
          if labelled then makeSimpleFlatLabels(ln, rn, Vector(i))
          else makeSimpleFlat(ln, rn, Vector(i))
        else if labelled then
          // ── labelled non-adjacent flat edge (make_flat_labeled_edge) ──────
          // The label already has a node: `flat_node` seated a vnode for it in
          // the rank above, and the x-solve placed it. gv puts the label right
          // there (`ED_label(e)->pos = ND_coord(ln)`) and threads the edge
          // UNDER it — the channel is the tail end box, a box up to the label
          // box's lower-left, a box spanning the label's own band, a box down
          // the far side, then the head end box.
          //
          // `ln` is reached by chasing `ED_to_virt`, which for merged parallel
          // flat edges lands on the REP's vnode — so both of 191's
          // ProgramPredictorsGiven→PredictorView edges label the same vnode and
          // share an `lp`, even though each got its own slot.
          val lnIdx  = flatLabelRep(i)
          val lnNode = LayoutNode.FlatLabel(lnIdx)
          val lnName = lnNode.name
          if rankOf.contains(lnName) && lineMode then
            // make_flat_labeled_edge for EDGETYPE_LINE (dotsplines.c:1400): two
            // lines with a corner at the bottom of the label. beginpath and
            // endpath do not run: a port keeps its point and its clip flag.
            labelPos(origIdx) = XY(cx(lnName), cy(lnName))
            val (tp, hp) = (portAt(i, ln), portAt(i, rn))
            // gv reads dimen.y also when rankdir turns the drawing.
            val (_, labelHeight) = Coord.edgeLabelDim(flatDedges(i), g)
            val corner = XY(cx(lnName), cy(lnName) - labelHeight / 2.0)
            val line   = cornerLine(XY(cx(ln) + tp.px, cy(ln) + tp.py), corner, XY(cx(rn) + hp.px, cy(rn) + hp.py))
            out(origIdx) = clipInstall(g, line, e, byId, centerOf,
              tailClip = tp.clip, headClip = hp.clip,
              reversedWork = e.tail != ln,
              tailBp = if tp.defined then tp.bp else None,
              headBp = if hp.defined then hp.bp else None)
          else if rankOf.contains(lnName) then
            val (tn, hn) = if cx(e.tail) <= cx(e.head) then (e.tail, e.head) else (e.head, e.tail)
            // ports follow the WORKING orientation (MAKEFWDEDGE)
            val (tPort, hPort) =
              if tn == e.tail then (e.tailPort, e.headPort) else (e.headPort, e.tailPort)
            val tGp = samePorts.getOrElse((origIdx, tn), endPort(tn, tPort, XY(cx(hn), cy(hn))))
            val hGp = samePorts.getOrElse((origIdx, hn), endPort(hn, hPort, XY(cx(tn), cy(tn))))
            val flatOe = Some((tn, hn))
            val (tStart, tBoxes) = flatEnd(tn, tGp, FlatVia.Above, None, flatOe)
            val (hEnd,   hBoxes) = flatEnd(hn, hGp, FlatVia.Above, Some(tStart), flatOe)
            val lx = cx(lnName); val ly = cy(lnName)
            val (lhw, lht) = Coord.flatLabelDim(flatDedges(lnIdx), g) // ND_lw=ND_rw, ND_ht
            labelPos(origIdx) = XY(lx, ly)
            val lbLLx = lx - lhw
            val lbURx = lx + lhw
            val lbURy = ly + lht / 2.0
            // ydelta = (ln.y − ht1(rank) − tn.y + ht2(rank)) / 6, floored at 5
            val ydelta = (ly - ht1(rt) - cy(tn) + ht2(rt)) / 6.0
            val lbLLy  = lbURy - math.max(5.0, ydelta)
            // the channel is anchored on the LAST box of each end (the one
            // makeregularend left at the rank top), and the head boxes go in
            // REVERSED — gv walks `hend.boxes` from boxn-1 down to 0.
            val tLast = tBoxes.last
            val hLast = hBoxes.last
            val b0 = Box(tLast.llx, tLast.ury, lbLLx, lbLLy)
            val b1 = Box(tLast.llx, lbLLy,     hLast.urx, lbURy)
            val b2 = Box(lbURx,     hLast.ury, hLast.urx, lbLLy)
            // add_box (splines.c) adds a box only when LL < UR on both axes.
            // A tall label band on the rank (two cluster label bands, 270)
            // can put the label box's floor `lbLLy` below the top of the end
            // boxes. Then gv drops the inverted b0/b2, and checkpath joins
            // the end boxes to b1. Without this filter, checkpath sees the
            // inverted box and the edge becomes a straight line.
            val boxes = mutable.ArrayBuffer.empty[Box]
            (tBoxes ++ Vector(b0, b1, b2) ++ hBoxes.reverse).foreach { b =>
              if b.llx < b.urx && b.lly < b.ury then boxes += b
            }
            val st = Array(tStart.x, tStart.y)
            val en = Array(hEnd.x, hEnd.y)
            // `P->start.theta`/`constrained` are set from the port BEFORE
            // beginpath branches on edge type, so a flat edge's ported end
            // carries the same constrained tangent a regular one does.
            val fev0 = if tGp.constrained then XY(math.cos(tGp.theta), math.sin(tGp.theta)) else XY(0, 0)
            val fev1 = if hGp.constrained then XY(-math.cos(hGp.theta), -math.sin(hGp.theta)) else XY(0, 0)
            routeBoxes(boxes, st, en, fev0, fev1, polyline = polylineMode).foreach { ctrl =>
              // beginpath/endpath's FLATEDGE side branch clears the ORIGINAL
              // port's clip flag ("if (n == aghead(orig)) ED_head_port(orig).clip
              // = false") — a ported flat end stops at the port point instead of
              // being cut back to the node boundary.
              out(origIdx) = clipInstall(g, ctrl, e, byId, centerOf,
                tailClip = tGp.side == 0 && tGp.clip,
                headClip = hGp.side == 0 && hGp.clip,
                reversedWork = e.tail != tn)
            }
        // else: an unlabelled edge with a port between adjacent nodes with a
        // record end. gv routes nothing for it (PORT.md §0).
    }

    // edge_normalize (dotsplines.c:177): swap_spline reverses the bezier
    // list of a back edge (clipInstall already reversed each bezier).
    concBeziers.foreach { (oi, bzs) =>
      val ge = g.edges(oi)
      val l  = if rankOf.getOrElse(ge.head, 0) < rankOf.getOrElse(ge.tail, 0) then bzs.reverse else bzs
      out(oi) = l.head.copy(rest = l.tail.toVector)
    }
    // ── self-edges (makeSelfEdge) ─────────────────────────────────────────
    // Self-loops don't rank (excluded above & in acyclic); route them here
    // keyed by their g.edges index. [[SelfArrow]] gives the groups and the
    // points. `sizey` mirrors the rank-position rule at the dotsplines.c call
    // site.
    val minRank = if ranksSorted.isEmpty then 0 else ranksSorted.head
    val maxRank = if ranksSorted.isEmpty then 0 else ranksSorted.last
    selfGroups.foreach { case SelfArrow.Group(main, group) =>
      val nid = g.edges(main).tail
      val r   = rankOf(nid)
      val sizeyCs =
        if r == maxRank then
          // C tests `r > 0`: the rank -1 of a flat edge label does not count.
          if r > 0 then yOf(r - 1).value - yOf(r).value else 2.0 * halfH(nid)
        else if r == minRank then yOf(r).value - yOf(r + 1).value
        else math.min(yOf(r - 1).value - yOf(r).value, yOf(r).value - yOf(r + 1).value)
      val node   = SelfArrow.Node(XY(cx(nid), cy(nid)), lw(nid), rw(nid), halfH(nid))
      val labels = group.map(a => Option.when(hasLabel(g.edges(a.edge))) {
        val (w, h) = Coord.edgeLabelDim(g.edges(a.edge), g)
        if flip then SelfArrow.LabelSize(h, w) else SelfArrow.LabelSize(w, h)
      })
      // dotsplines.c:421: sizex = sd.Multisep, sizey = half of the space
      val loops = SelfArrow.route(node, group.head.ports, labels, NodeSep, sizeyCs / 2.0)
      group.zip(loops).foreach { (a, loop) =>
        loop.label.foreach(labelPos(a.edge) = _)
        // clip_and_install reads `clip` and `bp` from the ports of the edge
        // itself. A cell port clips against the box of its cell.
        out(a.edge) = clipInstall(g, loop.points, g.edges(a.edge), byId, centerOf,
          tailClip = a.ports.tail.clip, headClip = a.ports.head.clip,
          tailBp = a.ports.tail.bp, headBp = a.ports.head.bp)
      }
    }
    // any merged-away member not installed by the regular Multisep loop
    // (flat/HTML classes — no corpus) inherits its rep's spline verbatim.
    res.mergedInto.indices.foreach { d =>
      val r = bundleRep(d)
      if r != d && !isLabelledFlat(flatDedges(d)) then
        val mo = dedgeOrigIdx(d)
        if !out.contains(mo) then out.get(dedgeOrigIdx(r)).foreach(sp => out(mo) = sp)
    }
    // place_vnlabel post-pass (dotsplines.c:437): AFTER all edges route,
    // every regular-edge label vnode gets lp = (vn.x + width/2, vn.y) from
    // its FINAL (possibly recover_slack-snapped) coordinate — including
    // label vnodes inside straight (smode) sections that no per-segment
    // snap visited (psg's 8-rank state0→state2). Snapped entries already
    // hold exactly this value, so only missing ones are filled.
    // gv iterates GD_nlist, so only vnodes that actually EXIST in the
    // placed graph are visited — labelW is a per-edge table and can name
    // vnodes that were never created (merged/degenerate chains); an
    // unguarded cx() lookup throws (viewer: "key not found: __v5_5").
    labelW.foreach { (vn, w) =>
      LayoutNode.fromName(vn) match
        case LayoutNode.Virtual(d, _) if allX.contains(vn) =>
          val orig = dedgeOrigIdx(d)
          if !labelPos.contains(orig) then labelPos(orig) = XY(cx(vn) + w / 2.0, cy(vn))
        case _ => ()
    }
    (out.toMap, labelPos.toMap, bbLabels.toSet)

  /** The C-frame y minus the port-frame y: Coord.yInfo bakes the
    * translate_drawing shift and a bottom root label pad into its rank y. */
  private[graphviz] def orthoFrameDy(g: RGraph): Double =
    val yi = Coord.yInfo(g)
    if yi.ranks.isEmpty then 0.0
    else
      val maxR = yi.ranks.values.max
      yi.rawYOf.getOrElse(maxR, 0.0) - yi.yOf(maxR).value

  /** `EDGETYPE_ORTHO` (utils.c edgeType): `splines` is "ortho", in any case. */
  def isOrtho(g: RGraph): Boolean =
    g.rootAttrs.get("splines").exists(_.equalsIgnoreCase("ortho"))

  /** orthoEdges (ortho.c:1236) and its clip_and_install calls. The nodes go
    * in agfstnode order and the edges in agfstnode/agfstout order. The
    * node box is ND_lw + ND_rw by ND_ht: resetRW gives back the rw without
    * the self-loop space. The port offset is ED_tail_port(e).p. */
  private def orthoSplines(
      g: RGraph, byId: Map[String, org.jpablo.graphexplorer.graphviz.model.RNode],
      centerOf: String => XY,
      endPorts: Int => (Option[PortAnchor.GvPort], Option[PortAnchor.GvPort])
  ): Map[Int, ESpline] =
    import org.jpablo.graphexplorer.graphviz.layout.ortho.{Ortho, PointF}
    val nodeIx = g.nodes.iterator.map(_.id).zipWithIndex.toMap
    // Coord.yInfo bakes the translate_drawing shift (and a bottom root label
    // pad) into the rank y. dot routes before that shift, and htrack rounds
    // its result, so the router gets the rank y of the C frame (rawYOf). The
    // clip runs in that frame too: arrowOrthoClip compares two y with `==`, and
    // the way to the node center and back rounds as in C only there (313j).
    // `dy` takes the clipped spline back to the frame of the port.
    val yi = Coord.yInfo(g)
    val rankOfN = yi.ranks
    def rawY(id: String, cy: Double): Double =
      rankOfN.get(id).flatMap(yi.rawYOf.get).getOrElse(cy)
    val dy = orthoFrameDy(g)
    def cCenterOf(id: String): XY =
      val c = centerOf(id)
      XY(c.x, rawY(id, c.y))
    def toPortFrame(p: XY): XY = XY(p.x, p.y - dy)
    val nodes = g.nodes.map { n =>
      val c  = cCenterOf(n.id)
      val sz = NodeSize.layoutSize(n, g)
      Ortho.Node(c.x, c.y, sz.map(_.widthPt.value).getOrElse(0.0), sz.map(_.heightPt.value).getOrElse(0.0))
    }
    // agfstout order (cgraph agedgeseqcmpf): the out-edges of each node by
    // the sequence of the head node, then by the edge sequence
    val byTail = g.edges.indices.groupBy(i => g.edges(i).tail)
    val order  = g.nodes.flatMap(n => byTail.getOrElse(n.id, Vector.empty)
      .sortBy(i => (nodeIx.getOrElse(g.edges(i).head, Int.MaxValue), i))).toVector
    def portP(p: Option[PortAnchor.GvPort]): PointF = p.fold(PointF(0, 0))(gp => PointF(gp.px, gp.py))
    val oedges = order.map { i =>
      val e        = g.edges(i)
      val (tp, hp) = endPorts(i)
      Ortho.Edge(nodeIx(e.tail), nodeIx(e.head), portP(tp), portP(hp))
    }
    val routes = Ortho.orthoEdges(nodes, oedges, NodeSize.mapBool(g.rootAttrs.get("concentrate")))
    val out = mutable.LinkedHashMap.empty[Int, ESpline]
    order.indices.foreach { k =>
      routes(k).foreach { pts =>
        val i  = order(k)
        val e  = g.edges(i)
        val (tp, hp) = endPorts(i)
        val sp = clipInstall(g, pts.map(p => XY(p.x, p.y)), e, byId, cCenterOf,
          tailClip = tp.forall(_.clip), headClip = hp.forall(_.clip),
          tailBp = tp.filter(_.defined).flatMap(_.bp),
          headBp = hp.filter(_.defined).flatMap(_.bp),
          ortho = true, oppE = Concentrate.opposite(g, i))
        out(i) = sp.copy(pts = sp.pts.map(toPortFrame), ep = sp.ep.map(toPortFrame), sp = sp.sp.map(toPortFrame))
      }
    }
    out.toMap

  // ── adjustregularpath: widen path boxes to ≥ MINW ─────────────────────────
  // Legacy simplified overlap-guarantee (the HTML port-route branch's
  // corpus-verified form — equivalent to the exact one on its box lists).
  private def adjustRegularPath(boxes: mutable.ArrayBuffer[Box]): Unit =
    var i = 0
    while i + 1 < boxes.length do
      val a = boxes(i); val b = boxes(i + 1)
      if a.urx - MINW < b.llx then b.llx = a.urx - MINW
      if a.llx + MINW > b.urx then b.urx = a.llx + MINW
      i += 1

  /** adjustregularpath (dotsplines.c:2040), exact: `fb`/`lb` bound the
    * interrank slice — boxes at EVEN offsets from `fb` (the vnode boxes) are
    * grown only when degenerate, odd offsets (rank boxes, including the
    * size_t-underflowing `fb-1` first one) are stretched to MINW; then the
    * pairwise ≥MINW-overlap pass adjusts the box gv's parity rules pick.
    *
    * C holds `lb` in a size_t. A chain of one box after an empty tail gives
    * lb = -1 here, and the largest size_t there: then each box is in range
    * for the second pass. The first pass tests `lb + 1`, which is 0 in both. */
  private def adjustRegularPath(boxes: mutable.ArrayBuffer[Box], fb: Int, lb: Int): Unit =
    var i = fb - 1
    while i < lb + 1 do
      if i >= 0 && i < boxes.length then
        val bp1 = boxes(i)
        // C `(i - fb) % 2` on size_t: i = fb-1 underflows to an ODD value.
        if i >= fb && (i - fb) % 2 == 0 then
          if bp1.llx >= bp1.urx then
            val x = (bp1.llx + bp1.urx) / 2
            bp1.llx = x - HALFMINW; bp1.urx = x + HALFMINW
        else
          if bp1.llx + MINW > bp1.urx then
            val x = (bp1.llx + bp1.urx) / 2
            bp1.llx = x - HALFMINW; bp1.urx = x + HALFMINW
      i += 1
    val last = if lb < 0 then Int.MaxValue else lb
    i = 0
    while i + 1 < boxes.length do
      val bp1 = boxes(i); val bp2 = boxes(i + 1)
      if i >= fb && i <= last && (i - fb) % 2 == 0 then
        if bp1.llx + MINW > bp2.urx then bp2.urx = bp1.llx + MINW
        if bp1.urx - MINW < bp2.llx then bp2.llx = bp1.urx - MINW
      else if i + 1 >= fb && i < last && (i + 1 - fb) % 2 == 0 then
        if bp1.llx + MINW > bp2.urx then bp1.llx = bp2.urx - MINW
        if bp1.urx - MINW < bp2.llx then bp1.urx = bp2.llx + MINW
      i += 1

  // ── checkpath: drop degenerate boxes, repair joins/overlaps, clamp ends ───
  private def checkpath(boxes0: mutable.ArrayBuffer[Box], st: Array[Double], en: Array[Double]): Boolean =
    val boxes = boxes0.filterNot(bx => math.abs(bx.lly - bx.ury) < 0.01 || math.abs(bx.llx - bx.urx) < 0.01)
    boxes0.clear(); boxes0 ++= boxes
    val n = boxes0.length
    if n == 0 then return true
    if boxes0(0).llx > boxes0(0).urx || boxes0(0).lly > boxes0(0).ury then return true
    var bi = 0
    while bi + 1 < n do
      val ba = boxes0(bi); val bb = boxes0(bi + 1)
      if bb.llx > bb.urx || bb.lly > bb.ury then return true
      var l = if ba.urx < bb.llx then 1 else 0
      var r = if ba.llx > bb.urx then 1 else 0
      var d = if ba.ury < bb.lly then 1 else 0
      var u = if ba.lly > bb.ury then 1 else 0
      val errs = l + r + d + u
      if errs > 0 then
        if l == 1 then { val xy = ba.urx; ba.urx = bb.llx; bb.llx = xy; l = 0 }
        else if r == 1 then { val xy = ba.llx; ba.llx = bb.urx; bb.urx = xy; r = 0 }
        else if d == 1 then { val xy = ba.ury; ba.ury = bb.lly; bb.lly = xy; d = 0 }
        else if u == 1 then { val xy = ba.lly; ba.lly = bb.ury; bb.ury = xy; u = 0 }
        var j = 0
        while j < errs - 1 do
          if l == 1 then { val xy = (ba.urx + bb.llx) / 2.0 + 0.5; ba.urx = xy; bb.llx = xy; l = 0 }
          else if r == 1 then { val xy = (ba.llx + bb.urx) / 2.0 + 0.5; ba.llx = xy; bb.urx = xy; r = 0 }
          else if d == 1 then { val xy = (ba.ury + bb.lly) / 2.0 + 0.5; ba.ury = xy; bb.lly = xy; d = 0 }
          else if u == 1 then { val xy = (ba.lly + bb.ury) / 2.0 + 0.5; ba.lly = xy; bb.ury = xy; u = 0 }
          j += 1
      val xo = overlap(ba.llx, ba.urx, bb.llx, bb.urx)
      val yo = overlap(ba.lly, ba.ury, bb.lly, bb.ury)
      if xo > 0 && yo > 0 then
        if xo < yo then
          if ba.urx - ba.llx > bb.urx - bb.llx then
            if ba.urx < bb.urx then ba.urx = bb.llx else ba.llx = bb.urx
          else if ba.urx < bb.urx then bb.llx = ba.urx
          else bb.urx = ba.llx
        else if ba.ury - ba.lly > bb.ury - bb.lly then
          if ba.ury < bb.ury then ba.ury = bb.lly else ba.lly = bb.ury
        else if ba.ury < bb.ury then bb.lly = ba.ury
        else bb.ury = ba.lly
      bi += 1
    val b0 = boxes0(0)
    if st(0) < b0.llx || st(0) > b0.urx || st(1) < b0.lly || st(1) > b0.ury then
      st(0) = math.min(math.max(st(0), b0.llx), b0.urx)
      st(1) = math.min(math.max(st(1), b0.lly), b0.ury)
    val bn = boxes0(n - 1)
    if en(0) < bn.llx || en(0) > bn.urx || en(1) < bn.lly || en(1) > bn.ury then
      en(0) = math.min(math.max(en(0), bn.llx), bn.urx)
      en(1) = math.min(math.max(en(1), bn.lly), bn.ury)
    false

  private def overlap(i0: Double, i1: Double, j0: Double, j1: Double): Double =
    if i1 <= j0 || i0 >= j1 then 0.0
    else if i0 <= j0 && i1 >= j1 then i1 - i0
    else if j0 <= i0 && j1 >= i1 then j1 - j0
    else if j0 <= i0 && i0 <= j1 then j1 - i0
    else i1 - j0

  /** The outline polygon of the box channel (`routesplines_`,
    * routespl.c:341). The walk accepts a path that goes up only, or up, to
    * the side and down. gv turns a path that starts downwards upside down for
    * the walk: a regular edge, or a flat edge below its rank. */
  private def buildPolygon(boxes: mutable.ArrayBuffer[Box]): Array[XY] =
    if boxes.length > 1 && boxes(0).lly > boxes(1).lly then
      outlineWalk(boxes.map(b => Box(b.llx, -b.ury, b.urx, -b.lly))).map(p => XY(p.x, -p.y))
    else outlineWalk(boxes)

  private def outlineWalk(boxes: mutable.ArrayBuffer[Box]): Array[XY] =
    val n   = boxes.length
    val pts = mutable.ArrayBuffer.empty[XY]
    def prevNext(bi: Int): (Int, Int) =
      val prev = if bi > 0 then (if boxes(bi).lly > boxes(bi - 1).lly then -1 else 1) else 0
      val next = if bi + 1 < n then (if boxes(bi + 1).lly > boxes(bi).lly then 1 else -1) else 0
      (prev, next)
    var bi = 0
    while bi < n do
      val (prev, next) = prevNext(bi)
      if prev != next then
        if next == -1 || prev == 1 then
          pts += XY(boxes(bi).llx, boxes(bi).ury); pts += XY(boxes(bi).llx, boxes(bi).lly)
        else
          pts += XY(boxes(bi).urx, boxes(bi).lly); pts += XY(boxes(bi).urx, boxes(bi).ury)
      else if prev == 0 then
        pts += XY(boxes(bi).llx, boxes(bi).ury); pts += XY(boxes(bi).llx, boxes(bi).lly)
      bi += 1
    bi = n - 1
    while bi >= 0 do
      val prev = if bi + 1 < n then (if boxes(bi).lly > boxes(bi + 1).lly then -1 else 1) else 0
      val next = if bi > 0 then (if boxes(bi - 1).lly > boxes(bi).lly then 1 else -1) else 0
      if prev != next then
        if next == -1 || prev == 1 then
          pts += XY(boxes(bi).llx, boxes(bi).ury); pts += XY(boxes(bi).llx, boxes(bi).lly)
        else
          pts += XY(boxes(bi).urx, boxes(bi).lly); pts += XY(boxes(bi).urx, boxes(bi).ury)
      else if prev == 0 then
        pts += XY(boxes(bi).urx, boxes(bi).lly); pts += XY(boxes(bi).urx, boxes(bi).ury)
      else
        pts += XY(boxes(bi).urx, boxes(bi).lly); pts += XY(boxes(bi).urx, boxes(bi).ury)
        pts += XY(boxes(bi).llx, boxes(bi).ury); pts += XY(boxes(bi).llx, boxes(bi).lly)
      bi -= 1
    pts.toArray

  // ───────────────────── Pshortestpath (pathplan/shortest.c) ─────────────────
  // The shortest path between two points in a simple polygon: an ear-clip
  // triangulation, the strip of triangles from the source to the target, and
  // a funnel over the strip. routeBoxes uses it for each channel of boxes.
  // simpleSplineRoute uses it for the 8-point polygons of
  // makeSimpleFlatLabels. The two end points are new links, also when they are
  // equal to a polygon vertex (tp and hp are vertices in simpleSplineRoute),
  // and the funnel compares links by identity, as the C compares pointers.

  /** `pointnlink_t`: a point and the link to the previous point of the
    * shortest path. `id` is the polygon index, or < 0 for an end point. */
  private final class PLink(val p: XY, val id: Int):
    var link: PLink = null // the C NULL ends the path
  /** `tedge_t`: a triangle side and the index of the triangle on the other
    * side of it (-1 for none). */
  private final class TEdge(val a: PLink, val b: PLink):
    var right: Int = -1
  private final class Tri(val e: Array[TEdge]):
    var mark: Int = 0

  private val IsCcw = 1
  private val IsCw  = 2
  private val IsOn  = 3

  /** `ccw` (triang.c): the turn of p1 → p2 → p3. */
  private def ccw(p1: XY, p2: XY, p3: XY): Int =
    val d = (p1.y - p2.y) * (p3.x - p2.x) - (p3.y - p2.y) * (p1.x - p2.x)
    if d > 0 then IsCw else if d < 0 then IsCcw else IsOn

  /** `between` (triang.c): is pc on the segment pa-pb? */
  private def between(pa: XY, pb: XY, pc: XY): Boolean =
    val bax = pb.x - pa.x; val bay = pb.y - pa.y
    val cax = pc.x - pa.x; val cay = pc.y - pa.y
    ccw(pa, pb, pc) == IsOn &&
      cax * bax + cay * bay >= 0 && cax * cax + cay * cay <= bax * bax + bay * bay

  /** `intersects` (triang.c): do the segments pa-pb and pc-pd touch? */
  private def intersects(pa: XY, pb: XY, pc: XY, pd: XY): Boolean =
    if ccw(pa, pb, pc) == IsOn || ccw(pa, pb, pd) == IsOn ||
       ccw(pc, pd, pa) == IsOn || ccw(pc, pd, pb) == IsOn then
      between(pa, pb, pc) || between(pa, pb, pd) || between(pc, pd, pa) || between(pc, pd, pb)
    else
      val c1 = ccw(pa, pb, pc) == IsCcw; val c2 = ccw(pa, pb, pd) == IsCcw
      val c3 = ccw(pc, pd, pa) == IsCcw; val c4 = ccw(pc, pd, pb) == IsCcw
      (c1 ^ c2) && (c3 ^ c4)

  /** `isdiagonal` (triang.c): is i-ip2 a diagonal of the polygon `pts`? */
  private def isDiagonal(i: Int, ip2: Int, pts: IndexedSeq[XY]): Boolean =
    val n   = pts.length
    val ip1 = (i + 1) % n
    val im1 = (i + n - 1) % n
    val res =
      if ccw(pts(im1), pts(i), pts(ip1)) == IsCcw then
        ccw(pts(i), pts(ip2), pts(im1)) == IsCcw && ccw(pts(ip2), pts(i), pts(ip1)) == IsCcw
      else ccw(pts(i), pts(ip2), pts(ip1)) == IsCw
    res && (0 until n).forall { j =>
      val jp1 = (j + 1) % n
      j == i || jp1 == i || j == ip2 || jp1 == ip2 ||
        !intersects(pts(i), pts(ip2), pts(j), pts(jp1))
    }

  /** `Pshortestpath` (shortest.c:83). None for the C's -1 (an end point in
    * no triangle). */
  private[layout] def pshortestpath(poly: Array[XY], s: XY, t: XY): Option[Vector[XY]] =
    val pn = poly.length
    def same(a: XY, b: XY): Boolean = a.x == b.x && a.y == b.y
    // make the polygon CCW, and skip a vertex equal to the one before it
    var minx  = Double.PositiveInfinity
    var minpi = -1
    var pi    = 0
    while pi < pn do
      if minx > poly(pi).x then { minx = poly(pi).x; minpi = pi }
      pi += 1
    val p2 = poly(minpi)
    val p1 = poly(if minpi == 0 then pn - 1 else minpi - 1)
    val p3 = poly(if minpi == pn - 1 then 0 else minpi + 1)
    val links = mutable.ArrayBuffer.empty[PLink]
    if (p1.x == p2.x && p2.x == p3.x && p3.y > p2.y) || ccw(p1, p2, p3) != IsCcw then
      pi = pn - 1
      while pi >= 0 do
        if !(pi < pn - 1 && same(poly(pi), poly(pi + 1))) then links += PLink(poly(pi), pi)
        pi -= 1
    else
      pi = 0
      while pi < pn do
        if !(pi > 0 && same(poly(pi), poly(pi - 1))) then links += PLink(poly(pi), pi)
        pi += 1

    // triangulate (shortest.c:313): clip the first ear, then recurse on the
    // rest. On failure the C prints an error and keeps the triangles so far.
    val tris = mutable.ArrayBuffer.empty[Tri]
    def loadTriangle(a: PLink, b: PLink, c: PLink): Unit =
      tris += Tri(Array(TEdge(a, b), TEdge(b, c), TEdge(c, a)))
    val work = links.clone()
    var go   = true
    while go do
      val count = work.length
      if count > 3 then
        val pts = work.map(_.p).toIndexedSeq
        var k = 0
        var found = false
        while !found && k < count do
          val k1 = (k + 1) % count
          val k2 = (k + 2) % count
          if isDiagonal(k, k2, pts) then
            loadTriangle(work(k), work(k1), work(k2))
            work.remove(k1)
            found = true
          k += 1
        if !found then go = false // "triangulation failed"
      else
        loadTriangle(work(0), work(1), work(2))
        go = false

    // connecttris: join the triangles that share a side
    var ti = 0
    while ti < tris.length do
      var tj = ti + 1
      while tj < tris.length do
        for ei <- 0 until 3; ej <- 0 until 3 do
          val x = tris(ti).e(ei); val y = tris(tj).e(ej)
          if (x.a eq y.a) && (x.b eq y.b) || (x.a eq y.b) && (x.b eq y.a) then
            x.right = tj; y.right = ti
        tj += 1
      ti += 1

    def pointInTri(k: Int, p: XY): Boolean =
      var sum = 0
      for ei <- 0 until 3 do
        if ccw(tris(k).e(ei).a.p, tris(k).e(ei).b.p, p) != IsCw then sum += 1
      sum == 3 || sum == 0
    val ftrii = tris.indices.find(pointInTri(_, s))
    val ltrii = tris.indices.find(pointInTri(_, t))
    if ftrii.isEmpty || ltrii.isEmpty then return None

    // marktripath (shortest.c): a depth-first walk from a to b. The triangles on
    // the path keep mark 1. It is a loop, because a route over many ranks has
    // many triangles.
    def markTriPath(a: Int, b: Int): Boolean =
      val path = mutable.Stack.empty[DfsFrame[Int, TEdge]]
      def enter(k: Int): Unit =
        if tris(k).mark == 0 then
          tris(k).mark = 1
          path.push(DfsFrame(k, tris(k).e))
      enter(a)
      while path.nonEmpty && path.top.node != b do
        val f = path.top
        if f.i < f.items.length then
          val r = f.items(f.i).right
          f.i += 1
          if r != -1 then enter(r)
        else
          tris(f.node).mark = 0
          path.pop()
      path.nonEmpty
    // "a straight line is better than failing", and one triangle is a line
    if !markTriPath(ftrii.get, ltrii.get) || ftrii.get == ltrii.get then
      return Some(Vector(s, t))

    // the funnel: a deque of links with an apex
    val epS = PLink(s, -1)
    val epT = PLink(t, -2)
    val dq  = new Array[PLink](pn * 2)
    var fp  = pn     // dq.fpnlpi
    var lp  = pn - 1 // dq.lpnlpi
    var apex = 0
    def add2dq(front: Boolean, q: PLink): Unit =
      if front then
        if lp >= fp then q.link = dq(fp)
        fp -= 1; dq(fp) = q
      else
        if lp >= fp then q.link = dq(lp)
        lp += 1; dq(lp) = q
    def findDqSplit(q: PLink): Int =
      var index = fp
      var res   = -1
      while res < 0 && index < apex do
        if ccw(dq(index + 1).p, dq(index).p, q.p) == IsCcw then res = index
        index += 1
      index = lp
      while res < 0 && index > apex do
        if ccw(dq(index - 1).p, dq(index).p, q.p) == IsCw then res = index
        index -= 1
      if res < 0 then apex else res
    def nextMarked(tr: Tri): Int =
      var ei = 0
      var r  = -1
      while r < 0 && ei < 3 do
        val x = tr.e(ei).right
        if x != -1 && tris(x).mark == 1 then r = x
        ei += 1
      r
    add2dq(front = true, epS)
    apex = fp
    var trii = ftrii.get
    while trii != -1 do
      val trip = tris(trii)
      trip.mark = 2
      // the left and right points of the side to the next triangle
      var ei = 0
      while ei < 3 && !(trip.e(ei).right != -1 && tris(trip.e(ei).right).mark == 1) do ei += 1
      val (lpl, rpl) =
        if ei == 3 then // the last triangle
          if ccw(t, dq(fp).p, dq(lp).p) == IsCcw then (dq(lp), epT) else (epT, dq(lp))
        else
          val opp = trip.e((ei + 1) % 3).b
          if ccw(trip.e(ei).a.p, opp.p, trip.e(ei).b.p) == IsCcw then (trip.e(ei).b, trip.e(ei).a)
          else (trip.e(ei).a, trip.e(ei).b)
      if trii == ftrii.get then
        add2dq(front = false, lpl)
        add2dq(front = true, rpl)
      else if !(dq(fp) eq rpl) && !(dq(lp) eq rpl) then
        // add the right point
        val si = findDqSplit(rpl)
        fp = si
        add2dq(front = true, rpl)
        if si > apex then apex = si
      else
        // add the left point
        val si = findDqSplit(lpl)
        lp = si
        add2dq(front = false, lpl)
        if si < apex then apex = si
      trii = nextMarked(trip)

    val path = mutable.ArrayBuffer.empty[XY]
    var q = epT
    while q ne null do
      path += q.p
      q = q.link
    Some(path.reverseIterator.toVector)

  // ───────────────────────── Proutespline (route.c) ────────────────────────
  private def proutespline(poly: Array[XY], pl: Vector[XY]): Vector[XY] =
    proutespline(poly, pl, XY(0, 0), XY(0, 0))

  /** `Proutespline` with constrained endpoint slopes (`evs`). routespl.c
    * passes `evs[0]=(cosθs,sinθs)`, `evs[1]=(-cosθe,-sinθe)` for constrained
    * ports; `Proutespline` then `normv`-normalises them. `(0,0)` ⇒ the
    * unconstrained least-squares fit (the portless path). */
  private def proutespline(poly: Array[XY], pl: Vector[XY], ev0: XY, ev1: XY): Vector[XY] =
    val edges = Array.tabulate(poly.length)(i => (poly(i), poly((i + 1) % poly.length)))
    val inps  = pl.toArray
    val ops   = mutable.ArrayBuffer.empty[XY]
    ops += inps(0)
    reallyRoute(edges, inps, 0, inps.length, normv(ev0), normv(ev1), ops)
    ops.toVector

  private def vsub(a: XY, b: XY)  = XY(a.x - b.x, a.y - b.y)
  private def vadd(a: XY, b: XY)  = XY(a.x + b.x, a.y + b.y)
  private def vscale(a: XY, c: Double) = XY(a.x * c, a.y * c)
  private def vdot(a: XY, b: XY)  = a.x * b.x + a.y * b.y
  private def vdist(a: XY, b: XY) = math.hypot(b.x - a.x, b.y - a.y)
  private def normv(v: XY): XY =
    val d = v.x * v.x + v.y * v.y
    if d > 1e-6 then { val s = math.sqrt(d); XY(v.x / s, v.y / s) } else v
  private def b0(t: Double) = { val u = 1 - t; u * u * u }
  private def b1(t: Double) = { val u = 1 - t; 3 * t * u * u }
  private def b2(t: Double) = { val u = 1 - t; 3 * t * t * u }
  private def b3(t: Double) = t * t * t
  private def b01(t: Double) = { val u = 1 - t; u * u * (u + 3 * t) }
  private def b23(t: Double) = { val u = 1 - t; t * t * (3 * u + t) }

  private def reallyRoute(
      edges: Array[(XY, XY)], inps: Array[XY], off: Int, inpn: Int,
      ev0: XY, ev1: XY, ops: mutable.ArrayBuffer[XY]
  ): Unit =
    val t = new Array[Double](inpn)
    t(0) = 0.0
    var i = 1
    while i < inpn do { t(i) = t(i - 1) + vdist(inps(off + i), inps(off + i - 1)); i += 1 }
    i = 1
    val tot = t(inpn - 1)
    while i < inpn do { if tot != 0.0 then t(i) = t(i) / tot; i += 1 }
    val a0 = Array.tabulate(inpn)(k => vscale(ev0, b1(t(k))))
    val a1 = Array.tabulate(inpn)(k => vscale(ev1, b2(t(k))))
    val (p1, v1, p2, v2) = mkspline(inps, off, inpn, t, a0, a1, ev0, ev1)
    val fit = splinefits(edges, p1, v1, p2, v2, inps, off, inpn, ops)
    if fit > 0 then ()
    else
      val cp1 = vadd(p1, vscale(v1, 1.0 / 3.0))
      val cp2 = vsub(p2, vscale(v2, 1.0 / 3.0))
      var maxd = -1.0; var maxi = -1
      i = 1
      while i < inpn - 1 do
        val tt = t(i)
        val px = b0(tt) * p1.x + b1(tt) * cp1.x + b2(tt) * cp2.x + b3(tt) * p2.x
        val py = b0(tt) * p1.y + b1(tt) * cp1.y + b2(tt) * cp2.y + b3(tt) * p2.y
        val d = vdist(XY(px, py), inps(off + i))
        if d > maxd then { maxd = d; maxi = i }
        i += 1
      val sp = maxi
      val sv1 = normv(vsub(inps(off + sp), inps(off + sp - 1)))
      val sv2 = normv(vsub(inps(off + sp + 1), inps(off + sp)))
      val sv  = normv(vadd(sv1, sv2))
      reallyRoute(edges, inps, off, sp + 1, ev0, sv, ops)
      reallyRoute(edges, inps, off + sp, inpn - sp, sv, ev1, ops)

  private def mkspline(
      inps: Array[XY], off: Int, inpn: Int, t: Array[Double],
      a0: Array[XY], a1: Array[XY], ev0: XY, ev1: XY
  ): (XY, XY, XY, XY) =
    var c00 = 0.0; var c01 = 0.0; var c11 = 0.0; var x0 = 0.0; var x1 = 0.0
    var i = 0
    while i < inpn do
      c00 += vdot(a0(i), a0(i))
      c01 += vdot(a0(i), a1(i))
      c11 += vdot(a1(i), a1(i))
      val tmp = vsub(inps(off + i), vadd(vscale(inps(off), b01(t(i))), vscale(inps(off + inpn - 1), b23(t(i)))))
      x0 += vdot(a0(i), tmp)
      x1 += vdot(a1(i), tmp)
      i += 1
    val det01 = c00 * c11 - c01 * c01
    val det0X = c00 * x1 - c01 * x0
    val detX1 = x0 * c11 - x1 * c01
    var s0 = 0.0; var s3 = 0.0
    if math.abs(det01) >= 1e-6 then { s0 = detX1 / det01; s3 = det0X / det01 }
    if math.abs(det01) < 1e-6 || s0 <= 0.0 || s3 <= 0.0 then
      val d01 = vdist(inps(off), inps(off + inpn - 1)) / 3.0
      s0 = d01; s3 = d01
    (inps(off), vscale(ev0, s0), inps(off + inpn - 1), vscale(ev1, s3))

  private def distN(p: Array[XY]): Double =
    var rv = 0.0; var i = 1
    while i < p.length do { rv += math.hypot(p(i).x - p(i - 1).x, p(i).y - p(i - 1).y); i += 1 }
    rv

  private def splinefits(
      edges: Array[(XY, XY)], pa: XY, va: XY, pb: XY, vb: XY,
      inps: Array[XY], off: Int, inpn: Int, ops: mutable.ArrayBuffer[XY]
  ): Int =
    val forceflag = inpn == 2
    var a = 4.0
    var first = true
    var result = -2
    val inpsSeg = inps.slice(off, off + inpn)
    while result == -2 do
      val sps = Array(
        pa,
        XY(pa.x + a * va.x / 3.0, pa.y + a * va.y / 3.0),
        XY(pb.x - a * vb.x / 3.0, pb.y - a * vb.y / 3.0),
        pb
      )
      if first && distN(sps) < distN(inpsSeg) - 1e-3 then result = 0
      else
        first = false
        if splineIsInside(edges, sps) then
          ops += sps(1); ops += sps(2); ops += sps(3)
          result = 1
        else if a < 0.005 then
          if forceflag then { ops += sps(1); ops += sps(2); ops += sps(3); result = 1 }
          else result = 0
        else
          if a > 0.01 then a = a / 2.0 else a = 0.0
    result

  private def splineIsInside(edges: Array[(XY, XY)], sps: Array[XY]): Boolean =
    var ei = 0
    while ei < edges.length do
      val (la, lb) = edges(ei)
      val roots = new Array[Double](4)
      val rootn = splineIntersectsLine(sps, la, lb, roots)
      if rootn != 4 then
        var ri = 0
        while ri < rootn do
          val tt = roots(ri)
          if tt >= 1e-6 && tt <= 1 - 1e-6 then
            val td = tt * tt * tt
            val tc = 3 * tt * tt * (1 - tt)
            val tb = 3 * tt * (1 - tt) * (1 - tt)
            val ta = (1 - tt) * (1 - tt) * (1 - tt)
            val ipx = ta * sps(0).x + tb * sps(1).x + tc * sps(2).x + td * sps(3).x
            val ipy = ta * sps(0).y + tb * sps(1).y + tc * sps(2).y + td * sps(3).y
            val d0 = (ipx - la.x) * (ipx - la.x) + (ipy - la.y) * (ipy - la.y)
            val d1 = (ipx - lb.x) * (ipx - lb.x) + (ipy - lb.y) * (ipy - lb.y)
            if d0 >= 1e-3 && d1 >= 1e-3 then return false
          ri += 1
      ei += 1
    true

  private def points2coeff(v0: Double, v1: Double, v2: Double, v3: Double): Array[Double] =
    Array(v0, 3 * (v1 - v0), 3 * v0 + 3 * v2 - 6 * v1, v3 + 3 * v1 - (v0 + 3 * v2))

  private def addRoot(root: Double, roots: Array[Double], rootn: Int): Int =
    if root >= 0 && root <= 1 then { roots(rootn) = root; rootn + 1 } else rootn

  private def splineIntersectsLine(sps: Array[XY], l0: XY, l1: XY, roots: Array[Double]): Int =
    val xc0 = l0.x; val xc1 = l1.x - l0.x
    val yc0 = l0.y; val yc1 = l1.y - l0.y
    var rootn = 0
    if xc1 == 0.0 then
      if yc1 == 0.0 then
        val s1 = points2coeff(sps(0).x, sps(1).x, sps(2).x, sps(3).x); s1(0) -= xc0
        val xr = new Array[Double](3); val xn = solve3(s1, xr)
        val s2 = points2coeff(sps(0).y, sps(1).y, sps(2).y, sps(3).y); s2(0) -= yc0
        val yr = new Array[Double](3); val yn = solve3(s2, yr)
        if xn == 4 then { if yn == 4 then return 4 else { var j = 0; while j < yn do { rootn = addRoot(yr(j), roots, rootn); j += 1 } } }
        else if yn == 4 then { var k = 0; while k < xn do { rootn = addRoot(xr(k), roots, rootn); k += 1 } }
        else { var k = 0; while k < xn do { var j = 0; while j < yn do { if xr(k) == yr(j) then rootn = addRoot(xr(k), roots, rootn); j += 1 }; k += 1 } }
        rootn
      else
        val s1 = points2coeff(sps(0).x, sps(1).x, sps(2).x, sps(3).x); s1(0) -= xc0
        val xr = new Array[Double](3); val xn = solve3(s1, xr)
        if xn == 4 then return 4
        var k = 0
        while k < xn do
          val tv = xr(k)
          if tv >= 0 && tv <= 1 then
            val s2 = points2coeff(sps(0).y, sps(1).y, sps(2).y, sps(3).y)
            val sv0 = s2(0) + tv * (s2(1) + tv * (s2(2) + tv * s2(3)))
            val sv = (sv0 - yc0) / yc1
            if sv >= 0 && sv <= 1 then rootn = addRoot(tv, roots, rootn)
          k += 1
        rootn
    else
      val rat = yc1 / xc1
      val s1 = points2coeff(sps(0).y - rat * sps(0).x, sps(1).y - rat * sps(1).x, sps(2).y - rat * sps(2).x, sps(3).y - rat * sps(3).x)
      s1(0) += rat * xc0 - yc0
      val xr = new Array[Double](3); val xn = solve3(s1, xr)
      if xn == 4 then return 4
      var k = 0
      while k < xn do
        val tv = xr(k)
        if tv >= 0 && tv <= 1 then
          val s2 = points2coeff(sps(0).x, sps(1).x, sps(2).x, sps(3).x)
          val sv0 = s2(0) + tv * (s2(1) + tv * (s2(2) + tv * s2(3)))
          val sv = (sv0 - xc0) / xc1
          if sv >= 0 && sv <= 1 then rootn = addRoot(tv, roots, rootn)
        k += 1
      rootn

  // solve3/solve2/solve1 (pathplan/solvers.c)
  private val EPS = 1e-7
  private def aeq0(x: Double) = x < EPS && x > -EPS
  private def solve3(coeff: Array[Double], roots: Array[Double]): Int =
    val a = coeff(3); val b = coeff(2); val c = coeff(1); val d = coeff(0)
    if aeq0(a) then return solve2(coeff, roots)
    val b3a = b / (3 * a); val ca = c / a; val da = d / a
    var p = b3a * b3a
    val q = 2 * b3a * p - b3a * ca + da
    p = ca / 3 - p
    val disc = q * q + 4 * p * p * p
    var rootn = 0
    if disc < 0 then
      val r = 0.5 * math.sqrt(-disc + q * q)
      val theta = math.atan2(math.sqrt(-disc), -q)
      val temp = 2 * math.cbrt(r)
      roots(0) = temp * math.cos(theta / 3)
      roots(1) = temp * math.cos((theta + 2 * math.Pi) / 3)
      roots(2) = temp * math.cos((theta - 2 * math.Pi) / 3)
      rootn = 3
    else
      val alpha = 0.5 * (math.sqrt(disc) - q)
      val beta = -q - alpha
      roots(0) = math.cbrt(alpha) + math.cbrt(beta)
      if disc > 0 then rootn = 1
      else { roots(1) = -0.5 * roots(0); roots(2) = roots(1); rootn = 3 }
    var i = 0
    while i < rootn do { roots(i) -= b3a; i += 1 }
    rootn

  private def solve2(coeff: Array[Double], roots: Array[Double]): Int =
    val a = coeff(2); val b = coeff(1); val c = coeff(0)
    if aeq0(a) then return solve1(coeff, roots)
    val b2a = b / (2 * a); val ca = c / a
    val disc = b2a * b2a - ca
    if disc < 0 then 0
    else if disc > 0 then { roots(0) = -b2a + math.sqrt(disc); roots(1) = -2 * b2a - roots(0); 2 }
    else { roots(0) = -b2a; 1 }

  private def solve1(coeff: Array[Double], roots: Array[Double]): Int =
    val a = coeff(1); val b = coeff(0)
    if aeq0(a) then { if aeq0(b) then 4 else 0 }
    else { roots(0) = -b / a; 1 }

  // ── clip_and_install (splines.c) + bezier_clip + ellipse insidefn ────────
  private val NodePenwidth = 1.0 // DEFAULT_NODEPENWIDTH

  /** de Casteljau (utils.c `Bezier`): point at t plus [0,t] and [t,1] subs. */
  private[graphviz] def bezier(v: Array[XY], s: Int, t: Double): (XY, Array[XY], Array[XY]) =
    val tri = Array.ofDim[XY](4, 4)
    var j = 0
    while j <= 3 do { tri(0)(j) = v(s + j); j += 1 }
    var i = 1
    while i <= 3 do
      j = 0
      while j <= 3 - i do
        tri(i)(j) = XY(
          (1.0 - t) * tri(i - 1)(j).x + t * tri(i - 1)(j + 1).x,
          (1.0 - t) * tri(i - 1)(j).y + t * tri(i - 1)(j + 1).y
        )
        j += 1
      i += 1
    val left  = Array(tri(0)(0), tri(1)(0), tri(2)(0), tri(3)(0))
    val right = Array(tri(3)(0), tri(2)(1), tri(1)(2), tri(0)(3))
    (tri(3)(0), left, right)

  /** bezier_clip (splines.c): binary search; keep the sub-curve outside the
    * shape. `sp` is a 4-point segment, mutated in place. */
  private[layout] def bezierClip(sp: Array[XY], leftInside: Boolean, inside: XY => Boolean): Unit =
    val seg  = sp.clone()
    val best = sp.clone()
    var found = false
    var low = 0.0
    var high = 1.0
    var pt = if leftInside then sp(0) else sp(3)
    var opt = pt
    var first = true
    while first || math.abs(opt.x - pt.x) > 0.5 || math.abs(opt.y - pt.y) > 0.5 do
      first = false
      opt = pt
      val t = (high + low) / 2.0
      val (p, l, r) = bezier(sp, 0, t)
      pt = p
      val s = if leftInside then r else l
      System.arraycopy(s, 0, seg, 0, 4)
      if inside(pt) then
        if leftInside then low = t else high = t
        System.arraycopy(seg, 0, best, 0, 4)
        found = true
      else if leftInside then high = t
      else low = t
    val srcseg = if found then best else seg
    System.arraycopy(srcseg, 0, sp, 0, 4)

  /** splines=curved: the dot_splines_ curved branch (dotsplines.c:397) and
    * makeStraightEdges (routespl.c:945). A group (orig edge indices) is the
    * edges with one main edge (getmainedge), the main edge first. A group of
    * one edge bends away from the centroid of its shortest cycle (bend,
    * get_cycle_centroid). With `concentrate`, only the first edge of a group
    * gets this bent spline. Else the edges are straight and parallel, xstep =
    * GD_nodesep apart. `endPorts` gives the ports of the tail and of the head of
    * an edge. All points are in the canonical frame. gv finds all
    * the cycles with a DFS of all paths, so a dense graph is slow. */
  private def routeCurved(
      g: RGraph, groups: Vector[Vector[Int]],
      byId: Map[String, org.jpablo.graphexplorer.graphviz.model.RNode],
      centerOf: String => XY, rankOf: String => Int, orderOf: String => Int,
      endPorts: Int => (Option[PortAnchor.GvPort], Option[PortAnchor.GvPort]),
      out: mutable.LinkedHashMap[Int, ESpline]): Unit =
    val nodeSeq: Map[String, Int] = g.nodes.iterator.map(_.id).zipWithIndex.toMap
    // agfstout order (cgraph): the out-edges of a node by (head seq, edge seq).
    val outHeads: Map[String, Vector[String]] =
      g.edges.indices.groupBy(i => g.edges(i).tail).view.mapValues { ixs =>
        ixs.sortBy(i => (nodeSeq.getOrElse(g.edges(i).head, Int.MaxValue), i)).map(g.edges(_).head).toVector
      }.toMap
    // find_all_cycles + dfs + is_cycle_unique (routespl.c:806). gv computes
    // them again for each edge; the result is the same, so compute them once.
    lazy val cycles: Vector[Vector[String]] =
      val found   = mutable.ArrayBuffer.empty[Vector[String]]
      val visited = mutable.ArrayBuffer.empty[String]
      def unique(c: mutable.ArrayBuffer[String]): Boolean =
        !found.exists(cur => cur.length == c.length && cur.forall(c.contains))
      // `visited` holds the nodes of `path`. The walk is a loop, because a path
      // can have all the nodes.
      val path    = mutable.Stack.empty[DfsFrame[String, String]]
      def enter(search: String, end: String): Unit =
        if visited.contains(search) then
          if search == end && unique(visited) then found += visited.toVector
        else
          visited += search
          path.push(DfsFrame(search, outHeads.getOrElse(search, Vector.empty)))
      g.nodes.foreach { n =>
        enter(n.id, n.id)
        while path.nonEmpty do
          val f = path.top
          if f.i < f.items.length then { f.i += 1; enter(f.items(f.i - 1), n.id) }
          else { path.pop(); visited.remove(visited.length - 1) }
      }
      found.toVector
    // get_centroid: the centre of GD_bb. It starts as dot_compute_bb gives it,
    // and each installed spline makes it larger.
    val bb: Array[Double] =
      val (lx, ly, ux, uy) = GraphBB.computeBB(g)
      Array(lx, ly, ux, uy)
    def bbCentre: XY = XY((bb(0) + bb(2)) / 2.0, (bb(1) + bb(3)) / 2.0)
    // get_cycle_centroid: the mean of the nodes of the shortest cycle (3 nodes
    // or more) that has the edge tail → head; else the centre of the bb.
    def cycleCentroid(tail: String, head: String): XY =
      var shortest: Option[Vector[String]] = None
      cycles.foreach { c =>
        if c.length >= 3 && shortest.forall(_.length > c.length) then
          val hasEdge = c.indices.exists(i => c(if i == 0 then c.length - 1 else i - 1) == tail && c(i) == head)
          if hasEdge then shortest = Some(c)
      }
      shortest match
        case None => bbCentre
        case Some(c) =>
          var sx = 0.0; var sy = 0.0; var cnt = 0.0
          c.foreach { n => val p = centerOf(n); sx += p.x; sy += p.y; cnt += 1 }
          XY(sx / cnt, sy / cnt)
    // bend (routespl.c:897)
    def bend(spl: Array[XY], centroid: XY): Unit =
      val midpt = XY((spl(0).x + spl(3).x) / 2.0, (spl(0).y + spl(3).y) / 2.0)
      val dist  = math.hypot(spl(3).x - spl(0).x, spl(3).y - spl(0).y)
      val r     = dist / 5.0
      val vX    = centroid.x - midpt.x
      val vY    = centroid.y - midpt.y
      val magV  = math.hypot(vX, vY)
      if magV != 0 then
        val a = XY(midpt.x - vX / magV * r, midpt.y - vY / magV * r)
        spl(1) = a; spl(2) = a
    def portP(port: Option[PortAnchor.GvPort]): XY = port.fold(XY(0, 0))(p => XY(p.px, p.py))
    // clip_and_install (splines.c): a flat edge from right to left swaps tn
    // and hn, so the start clips at the orig head. arrow_clip swaps the arrow
    // flags when swap_ends_p holds, and edge_normalize reverses the spline.
    // clip_and_install reads clipTail, clipHead, tbox and hbox from the
    // ports of the orig edge. A compass port has clip=false, so that end
    // stays at the port point. A defined record or cell port clips against
    // its field box (bp). When tn is not agtail(orig) (the flat edge from
    // right to left), the head port gives the flag and the box of the start.
    // A rank-reversed curved edge keeps tn = agtail(orig): no swap.
    val selfRw: Map[String, Double] = selfLoopSpace(g)
    // new_spline adds a bezier to the ones that the edge has.
    // edge_normalize turns the list of a back edge: the last bezier is first.
    def install(ix: Int, ctrl: Vector[XY]): Unit =
      val e    = g.edges(ix)
      val swap = swapEnds(e)
      val sp   = clipped(ctrl, e, endPorts(ix), swap, Concentrate.opposite(g, ix))
      GraphBB.growByBezier(bb, sp)
      out(ix) = out.get(ix).fold(sp) { first =>
        if swap then sp.copy(rest = first.copy(rest = Vector.empty) +: first.rest)
        else first.copy(rest = first.rest :+ sp)
      }
    def swapEnds(e: REdge): Boolean = // swap_ends_p
      val (rt, rh) = (rankOf(e.tail), rankOf(e.head))
      rh < rt || (rh == rt && orderOf(e.head) < orderOf(e.tail))
    def clipped(ctrl: Vector[XY], e: REdge, ports: (Option[PortAnchor.GvPort], Option[PortAnchor.GvPort]),
                swap: Boolean, oppE: Option[REdge]): ESpline =
      val (rt, rh) = (rankOf(e.tail), rankOf(e.head))
      val (tp, hp) = ports
      def bpOf(p: Option[PortAnchor.GvPort]) = p.filter(_.defined).flatMap(_.bp)
      if rt == rh && orderOf(e.tail) > orderOf(e.head) then
        clipInstall(g, ctrl, e, byId, centerOf, reversedWork = true, selfRw = selfRw,
          tailClip = hp.forall(_.clip), headClip = tp.forall(_.clip),
          tailBp = bpOf(hp), headBp = bpOf(tp), oppE = oppE)
      else clipInstall(g, ctrl, e, byId, centerOf, swapEnds = Some(swap), selfRw = selfRw,
          tailClip = tp.forall(_.clip), headClip = hp.forall(_.clip),
          tailBp = bpOf(tp), headBp = bpOf(hp), oppE = oppE)
    val concentrate = NodeSize.mapBool(g.rootAttrs.get("concentrate"))
    val xstep       = Coord.nodeSepPt(g).toInt // GD_nodesep (int)
    def straight(group: Vector[Int]): Unit =
      val e    = g.edges(group.head)
      val head = e.head
      val (tPort, hPort) = endPorts(group.head)
      val tp   = portP(tPort); val hp = portP(hPort)
      val c0   = centerOf(e.tail); val c3 = centerOf(e.head)
      val dumb = Array.fill(4)(XY(0, 0))
      dumb(0) = XY(c0.x + tp.x, c0.y + tp.y); dumb(1) = dumb(0)
      dumb(3) = XY(c3.x + hp.x, c3.y + hp.y); dumb(2) = dumb(3)
      if group.length == 1 || concentrate then
        bend(dumb, cycleCentroid(e.tail, e.head))
        install(group.head, dumb.toVector)
      else
        var del = XY(0, 0)
        if math.abs(dumb(0).x - dumb(3).x) < 0.001 && math.abs(dumb(0).y - dumb(3).y) < 0.001 then
          dumb(1) = dumb(0); dumb(2) = dumb(3) // degenerate case
        else
          val perp   = XY(dumb(0).y - dumb(3).y, dumb(3).x - dumb(0).x)
          val lPerp  = math.hypot(perp.x, perp.y)
          val dx     = xstep * (group.length - 1) / 2 // C int arithmetic
          dumb(1) = XY(dumb(0).x + dx * perp.x / lPerp, dumb(0).y + dx * perp.y / lPerp)
          dumb(2) = XY(dumb(3).x + dx * perp.x / lPerp, dumb(3).y + dx * perp.y / lPerp)
          del = XY(-xstep * perp.x / lPerp, -xstep * perp.y / lPerp)
        group.foreach { ix =>
          val e0 = g.edges(ix)
          val dumber = if e0.head == head then dumb.toVector else dumb.toVector.reverse
          install(ix, dumber)
          dumb(1) = vadd(dumb(1), del); dumb(2) = vadd(dumb(2), del)
        }
    groups.foreach(straight)

  private def clipInstall(
      g: RGraph, ctrl0: Vector[XY], e: org.jpablo.graphexplorer.graphviz.model.REdge,
      byId: Map[String, org.jpablo.graphexplorer.graphviz.model.RNode],
      centerOf: String => XY,
      tailClip: Boolean = true, headClip: Boolean = true,
      /** gv routes/clips a rank-REVERSED edge (rank(head) < rank(tail)) in the
        * WORKING direction — `ctrl0` runs orig-head → orig-tail — and only
        * swaps the spline at the very end (dotsplines.c swap_spline via
        * swap_ends_p). The bezier_clip bisection is not direction-symmetric,
        * so clipping in the original direction lands the cut a hair off
        * (81-rankmin's 0.06–0.17pt). Here: clip index-0 against the ORIG HEAD,
        * the far end against the ORIG TAIL, run arrowStartClip (arrows.c:315,
        * the head arrow sits at the working START), then reverse the points. */
      reversedWork: Boolean = false,
      /** `swap_ends_p`, when it is not the same as `reversedWork`. arrow_clip
        * swaps the arrow flags and edge_normalize reverses the spline only when
        * it is true.
        *  - splines=curved on a rank-reversed edge: the points run orig tail →
        *    orig head, and it is true. So the head arrow lands at the orig tail
        *    (gv 13.0.1 does this).
        *  - splines=line on a piece that starts at a merge vnode: the points
        *    run orig head → orig tail, and it can be false (561). */
      swapEnds: Option[Boolean] = None,
      /** splines=curved: the self-loop space that each node keeps in ND_rw
        * at clip time. resetRW and the edge collection of dot_splines_ both
        * swap ND_rw and ND_mval, so the inflated ND_rw stays. poly_inside
        * then scales the query by n_width / (ND_lw + ND_rw) on the canonical
        * x axis (shapes.c:2463). */
      selfRw: Map[String, Double] = Map.empty,
      /** Defined record/cell port boxes (TRUE-frame, node-local): a clipping
        * end with a port `bp` clips against the FIELD box, not the node shape
        * (record_inside with inside_context.bp, splines.c:277/288). Keyed to
        * the WORKING ends like tailClip/headClip. */
      tailBp: Option[(Double, Double, Double, Double)] = None,
      headBp: Option[(Double, Double, Double, Double)] = None,
      /** splines=ortho: arrow_clip calls arrowOrthoClip (splineInfo.isOrtho). */
      ortho: Boolean = false,
      /** concentrate=true: the working start / end is a spline_merge vnode.
        * arrow_clip (arrows.c:281) then drops the arrow flag of that end
        * BEFORE the swap of a reversed edge. */
      startMerge: Boolean = false, endMerge: Boolean = false,
      /** concentrate=true: the opposite edge when `e` has ED_conc_opp_flag. */
      oppE: Option[org.jpablo.graphexplorer.graphviz.model.REdge] = None
  ): ESpline =
    val ps =
      if ctrl0.length >= 4 && (ctrl0.length - 1) % 3 == 0 then ctrl0.toArray
      else
        val s = ctrl0.head; val t = ctrl0.last
        Array(s, XY(s.x + (t.x - s.x) / 3, s.y + (t.y - s.y) / 3),
              XY(s.x + 2 * (t.x - s.x) / 3, s.y + 2 * (t.y - s.y) / 3), t)
    val pn = ps.length

    // insidefn: box semi-axes = (sizePt + penwidth)/2. For an ellipse the
    // symmetric poly ⇒ scalex=scaley=1 ⇒ inside ⇔ hypot(P.x/URx,P.y/URy)<1;
    // for a box-family shape (poly_inside on the rectangle) it's the plain
    // axis-aligned bound |px|<URx ∧ |py|<URy.
    // As in gv, the query point is relative to the node center (`atNode`).
    def insideFn(id: String): Option[XY => Boolean] =
      byId.get(id).flatMap { n =>
        val shapeName = n.attrs.get("shape").getOrElse("")
        // poly_inside reads ND_rw, which has the self-loop space here. A point has
        // its own function, point_inside, and it does not (581).
        val sx = selfRw.get(id).filter(_ => shapeName != "point").flatMap(sw => NodeSize.layoutSize(n, g).map { sz =>
          val w = sz.widthPt.value; w / (w / 2.0 + (w / 2.0 + sw))
        }).getOrElse(1.0)
        // Convex builtin polygon: poly_inside tests the point against the
        // OUTLINE (penwidth/2-inflated) polygon — inside ⇔ on the centre's
        // side of every outline edge (same_side, shapes.c:371). Order-
        // independent so this full loop equals gv's optimised segment walk.
        // A box-family shape with an `orientation` that is not a multiple
        // of 90 is not a box: it clips against its polygon, too.
        NodeSize.polyDescOf(n).filter(d => Polygon.descOf(shapeName).isDefined || !d.isBox) match
          case Some(desc) if desc.gen.contains(Polygon.Gen.Star) =>
            NodeSize.polygon(n, g).map { poly =>
              val rd = Rank.rankdir(g)
              (p: XY) =>
                val (px, py) = PortAnchor.ccwrot(p.x, p.y, rd)
                Polygon.starInside(poly.outline, px, py)
            }
          case Some(_) =>
            NodeSize.polygon(n, g).map { poly =>
              val rd  = Rank.rankdir(g)
              val ol  = poly.outline
              val m   = ol.length
              // outline bb for the quick reject (n_outline_width/height / 2).
              val boxURx = ol.iterator.map(v => math.abs(v._1)).max
              val boxURy = ol.iterator.map(v => math.abs(v._2)).max
              // poly_inside's cached segment (`s.last`) — fresh per clip
              // context (one closure per edge-end), persists ACROSS the
              // bezier-clip bisection queries. With the early wedge-success
              // this makes the walk gv-exact on CONCAVE rings (cylinder's
              // bezier control points), where a plain all-faces AND differs.
              var last = 0
              (p: XY) =>
                // poly_inside rotates the CANONICAL query into the node's
                // TRUE frame first (ccwrotatepf, shapes.c:2415) — the vertex
                // ring is stored in the final orientation. Identity for TB;
                // load-bearing for LR/RL/BT with a non-symmetric polygon
                // (rotated invtriangle, 168).
                val (px, py) = PortAnchor.ccwrot(p.x * sx, p.y, rd)
                if math.abs(px) > boxURx || math.abs(py) > boxURy then false
                else
                  var i  = last % m
                  var i1 = (i + 1) % m
                  val (qx, qy) = ol(i); val (rx, ry) = ol(i1)
                  if !Polygon.sameSide(px, py, 0.0, 0.0, qx, qy, rx, ry) then false
                  else
                    // between this segment's side rays ⇒ inside immediately
                    val s = Polygon.sameSide(px, py, qx, qy, rx, ry, 0.0, 0.0)
                    if s && Polygon.sameSide(px, py, rx, ry, 0.0, 0.0, qx, qy) then true
                    else
                      var j = 1; var res = true; var done = false
                      while j < m && !done do
                        if s then { i = i1; i1 = (i + 1) % m }
                        else { i1 = i; i = (i + m - 1) % m }
                        val (ax, ay) = ol(i); val (bx, by) = ol(i1)
                        if !Polygon.sameSide(px, py, 0.0, 0.0, ax, ay, bx, by) then
                          last = i; res = false; done = true
                        j += 1
                      if res then last = i
                      res
            }
          case None if Set("record", "mrecord").contains(shapeName.toLowerCase) =>
            // record_inside with bp==NULL (shapes.c:3786): the clip box is the
            // FIELD-TREE ROOT box (ND_shape_info fld0->b) ± penwidth/2 in the
            // TRUE frame — NOT the node box, which is 1pt taller (the
            // record_init "+1" height kluge). bpInsideFn IS that test.
            NodeSize.recordLayout(n, g).map(root =>
              bpInsideFn(id, (root.llx, root.lly, root.urx, root.ury)))
          case None =>
            NodeSize.layoutSize(n, g).map { sz =>
              // plaintext/none/plain are box shapes (sides=4) with NO border
              // ⇒ box clip using the node size directly (peripheries=0, no
              // penwidth inflation). Other box-family shapes add penwidth.
              val plain = Set("plaintext", "none", "plain").contains(shapeName)
              // late_double(n, N_penwidth, 1, 0): the OUTLINE (clip boundary)
              // sits penwidth/2 outside the outermost periphery (shapes.c
              // poly_init) — a penwidth=7 circle clips 3.5pt out (logo).
              // poly_init adds the outline ring only when peripheries >= 1
              // (the polygon branch tests `outp > 1`), so a box with
              // peripheries=0 clips at its bb. An ellipse with
              // peripheries=0 still gets the outline (`outp > peripheries`).
              val ellipse = !(plain ||
                Set("box", "rect", "rectangle", "square", "Msquare", "underline", "image")
                  .contains(shapeName) || RoundCorners.codeOf.contains(shapeName))
              val pw =
                if !ellipse && NodeSize.peripheriesOf(n) == 0 then 0.0
                else n.attrs.get("penwidth").flatMap(_.toDoubleOption) // ATTR only: geometry (shapes.c late_double)
                  .map(math.max(0.0, _)).getOrElse(NodePenwidth)
              val urx = (sz.widthPt.value + pw) / 2.0
              val ury = (sz.heightPt.value + pw) / 2.0
              // Every sides=4 axis-aligned shape clips as a BOX (poly_inside on
              // the rectangle vertices): the box family, Msquare (regular box +
              // decorative diagonals), underline/image, and all the special-
              // corner shapes (note/tab/…/bio — their poly_inside uses the box
              // periphery, the corner geometry is render-only). Records clip
              // against their FIELD-TREE root box (the case above).
              val boxLike = !ellipse
              (p: XY) =>
                var px = p.x * sx; var py = p.y
                // poly_inside's normalizing scale (shapes.c:2472): scalex =
                // n_width / xsize, applied to the query — with a ZERO-size
                // axis the division is SKIPPED and scalex stays 0, collapsing
                // the query to the centre: a 0×0 node (empty plain label)
                // contains EVERY point, so its spline gets swallowed (168 f).
                if sz.widthPt.value == 0.0 then px = 0.0
                if sz.heightPt.value == 0.0 then py = 0.0
                // poly_inside is boundary-INCLUSIVE for polygons: the bbox
                // check rejects only STRICTLY-outside points and same_side's
                // `>= 0` counts an exactly-on-the-outline point as inside.
                // (Matters: a polyline's degenerate-cubic midpoint can land
                // EXACTLY on the outline — sbt's geny→3.3.1 clip at t=0.5.)
                // Ellipses stay strict (`hypot(...) < 1`, shapes.c:2501).
                if boxLike then math.abs(px) <= urx && math.abs(py) <= ury
                else if math.abs(px) > urx || math.abs(py) > ury then false
                else math.hypot(px / urx, py / ury) < 1.0
            }
      }

    /** A page point, relative to the center of a node. */
    def atNode(p: XY, center: XY): XY = XY(p.x - center.x, p.y - center.y)

    /** shape_clip0 (splines.c:161): the cut runs in the coordinates of the
      * node. In page coordinates, the last bit of a point can differ, and it
      * decides when a cut falls exactly on the outline (473). */
    def shapeClip0(seg: Int, center: XY, inside: XY => Boolean, leftInside: Boolean): Unit =
      val w = Array.tabulate(4)(k => atNode(ps(seg + k), center))
      bezierClip(w, leftInside, inside)
      var k = 0
      while k < 4 do { ps(seg + k) = XY(w(k).x + center.x, w(k).y + center.y); k += 1 }

    def approxEq(a: XY, b: XY): Boolean =
      math.abs(a.x - b.x) < 0.001 && math.abs(a.y - b.y) < 0.001

    // record_inside with a port bp (clip_and_install → insidefn with
    // inside_context.bp): the query point is ccw-rotated into the node's
    // TRUE frame and INSIDE-tested against the FIELD box ± penwidth/2.
    // poly_inside with a bp (shapes.c:2419, an HTML cell port of a polygon
    // shape) tests the plain box: no penwidth extension.
    def bpInsideFn(id: String, bp: (Double, Double, Double, Double)): XY => Boolean =
      val rd  = Rank.rankdir(g)
      val isRecord = byId.get(id).exists(n =>
        Set("record", "mrecord").contains(n.attrs.get("shape").getOrElse("").toLowerCase))
      val pw  =
        if !isRecord then 0.0
        else byId.get(id).flatMap(_.attrs.get("penwidth")).flatMap(_.toDoubleOption) // ATTR only
          .map(math.max(0.0, _)).getOrElse(NodePenwidth) / 2.0
      val (bllx, blly, burx, bury) = bp
      (p: XY) =>
        val (tx, ty) = PortAnchor.ccwrot(p.x, p.y, rd)
        bllx - pw <= tx && tx <= burx + pw && blly - pw <= ty && ty <= bury + pw

    // index-0 end of the working list: the orig tail normally, the orig HEAD
    // for a reversed edge (gv clip_and_install clips fe's tn/hn, splines.c:269).
    val startNodeId = if reversedWork then e.head else e.tail
    val endNodeId   = if reversedWork then e.tail else e.head
    // common_init_edge (utils.c): noClip(e, E_tailclip/E_headclip) sets the
    // ORIG port's clip to false. A value that is not empty and not true
    // stops the clip. The flags apply to the working ends, as tailClip does.
    def noClip(k: String): Boolean = e.attrs.get(k).exists(s => s.nonEmpty && !NodeSize.mapBool(Some(s)))
    val (noStartClip, noEndClip) =
      if reversedWork then (noClip("headclip"), noClip("tailclip"))
      else (noClip("tailclip"), noClip("headclip"))
    // tail node clip — skipped when the port set clip=false (the resolved
    // port point IS the endpoint; cf. beginpath `ED_*_port.clip = false`).
    var start = 0
    if tailClip && !noStartClip then tailBp.map(bp => Some(bpInsideFn(startNodeId, bp))).getOrElse(insideFn(startNodeId)).foreach { ins =>
      val center = centerOf(startNodeId)
      var s = 0
      var stop = false
      while !stop && s < pn - 4 do
        if !ins(atNode(ps(s + 3), center)) then stop = true else s += 3
      start = s
      shapeClip0(start, center, ins, true)
    }
    // head node clip — likewise skipped for a clip=false port.
    var end = pn - 4
    if headClip && !noEndClip then headBp.map(bp => Some(bpInsideFn(endNodeId, bp))).getOrElse(insideFn(endNodeId)).foreach { ins =>
      val center = centerOf(endNodeId)
      var en = pn - 4
      var stop = false
      while !stop && en > 0 do
        if !ins(atNode(ps(en), center)) then stop = true else en -= 3
      end = en
      shapeClip0(end, center, ins, false)
    }
    while start < pn - 4 && approxEq(ps(start), ps(start + 3)) do start += 3
    while end > 0 && approxEq(ps(end), ps(end + 3)) do end -= 3

    // arrow_clip (arrows.c arrowEndClip): trim the curve by the *true*
    // normal-arrowhead length = `arrow_length_normal` (≈11.53 at the
    // defaults, NOT the nominal ARROW_LENGTH 10 — the miter makes a
    // stroked triangle longer than its geometric vertex). Closes the
    // long-deferred M5/M7 sub-2px residual. `epAttach` = Graphviz's
    // spl->ep, captured before the gap shortens the curve (unchanged).
    // arrow_clip (arrows.c:344): arrow_flags gives the ORIG-orientation
    // (tail, head) arrow names; a reversed working edge swaps them ("swap the
    // two ends"), then arrowStartClip runs before arrowEndClip — both in the
    // WORKING orientation. A bare `none` parses to no arrow at all, so it does
    // not trim; a `none` STACKED with another shape is a gap, and that one has
    // a length like any other type.
    val (sflagO0, eflagO0) = Arrow.flags(g.directed, e.attrs.get("dir"),
      e.attrs.get("arrowhead"), e.attrs.get("arrowtail"))
    val (sflagO1, eflagO1) = oppE.fold((sflagO0, eflagO0)) { f =>
      val (s0, e0) = Arrow.flags(g.directed, f.attrs.get("dir"), f.attrs.get("arrowhead"), f.attrs.get("arrowtail"))
      (sflagO0 | e0, eflagO0 | s0)
    }
    val sflagO = if startMerge then Arrow.TypeNone else sflagO1
    val eflagO = if endMerge then Arrow.TypeNone else eflagO1
    val swap = swapEnds.getOrElse(reversedWork)
    val (sFlag, eFlag) = if swap then (eflagO, sflagO) else (sflagO, eflagO)
    val pw  = e.attrs.get("penwidth").flatMap(_.toDoubleOption).getOrElse(1.0) // ATTR only (geometry)
    val asz = e.attrs.get("arrowsize").flatMap(_.toDoubleOption).getOrElse(1.0)
    var spAttachW: Option[XY] = None // working-start arrow attach (spl->sp)
    var epAttachW: Option[XY] = None // working-end arrow attach (spl->ep)
    if ortho then
      if sFlag != Arrow.TypeNone || eFlag != Arrow.TypeNone then
        val (sa, ea) = arrowOrthoClip(ps, start, end, sFlag, eFlag, pw, asz)
        spAttachW = sa; epAttachW = ea
    // arrowStartClip (arrows.c:315): `sp` saved before the segment advance;
    // the working segment enters the clip reversed, written back reversed.
    else if sFlag != Arrow.TypeNone then
      // arrow type sets the trim length: `vee` (crow, ≈11.22) ≠ `normal`
      // (≈11.53) — the miter differs, so the end-side control points shift.
      val elen  = Arrow.arrowLength(sFlag, pw, asz).value
      val elen2 = elen * elen
      val sp = ps(start)
      spAttachW = Some(sp)
      if end > start && dist2(ps(start), ps(start + 3)) < elen2 then start += 3
      val w = Array(ps(start + 3), ps(start + 2), ps(start + 1), sp)
      bezierClip(w, false, (p: XY) => dist2(p, sp) < elen2)
      ps(start) = w(3); ps(start + 1) = w(2); ps(start + 2) = w(1); ps(start + 3) = w(0)
    // arrowEndClip
    if !ortho && eFlag != Arrow.TypeNone then
      val elen  = Arrow.arrowLength(eFlag, pw, asz).value
      val elen2 = elen * elen
      val ep = ps(end + 3)
      epAttachW = Some(ep)
      if end > start && dist2(ps(end), ps(end + 3)) < elen2 then end -= 3
      val sp = Array(ep, ps(end + 2), ps(end + 1), ps(end))
      bezierClip(sp, true, (p: XY) => dist2(p, ep) < elen2)
      ps(end) = sp(3); ps(end + 1) = sp(2); ps(end + 2) = sp(1); ps(end + 3) = sp(0)

    // swap_spline (dotsplines.c:158): a reversed edge's spline is installed
    // flipped back into the ORIGINAL direction (points reversed, sp/ep
    // swapped — each attach already sits at its orig end).
    val pts = ps.slice(start, end + 4).toVector
    if swap then ESpline(pts.reverse, spAttachW, epAttachW)
    else ESpline(pts, epAttachW, spAttachW)

  /** arrowOrthoClip (arrows.c:355): each bezier of an ortho spline is a
    * straight line, so the arrows shrink to fit the end segments instead of
    * a bezier clip. Writes `ps` in place; returns the (sp, ep) attaches. */
  private def arrowOrthoClip(ps: Array[XY], startp: Int, endp: Int, sflag: Int, eflag: Int,
                             pw: Double, asz: Double): (Option[XY], Option[XY]) =
    def alen(flag: Int): Double = Arrow.arrowLength(flag, pw, asz).value
    def dist(a: XY, b: XY): Double = math.sqrt(dist2(a, b)) // DIST (geom.h)
    val hasS = sflag != Arrow.TypeNone
    val hasE = eflag != Arrow.TypeNone
    if hasS && hasE && endp == startp then
      // two arrows on a single segment
      val p = ps(endp)
      val q = ps(endp + 3)
      var tlen = alen(sflag)
      var hlen = alen(eflag)
      val d = dist(p, q)
      if hlen + tlen >= d then
        hlen = d / 3.0
        tlen = d / 3.0
      val (s, t) =
        if p.y == q.y then // horizontal segment
          if p.x < q.x then (XY(p.x + tlen, p.y), XY(q.x - hlen, p.y))
          else (XY(p.x - tlen, p.y), XY(q.x + hlen, p.y))
        else // vertical segment
          if p.y < q.y then (XY(p.x, p.y + tlen), XY(p.x, q.y - hlen))
          else (XY(p.x, p.y - tlen), XY(p.x, q.y + hlen))
      ps(endp) = s; ps(endp + 1) = s
      ps(endp + 2) = t; ps(endp + 3) = t
      (Some(p), Some(q))
    else
      var epA: Option[XY] = None
      var spA: Option[XY] = None
      if hasE then
        var hlen = alen(eflag)
        val p = ps(endp)
        val q = ps(endp + 3)
        val d = dist(p, q)
        val maxd = 0.9 * d
        if hlen >= maxd then hlen = maxd // arrow too long
        val r =
          if p.y == q.y then XY(if p.x < q.x then q.x - hlen else q.x + hlen, p.y)
          else XY(p.x, if p.y < q.y then q.y - hlen else q.y + hlen)
        ps(endp + 1) = p
        ps(endp + 2) = r; ps(endp + 3) = r
        epA = Some(q)
      if hasS then
        var tlen = alen(sflag)
        val p = ps(startp)
        val q = ps(startp + 3)
        val d = dist(p, q)
        val maxd = 0.9 * d
        if tlen >= maxd then tlen = maxd // arrow too long
        val r =
          if p.y == q.y then XY(if p.x < q.x then p.x + tlen else p.x - tlen, p.y)
          else XY(p.x, if p.y < q.y then p.y + tlen else p.y - tlen)
        ps(startp) = r; ps(startp + 1) = r
        ps(startp + 2) = q
        spA = Some(p)
      (spA, epA)

  private def dist2(a: XY, b: XY): Double =
    val dx = a.x - b.x; val dy = a.y - b.y
    dx * dx + dy * dy

end Spline
