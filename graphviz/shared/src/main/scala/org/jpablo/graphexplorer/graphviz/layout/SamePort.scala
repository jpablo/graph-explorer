package org.jpablo.graphexplorer.graphviz.layout

import org.jpablo.graphexplorer.graphviz.model.RGraph
import scala.collection.mutable

/** dot_sameports (sameport.c), without the coordinates: the ends that get the
  * port of a `samehead` or `sametail` group.
  *
  * sameport gives the port to each edge of the group, and then follows
  * `ED_to_virt`. Thus an edge without the attribute can get the port too: the
  * main edge of a merged group, or the chain of virtual edges that stands for
  * it. [[Spline]] computes the port point. The port has no name, so Svg leaves
  * the port out of the title of the edge.
  */
private[graphviz] object SamePort:

  /** The edges of one node with one attribute value (two or more).
    *
    * @param node  the node that has the port
    * @param edges the edges with the attribute (g.edges indices), in the order
    *              of agfstedge. The port has their mean direction.
    * @param ends  the edges (g.edges indices) whose end at `node` gets the port
    * @param chains the main edges (dedge indices) whose chain gets the port at
    *              `node`. A chain is apart from its main edge: the route reads
    *              the chain, and the clip and the title read the main edge.
    * @param merged concentrate=true only: the fast edges that get the port at
    *              `node`. It replaces `chains`. */
  final case class Group(node: String, edges: Vector[Int], ends: Vector[Int],
                         chains: Vector[Int], merged: Vector[Concentrate.FE])

  /** The groups in the order of dot_sameports. If two groups give a port to
    * the same end, the later group wins.
    *
    * @param fast the value of [[Concentrate.fast]] that the caller uses. `merged`
    *             holds fast edges of this value. A fast edge compares by
    *             reference, and a second read can give other instances (see
    *             GraphMemo). */
  def groups(g: RGraph, fast: Option[Concentrate.Fast]): Vector[Group] =
    def attr(i: Int, key: String): Option[String] = g.edges(i).attrs.get(key).filter(_.nonEmpty)
    // same* has no effect on a self-loop.
    val edges = g.edges.indices.filter(i => g.edges(i).tail != g.edges(i).head).toVector
    if !edges.exists(i => attr(i, "samehead").isDefined || attr(i, "sametail").isDefined) then Vector.empty
    else
      val seqOf  = g.nodes.iterator.map(_.id).zipWithIndex.toMap
      val outOf  = edges.groupBy(g.edges(_).tail)
      val inOf   = edges.groupBy(g.edges(_).head)
      val follow = reach(g, edges, fast)
      g.nodes.toVector.flatMap { n =>
        val u = n.id
        // agfstedge/agnxtedge: the out-edges, then the in-edges, each by the
        // sequence of the other node, then by the edge sequence.
        val around = outOf.getOrElse(u, Vector.empty).sortBy(i => (seqOf(g.edges(i).head), i)) ++
          inOf.getOrElse(u, Vector.empty).sortBy(i => (seqOf(g.edges(i).tail), i))
        val heads = mutable.LinkedHashMap.empty[String, Vector[Int]]
        val tails = mutable.LinkedHashMap.empty[String, Vector[Int]]
        around.foreach { i =>
          val (byId, key) = if g.edges(i).head == u then (heads, "samehead") else (tails, "sametail")
          attr(i, key).foreach(id => byId(id) = byId.getOrElse(id, Vector.empty) :+ i)
        }
        (heads.valuesIterator ++ tails.valuesIterator).filter(_.length > 1).map { l =>
          val rs = l.map(follow(_, u))
          Group(u, l, rs.flatMap(_.ends).distinct, rs.flatMap(_.chain).distinct, rs.flatMap(_.merged).distinct)
        }
      }

  /** The ends (g.edges index, node id) that have the port of a group. */
  def ends(g: RGraph): Set[(Int, String)] =
    groups(g, Concentrate.fast(g)).iterator.flatMap(gr => gr.ends.iterator.map(_ -> gr.node)).toSet

  /** What sameport reaches from one edge, at one of its nodes. */
  private final case class Reach(ends: Vector[Int], chain: Option[Int], merged: Vector[Concentrate.FE])

  /** The two loops of sameport.c:162 for the edge i (g.edges index) at the
    * node u. */
  private def reach(g: RGraph, edges: Vector[Int], fast: Option[Concentrate.Fast]): (Int, String) => Reach =
    val res            = Concentrate.result(g)
    val dOf            = edges.zipWithIndex.toMap
    val flatWay        = EdgeMerge.flatWay(g)
    val clusterSegment = EdgeMerge.clusterSegment(g)
    (i, u) =>
      val e      = g.edges(i)
      val (t, h) = (res.rank(e.tail), res.rank(e.head))
      if t == h then Reach(flatWay(dOf(i)).map(edges), None, Vector.empty)
      else
        fast match
          case Some(f) => Reach(Vector(i), None, f.first.get(dOf(i)).fold(Vector.empty)(mergedWay(f, _)))
          case None    =>
            val main = res.chainOf(dOf(i))
            // ED_to_virt gives the first segment. sameport goes down from it,
            // but only from a VIRTUAL segment to the next one.
            val atTop = u == (if t < h then e.tail else e.head)
            val got   = atTop || (0 until math.abs(t - h) - 1).forall(!clusterSegment(main, _))
            Reach(Vector(i), Option.when(got)(main), Vector.empty)

  /** The fast edges that sameport reaches from `first`, after dot_concentrate:
    * the way of `ED_to_virt`, and from each edge the way down and the way up,
    * up to a virtual node that has more than one way. */
  private def mergedWay(f: Concentrate.Fast, first: Concentrate.FE): Vector[Concentrate.FE] =
    import Concentrate.FE
    def isVirtual(n: LayoutNode): Boolean = n match
      case _: LayoutNode.Virtual => true
      case _                     => false
    def only(n: LayoutNode, lists: Map[LayoutNode, Vector[FE]]): Option[FE] =
      lists.get(n).filter(l => isVirtual(n) && l.length == 1).map(_.head)
    def way(e: FE, next: FE => Option[FE]): Vector[FE] =
      Vector.unfold(Option(e))(_.map(x => (x, if x.clusterEdge then None else next(x))))
    virtWay(first).flatMap(e => way(e, x => only(x.head, f.out)) ++ way(e, x => only(x.tail, f.in))).distinct

  /** The way of `ED_to_virt` from a fast edge. */
  private def virtWay(first: Concentrate.FE): Vector[Concentrate.FE] =
    Vector.unfold(Option(first))(_.map(x => (x, x.virt)))
