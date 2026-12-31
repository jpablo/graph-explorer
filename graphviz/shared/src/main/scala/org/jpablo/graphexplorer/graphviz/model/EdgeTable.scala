package org.jpablo.graphexplorer.graphviz.model

import org.jpablo.graphexplorer.graphviz.dotlang as ast

import scala.collection.mutable

/** The edges of a graph while a reader reads its statements, as cgraph `agedge` (edge.c) keeps them.
  *
  * [[Scope.write]] gives the edge that an edge statement writes for one pair of ends. The table also counts the
  * anonymous ids (id.c `idmap`), because a new edge can take one. The resolver and the index of the text patches
  * (`DotIndex`) both use this class. Thus they give the same edges, and the same names to the anonymous subgraphs.
  *
  * The table does not keep the values of the edges. The index of an edge is its position in the order of creation, from
  * 0. Thus the caller must add each new edge at the end of its own list.
  *
  * @param unnamedRoot true when the root graph has no name. It then takes the first anonymous id.
  */
final class EdgeTable(strict: Boolean, directed: Boolean, unnamedRoot: Boolean):
  import EdgeTable.{Edge, Outcome}

  private var edgeCount  = 0
  private var writeCount = 0

  // One counter serves the root graph, the edges and the subgraphs, in the order of creation. The anonymous object
  // number n (from 0) has the id 2n + 1.
  private var anonymousCount = if unnamedRoot then 1 else 0
  // The edge names that start with `%` and have an anonymous id (cgraph `aginternalmapinsert`).
  private val internalNames = mutable.HashSet.empty[ast.Id]

  private def takeAnonymousId(): Int =
    val id = anonymousCount * 2 + 1
    anonymousCount += 1
    id

  /** The name of a new anonymous subgraph, `%<id>`. It takes one id. The caller calls it before it reads the body,
    * because cgraph makes the subgraph at its `{`.
    */
  def anonymousSubgraphName(): String = s"%${takeAnonymousId()}"

  /** The root graph. It holds all edges. */
  val root: Scope = Scope(None)

  /** The root graph or one subgraph, and the edges that it holds: its own edges and the edges of each inner subgraph
    * (cgraph `installedge`). A named subgraph with more than one body has one scope.
    */
  final class Scope private[EdgeTable] (parent: Option[Scope]):
    // The key is the tail and the head of the edges. An edge with no name is here only in a strict graph, because no
    // other graph looks for it.
    private val byEnds = mutable.HashMap.empty[(String, String), Vector[Edge]]

    /** The scope of a new inner subgraph. */
    def subgraph(): Scope = Scope(Some(this))

    /** The edge that a statement in the body of this scope writes for one pair of ends. `name` is the `key` of the
      * statement ([[EdgeList]]).
      *
      * The table looks for an edge between the two ends: with a name, the edge with that name; with no name in a
      * strict graph, any edge. With no name in a graph that is not strict, each statement makes a new edge. The table
      * looks in this scope first and then in the root. In an undirected graph, it looks in each of them for the two
      * orders of the ends. An edge of the root also goes into this scope.
      *
      * When there is no such edge, a strict graph makes one only if this scope has no edge from `tail` to `head`
      * (`ok_to_make_edge`). This check looks only in this scope, and only for this order of the ends.
      */
    def write(tail: String, head: String, name: Option[ast.Id]): Outcome =
      val existing =
        if name.isEmpty && !strict then None
        else find(tail, head, name).orElse(root.find(tail, head, name))
      existing match
        case Some(edge) =>
          written(edge)
          Outcome.Found(edge.index)
        case None if strict && byEnds.contains((tail, head)) => Outcome.NoEdge
        case None =>
          val edge = Edge(edgeCount, tail, head, name)
          edgeCount += 1
          takeEdgeId(name)
          written(edge)
          Outcome.New(edge.index)

    private def written(edge: Edge): Unit =
      writeCount += 1
      edge.lastWrite = writeCount
      if strict || edge.name.isDefined then install(edge)

    /** Put the edge in this scope and in each outer scope. An outer scope of a scope with the edge also has it. */
    private def install(edge: Edge): Unit =
      val key = (edge.tail, edge.head)
      val all = byEnds.getOrElse(key, Vector.empty)
      if !all.exists(_ eq edge) then
        byEnds(key) = all :+ edge
        parent.foreach(_.install(edge))

    private def find(tail: String, head: String, name: Option[ast.Id]): Option[Edge] =
      def between(tail: String, head: String): Option[Edge] =
        val all = byEnds.getOrElse((tail, head), Vector.empty)
        name match
          case Some(_) => all.find(_.name == name)
          // This is a guess when `all` has more than one edge. cgraph takes the first edge that it meets in its search
          // tree. The order of that tree comes from the addresses of the names in memory, and each search changes its
          // shape. A search moves the edge that it finds to the top. Thus the edge that the statements wrote last is a
          // probable result.
          case None => all.maxByOption(_.lastWrite)
      between(tail, head).orElse(if directed then None else between(head, tail))

  end Scope

  /** Take the anonymous id of a new edge. An edge with a name takes none, because its name is its id. But a name that
    * starts with `%` takes one for the first edge of the graph with that name (`agmapnametoid` in id.c).
    */
  private def takeEdgeId(name: Option[ast.Id]): Unit = name match
    case None                                                       => takeAnonymousId()
    case Some(n) if n.value.startsWith("%") && internalNames.add(n) => takeAnonymousId()
    case Some(_)                                                    => ()

object EdgeTable:

  /** What an edge statement writes for one pair of ends. */
  enum Outcome derives CanEqual:
    /** The edge with this index. An earlier pair of ends made it. */
    case Found(index: Int)

    /** A new edge with this index. */
    case New(index: Int)

    /** Nothing: the statement makes no edge, and its ports and its list go to no edge. */
    case NoEdge

  /** @param lastWrite the number of the last write of the edge. A later write has a larger number. */
  private final class Edge(val index: Int, val tail: String, val head: String, val name: Option[ast.Id]):
    var lastWrite: Int = 0

/** The attribute list of an edge statement, or of `edge [...]`.
  *
  * cgraph does not make an attribute for `key`. The last `key` in the list of an edge statement is the name of the edge
  * (`endedge` in grammar.y). In an `edge [...]` statement, it has no effect. Two names are the same when they have the
  * same text and the same form (a string or an HTML-like string). An empty name is also a name.
  *
  * @param attrs the attributes: each pair of the list with a different key.
  * @param name  the value of the last `key`.
  */
final case class EdgeList(attrs: List[(ast.Id, ast.Id)], name: Option[ast.Id]) derives CanEqual

object EdgeList:
  /** The key that gives the name of an edge. */
  val NameKey = "key"

  def of(list: Iterable[(ast.Id, ast.Id)]): EdgeList =
    val (names, attrs) = list.toList.partition((k, _) => k.value == NameKey)
    EdgeList(attrs, names.lastOption.map(_._2))
