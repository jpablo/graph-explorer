package org.jpablo.graphexplorer.gxcore.patch

import org.jpablo.graphexplorer.graphviz.dotlang.{AttrTarget, Cst}
import org.jpablo.graphexplorer.graphviz.model.{EdgeList, EdgeTable}

import scala.collection.mutable

/** Where the statements of each node, arrow and subgraph of a DOT text are.
  *
  * The index reads the [[Cst]] with the rules of the resolver of the port (`AttrResolver`): a default statement
  * applies to the elements that come after it in its scope, a node gets the node defaults of its first mention, a
  * named subgraph can have more than one body, and a subgraph gets the graph values of its parent when it starts. Two
  * statements with the same two ends can write one edge: in a strict graph, or when they have the same `key`
  * ([[EdgeTable]]). A statement can also write nothing for a pair of ends. The index also gives each edge the `_gvid` of
  * the JSON output (`Output.doc`), because the id of an arrow holds it.
  *
  * The planner checks the index against the model: an arrow must have the ends of its edge, and a group must have the
  * name of its subgraph. When they do not agree, the planner gives no patch.
  */
final class DotIndex private (
    val graph:        Cst.Graph,
    /** The node statements of each node, in the order of the text. */
    val mentions:     Map[String, Vector[DotIndex.Mention]],
    /** The first reference of each node, in the order of the text. Its text is the id for a new statement. */
    val firstRef:     Map[String, Cst.NodeRef],
    /** The node defaults of the scope of the first mention of each node: the node got these values. */
    val nodeDefaults: Map[String, Map[String, String]],
    /** The edges in the order that the resolver makes them. */
    val edges:        Vector[DotIndex.Edge],
    /** The index in [[edges]] of each `_gvid`. */
    val edgeOfGvid:   Map[Int, Int],
    /** The root graph. */
    val root:         DotIndex.Scope,
    /** Each subgraph, in preorder. The position is the `_gvid` of the subgraph. */
    val subgraphs:    Vector[DotIndex.Scope]
):
  /** The edges that one edge statement writes: the edges that it makes, and the edges that it finds. A pair of ends that
    * writes nothing has no edge here.
    */
  def edgesOf(stmt: Cst.Stmt.Edge): Vector[Int] =
    edges.indices.filter(i => edges(i).writes.exists(_.stmt eq stmt)).toVector

object DotIndex:

  /** A node statement that names the node. `shared` is true for a node list (`a, b [color=red]`): its attributes go
    * to each node of the list.
    */
  final case class Mention(stmt: Cst.Stmt.Node, shared: Boolean)

  /** One pair of ends of an edge statement. `pair` is its position in the statement: 0 for the first `->`. */
  final case class Write(stmt: Cst.Stmt.Edge, pair: Int)

  /** One edge.
    *
    * @param first    the pair of ends that makes the edge.
    * @param later    the later pairs that write the same edge, in the order of the text. Only an edge of a strict graph
    *                 and an edge with a `key` can have them. The last write of a value wins.
    * @param defaults the edge defaults of the scope of `first`. A later pair gives no defaults to the edge. `key` is not
    *                 a default.
    */
  final case class Edge(tail: String, head: String, first: Write, later: Vector[Write], defaults: Map[String, String]):
    /** Each pair of ends that writes the edge, in the order of the text. */
    def writes: Vector[Write] = first +: later

    /** The statements that write the edge, in the order of the text. */
    def stmts: Vector[Cst.Stmt.Edge] = writes.map(_.stmt).distinctBy(_.span.start)

  /** A graph value in the text: `key = value`, or one attribute of `graph [...]`. */
  final case class Setting(key: String, stmt: Cst.Stmt, attr: Option[Cst.Attr]):
    /** The token of the value. */
    def value: Cst.IdTok = (attr, stmt) match
      case (Some(a), _)                         => a.value
      case (None, Cst.Stmt.Assign(_, v, _, _)) => v
      case (None, other)                        => throw IllegalStateException(s"no value in $other")

  /** The root graph or one subgraph, with all of its bodies.
    *
    * @param name      the name as the resolver gives it: the id, or `%<n>` for an anonymous subgraph.
    * @param start     the start of the first body (of the subgraph token). The root starts at 0.
    * @param settings  the graph values that the bodies set, in the order of the text. The values of inner subgraphs
    *                  are not here.
    * @param children  the inner subgraphs, in the order of their first bodies.
    */
  final case class Scope(
      name:      String,
      start:     Int,
      bodies:    Vector[Cst.Body],
      settings:  Vector[Setting],
      children:  Vector[Scope]
  ):
    def lastBody: Cst.Body = bodies.last

  private final class Builder(
      val name:  String,
      var graph: Map[String, String],
      val start: Int,
      val edges: EdgeTable#Scope
  ):
    val bodies     = mutable.ListBuffer.empty[Cst.Body]
    val nodeIds    = mutable.LinkedHashSet.empty[String]
    val children   = mutable.ListBuffer.empty[Builder]
    val named      = mutable.HashMap.empty[String, Builder]
    val settings   = mutable.ListBuffer.empty[Setting]
    var localNode  = Map.empty[String, String]
    var localEdge  = Map.empty[String, String]

    def result: Scope =
      Scope(name, start, bodies.toVector, settings.toVector, children.iterator.map(_.result).toVector)

  private final case class Defaults(node: Map[String, String], edge: Map[String, String], graph: Map[String, String])

  private def values(lists: Vector[Cst.AttrList]): Map[String, String] =
    lists.iterator.flatMap(_.attrs).map(a => a.key.id.value -> a.value.id.value).toMap

  /** The lists of an edge statement or of `edge [...]`, as the resolver reads them. */
  private def edgeList(lists: Vector[Cst.AttrList]): EdgeList =
    EdgeList.of(lists.flatMap(_.attrs).map(a => a.key.id -> a.value.id))

  def apply(graph: Cst.Graph): DotIndex =
    val nodes        = mutable.LinkedHashMap.empty[String, Map[String, String]]
    val mentions     = mutable.HashMap.empty[String, Vector[Mention]]
    val firstRef     = mutable.HashMap.empty[String, Cst.NodeRef]
    val nodeDefaults = mutable.HashMap.empty[String, Map[String, String]]
    val edges        = mutable.ArrayBuffer.empty[Edge]
    val edgeTable    = EdgeTable(graph.strict, graph.directed, unnamedRoot = graph.id.isEmpty)

    def see(ref: Cst.NodeRef): Unit = firstRef.getOrElseUpdate(ref.id.id.value, ref)

    def ensureNode(id: String, sc: Defaults): Unit =
      if !nodes.contains(id) then
        nodes(id) = sc.node
        nodeDefaults(id) = sc.node

    def enterSub(id: Option[Cst.IdTok], body: Option[Cst.Body], start: Int, sc: Defaults, parent: Builder)(
        walkBody: (Defaults, Builder) => Unit
    ): Builder =
      def create(name: String): Builder =
        val b = Builder(name, sc.graph, start, parent.edges.subgraph())
        parent.children += b
        b
      val b = id match
        case Some(name) => parent.named.getOrElseUpdate(name.id.value, create(name.id.value))
        case None       => create(edgeTable.anonymousSubgraphName())
      body.foreach(b.bodies += _)
      walkBody(Defaults(sc.node ++ b.localNode, sc.edge ++ b.localEdge, b.graph), b)
      b

    def allNodeIds(b: Builder): Iterator[String] = b.nodeIds.iterator ++ b.children.iterator.flatMap(allNodeIds)

    def subgraph(sg: Cst.Subgraph, sc: Defaults, parent: Builder): Builder =
      enterSub(sg.id, Some(sg.body), sg.span.start, sc, parent)((d, b) => walk(sg.body.stmts, d, b))

    def walk(stmts: Vector[Cst.Stmt], sc0: Defaults, level: Builder): Unit =
      var sc = sc0
      def setGraph(a: Map[String, String]): Unit =
        sc = sc.copy(graph = sc.graph ++ a)
        level.graph = sc.graph

      stmts.foreach:
        case stmt @ Cst.Stmt.Attr(target, lists, _, _) =>
          val a = values(lists)
          target match
            case AttrTarget.Node =>
              sc = sc.copy(node = sc.node ++ a)
              level.localNode = level.localNode ++ a
            case AttrTarget.Edge =>
              val ea = edgeList(lists).attrs.map((k, v) => k.value -> v.value)
              sc = sc.copy(edge = sc.edge ++ ea)
              level.localEdge = level.localEdge ++ ea
            case AttrTarget.Graph =>
              lists.iterator.flatMap(_.attrs).foreach(at => level.settings += Setting(at.key.id.value, stmt, Some(at)))
              setGraph(a)

        case stmt @ Cst.Stmt.Assign(name, value, _, _) =>
          level.settings += Setting(name.id.value, stmt, None)
          setGraph(Map(name.id.value -> value.id.value))

        case stmt @ Cst.Stmt.Node(refs, lists, _, _) =>
          val a = values(lists)
          refs.foreach: ref =>
            val id = ref.id.id.value
            see(ref)
            ensureNode(id, sc)
            nodes(id) = nodes(id) ++ a
            level.nodeIds += id
            mentions(id) = mentions.getOrElse(id, Vector.empty) :+ Mention(stmt, shared = refs.size > 1)

        case stmt @ Cst.Stmt.Edge(ends, lists, _, _) =>
          // Read all ends first. The node set of a subgraph end also has the nodes of a later end of the statement.
          val read: Vector[Either[String, Builder]] = ends.map:
            case Cst.End.Nodes(Vector(ref), _) =>
              see(ref)
              ensureNode(ref.id.id.value, sc)
              Left(ref.id.id.value)
            case Cst.End.Nodes(refs, span) =>
              // The AST makes a node list an anonymous subgraph of node statements.
              Right(enterSub(None, None, span.start, sc, level): (d, b) =>
                refs.foreach: ref =>
                  see(ref)
                  ensureNode(ref.id.id.value, d)
                  b.nodeIds += ref.id.id.value)
            case Cst.End.Sub(sg, _) => Right(subgraph(sg, sc, level))
          val ids  = read.map(_.fold(Vector(_), sub => ordered(allNodeIds(sub))))
          val name = edgeList(lists).name
          ids.foreach(_.foreach(level.nodeIds += _))
          ids.zip(ids.drop(1)).zipWithIndex.foreach:
            case ((tails, heads), pair) =>
              for t <- tails; h <- heads do
                val write = Write(stmt, pair)
                level.edges.write(t, h, name) match
                  case EdgeTable.Outcome.Found(ix) => edges(ix) = edges(ix).copy(later = edges(ix).later :+ write)
                  case EdgeTable.Outcome.New(_)    => edges += Edge(t, h, write, Vector.empty, sc.edge)
                  case EdgeTable.Outcome.NoEdge    => ()

        case Cst.Stmt.Sub(sg, _, _, _) =>
          subgraph(sg, sc, level)

    def ordered(ids: Iterator[String]): Vector[String] =
      val seq = nodes.keysIterator.zipWithIndex.toMap
      ids.toVector.distinct.sortBy(seq)

    val root = Builder(graph.id.fold("")(_.id.value), Map.empty, 0, edgeTable.root)
    root.bodies += graph.body
    walk(graph.body.stmts, Defaults(Map.empty, Map.empty, Map.empty), root)

    // `_gvid` of an edge (`Output.doc`): for each node in the order of creation, its out-edges by the order of
    // their heads, then by the order of creation.
    val nodeIdx  = nodes.keysIterator.zipWithIndex.toMap
    val byTail   = edges.toVector.zipWithIndex.groupBy(_._1.tail)
    val gvidList = nodes.keysIterator.flatMap: n =>
      byTail.getOrElse(n, Vector.empty).sortBy((e, ix) => (nodeIdx.getOrElse(e.head, Int.MaxValue), ix)).map(_._2)
    val edgeOfGvid = gvidList.zipWithIndex.map((ix, gvid) => gvid -> ix).toMap

    val rootScope = root.result
    def preorder(s: Scope): Vector[Scope] = s +: s.children.flatMap(preorder)

    new DotIndex(
      graph,
      mentions.toMap,
      firstRef.toMap,
      nodeDefaults.toMap,
      edges.toVector,
      edgeOfGvid,
      rootScope,
      rootScope.children.flatMap(preorder)
    )
