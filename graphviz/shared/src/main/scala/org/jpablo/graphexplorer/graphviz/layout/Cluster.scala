package org.jpablo.graphexplorer.graphviz.layout

import org.jpablo.graphexplorer.graphviz.model.{RGraph, RSubgraph}
import scala.collection.mutable

/** M8: cluster structure for the layout pipeline (gv 13.0.1 semantics).
  *
  * The engine ranks globally (gv's `newrank=true` path — the default
  * cluster-recursive ranker is not ported; it is *broken* for cross-cluster
  * `rank=same`, see 03-subgraph-cluster). Downstream of ranking, clusters are
  * pure geometry: Y label bands ([[Coord]]), X border constraints
  * ([[XCoord]] `pos_clusters`), spline clipping ([[Spline]] `cl_bound`) and
  * box/label emission ([[org.jpablo.graphexplorer.graphviz.output]]).
  *
  * This object models `mkClusters` + `mark_lowclusters` (cluster.c):
  *  - [[clusters]] — every `cluster*` subgraph that has a node after
  *    `node_induce` ([[induced]]), **preorder** (`GD_clust` recursion
  *    order; clusters nested in plain subgraphs still count);
  *  - membership — the *innermost* cluster of every layout node.
  *    `mark_lowcluster_basic` recurses into subclusters before marking, so
  *    the deepest (then earliest-declared) cluster wins. Virtual chain nodes
  *    belong to the innermost cluster *declaring* their original edge.
  */
object Cluster:

  private val Gap         = 4.0  // const.h GAP
  private val DefFontSize = 14.0 // DEFAULT_FONTSIZE

  /** One cluster's structural + label data.
    *
    * @param parent   index (into [[clusters]]) of the innermost enclosing
    *                 cluster, -1 = root.
    * @param nodeIds  transitive real-node members after `node_induce`, in
    *                 the global node order (`agfstnode(subg)` = AGSEQ), not
    *                 the body order.
    * @param members  layout-node *names* inside: real ids + `__v` chain names.
    * @param minRank / maxRank — rank band (over real members).
    * @param lwidthPt / lheightPt — label box (0 if no label), measured in the
    *                 cluster's OWN `fontsize`/`fontname` (they inherit from the
    *                 enclosing scope, so an unstyled cluster still gets 14/Times).
    * @param labelTop `labelloc` (input.c:844): clusters default to TOP, unlike
    *                 the root graph, which defaults to BOTTOM.
    * @param labelJust `labeljust` — 'l' / 'r' / 'c' (anything else ⇒ centred).
    * @param fontName / fontColor — the cluster's label font, for the svg writer.
    * @param labelHtml true when [[label]] is HTML-like markup. Then the label
    *                 box comes from the HTML layout, and the svg writer draws
    *                 the parsed content, not the raw text.
    * @param seq      the cgraph AGSEQ of the subgraph ([[RSubgraph.seq]]).
    *                 The svg id `clust<seq>` comes from it, not from the
    *                 index in [[clusters]]: a cluster with no nodes is not in
    *                 [[clusters]], but it keeps its seq.
    */
  final case class CInfo(
      name:      String,
      label:     String,
      parent:    Int,
      nodeIds:   Vector[String],
      members:   Set[String],
      minRank:   Int,
      maxRank:   Int,
      lwidthPt:  Double,
      lheightPt: Double,
      labelTop:  Boolean = true,
      labelJust: Char    = 'c',
      fontSize:  Double  = DefFontSize,
      fontName:  String  = "Times-Roman",
      fontColor: String  = "",
      labelHtml: Boolean = false,
      seq:       Int     = 0
  ) derives CanEqual:
    def hasLabel: Boolean = label.nonEmpty

    // ── GD_border (input.c:868-886) ───────────────────────────────────────
    // `dimen = GD_label->dimen; PAD(dimen)` ⇒ (lwidth + 4·GAP, lheight +
    // 2·GAP), stored on ONE side: TOP/BOTTOM per `labelloc` when the ROOT is
    // unflipped, else RIGHT/LEFT with **x and y swapped** ("when rotated, the
    // labels will be restored to TOP or BOTTOM"). Every other side stays 0.
    // The swap is what makes a flipped cluster reserve its label space along
    // the canonical X axis — which the rankdir transform turns back into the
    // top of the drawing.
    private def padX: Double = lwidthPt + 4 * Gap
    private def padY: Double = lheightPt + 2 * Gap
    /** `GD_border[TOP]`. Non-zero only unflipped with `labelloc=t`. */
    def borderTopX: Double = if hasLabel && labelTop then padX else 0.0
    def borderTopY: Double = if hasLabel && labelTop then padY else 0.0
    /** `GD_border[BOTTOM]`. Non-zero only unflipped with `labelloc=b`. */
    def borderBottomX: Double = if hasLabel && !labelTop then padX else 0.0
    def borderBottomY: Double = if hasLabel && !labelTop then padY else 0.0
    /** `GD_border[RIGHT]` under `flip` (0 otherwise) — note the x/y swap. */
    def borderRightX(flip: Boolean): Double = if flip && hasLabel && labelTop then padY else 0.0
    def borderRightY(flip: Boolean): Double = if flip && hasLabel && labelTop then padX else 0.0
    /** `GD_border[LEFT]` under `flip` (0 otherwise) — note the x/y swap. */
    def borderLeftX(flip: Boolean): Double = if flip && hasLabel && !labelTop then padY else 0.0
    def borderLeftY(flip: Boolean): Double = if flip && hasLabel && !labelTop then padX else 0.0

    /** Cluster-label centre `lp` in **canonical** coordinates, given the
      * cluster's canonical [[BB]] — `place_graph_label` (postproc.c:733) and,
      * when the root is flipped, `place_flip_graph_label` (postproc.c:698).
      * Both run BEFORE the rankdir rotation, so callers wanting the final `lp`
      * must push the result through the same transform. The single home for
      * the formula both writers (json0 `lp`, svg `<text>`) read.
      *
      * Unflipped: the label rides the TOP (or BOTTOM) border — y from that
      * border's height, x centred unless `labeljust` pins it to a side.
      * Flipped: the roles swap — x rides the RIGHT (or LEFT) border and
      * `labeljust` moves the label along canonical y. */
    def labelLp(bb: BB, flip: Boolean): (Double, Double) =
      if flip then
        val d = (if labelTop then (borderRightX(flip), borderRightY(flip))
                 else (borderLeftX(flip), borderLeftY(flip)))
        val x = if labelTop then bb.urx - d._1 / 2.0 else bb.llx + d._1 / 2.0
        val y = labelJust match
          case 'r' => bb.lly + d._2 / 2.0
          case 'l' => bb.ury - d._2 / 2.0
          case _   => (bb.lly + bb.ury) / 2.0
        (x, y)
      else
        val d = (if labelTop then (borderTopX, borderTopY) else (borderBottomX, borderBottomY))
        val y = if labelTop then bb.ury - d._2 / 2.0 else bb.lly + d._2 / 2.0
        val x = labelJust match
          case 'r' => bb.urx - d._1 / 2.0
          case 'l' => bb.llx + d._1 / 2.0
          case _   => (bb.llx + bb.urx) / 2.0
        (x, y)

  /** Cluster bounding box in final coordinates (assembled from the X solve
    * and the Y machinery — `GD_bb` after `dot_compute_bb`/translation). */
  final case class BB(llx: Double, lly: Double, urx: Double, ury: Double) derives CanEqual

  private val memo = GraphMemo[(Vector[CInfo], Map[String, Int])]()
  private def structure(g: RGraph): (Vector[CInfo], Map[String, Int]) = memo(g)(compute(g))

  /** All clusters, preorder (gv `GD_clust` emit/constraint order). */
  def clusters(g: RGraph): Vector[CInfo] = structure(g)._1

  /** Innermost-cluster index per layout-node *name* (real ids and `__v`
    * chain names). Absent ⇒ the node belongs to the root graph. */
  def clustOf(g: RGraph): Map[String, Int] = structure(g)._2

  /** The edges whose virtual-node chain comes from the `class2` of a
    * CLUSTER, not of the root. The indices are into the edges without
    * self-loops. Such an edge has its two ends in one cluster, at any depth:
    * `interclrep` of the root ignores an edge with its two ends in one
    * top-level cluster, and the `class2` of the deepest cluster that holds
    * the two ends makes the chain. Thus an edge between two sibling child
    * clusters of one cluster is in the set too. `incr_width` (class2.c)
    * reads `GD_nodesep` of that cluster, and gv does not set it on a
    * cluster (0). So each vnode of the chain keeps `lw = rw = 1`.
    */
  def chainInCluster(g: RGraph): Set[Int] =
    val cs = clusters(g)
    if cs.isEmpty then Set.empty
    else
      val cOf = clustOf(g)
      def top(c: Int): Int = { var k = c; while cs(k).parent >= 0 do k = cs(k).parent; k }
      val ends = g.edges.filter(e => e.tail != e.head)
      ends.indices.filter { i =>
        (cOf.get(ends(i).tail), cOf.get(ends(i).head)) match
          case (Some(a), Some(b)) => top(a) == top(b)
          case _                  => false
      }.toSet

  /** The subgraph tree after `node_induce` (rank.c:172).
    *
    * gv calls `node_induce(par, subg)` for each cluster `subg` that it
    * collapses: dot1 in `collapse_cluster` (rank.c:260), newrank in
    * `set_parent` (rank.c:486). `par` is the cluster (or the root) whose
    * level holds `subg`, also through plain subgraphs (`collapse_sets`
    * keeps `rg`). node_induce (rank.c:179-191) deletes from `subg` each
    * node that an earlier cluster of `par` holds: `ND_ranktype(n)` is
    * CLUSTER after `cluster_leader` (rank.c:242), or `agcontains` finds
    * the node in `GD_clust(par)[i]`. `agdelete` also removes the node from
    * each subgraph inside `subg`, with the edges of the node there. Thus a
    * node that two sibling clusters hold stays only in the first one.
    *
    * The tree has the shape and the order of [[RGraph.subgraphs]]. Only
    * `nodeIds` and `edgeIdxs` change: a subgraph loses the deleted nodes and
    * their edges, and its parent keeps them. When node_induce deletes no
    * node, the result is `g.subgraphs` itself.
    *
    * The walk goes into each subgraph. dot1 `collapse_sets` does not go into
    * a rank set, but a cluster with a node in a rank set is the 03 case
    * (`Rank.rankedImpl`). The port ranks that case with the newrank rules,
    * and newrank `compile_samerank` goes into each subgraph.
    *
    * The `ND_ranktype` test also deletes a node of an earlier rank set. That
    * is the 03 case too, and the port does not transcribe it.
    */
  def induced(g: RGraph): Vector[RSubgraph] = inducedMemo(g)(induce(g))
  private val inducedMemo = GraphMemo[Vector[RSubgraph]]()

  private def induce(g: RGraph): Vector[RSubgraph] =
    def transSet(s: RSubgraph): Set[String] =
      s.nodeIds.toSet ++ s.children.flatMap(transSet)
    def transEdges(s: RSubgraph): Set[Int] =
      s.edgeIdxs.toSet ++ s.children.flatMap(transEdges)
    // `keep`: the nodes of the nearest enclosing cluster after its
    // node_induce (each node at the root). `taken`: the nodes of the earlier
    // clusters of the level.
    def visit(s: RSubgraph, keep: String => Boolean, taken: mutable.Set[String]): RSubgraph =
      val all  = transSet(s)
      val held = all.filter(keep)
      val (nodes, kids) =
        if s.isCluster then
          val own = held.filterNot(taken)
          taken ++= own
          val level = mutable.Set.empty[String]
          (own, s.children.map(visit(_, own, level)))
        else (held, s.children.map(visit(_, keep, taken)))
      if nodes.size == all.size && kids.corresponds(s.children)(_ eq _) then s
      else
        // The direct members keep only the nodes of `nodes`. agdelete in a
        // child does not remove the node from this subgraph, thus a node or
        // an edge that only a child held before comes back here as a direct
        // member (a plain `subgraph s { cluster_b { x } }` keeps x when an
        // earlier cluster takes x from cluster_b).
        val listed  = kids.iterator.flatMap(transSet).toSet ++ s.nodeIds
        val listedE = kids.iterator.flatMap(transEdges).toSet ++ s.edgeIdxs
        def holds(i: Int): Boolean = nodes(g.edges(i).tail) && nodes(g.edges(i).head)
        val ns = s.nodeIds.filter(nodes) ++ g.nodes.iterator.map(_.id)
          .filter(n => nodes(n) && !listed(n))
        val es = s.edgeIdxs.filter(holds) ++ transEdges(s).toVector.sorted
          .filter(i => holds(i) && !listedE(i))
        s.copy(nodeIds = ns, edgeIdxs = es, children = kids)
    val root = mutable.Set.empty[String]
    val out  = g.subgraphs.map(visit(_, _ => true, root))
    if out.corresponds(g.subgraphs)(_ eq _) then g.subgraphs else out

  private def compute(g: RGraph): (Vector[CInfo], Map[String, Int]) =
    // Transitive node/edge membership per cluster (all descendant levels),
    // after node_induce. The node list is in the GLOBAL node order
    // (`g.nodes`, = AGSEQ), as cgraph `agfstnode(subg)` gives it. It is not
    // the order of the subgraph bodies: for `cluster_s { { a -> c } b }`
    // the list is a, c, b. Order's cluster nlist reads this order (200).
    def transSet(s: RSubgraph): Set[String] =
      s.nodeIds.toSet ++ s.children.flatMap(transSet)

    // Flatten the cluster tree: preorder, descending through non-cluster
    // subgraphs (a cluster inside a plain `{}` hangs off the same parent).
    // collapse_cluster (rank.c:261) returns for a cluster with no node
    // after node_induce, before make_new_cluster. Thus that cluster gets
    // no GD_clust entry: no box, no label, no ranks. Its inner clusters
    // have no node either, and dot1_rank does not go into it. newrank
    // `compile_samerank` returns for an empty subgraph (rank.c:567), and
    // `dot_mincross` (mincross.c:388-399) removes a top-level cluster that
    // node_induce made empty. A graph with no nodes gets no cluster,
    // because `dot_layout` (dotinit.c:517) calls `doDot` only for a graph
    // with nodes.
    val flat = Vector.newBuilder[(RSubgraph, Int)] // (cluster, parent idx)
    var count = 0
    def walk(s: RSubgraph, parentCl: Int): Unit =
      val here =
        if s.isCluster && transSet(s).nonEmpty then
          val idx = count
          flat += ((s, parentCl)); count += 1
          idx
        else parentCl
      s.children.foreach(walk(_, here))
    induced(g).foreach(walk(_, -1))
    val cls = flat.result()
    if cls.isEmpty then return (Vector.empty, Map.empty)

    val ranks = Rank.assign(g)

    def transNodes(s: RSubgraph): Vector[String] =
      val set = transSet(s)
      g.nodes.iterator.map(_.id).filter(set).toVector
    def transEdges(s: RSubgraph): Vector[Int] =
      (s.edgeIdxs ++ s.children.flatMap(transEdges)).distinct

    // mark_lowclusters: postorder (children before parent, siblings in
    // order); first mark wins ⇒ innermost cluster.
    val depth  = mutable.Map.empty[Int, Int]
    cls.zipWithIndex.foreach { case ((_, p), i) => depth(i) = if p < 0 then 0 else depth(p) + 1 }
    val postorder = cls.indices.sortBy(i => -depth(i)) // deepest first; stable ⇒ sibling order kept
    val clustOfB  = mutable.Map.empty[String, Int]

    // Real-edge index (tail≠head position) — the `__v{d}_{r}` naming key.
    val realEdgeIdx: Map[Int, Int] = // g.edges idx → dedge idx
      g.edges.iterator.zipWithIndex.filter { case (e, _) => e.tail != e.head }
        .map(_._2).zipWithIndex.toMap

    postorder.foreach { ci =>
      val (s, _) = cls(ci)
      transNodes(s).foreach(id => if !clustOfB.contains(id) then clustOfB(id) = ci)
      // vnodes of edges declared in this cluster (ED_to_virt chain marking)
      transEdges(s).foreach { eIx =>
        val e = g.edges(eIx)
        for
          d  <- realEdgeIdx.get(eIx)
          rt <- ranks.get(e.tail)
          rh <- ranks.get(e.head)
        do
          var r = math.min(rt, rh) + 1
          while r < math.max(rt, rh) do
            val nm = LayoutNode.Virtual(d, r).name
            if !clustOfB.contains(nm) then clustOfB(nm) = ci
            r += 1
      }
    }

    val infos = cls.zipWithIndex.map { case ((s, parent), ci) =>
      val nIds  = transNodes(s)
      val rs    = nIds.flatMap(ranks.get)
      // A cluster's label is measured in ITS OWN font (common_init_graph →
      // make_label with the subgraph's `fontsize`/`fontname`), not the
      // defaults — and `RSubgraph.attrs` already carries the enclosing
      // scope's graph attrs, so DOT inheritance comes for free.
      val fs = s.attrs.get("fontsize").flatMap(_.toDoubleOption).getOrElse(DefFontSize)
      // DEFAULT_FONTNAME. `FontMetrics.canon` folds "Times-Roman" ≡ "Times",
      // so the one string serves both the metrics and the svg family lookup.
      val fn = s.attrs.getOrElse("fontname", "Times-Roman")
      // An HTML label gets the box of its HTML layout (bold, font sizes,
      // <br/> lines, tables), as a node label does.
      val (lw, lh) =
        if s.label.nonEmpty then
          // `\G` in a cluster label is the name of the cluster
          // (strdup_and_subst_obj0 takes agnameof of the subgraph).
          NodeSize.graphLabelDimPt(s.label, s.labelHtml, fs, fn, NodeSize.LabelCtx.of(g).copy(graphName = s.id), g.images)
        else (0.0, 0.0)
      // input.c:844 — a cluster's labelloc defaults to TOP (the root's to
      // BOTTOM); labeljust takes only the first character.
      val top  = !s.attrs.get("labelloc").exists(_.startsWith("b"))
      val just = s.attrs.get("labeljust").flatMap(_.headOption).getOrElse('c')
      CInfo(s.id, s.label, parent, nIds,
        clustOfB.iterator.collect { case (nm, c) if c == ci => nm }.toSet,
        if rs.isEmpty then 0 else rs.min,
        if rs.isEmpty then 0 else rs.max,
        lw, lh, top, just, fs, fn, s.attrs.getOrElse("fontcolor", ""), s.labelHtml, s.seq)
    }
    (infos, clustOfB.toMap)

  /** Direct cluster children (indices) of cluster `ci` (-1 = root). */
  def childrenOf(g: RGraph, ci: Int): Vector[Int] =
    clusters(g).zipWithIndex.collect { case (c, i) if c.parent == ci => i }.toVector

  /** Final cluster bounding boxes, one per [[clusters]] entry:
    * x from the aux-graph `ln`/`rn` solve, y = rank centre ± cluster
    * `ht1`/`ht2` (position.c `dot_compute_bb`, non-root branch). */
  def bbs(g: RGraph): Vector[BB] =
    val cs = clusters(g)
    if cs.isEmpty then return Vector.empty
    val xb       = XCoord.clusterXBounds(g)
    val yi       = Coord.yInfo(g)
    val (_, yOf) = Coord.rankY(g)
    cs.zipWithIndex.map { (c, i) =>
      BB(xb(i)._1, yOf(c.maxRank).value - yi.clHt1(i),
         xb(i)._2, yOf(c.minRank).value + yi.clHt2(i))
    }

  /** A cluster's CANONICAL box mapped into the final frame (translate_bb's
    * corner mapping through the rankdir transform: LR/BT rotate, so the
    * (llx,ury)/(urx,lly) corner pair becomes the new LL/UR; RL and TB map
    * the LL/UR corners directly). `tf` = the writer's full transform
    * (rotation + translation) — identity+offset for TB. */
  def finalBB(g: RGraph, bb: BB, tf: (Double, Double) => (Double, Double)): BB =
    val (ll, ur) = Rank.rankdir(g) match
      case RankDir.LR | RankDir.BT => (tf(bb.llx, bb.ury), tf(bb.urx, bb.lly))
      case _                       => (tf(bb.llx, bb.lly), tf(bb.urx, bb.ury))
    BB(ll._1, ll._2, ur._1, ur._2)

end Cluster
