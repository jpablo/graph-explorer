package org.jpablo.graphexplorer.graphviz.layout

import org.jpablo.graphexplorer.graphviz.model.{RGraph, RSubgraph}
import scala.collection.mutable

/** The ranker for `newrank=true`: a transcription of `dot2_rank` (rank.c:1057, gv 13.0.1).
  *
  * It ranks the whole graph one time, on a constraint graph `Xg`:
  *   1. [[compileSamerank]]: each rank set becomes one node of Xg (union-find), and each cluster records the leader of
  *      its min sets and of its max sets. The root graph is a cluster too (`is_a_cluster`, utils.c:692).
  *   2. [[compileEdges]]: each edge becomes an edge of Xg. An edge that goes into a min set or out of a max set turns.
  *   3. [[breakCycles]] and [[connectComponents]]: Xg becomes acyclic and connected, thus the network simplex always
  *      has a solution.
  *   4. The network simplex ranks Xg, and each component then starts at rank 0 (`readout_levels`).
  *
  * A min set and a max set of one cluster can share a node. C then calls the cluster "degenerate" and puts all its nodes
  * on one rank.
  *
  * The nodes are indices into [[RGraph.nodes]] (the `agfstnode` order). The subgraphs come from [[Cluster.induced]], thus
  * the `node_induce` of `set_parent` (rank.c:482) is already done.
  *
  * Not transcribed: a cluster with `compact=true` (`weak` and `compile_clusters`), and the attributes `nslimit1` and
  * `searchsize`. The port ignores them in each ranker.
  */
private[layout] object NewRank:

  /** What `compile_samerank` records for one cluster. `minrep` (`maxrep`) is the leader of its min (max) sets, as it was
    * after the last min (max) set. A later union can give the set a new leader, and C does not correct the record. The
    * two comparisons that read it (the degenerate test and the turn in [[compileEdges]]) then see a different node. The
    * port keeps this, because it decides the ranks (corpus 523). */
  private final class Clust(val parent: Option[Clust]):
    val level: Int          = parent.fold(0)(_.level + 1) // GD_level
    var minrep: Option[Int] = None                        // GD_minrep
    var maxrep: Option[Int] = None                        // GD_maxrep

  /** One edge of Xg. Xg is strict: it has at most one edge for each (tail, head). */
  private final class XEdge:
    var minlen = 0
    var weight = 0
    def merge(ml: Int, w: Int): Unit = { minlen = math.max(minlen, ml); weight += w }

  /** The out-edges of each node of Xg: head → edge, in the `agfstout` order (the sequence of the heads). */
  private type XOut = Array[mutable.TreeMap[Int, XEdge]]

  /** The rank of each node, and the working edges (no self-loops, in the order of [[RGraph.edges]]). dot2 turns no real
    * edge. class2 turns an edge only when its tail is below its head, thus an edge on one rank keeps its direction. */
  def ranked(g: RGraph): (Map[String, Int], Vector[Rank.DEdge]) =
    val ids         = g.nodes.map(_.id)
    val indexOf     = ids.iterator.zipWithIndex.toMap
    val minlenScale = if Rank.hasEdgeLabel(g) then 2 else 1 // edgelabel_ranks
    val (leader, clustOf) = compileSamerank(g, indexOf)

    // compile_nodes: one node of Xg for each leader, in the node order.
    val leaders = ids.indices.filter(n => leader(n) == n).toArray
    val xOf     = Array.fill(ids.length)(-1)
    leaders.iterator.zipWithIndex.foreach((n, x) => xOf(n) = x)
    val rep = Array.tabulate(ids.length)(n => xOf(leader(n))) // ND_rep

    val out = compileEdges(g, indexOf, minlenScale, leader, clustOf, rep, leaders.length)
    breakCycles(out)
    val comp  = connectComponents(out)
    val xRank = solve(out, comp)

    // readout_levels: each component starts at rank 0.
    val least = Array.fill(comp.maxOption.getOrElse(-1) + 1)(Int.MaxValue)
    comp.indices.foreach(x => least(comp(x)) = math.min(least(comp(x)), xRank(x)))
    val ranks = ids.iterator.zipWithIndex.map((id, n) => id -> (xRank(rep(n)) - least(comp(rep(n))))).toMap

    val wedges = g.edges.filter(e => e.tail != e.head).map { e =>
      val ml = Rank.minlenOf(e.attrs) * minlenScale
      if ranks(e.tail) > ranks(e.head) then Rank.DEdge(e.head, e.tail, ml) else Rank.DEdge(e.tail, e.head, ml)
    }
    (ranks, wedges)

  /** compile_samerank (rank.c:564) on the root graph. The result is the final leader of each node (`find`) and the
    * innermost cluster of each node (`ND_clust`). */
  private def compileSamerank(g: RGraph, indexOf: Map[String, Int]): (Array[Int], Array[Clust]) =
    val set = Array.tabulate(g.nodes.length)(identity) // ND_set

    def find(n: Int): Int =
      var root = n
      while set(root) != root do root = set(root)
      var k = n
      while k != root do { val next = set(k); set(k) = root; k = next }
      root

    /** union_one: the leader of `other` gets the leader of `leader`. */
    def unionOne(leader: Int, other: Option[Int]): Int = other match
      case None    => leader
      case Some(n) => val root = find(leader); set(find(n)) = root; root

    /** union_all. `members` is not empty. */
    def unionAll(members: Vector[Int]): Int =
      val leader = find(members.head)
      members.iterator.drop(1).foreach(n => unionOne(leader, Some(n)))
      leader

    val root    = Clust(None)
    val clustOf = Array.fill[Option[Clust]](g.nodes.length)(None)

    /** `clust` is the cluster that holds the set: the subgraph itself when it is a cluster. */
    def compile(
        members: Vector[Int], kind: Option[String], isCluster: Boolean, clust: Clust, children: Vector[RSubgraph]
    ): Unit =
      children.foreach { s =>
        val ms = Rank.transNodes(s).iterator.map(indexOf).toVector.sorted // agfstnode(s)
        if ms.nonEmpty then
          compile(ms, Rank.rankKind(s.attrs.get("rank")), s.isCluster, if s.isCluster then Clust(Some(clust)) else clust, s.children)
      }
      if isCluster then members.foreach(n => if clustOf(n).isEmpty then clustOf(n) = Some(clust))
      kind match
        case Some("min" | "source") => clust.minrep = Some(unionOne(unionAll(members), clust.minrep))
        case Some("max" | "sink")   => clust.maxrep = Some(unionOne(unionAll(members), clust.maxrep))
        case Some(_)                => unionAll(members) // same
        case None                   => ()
      // "a cluster may become degenerate"
      if isCluster && clust.minrep.isDefined && clust.minrep == clust.maxrep then
        val up = Some(unionAll(members))
        clust.minrep = up
        clust.maxrep = up

    if g.nodes.nonEmpty then
      compile(g.nodes.indices.toVector, Rank.rankKind(g.rootAttrs.get("rank")), isCluster = true, root, Cluster.induced(g))
    (Array.tabulate(g.nodes.length)(find), clustOf.map(_.getOrElse(root)))

  /** compile_edges (rank.c:770). The tails come in the node order, and the out-edges of a tail in the `agfstout` order
    * (the sequence of the head, then of the edge). `strong` merges an edge into the edge of the same pair, also when that
    * edge has the opposite direction. Thus the first edge of a pair gives the direction.
    *
    * C reads the Xg node of the tail (`Xt`) one time for each tail, and a turn swaps `Xt` and `Xh`. Thus, after a turned
    * edge, the next edges of the same tail start at the HEAD of the turned edge. This looks like an error in C, but the
    * ranks of gv depend on it (corpus 523), so the port does the same. */
  private def compileEdges(
      g: RGraph, indexOf: Map[String, Int], minlenScale: Int,
      leader: Array[Int], clustOf: Array[Clust], rep: Array[Int], size: Int
  ): XOut =
    val out: XOut = Array.fill(size)(mutable.TreeMap.empty[Int, XEdge])

    def strong(t: Int, h: Int, ml: Int, w: Int): Unit =
      out(t).get(h).orElse(out(h).get(t)).getOrElse {
        val e = XEdge()
        out(t)(h) = e
        e
      }.merge(ml, w)

    var tail = -1
    var xt   = -1
    g.edges.iterator
      .filter(e => Rank.constrained(e.attrs))
      .map(e => (indexOf(e.tail), indexOf(e.head), e))
      .toVector
      .sortBy((t, h, _) => (t, h)) // stable: the edge sequence decides the rest
      .foreach { (t, h, e) =>
        if t != tail then { tail = t; xt = rep(t) }
        var xh = rep(h)
        if xt != xh then
          val (ct, ch) = (clustOf(t), clustOf(h))
          val turn = isInternal(ct, ch) && (ct.maxrep.contains(leader(t)) || ch.minrep.contains(leader(h)))
          val ml   = Rank.minlenOf(e.attrs) * minlenScale
          val w    = Rank.weightOf(e.attrs) * Rank.initWeightFactor(e, g)
          if turn then { val x = xt; xt = xh; xh = x }
          strong(xt, xh, ml, w)
      }
    out

  /** is_internal_to_cluster (rank.c:640): one of the two clusters holds the other one. */
  private def isInternal(ct: Clust, ch: Clust): Boolean =
    def holds(outer: Clust, inner: Clust): Boolean =
      Iterator.iterate(Option(inner))(_.flatMap(_.parent)).takeWhile(_.isDefined).flatten.exists(_ eq outer)
    holds(ct, ch) || holds(ch, ct)

  /** break_cycles (rank.c:889). An edge to a node on the path turns (`reverse_edge2`), and merges into the edge of that
    * pair. C also visits the new edge. Its head has a mark then and is not on the path, so that visit does nothing. Thus
    * the walk can read the heads of a node one time. */
  private def breakCycles(out: XOut): Unit =
    final class Frame(val node: Int):
      val heads = out(node).keysIterator.toArray
      var i     = 0
    val mark    = Array.fill(out.length)(false)
    val onStack = Array.fill(out.length)(false)
    val path    = mutable.Stack.empty[Frame]
    def enter(n: Int): Unit =
      if !mark(n) then
        mark(n) = true
        onStack(n) = true
        path.push(Frame(n))
    out.indices.foreach { seed =>
      enter(seed)
      while path.nonEmpty do
        val f = path.top
        if f.i < f.heads.length then
          val w = f.heads(f.i)
          f.i += 1
          if onStack(w) then
            out(f.node).remove(w).foreach(e => out(w).getOrElseUpdate(f.node, XEdge()).merge(e.minlen, e.weight))
          else enter(w)
        else
          onStack(f.node) = false
          path.pop()
    }

  /** The numbering of connect_components (rank.c:1005): the component of each node of Xg, from 0, in the order of the
    * first node. */
  private def connectComponents(out: XOut): Array[Int] =
    val near = Array.fill(out.length)(mutable.ArrayBuffer.empty[Int])
    out.indices.foreach(t => out(t).keysIterator.foreach { h => near(t) += h; near(h) += t })
    val comp  = Array.fill(out.length)(-1)
    val todo  = mutable.Stack.empty[Int]
    var count = 0
    out.indices.foreach { seed =>
      if comp(seed) < 0 then
        comp(seed) = count
        todo.push(seed)
        while todo.nonEmpty do
          near(todo.pop()).foreach(n => if comp(n) < 0 then { comp(n) = count; todo.push(n) })
        count += 1
    }
    comp

  /** rank2 on Xg with TB balance. When Xg has more than one component, a root node comes last in the node list, with an
    * edge (minlen 0, weight 0) to the first node of each component. */
  private def solve(out: XOut, comp: Array[Int]): Array[Int] =
    val n         = out.length
    val connected = comp.forall(_ == 0)
    val names     = Vector.tabulate(if connected then n else n + 1)(_.toString)
    val edges     = Vector.newBuilder[NetworkSimplex.NSEdge]
    out.indices.foreach { t =>
      out(t).foreach((h, e) => edges += NetworkSimplex.NSEdge(names(t), names(h), e.minlen, e.weight))
    }
    if !connected then
      var next = 0
      comp.indices.foreach { x =>
        if comp(x) == next then { edges += NetworkSimplex.NSEdge(names(n), names(x), 0, 0); next += 1 }
      }
    val ranks = NetworkSimplex.solve(names, edges.result(), balance = NSBalance.TopBottom, tbOrder = names)
    Array.tabulate(n)(x => ranks(names(x)))

end NewRank
