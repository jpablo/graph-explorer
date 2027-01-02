package org.jpablo.graphexplorer.graphviz.layout

import org.jpablo.graphexplorer.graphviz.model.{Attrs, RGraph, RSubgraph}
import scala.collection.mutable

/** Phase 1 of the `dot` pipeline: cycle breaking + rank assignment.
  *
  * Ports `lib/dotgen/acyclic.c` (DFS back-edge reversal); ranks are then
  * assigned by the true [[NetworkSimplex]] kernel with TB balance (`balance=1`),
  * matching `rank.c`/`ns.c` (gv 13.0.1). (The earlier longest-path stand-in
  * and its M2 deferral are retired — see PORT.md §5.2.)
  */
object Rank:

  /** A directed edge in the working (post-acyclic) graph. */
  final case class DEdge(tail: String, head: String, minlen: Int) derives CanEqual

  private[layout] def minlenOf(attrs: Attrs): Int =
    attrs.get("minlen").flatMap(_.toIntOption).getOrElse(1)

  /** `GD_has_labels(g) & EDGE_LABEL`: any edge carries a non-empty `label`.
    * A self-loop counts too (common_init_edge sets the flag for each edge
    * with a label). Triggers `edgelabel_ranks` rank-doubling (rank.c). */
  def hasEdgeLabel(g: RGraph): Boolean =
    g.edges.exists(e => e.attrs.get("label").exists(_.nonEmpty))

  /** `GD_rankdir`: const.h RANKDIR_TB=0/LR=1/BT=2/RL=3. */
  def rankdir(g: RGraph): RankDir = RankDir.fromAttr(g.rootAttrs.get("rankdir"))

  /** `GD_flip`: the rank axis is horizontal (LR/RL) ⇒ node w/h are swapped
    * for layout (`gv_nodesize(n, flip)`). */
  def flip(g: RGraph): Boolean = rankdir(g).isFlipped

  /** Reverse back edges via DFS, exactly as Graphviz `acyclic`/`dfs`:
    * roots visited in node-declaration order; an out-edge to a node currently
    * on the DFS stack is reversed (and not recursed into).
    */
  /** `constraint=false` (mapbool) — the edge exists for routing/mincross but
    * is ABSENT from the ranking graph (class1.c skips it): no acyclic
    * traversal or reversal, no rank constraint. Default true. */
  private[layout] def constrained(attrs: org.jpablo.graphexplorer.graphviz.model.Attrs): Boolean =
    attrs.get("constraint") match
      case Some(v) =>
        v.toLowerCase match
          case "false" | "no" => false
          case other          => other.toIntOption.forall(_ > 0)
      case None => true

  private def acyclic(g: RGraph, minlenScale: Int): Vector[DEdge] =
    val edges  = g.edges.filter(e => e.tail != e.head) // self-loops don't rank
    val outIdx = mutable.LinkedHashMap.empty[String, mutable.ArrayBuffer[Int]]
    g.nodes.foreach(n => outIdx(n.id) = mutable.ArrayBuffer.empty)
    edges.zipWithIndex.foreach { case (e, i) =>
      if constrained(e.attrs) then
        outIdx.getOrElseUpdate(e.tail, mutable.ArrayBuffer.empty) += i
    }
    // agfstout order (cgraph agedgeseqcmpf): a node's out-edges iterate by
    // (HEAD-node declaration seq, edge seq) — NOT edge-declaration order.
    // Coincides with declaration order unless heads are named out of node
    // order (fsm/logo examples); a different DFS order breaks different
    // back edges ⇒ different ranks.
    val nodeSeq: Map[String, Int] = g.nodes.iterator.map(_.id).zipWithIndex.toMap
    outIdx.values.foreach { buf =>
      val sorted = buf.sortBy(i => (nodeSeq.getOrElse(edges(i).head, Int.MaxValue), i))
      buf.clear(); buf ++= sorted
    }
    val reversed = mutable.Set.empty[Int]
    val mark     = mutable.Set.empty[String]
    val onStack  = mutable.Set.empty[String]
    // dfs (acyclic.c) is a loop, because a path can have all the nodes.
    val path     = mutable.Stack.empty[DfsFrame[String, Int]]

    def enter(n: String): Unit =
      if !mark(n) then
        mark += n
        onStack += n
        path.push(DfsFrame(n, outIdx.getOrElse(n, mutable.ArrayBuffer.empty)))

    g.nodes.foreach { n =>
      enter(n.id)
      while path.nonEmpty do
        val f = path.top
        if f.i < f.items.length then
          val i = f.items(f.i)
          val w = edges(i).head
          f.i += 1
          if onStack(w) then reversed += i // back edge → reverse, don't go into it
          else enter(w)
        else
          onStack -= f.node
          path.pop()
    }

    edges.zipWithIndex.map { case (e, i) =>
      val ml = minlenOf(e.attrs) * minlenScale // edgelabel_ranks: ED_minlen*=2
      if reversed(i) then DEdge(e.head, e.tail, ml) else DEdge(e.tail, e.head, ml)
    }

  /** The rank kind of a subgraph: rank_set_class and rankset_kind (rank.c).
    * Both read `agget(S, "rank")` and accept only an exact match of same,
    * min, source, max or sink. Any other value is not a rank set.
    *
    * The value is [[RSubgraph.attrs]]: the value that the subgraph got when
    * cgraph made it (from the root or a parent subgraph), or its own value.
    * A root `rank` that comes after a subgraph does not go to that subgraph
    * (cgraph `unviewsubgraphsattr`). Thus [[RSubgraph.rank]] and the root
    * value are not the correct source here. */
  private def rankKind(s: RSubgraph): Option[String] = rankKind(s.attrs.get("rank"))
  private[layout] def rankKind(value: Option[String]): Option[String] =
    value.filter(Set("same", "min", "source", "max", "sink"))

  /** The nodes of a subgraph and of all its nested subgraphs. */
  private[layout] def transNodes(s: RSubgraph): Set[String] =
    s.nodeIds.toSet ++ s.children.flatMap(transNodes)

  /** The rank sets of the global level: union-find leaders for every rank
    * set (the solve puts all members of a set on one rank), plus the
    * extreme sets. All min and source members collapse into one `minset`,
    * all max and sink members into one `maxset`. `slenX` (`slenY`) is 1 when
    * a source (sink) set exists, else 0 (the `minmax_edges` slen). With no
    * rank set, each node is its own leader.
    *
    * Only [[rankedGlobal]] (the 03 exception) uses this walk. It goes through
    * the subgraphs as dot2 `compile_samerank` does:
    *   - It goes into each subgraph, also into a set or a cluster.
    *   - A cluster can be a set too (`rankset_kind` does not exclude it).
    *   - The kind comes from [[rankKind]]. An unknown value is not a set.
    *   - The members of a set are ALL nodes of the subgraph (`union_all`
    *     with `agfstnode`), also the nodes of its nested subgraphs, in the
    *     global node order.
    *   - The root is not a set.
    * It is not dot2: one minset and one maxset serve the whole graph, also for
    * a set in a cluster. [[NewRank]] is the transcription of dot2. The dot1
    * rule for `slenX` and `slenY` is different (see [[rankedDot1]]).
    * dot1 graphs use the collapse_sets walk of [[rankedDot1]]. */
  final case class RankSets(
      leader:  String => String,
      minset:  Option[String], // leader of the min/source union
      maxset:  Option[String], // leader of the max/sink union
      slenX:   Int,            // source ⇒ 1 (strict), min ⇒ 0
      slenY:   Int             // sink ⇒ 1, max ⇒ 0
  )

  /** UF_find: the root of `x`. Each node on the way then gets this root as its
    * parent. It is a loop, because the unions do not compare the sizes, and thus
    * a chain of parents can be as long as the graph. */
  private def findRoot(parent: mutable.Map[String, String], x: String): String =
    var root = x
    var p    = parent.getOrElse(root, root)
    while p != root do { root = p; p = parent.getOrElse(root, root) }
    var n = x
    while n != root do { val next = parent(n); parent(n) = root; n = next }
    root

  private def rankConstraints(g: RGraph): RankSets =
    val parent = mutable.Map.empty[String, String]
    def find(x: String): String = findRoot(parent, x)
    def union(a: String, b: String): Unit =
      val (ra, rb) = (find(a), find(b))
      if ra != rb then parent(ra) = rb
    val minMembers = mutable.ArrayBuffer.empty[String] // min + source
    val maxMembers = mutable.ArrayBuffer.empty[String] // max + sink
    var slenX = 0; var slenY = 0
    // A `rank` of the root or of a parent subgraph goes to each subgraph
    // that cgraph makes after it (RSubgraph.attrs): a root `graph
    // [rank=same]` before the subgraphs makes each of them a set (the 167
    // grid). The root itself is not a set here. The subgraphs come from
    // Cluster.induced: compile_samerank reads a set (`union_all`) after the
    // node_induce of each cluster around it (set_parent, rank.c:486).
    def walk(subs: Vector[RSubgraph]): Unit = subs.foreach { s =>
      rankKind(s).foreach { rt =>
        // union_all walks agfstnode(subg): all nodes of the subgraph, also
        // the nodes of its nested subgraphs, in the GLOBAL node order
        // (AGSEQ), not in the body order.
        val own     = transNodes(s)
        val members = g.nodes.iterator.map(_.id).filter(own).toVector
        members.reduceLeftOption { (a, b) => union(a, b); b } // collapse this set
        rt match
          case "min"                => minMembers ++= members
          case "source"             => minMembers ++= members; slenX = 1
          case "max"                => maxMembers ++= members
          case "sink"               => maxMembers ++= members; slenY = 1
          case _                    => () // same
      }
      walk(s.children)
    }
    walk(Cluster.induced(g))
    // Fuse all min/source members into one set, all max/sink into one.
    minMembers.reduceLeftOption { (a, b) => union(a, b); b }
    maxMembers.reduceLeftOption { (a, b) => union(a, b); b }
    RankSets(find, minMembers.headOption.map(find), maxMembers.headOption.map(find), slenX, slenY)

  /** Post-acyclic directed edges plus normalised ranks (min rank = 0),
    * computed by the network-simplex kernel with TB balance. Acyclic +
    * the returned working edges stay on the *original* nodes (Order builds its
    * virtual chains from them); the `rank=same` collapse applies only to the
    * NS solve, whose leader ranks are then expanded back to every member.
    */
  private val rankedMemo = GraphMemo[(Map[String, Int], Vector[DEdge])]()
  def ranked(g: RGraph): (Map[String, Int], Vector[DEdge]) = rankedMemo(g) {
    g.filledFrom match
      case None => rankedImpl(g)
      case Some(from) =>
        val (ranks, dedges) = ranked(from.source)
        (ranks ++ from.addedRanks, dedges)
  }

  /** The graph has `NEW_RANK` in `GD_flags` (rank.c:450). */
  private[layout] def newrank(g: RGraph): Boolean = mapbool(g.rootAttrs.get("newrank"))

  private def mapbool(v: Option[String]): Boolean = v.exists { s =>
    s.toLowerCase match
      case "true" | "yes" => true
      case "false" | "no" => false
      case other          => other.toIntOption.exists(_ > 0)
  }

  /** dot_rank (rank.c:449): `newrank` ⇒ dot2_rank ([[NewRank]]); otherwise
    * dot1_rank ([[rankedDot1]]), for a graph with or without clusters.
    * Clusters rank RECURSIVELY (interior solve + collapse to a leader +
    * interclust1 slack edges).
    *
    * EXCEPTION (don't-port-the-bug, 03): gv's dot1 cannot lay out a rank
    * set S that has a member in a FOREIGN cluster C. S is a plain subgraph
    * with a [[rankKind]], a member is a node of S or of a nested subgraph
    * of S, and C is foreign when C is not an ancestor of S in the subgraph
    * tree. A cluster inside S is foreign too. For such a graph, gv 13.0.1
    * drops the set, deletes the member from C, does not draw C, or gives
    * the 0×0 drawing of 03 (PORT.md §0 item 7). The port then uses
    * one global level ([[rankedGlobal]]). ClusterSpec gates each such case
    * against its newrank twin (03b, 261b–267b).
    *
    * A DEGENERATE LEVEL is a second exception. When a node is in a min set
    * and in a max set of one level, each node of the level must be on the
    * least rank and on the greatest rank. Thus the level has one rank. gv's
    * dot1 makes a cycle there (minmax_edges2 adds `minset → n → maxset`, and
    * the two are one node). It reports "trouble in init_rank" and draws wrong
    * ranks. dot2 has a rule for it ("a cluster may become degenerate"), and
    * the two rankers here use the same rule. */
  private def rankedImpl(g: RGraph): (Map[String, Int], Vector[DEdge]) =
    if newrank(g) then NewRank.ranked(g)
    else if foreignClusterRankSet(g) then rankedGlobal(g)
    else rankedDot1(g)

  /** True when a plain subgraph S with a [[rankKind]] has a node in a
    * cluster that is not an ancestor of S (see [[rankedImpl]]). The
    * ancestor test uses reference identity, because [[RSubgraph]] has
    * structural equality. The members come from [[Cluster.induced]]: gv
    * collapses a set inside a cluster after the node_induce of that
    * cluster, thus a node that an earlier sibling cluster took is not in
    * the set. */
  private def foreignClusterRankSet(g: RGraph): Boolean =
    val subs     = Cluster.induced(g)
    val clusters = Vector.newBuilder[RSubgraph]
    def collect(s: RSubgraph): Unit =
      if s.isCluster then clusters += s
      s.children.foreach(collect)
    subs.foreach(collect)
    val clusterNodes = clusters.result().map(c => (c, transNodes(c)))
    def walk(s: RSubgraph, ancestors: List[RSubgraph]): Boolean =
      val foreign = !s.isCluster && rankKind(s).isDefined && {
        val members = transNodes(s)
        clusterNodes.exists { (c, inC) =>
          !ancestors.exists(_ eq c) && members.exists(inC)
        }
      }
      foreign || s.children.exists(walk(_, s :: ancestors))
    subs.exists(walk(_, Nil))

  // ED_weight = late_int(weight, default 1, FLOOR 0) — atoi truncates
  // fractions. Shared by the dot1 interclust weights and the global
  // ranking edges (TB_balance's inweight==outweight test reads it).
  private[layout] def weightOf(a: Attrs): Int =
    a.get("weight").flatMap(_.toDoubleOption).map(w => math.max(0, w.toInt)).getOrElse(1)

  /** dot_init_edge (dotinit.c:63): when the tail and the head have the same
    * non-empty `group`, ED_weight gets ×100 and ED_xpenalty gets CL_CROSS. */
  private[graphviz] def sameGroup(e: org.jpablo.graphexplorer.graphviz.model.REdge, g: RGraph): Boolean =
    val grp = groupMemo(g)(g.nodes.iterator.map(n => n.id -> n.attrs.get("group").getOrElse("")).toMap)
    val tg  = grp.getOrElse(e.tail, "")
    tg.nonEmpty && tg == grp.getOrElse(e.head, "")
  private val groupMemo = GraphMemo[Map[String, String]]()

  /** The ED_weight factor of dot_init_edge (dotinit.c:63): 100 for a
    * [[sameGroup]] edge, else 1. A `constraint=false` edge (nonconstraint_edge)
    * then gets weight 0, so its factor is 0. */
  private[graphviz] def initWeightFactor(e: org.jpablo.graphexplorer.graphviz.model.REdge, g: RGraph): Int =
    if !constrained(e.attrs) then 0 else if sameGroup(e, g) then 100 else 1

  /** ED_xpenalty of dot_init_edge (dotinit.c:65): 0 for a `constraint=false`
    * edge, CL_CROSS (1000) for a [[sameGroup]] edge, else 1. mincross counts
    * crossings by the product of the xpenalties, and `medians` skips an edge
    * with xpenalty 0 (mincross.c:1705). */
  private[graphviz] def initXpenalty(e: org.jpablo.graphexplorer.graphviz.model.REdge, g: RGraph): Long =
    if !constrained(e.attrs) then 0L else if sameGroup(e, g) then 1000L else 1L

  /** rank1 (rank.c:373): the NS runs per CONNECTED COMPONENT (gv
    * `decompose(g,0)` + the comp loop). Feeding a disconnected graph to one
    * solve leaves everything beyond the feasible tree's component at its
    * init_rank floor (pprof: an isolated cluster leader + the call tree —
    * N16 stuck at its minimum feasible rank). Each component normalizes to
    * rank 0 independently, exactly like gv's per-comp `rank()` calls. */
  /** A synthetic slack node from `interclust1` — never a NORMAL node, so
    * `scan_and_normalize` must not anchor on it (see [[NetworkSimplex.solve]]'s
    * `isNormal`). */
  private def isSlackNode(n: String): Boolean = n.startsWith("%slack:")

  private def solvePerComponent(
      nodes: Vector[String], edges: Vector[NetworkSimplex.NSEdge],
      balance: NSBalance, tbOrder: Vector[String] = Vector.empty
  ): Map[String, Int] =
    val parent = mutable.HashMap.empty[String, String]
    def find(x: String): String = findRoot(parent, x)
    def union(a: String, b: String): Unit =
      val (ra, rb) = (find(a), find(b))
      if ra != rb then parent(ra) = rb
    edges.foreach(e => union(e.tail, e.head))
    val compOf = nodes.iterator.map(n => n -> find(n)).toMap
    // components in first-appearance order over the node list
    val roots = mutable.LinkedHashSet.empty[String]
    nodes.foreach(n => roots += compOf(n))
    if roots.size <= 1 then
      NetworkSimplex.solve(nodes, edges, balance = balance, tbOrder = tbOrder,
        isNormal = n => !isSlackNode(n))
    else
      val out = Map.newBuilder[String, Int]
      roots.foreach { r =>
        val ns = nodes.filter(compOf(_) == r)
        val nsSet = ns.toSet
        val es = edges.filter(e => nsSet(e.tail))
        out ++= NetworkSimplex.solve(ns, es, balance = balance, tbOrder = tbOrder.filter(nsSet),
          isNormal = n => !isSlackNode(n))
      }
      out.result()

  /** The class1 fast graph of one ranking level (fastgr.c). It has one fast
    * edge for each (tail, head) pair: `make` is `virtual_edge`, or
    * `merge_oneway` when the pair has an edge (minlen max, weight sum, the
    * edge keeps its position). The out and in lists keep the gv order, also
    * after `reverse`. [[rankedGlobal]] and each level of [[rankedDot1]] use
    * it. */
  private final class FastGraph:
    val tail   = mutable.ArrayBuffer.empty[String]
    val head   = mutable.ArrayBuffer.empty[String]
    val minlen = mutable.ArrayBuffer.empty[Int]
    val weight = mutable.ArrayBuffer.empty[Int]
    val alive  = mutable.ArrayBuffer.empty[Boolean]
    private val outL   = mutable.HashMap.empty[String, mutable.ArrayBuffer[Int]]
    private val inL    = mutable.HashMap.empty[String, mutable.ArrayBuffer[Int]]
    private val byPair = mutable.HashMap.empty[(String, String), Int]

    def out(n: String): mutable.ArrayBuffer[Int] =
      outL.getOrElseUpdate(n, mutable.ArrayBuffer.empty)
    def in(n: String): mutable.ArrayBuffer[Int] =
      inL.getOrElseUpdate(n, mutable.ArrayBuffer.empty)
    def has(t: String, h: String): Boolean = byPair.contains((t, h))

    def make(t: String, h: String, ml: Int, w: Int): Unit =
      byPair.get((t, h)) match
        case Some(i) => minlen(i) = math.max(minlen(i), ml); weight(i) += w
        case None    => add(t, h, ml, w)

    /** `virtual_edge` with no merge: the edge is always new. */
    def add(t: String, h: String, ml: Int, w: Int): Unit =
      val i = tail.length
      tail += t; head += h; minlen += ml; weight += w; alive += true
      out(t) += i; in(h) += i
      byPair((t, h)) = i

    // zapinlist (fastgr.c): swap-remove. The LAST member fills the hole.
    private def zap(buf: mutable.ArrayBuffer[Int], e: Int): Unit =
      val j = buf.indexOf(e)
      if j >= 0 then { buf(j) = buf(buf.length - 1); buf.remove(buf.length - 1) }

    /** reverse_edge (acyclic.c:20): delete the fast edge, then merge it into
      * the opposite fast edge, or make that edge. A new edge goes to the END
      * of the lists of its ends and of the creation order. */
    def reverse(e: Int): Unit =
      alive(e) = false
      zap(out(tail(e)), e)
      zap(in(head(e)), e)
      byPair.remove((tail(e), head(e)))
      make(head(e), tail(e), minlen(e), weight(e))

    /** minmax_edges (rank.c:316): reverse each fast out-edge of maxset (it
      * becomes a sink) and each fast in-edge of minset (it becomes a
      * source), always `list[0]` until the list is empty. */
    def minmax(minset: Option[String], maxset: Option[String]): Unit =
      maxset.foreach { mx => val o = out(mx); while o.nonEmpty do reverse(o(0)) }
      minset.foreach { mn => val i = in(mn); while i.nonEmpty do reverse(i(0)) }

    /** decompose(g, 0) (decomp.c): the connected components, each in the
      * order of `search_component`. The seeds come in the given order. The
      * walk takes the OUT-edges before the IN-edges, each list in its own
      * order. */
    def decompose(seeds: Iterable[String]): Vector[Vector[String]] =
      val done  = mutable.Set.empty[String]
      val comps = Vector.newBuilder[Vector[String]]
      seeds.foreach { s =>
        if !done(s) then
          val comp = Vector.newBuilder[String]
          val stk  = mutable.Stack(s)
          while stk.nonEmpty do
            val n = stk.pop()
            if !done(n) then
              done += n; comp += n
              in(n).reverseIterator.foreach(e => if !done(tail(e)) then stk.push(tail(e)))
              out(n).reverseIterator.foreach(e => if !done(head(e)) then stk.push(head(e)))
          comps += comp.result()
      }
      comps.result()

    /** acyclic (acyclic.c:32) on the fast graph, with DFS seeds in `order`.
      * An out-edge to a head on the stack is reversed in place. The swap
      * puts the LAST edge in that slot, and gv's `i--` examines the slot
      * again. The dfs is a loop, because a path can have all the nodes. */
    def acyclic(order: Iterable[String]): Unit =
      val mark    = mutable.Set.empty[String]
      val onStack = mutable.Set.empty[String]
      val path    = mutable.Stack.empty[DfsFrame[String, Int]]
      def enter(n: String): Unit =
        if !mark(n) then
          mark += n; onStack += n
          path.push(DfsFrame(n, out(n)))
      order.foreach { seed =>
        enter(seed)
        while path.nonEmpty do
          val f = path.top
          if f.i < f.items.length then
            val e = f.items(f.i)
            val w = head(e)
            if onStack(w) then reverse(e) // examine slot i again
            else { f.i += 1; enter(w) }
          else
            onStack -= f.node
            path.pop()
      }

    /** minmax_edges2 (rank.c): for each root `n` in `roots` order, an edge
      * `n → maxset` (minlen slenY) when n has no out-edge, and an edge
      * `minset → n` (minlen slenX) when n has no in-edge. Both have weight
      * 0. The test reads the lists as they are at that time, so an edge
      * that an earlier node added counts. True when it adds an edge. */
    def minmax2(roots: Iterable[String], minset: Option[String], maxset: Option[String],
                slenX: Int, slenY: Int): Boolean =
      var added = false
      if minset.isDefined || maxset.isDefined then
        roots.foreach { n =>
          maxset.foreach { mx =>
            if out(n).isEmpty && n != mx then { add(n, mx, slenY, 0); added = true }
          }
          minset.foreach { mn =>
            if in(n).isEmpty && n != mn then { add(mn, n, slenX, 0); added = true }
          }
        }
      added

    /** The live fast edges in creation order: the NS builds each node's
      * ND_out and ND_in from this order. */
    def nsEdges: Vector[NetworkSimplex.NSEdge] =
      tail.indices.iterator.filter(alive)
        .map(i => NetworkSimplex.NSEdge(tail(i), head(i), minlen(i), weight(i)))
        .toVector
  end FastGraph

  /** dot1_rank (rank.c:429) for the root and, through collapse_cluster, for
    * each cluster. Each level L does:
    *
    *   1. collapse_sets(L): walk the subgraphs of L in order. A cluster
    *      (is_cluster comes first) gets its own dot1_rank, then its members
    *      union to its leader. A rank set (`agget(S, "rank")` is same, min,
    *      max, source or sink) unions its members to its first member (in
    *      cgraph AGSEQ, with the nodes of nested subgraphs). min and source
    *      sets union into the minset of L, max and sink sets into the maxset
    *      of L. Each set writes its kind on its members (ND_ranktype). The
    *      walk goes into a plain subgraph, but not into a set or a cluster.
    *   2. class1(L): for each edge of L, t and h are the UF roots of its
    *      ends. An edge with t == h is skipped (it is flat, or it is inside
    *      a child cluster). An edge with an end in a child cluster becomes a
    *      SLACK node v with two aux edges (interclust1, class1.c:31):
    *      v → t (minlen t_len, weight CL_BACK·w) and v → h (h_len, w), with
    *      offset = minlen + t_local − h_local. The aux edges go to the UF
    *      ROOTS, so the slack edge of a set member goes to the set root.
    *      Each other edge merges into the fast edge of (t, h).
    *   3. minmax_edges, decompose, acyclic on the fast graph in decompose
    *      order, minmax_edges2 (decompose again when it adds an edge). The
    *      distance to the minset (maxset) is strict only when its root has
    *      the kind source (sink) after the last set (550–555).
    *   4. rank1: the NS for each connected component. TB balance only when
    *      L has no child cluster (rank.c:382).
    *   5. expand_ranksets: each member's rank is its root's rank plus its
    *      local rank in its child cluster.
    *   6. cluster_leader: the LAST normal node with rank 0 in GD_nlist(L).
    *      GD_nlist is the list of the last component, and only UF roots are
    *      in it.
    *
    * The working edges stay on the original nodes (Order makes its virtual
    * chains from them). The lowest level that has both ends of an edge sets
    * the orientation of the edge. */
  private def rankedDot1(g: RGraph): (Map[String, Int], Vector[DEdge]) =
    val minlenScale = if hasEdgeLabel(g) then 2 else 1
    val realEdges   = g.edges.filter(e => e.tail != e.head)
    val nodeSeq     = g.nodes.iterator.map(_.id).zipWithIndex.toMap
    // agfstout order (cgraph agedgeseqcmpf): the out-edges of a node by
    // (head seq, edge seq).
    val outEdges: Map[String, Vector[Int]] =
      realEdges.indices.toVector.groupBy(i => realEdges(i).tail).map { (t, is) =>
        t -> is.sortBy(i => (nodeSeq.getOrElse(realEdges(i).head, Int.MaxValue), i))
      }

    // The transitive nodes of a subgraph, in the GLOBAL node order (=
    // AGSEQ), as cgraph `agfstnode(subg)` gives them, not in body order.
    // This order is the dot1 nlist: it sets the decompose seeds, the
    // acyclic order and the cluster leader.
    def transSet(s: RSubgraph): Set[String] = transNodes(s)
    def allNodes(s: RSubgraph): Vector[String] =
      val set = transSet(s)
      g.nodes.iterator.map(_.id).filter(set).toVector

    // collapse_sets(L): the child clusters and the rank sets of a level.
    // rank_set_class (rank.c) gives the kind of a set (see rankKind).
    def collapseSets(subs: Vector[RSubgraph]): (Vector[RSubgraph], Vector[(RSubgraph, String)]) =
      val clusters = Vector.newBuilder[RSubgraph]
      val sets     = Vector.newBuilder[(RSubgraph, String)]
      def walk(ss: Vector[RSubgraph]): Unit = ss.foreach { s =>
        if s.isCluster then clusters += s
        else rankKind(s) match
          case Some(k) => sets += ((s, k))
          case None    => walk(s.children)
      }
      walk(subs)
      (clusters.result(), sets.result())

    // The orientation of each edge for Order/Spline. The level that ranks
    // the edge sets it: Reversed (acyclic or minmax_edges reversed the
    // fast edge) or Slack (the edge goes in or out of a child cluster).
    // Other edges keep the declared direction.
    val Reversed = 1; val Slack = 2
    val orient = mutable.HashMap.empty[Int, Int]

    /** dot1_rank(L): (the cluster leader, member → local rank). */
    def rankLevel(
        levelId: String, nodes: Vector[String], subs: Vector[RSubgraph]
    ): (String, Map[String, Int]) =
      val inLevel = nodes.toSet
      val (clusters, sets) = collapseSets(subs)
      // collapse_cluster (rank.c:261) returns at once for a cluster with no
      // nodes after node_induce. The subgraphs come from Cluster.induced,
      // thus a node of an earlier sibling cluster is not in `c` any more.
      val kids = clusters.filter(c => transSet(c).exists(inLevel))
      val childLeader = mutable.HashMap.empty[String, String]
      val childLocal  = mutable.HashMap.empty[String, Int]
      kids.foreach { c =>
        val (ld, loc) = rankLevel(c.id, allNodes(c), c.children)
        allNodes(c).foreach(m => childLeader(m) = ld)
        childLocal ++= loc
      }

      // collapse_rankset (rank.c:106). A member of a child cluster stays in
      // the cluster: a set with a member in a foreign cluster is the 03 case
      // (see rankedImpl).
      val parent = mutable.HashMap.empty[String, String]
      def find(x: String): String = findRoot(parent, x)
      // UF_union (utils.c:110): the root of u stays a root, and it is the
      // result. UF_union(u, u) gives u, also when u is not a root.
      def union(u: String, v: String): String =
        if u == v then u
        else
          val (ru, rv) = (find(u), find(v))
          if ru != rv then parent(rv) = ru
          ru
      // GD_minset and GD_maxset. The first min (max) set gives its first
      // member, and an earlier set can have a different root for that node.
      var minset = Option.empty[String]; var maxset = Option.empty[String]
      // ND_ranktype: the kind of the last set that wrote the node.
      val rankType = mutable.HashMap.empty[String, String]
      sets.foreach { (s, kind) =>
        val members = allNodes(s).filter(n => inLevel(n) && !childLeader.contains(n))
        members.headOption.foreach { u =>
          members.iterator.drop(1).foreach(union(u, _))
          members.foreach(rankType(_) = kind)
          kind match
            case "min" | "source" =>
              val m = minset.fold(u)(union(_, u))
              if kind == "source" then rankType(m) = kind
              minset = Some(m)
            case "max" | "sink" =>
              val m = maxset.fold(u)(union(_, u))
              if kind == "sink" then rankType(m) = kind
              maxset = Some(m)
            case _ => ()
        }
      }
      // mark_clusters: UF_setname makes the child leader the root.
      def lead(n: String): String = childLeader.getOrElse(n, find(n))

      // class1 (class1.c): the tails in agfstnode(L) order, the out-edges in
      // agfstout order. The aux edges of a slack node are fast edges too.
      val fg        = FastGraph()
      val slack     = mutable.ArrayBuffer.empty[String]
      val pairOf    = mutable.ArrayBuffer.empty[(Int, String, String)]
      nodes.foreach { n =>
        outEdges.getOrElse(n, Vector.empty).foreach { i =>
          val e = realEdges(i)
          if inLevel(e.head) && constrained(e.attrs) then
            val t = lead(e.tail); val h = lead(e.head)
            if t != h then
              val ml = minlenOf(e.attrs) * minlenScale
              // class1 merge: ED_weight starts at the `weight` ATTR and the
              // merge adds the weights of duplicates (pprof's weight=94).
              val w  = weightOf(e.attrs) * initWeightFactor(e, g)
              if childLeader.contains(e.tail) || childLeader.contains(e.head) then
                orient(i) = Slack
                val off = ml + childLocal.getOrElse(e.tail, 0) - childLocal.getOrElse(e.head, 0)
                val (tLen, hLen) = if off > 0 then (0, off) else (-off, 0)
                val v = s"%slack:$levelId:${slack.length}"
                slack += v
                fg.make(v, t, tLen, 10 * w) // CL_BACK
                fg.make(v, h, hLen, w)
              else
                fg.make(t, h, ml, w)
                pairOf += ((i, t, h))
        }
      }

      val mn = minset.map(find); val mx = maxset.map(find)
      // A degenerate level (see rankedImpl): each leader gets rank 0. A child
      // cluster keeps the ranks that it has inside.
      if mn.isDefined && mn == mx then
        return (mn.get, nodes.iterator.map(m => m -> childLocal.getOrElse(m, 0)).toMap)
      // minmax_edges (rank.c:331): only the type of the root decides. A later
      // min or same set that has the root of a source set makes slenX 0 again.
      // For slenY, a later max or same set does this.
      val slenX = if mn.flatMap(rankType.get).contains("source") then 1 else 0
      val slenY = if mx.flatMap(rankType.get).contains("sink") then 1 else 0
      fg.minmax(mn, mx)
      // decompose(L, 0): the seeds are the UF roots in agfstnode(L) order.
      // acyclic walks GD_nlist AFTER decompose put it in component DFS
      // order. The seed order decides which back edge of a cycle is
      // reversed: in 191 the SignatureLayoutType ⇄ FieldSpecType ⇄
      // SignatureLayoutCompanion triangle, gv enters at the Companion and
      // reverses FST→SLC.
      val roots = nodes.filter(n => lead(n) == n)
      var comps = fg.decompose(roots)
      fg.acyclic(comps.flatten)
      pairOf.foreach((i, t, h) => if !fg.has(t, h) then orient(i) = Reversed)
      if fg.minmax2(roots, mn, mx, slenX, slenY) then comps = fg.decompose(roots)

      // rank1 (rank.c:373): one NS for each component, and GD_nlist is the
      // component list in decompose order, with the slack nodes where the
      // walk found them. init_graph, init_rank and feasible_tree walk that
      // list, so it decides between two rank sets with the same cost (an
      // inter-cluster cycle can have its back edge at two places).
      val balanced = kids.isEmpty
      val edges    = fg.nsEdges
      val solved   = comps.iterator.flatMap { comp =>
        val inComp = comp.toSet
        NetworkSimplex.solve(comp, edges.filter(e => inComp(e.tail)),
          balance = if balanced then NSBalance.TopBottom else NSBalance.None,
          tbOrder = if balanced then comp else Vector.empty,
          isNormal = n => !isSlackNode(n))
      }.toMap
      val local = nodes.iterator.map { m =>
        m -> (solved.getOrElse(lead(m), 0) + childLocal.getOrElse(m, 0))
      }.toMap
      // An empty level is only the root of an empty graph: it has no leader.
      val leader = comps.lastOption.getOrElse(roots)
        .filter(n => !isSlackNode(n) && solved.getOrElse(n, 0) == 0)
        .lastOption.orElse(nodes.headOption).getOrElse("")
      (leader, local)

    val (_, ranks) = rankLevel("$root", g.nodes.map(_.id), Cluster.induced(g))

    // Slack (cluster-crossing) edges follow the FINAL rank comparison
    // (class2's backward-edge handling). Flat edges keep the declared
    // direction.
    val wedges = realEdges.zipWithIndex.map { (e, i) =>
      val ml = minlenOf(e.attrs) * minlenScale
      orient.get(i) match
        case Some(Slack) if ranks(e.tail) > ranks(e.head) => DEdge(e.head, e.tail, ml)
        case Some(Reversed)                               => DEdge(e.head, e.tail, ml)
        case _                                            => DEdge(e.tail, e.head, ml)
    }
    (ranks, wedges)

  /** The global ranking for the 03 exception (see [[rankedImpl]]): one
    * level, with clusters as plain subgraphs. It keeps the older order rules
    * (decompose before minmax_edges, a minmax_edges2 test on the edges before
    * the additions), because the 03b newrank gate is byte-exact with them. */
  private def rankedGlobal(g: RGraph): (Map[String, Int], Vector[DEdge]) =
    val wedges0 = acyclic(g, if hasEdgeLabel(g) then 2 else 1)
    val rs      = rankConstraints(g)
    val leader  = rs.leader
    // A degenerate level (see rankedImpl): all the nodes get one rank, and
    // each edge keeps its direction.
    if rs.minset.isDefined && rs.minset == rs.maxset then
      val scale = if hasEdgeLabel(g) then 2 else 1
      return (
        g.nodes.iterator.map(_.id -> 0).toMap,
        g.edges.filter(e => e.tail != e.head).map(e => DEdge(e.tail, e.head, minlenOf(e.attrs) * scale))
      )
    // minmax_edges1 (rank.c): reverse every in-edge of minset (so it becomes a
    // source) and out-edge of maxset (so a sink). Applied to the WORKING edges
    // so Order/Spline route through the reversed direction while the arrow
    // stays at the original head (g.edges is the arrow authority via segOwner)
    // — exactly the acyclic-reversal contract. Identity without min/max sets.
    val wedges =
      if rs.minset.isEmpty && rs.maxset.isEmpty then wedges0
      else wedges0.map { e =>
        if rs.minset.contains(leader(e.head)) then DEdge(e.head, e.tail, e.minlen)
        else if rs.maxset.contains(leader(e.tail)) then DEdge(e.head, e.tail, e.minlen)
        else e
      }
    // ── the class1 LEADER fast graph (dot1_rank order: collapse_sets →
    // class1 → minmax_edges → decompose → acyclic → rank1) ────────────────
    // The ranking graph carries ONE fast edge per LEADER (t,h) pair
    // (`find_fast_edge` + `merge_oneway`: minlen max, weight sum; first
    // occurrence keeps its creation position). Creation order = class1's
    // scan: per TAIL node in declaration order, out-edges by cgraph's
    // (head seq, idx). CRUCIALLY, gv's `acyclic` then runs ON THIS COLLAPSED
    // graph — rank=same unions can create leader-level cycles that don't
    // exist between nodes (sdh: `vc3TTP->xp->au3CTP` chains vs
    // `au3CTP_4_1->xp_4_1` make au3CTP⇄xp a 2-cycle), and a node-level
    // acyclic pass never sees them, feeding the NS a cyclic input whose
    // init_rank never dequeues downstream nodes.
    val realEdges = g.edges.filter(e => e.tail != e.head)
    val minlenScaleG = if hasEdgeLabel(g) then 2 else 1
    // ED_weight = the edge's `weight` attr (late_int: default 1, FLOOR 0,
    // atoi truncation). It reaches TB_balance's inweight==outweight test —
    // lion_share's weight=2 marriage edges keep spouses' children OFF the
    // balance path; a hardcoded 1 let 018 drift to the emptier marr rank.
    val fg = FastGraph()
    locally {
      val nodeSeqC = g.nodes.iterator.map(_.id).zipWithIndex.toMap
      val eByTail = realEdges.indices.groupBy(i => realEdges(i).tail)
      g.nodes.foreach { n =>
        eByTail.getOrElse(n.id, Seq.empty)
          .sortBy(i => (nodeSeqC.getOrElse(realEdges(i).head, Int.MaxValue), i))
          .foreach { i =>
            val e = realEdges(i)
            val (t, h) = (leader(e.tail), leader(e.head))
            if t != h && constrained(e.attrs) then
              fg.make(t, h, minlenOf(e.attrs) * minlenScaleG, weightOf(e.attrs) * initWeightFactor(e, g))
          }
      }
    }
    val leaderNodes = g.nodes.iterator.map(n => leader(n.id)).distinct.toVector
    // TB_balance's Tree_node order = the ranking graph's GD_nlist = the
    // decompose (decomp.c) DFS over the class1 fast graph: declaration-order
    // seeds, OUT-edges before IN-edges, adjacency in class1's creation order
    // (per tail in decl order, out-edges by (head seq, idx), first occurrence
    // of each merged (t,h) pair — ORIGINAL orientation: this path takes it
    // before minmax_edges, and acyclic runs later).
    val tbOrder: Vector[String] = fg.decompose(leaderNodes).flatten
    // minmax_edges (rank.c:316): make maxset a sink / minset a source.
    fg.minmax(rs.minset, rs.maxset)
    // acyclic (acyclic.c:32) ON THE FAST GRAPH, per component in nlist
    // (decompose) order. The leaders follow for any leader outside the
    // fast graph (isolated).
    fg.acyclic(tbOrder ++ leaderNodes)
    var nse = fg.nsEdges
    // minmax_edges2 (rank.c): for every leader with no out-edge add `n→maxset`
    // (minlen slenY), and no in-edge add `minset→n` (minlen slenX), weight 0.
    if rs.minset.isDefined || rs.maxset.isDefined then
      val hasOut = nse.iterator.map(_.tail).toSet
      val hasIn  = nse.iterator.map(_.head).toSet
      val extra  = mutable.ArrayBuffer.empty[NetworkSimplex.NSEdge]
      leaderNodes.foreach { n =>
        rs.maxset.foreach(mx => if !hasOut(n) && n != mx then extra += NetworkSimplex.NSEdge(n, mx, rs.slenY, 0))
        rs.minset.foreach(mn => if !hasIn(n) && n != mn then extra += NetworkSimplex.NSEdge(mn, n, rs.slenX, 0))
      }
      nse = nse ++ extra.toVector
    // rank1 (rank.c:373) ALWAYS decomposes and solves per connected
    // component — a single whole-graph solve on a disconnected input dies
    // in feasible_tree (incomplete spanning tree ⇒ the pivot loop is
    // silently SKIPPED) and ships init_rank longest-path ranks
    // (profile.gv: the stray moncontrol→profil pair cost the main
    // component its two improving pivots).
    val leaderRanks = solvePerComponent(leaderNodes, nse, balance = NSBalance.TopBottom,
      tbOrder = tbOrder)
    val ranks = g.nodes.iterator.map(n => n.id -> leaderRanks(leader(n.id))).toMap
    // class2 orientation contract: a working edge whose head ranks ABOVE its
    // tail (possible only via the LEADER-level acyclic — the real edge is
    // never reversed, sdh's au3CTP_4_1→xp_4_1) is flipped so downstream
    // chains run downward; the arrow stays at the original head (g.edges is
    // the authority via segOwner). Flat (equal-rank) edges keep orientation.
    val wedgesAligned = wedges.map { e =>
      if ranks.getOrElse(e.tail, 0) > ranks.getOrElse(e.head, 0)
      then DEdge(e.head, e.tail, e.minlen)
      else e
    }
    (ranks, wedgesAligned)

  /** Normalised integer ranks (min rank = 0) for every node. */
  def assign(g: RGraph): Map[String, Int] = ranked(g)._1

end Rank
