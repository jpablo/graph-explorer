package org.jpablo.graphexplorer.graphviz.model

import org.jpablo.graphexplorer.graphviz.dotlang as ast
import org.jpablo.graphexplorer.graphviz.html.ImageDim
import scala.collection.mutable

/** A semantic graph with attributes resolved against DOT's default-statement
  * scoping rules. The layout pipeline (M2+) consumes this, not the raw AST.
  *
  * M1 scope: flat node/edge collections with fully-merged attributes. Cluster
  * structure is intentionally NOT modelled yet (M6) — for layout-stage
  * verification a flattened view is what the early pipeline needs.
  */
/** @param htmlKeys keys whose value came from an HTML-like `<...>` string
  *                 (Graphviz's `LT_HTML` label flag) — the value in [[toMap]]
  *                 is the raw markup; layout/output treat it as HTML, not text. */
final case class Attrs(toMap: Map[String, String], htmlKeys: Set[String] = Set.empty) derives CanEqual:
  def get(k: String): Option[String]            = toMap.get(k)
  def getOrElse(k: String, d: String): String   = toMap.getOrElse(k, d)
  def isHtml(k: String): Boolean                = htmlKeys.contains(k)
  /** Later attrs win for both value AND html-ness — a key overridden by a
    * non-HTML value loses its HTML marking, and vice-versa. */
  def ++(o: Attrs): Attrs =
    Attrs(toMap ++ o.toMap, (htmlKeys -- o.toMap.keySet) ++ o.htmlKeys)

object Attrs:
  val empty: Attrs = Attrs(Map.empty)
  /** Later duplicate keys win — Graphviz's last-attribute-wins semantics. */
  def of(ps: Seq[(ast.Id, ast.Id)]): Attrs =
    val resolved = ps.foldLeft(Map.empty[String, (String, Boolean)]) {
      case (acc, (k, v)) => acc.updated(k.value, (v.value, v.html))
    }
    Attrs(resolved.view.mapValues(_._1).toMap, resolved.collect { case (k, (_, true)) => k }.toSet)

/** One default statement of the text: `node [...]` or `edge [...]`.
  *
  * [[RGraph.defaults]] has all of them in text order. The position of a
  * statement in that vector is its number, and [[RNode.defaults]] and
  * [[REdge.defaults]] give the numbers.
  *
  * @param scope the [[RSubgraph.seq]] of the subgraph whose body has the
  *              statement, or [[RDefault.RootScope]] for the root graph.
  * @param attrs the values of this statement only. An empty value stays,
  *              because it stops the value of an earlier statement.
  * @param place the place of the statement among the elements. */
final case class RDefault(target: RDefault.Target, scope: Int, attrs: Attrs, place: RDefault.Place) derives CanEqual

object RDefault:
  /** The elements that get the values of a statement. */
  enum Target derives CanEqual:
    case Node, Edge

  /** The place of a statement among the elements. */
  enum Place derives CanEqual:
    /** Nothing of the scope comes before the statement: no node, no edge and no subgraph. */
    case Top
    /** @param children the number of child subgraphs of the scope before the statement
      * @param nodes    the number of nodes of the whole graph before the statement. Thus it is also the position in
      *                 [[RGraph.nodes]] of the next new node. */
    case After(children: Int, nodes: Int)

  /** The scope of a statement in the root graph. No subgraph has this
    * [[RSubgraph.seq]], because the first subgraph gets 1. */
  val RootScope = 0

/** @param defaults the numbers of the default statements that reach the node,
  *                 from the outer scope to the inner scope. A later statement
  *                 wins. They give the values that the node has with no
  *                 attributes of its own. */
final case class RNode(id: String, attrs: Attrs, defaults: Vector[Int] = Vector.empty) derives CanEqual

/** @param defaults as [[RNode.defaults]], for the edge. */
final case class REdge(
    tail:     String,
    head:     String,
    attrs:    Attrs,
    tailPort: Option[ast.Port] = None,
    headPort: Option[ast.Port] = None,
    defaults: Vector[Int] = Vector.empty
) derives CanEqual:
  /** `field` / `field:compass` / `compass` string (json0/dot_json form). */
  private def portStr(p: ast.Port): String =
    val c = p.compass.map(_.toString.toLowerCase.replace("underscore", "_"))
    (p.name.map(_.value), c) match
      case (Some(n), Some(cp)) => s"$n:$cp"
      case (Some(n), None)     => n
      case (None, Some(cp))    => cp
      case (None, None)        => ""
  def tailPortStr: Option[String] = tailPort.map(portStr).filter(_.nonEmpty)
  def headPortStr: Option[String] = headPort.map(portStr).filter(_.nonEmpty)

  /** `chkPort`'s `port.name` (utils.c): the raw port spec after its first
    * `:` if any, else the whole — i.e. the compass when `field:compass`
    * was given (`f2:s` ⇒ `s`), else the field/compass token. Drives the
    * svg edge `<title>` (`\E` expansion, labels.c), distinct from the
    * json0 `tailport`/`headport` which keep the full `field:compass`. */
  private def portName(p: ast.Port): String =
    p.compass
      .map(_.toString.toLowerCase.replace("underscore", "_"))
      .orElse(p.name.map(_.value))
      .getOrElse("")
  def tailPortName: Option[String] = tailPort.map(portName).filter(_.nonEmpty)
  def headPortName: Option[String] = headPort.map(portName).filter(_.nonEmpty)

/** A subgraph in the resolved tree (M6 clusters). Additive: non-clustered
  * graphs have an empty [[RGraph.subgraphs]] so every earlier milestone is
  * byte-identical.
  *
  * @param id       resolved cgraph name — the verbatim id for named subgraphs
  *                 (`cluster_0`), or the synthesized anonymous name `%<n>`.
  * @param label    the subgraph's graph-`label` attr, `""` if none. It is the
  *                 value in [[attrs]]: the subgraph's own value, or the value
  *                 that it got from its parent (cgraph `agmakeattrs`).
  * @param htmlKeys keys of [[attrs]] whose value came from an HTML-like
  *                 `<...>` string, as in [[Attrs]]. An inherited value keeps
  *                 the form of the parent value.
  * @param ownKeys  keys that a graph-attribute statement in a body of this
  *                 subgraph sets, also when the value is empty or is equal to
  *                 the parent value. A key that only the parent sets, or only
  *                 a child, is not in it.
  * @param isCluster whether `id` starts with `cluster` (drives layout + emit).
  * @param rank     `rank=same|min|max|source|sink`, if set (a rank-constraint
  *                 subgraph — evicts its nodes from any cluster membership).
  *                 It is the value in [[attrs]], as for [[label]].
  * @param nodeIds  nodes referenced *directly* in this subgraph (first-mention
  *                 order): by a node statement, or as an end of an edge
  *                 statement. A subgraph end of an edge statement gives each
  *                 of its nodes, also the nodes of its inner subgraphs.
  *                 Raw membership; the emitter applies the ownership
  *                 rule (rank-constraint eviction) and re-orders by global id.
  * @param edgeIdxs indices into [[RGraph.edges]] for edges declared *directly*
  *                 in this subgraph.
  * @param children nested subgraphs, in declaration order.
  *
  * One [[RSubgraph]] holds all bodies of one cgraph subgraph. Sibling bodies
  * with the same name are one subgraph (cgraph `agsubg`), and the subgraph
  * keeps the position of its first body. Thus `nodeIds`, `edgeIdxs`,
  * `children`, `attrs` and `ownKeys` contain the data of all of its bodies.
  */
final case class RSubgraph(
    id:        String,
    label:     String,
    isCluster: Boolean,
    rank:      Option[String],
    nodeIds:   Vector[String],
    edgeIdxs:  Vector[Int],
    children:  Vector[RSubgraph],
    /** The subgraph's own graph-attribute values: the enclosing scope's graph
      * attrs at creation (DOT inheritance) overlaid with its locally-declared
      * ones (`graph [...]` / bare `k=v`). Drives the writers' cluster attr
      * echo (`sgAttrs`) and the cluster style/color rendering in `Svg`. */
    attrs:     Map[String, String] = Map.empty,
    /** cgraph `AGSEQ` of the subgraph: its position (from 1) in the creation
      * order of ALL subgraphs, plain and cluster. One counter serves the
      * whole graph (cgraph `agnextseq` on the shared closure). The svg
      * cluster id is `clust<seq>` (emit.c `getObjId`): in 202, `cluster_q`
      * is the sixth subgraph, so its id is `clust6`. A second body of a
      * named subgraph keeps the first seq, but its new children get new
      * seqs, so this order can differ from the preorder of the tree. */
    seq:       Int = 0,
    htmlKeys:  Set[String] = Set.empty,
    ownKeys:   Set[String] = Set.empty
) derives CanEqual:
  /** True when [[label]] came from an HTML-like `<...>` string (Graphviz
    * `LT_HTML`). Then [[label]] is the raw markup. */
  def labelHtml: Boolean = htmlKeys.contains("label")

final case class RGraph(
    strict:    Boolean,
    directed:  Boolean,
    name:      Option[String],
    rootAttrs: Attrs,
    nodes:     Vector[RNode],
    edges:     Vector[REdge],
    subgraphs: Vector[RSubgraph] = Vector.empty,
    // Every graph-scoped attribute key declared *anywhere* (root or a
    // subgraph), in first-declaration order — the `agnxtattr` order gv's
    // `write_attrs` walks for the root object. A key declared only inside a
    // cluster (e.g. `label` via `cluster_0`) still surfaces at the root with
    // its default value.
    graphAttrKeys: Vector[String] = Vector.empty,
    // External image-dimension table (src → natural size). Not in the DOT —
    // supplied by the caller, mirroring viz-js's `images` render option — so a
    // referenced `<IMG>`/`image=` can be sized and an `<image>` element emitted.
    images: ImageDim.Table = ImageDim.empty,
    // The `node [...]` and `edge [...]` statements of each scope, in text order.
    // The layout does not read them: each element already has their values.
    defaults: Vector[RDefault] = Vector.empty
) derives CanEqual

/** AST → [[RGraph]]. Implements DOT scoping: `node`/`edge`/`graph` default
  * statements affect items created *after* them in the current scope and are
  * inherited by nested subgraphs; a node is seeded with the defaults in force
  * at first mention, then each later mention merges explicit attributes.
  */
object AttrResolver:

  /** utils.c `chkPort`: cgraph keeps the port of an edge end as one string
    * (`tailport`/`headport`). `chkPort` cuts the string at the first `:`.
    * The part before the `:` is the cell name, and the part after it is the
    * compass point. A string with no `:` is one token. */
  def chkPortSplit(v: String): ast.Port =
    v.split(":", 2) match
      case Array(nm, cp) => ast.Port(Some(ast.Id(nm)).filter(_.value.nonEmpty), ast.Compass.from(cp))
      case arr           => ast.Port(Some(ast.Id(arr.headOption.getOrElse(""))), None)

  /** A syntax port in the form `r:"f1:s"` has one quoted token with a `:`.
    * cgraph stores the same string as for `r:f1:s`, and `chkPort` cuts it at
    * the first `:`. Thus the two forms give the same port. Other syntax
    * ports stay as the parser makes them. */
  def chkPort(p: ast.Port): ast.Port =
    p match
      case ast.Port(Some(nm), None) if !nm.html && nm.value.contains(':') => chkPortSplit(nm.value)
      case _                                                              => p

  /** The node defaults or the edge defaults at one place of the text: their
    * values, and the numbers of the statements that give them. The two agree:
    * `values` is the union of the values of `statements`, in their order. */
  private final case class Defaults(values: Attrs, statements: Vector[Int]):
    def ++(o: Defaults): Defaults = Defaults(values ++ o.values, statements ++ o.statements)

  private object Defaults:
    val empty: Defaults = Defaults(Attrs.empty, Vector.empty)

  private final case class Scope(node: Defaults, edge: Defaults, graph: Attrs)

  /** One subgraph (or the root) while the resolver reads the AST. It becomes
    * one [[RSubgraph]] at the end.
    *
    * cgraph `agsubg(parent, name, TRUE)` finds a subgraph by its name among the
    * subgraphs of `parent`. If it finds one, it returns it, and the parser
    * adds the second body to that subgraph. Thus each builder can get more
    * than one body, and it keeps its data from one body to the next.
    *
    * @param graph     the graph-attribute values of the subgraph. A new builder
    *                  gets the values of the parent scope (cgraph
    *                  `agraphattr_init`). Each graph-attribute statement then
    *                  changes them. A new child subgraph gets these values.
    * @param localNode the node defaults that the bodies of this subgraph
    *                  declare. cgraph keeps them in the node dictionary of
    *                  the subgraph, so they apply in a later body too.
    * @param localEdge the edge defaults that the bodies declare, as for nodes.
    * @param ownKeys   the keys that the graph-attribute statements of the bodies
    *                  set ([[RSubgraph.ownKeys]]).
    */
  private final class Builder(val id: String, var graph: Attrs, val seq: Int = RDefault.RootScope):
    val nodeIds   = mutable.LinkedHashSet.empty[String] // first-mention order
    val edgeIdxs  = mutable.ListBuffer.empty[Int]
    val children  = mutable.ListBuffer.empty[Builder]   // first-body order
    val named     = mutable.HashMap.empty[String, Builder] // named children, by name
    var localNode = Defaults.empty
    var localEdge = Defaults.empty
    var ownKeys   = Set.empty[String]

  def resolve(g: ast.Graph): RGraph =
    val nodes     = mutable.LinkedHashMap.empty[String, Attrs]
    val edges     = mutable.ListBuffer.empty[REdge]
    var rootAttrs = Attrs.empty
    val defaults  = mutable.ListBuffer.empty[RDefault] // text order
    // The statements that reach each node: those at its first mention.
    val nodeReach = mutable.HashMap.empty[String, Vector[Int]]

    // Anonymous cgraph object ids (id.c `idmap`): a *single* counter shared by
    // the unnamed root graph, every edge (all DOT edges are keyless ⇒
    // anonymous), and every anonymous subgraph, ticked in parse/creation
    // order. The Nth anon object gets id `counter*2+1`; an anonymous subgraph
    // prints as `%<id>` (id.c `agnameof`). Named nodes/subgraphs use a string
    // id ⇒ they do **not** tick. Derived + oracle-verified (PORT.md §5.2).
    var anonCtr = if g.id.isEmpty then 1 else 0 // unnamed root consumes id 1

    // cgraph AGSEQ of the subgraphs (RSubgraph.seq): one counter for all
    // subgraphs, in creation order. The first subgraph gets 1.
    var sgSeq = 0

    // graph-attribute keys in first-declaration order, across all levels
    val graphAttrKeys = mutable.LinkedHashSet.empty[String]

    def ensureNode(id: String, sc: Scope): Unit =
      if !nodes.contains(id) then
        nodes(id) = sc.node.values
        nodeReach(id) = sc.node.statements

    def mergeNode(id: String, sc: Scope, explicit: Attrs): Unit =
      ensureNode(id, sc)
      nodes(id) = nodes(id) ++ explicit

    /** Open a subgraph body, as cgraph `agsubg(parent, name, TRUE)` does.
      *
      * A named subgraph that `parent` already has opens again: the body adds
      * to it, and the subgraph keeps its first position. A subgraph with the
      * same name under a different parent is a different subgraph, because
      * `agsubg` looks only at the subgraphs of `parent`. Each anonymous
      * `{ … }` is a new subgraph, because cgraph gives it a new id. The
      * anonymous counter ticks before the body, because the `{`-time id comes
      * before the ids of the anonymous objects in the body. */
    def enterSub(sg: ast.Subgraph, sc: Scope, parent: Builder): Builder =
      def create(id: String): Builder =
        sgSeq += 1
        val b = Builder(id, sc.graph, sgSeq)
        parent.children += b
        b
      val b = sg.id match
        case Some(name) => parent.named.getOrElseUpdate(name.value, create(name.value))
        case None       => val s = s"%${anonCtr * 2 + 1}"; anonCtr += 1; create(s)
      // The node and edge dictionaries of a subgraph view the dictionaries of
      // its parent (cgraph `dtview`). Thus a body sees the current defaults of
      // the parent, and the defaults of this subgraph replace them. The graph
      // values of the subgraph go to its children: cgraph
      // `unviewsubgraphsattr` keeps the old value in an existing subgraph
      // when the parent declares a new value.
      val scope = Scope(sc.node ++ b.localNode, sc.edge ++ b.localEdge, b.graph)
      walk(sg.stmts, scope, b, isRoot = false)
      b

    /** All nodes of a subgraph: its own nodes, and the nodes of each inner
      * subgraph, at each level. cgraph puts a node in its subgraph and in each
      * outer subgraph. The result can have a node more than one time. */
    def allNodeIds(b: Builder): Iterator[String] =
      b.nodeIds.iterator ++ b.children.iterator.flatMap(allNodeIds)

    /** Make the [[RSubgraph]] tree of a builder, after all of its bodies. */
    def build(b: Builder): RSubgraph =
      val sgAttrs = b.graph.toMap
      // is_a_cluster (utils.c:692): case-INSENSITIVE "cluster" name prefix,
      // OR mapbool of the `cluster` attr (inherited defaults included).
      def mapBool(v: String): Boolean = v.toLowerCase match
        case "true" | "yes" => true
        case "false" | "no" => false
        case other          => other.toIntOption.exists(_ > 0)
      val isClu = b.id.toLowerCase.startsWith("cluster") || sgAttrs.get("cluster").exists(mapBool)
      // The label and the rank are graph attributes like the others. Thus a
      // subgraph gets them from its parent when cgraph makes it
      // (`agmakeattrs` copies the parent values), and its own value wins.
      // A value that the parent declares later does not go to the subgraph
      // (`unviewsubgraphsattr`).
      RSubgraph(b.id, b.graph.getOrElse("label", ""), isClu, b.graph.get("rank"),
        b.nodeIds.toVector, b.edgeIdxs.toVector, b.children.iterator.map(build).toVector, sgAttrs,
        b.seq, b.graph.htmlKeys, b.ownKeys)

    /** Read one body into `level`. A statement changes the data of `level`,
      * and a default statement also changes the scope of the next statements
      * in the body. */
    def walk(stmts: List[ast.Stmt], sc0: Scope, level: Builder, isRoot: Boolean): Unit =
      var sc = sc0

      def setGraph(a: Attrs): Unit =
        if isRoot then rootAttrs = rootAttrs ++ a
        sc = sc.copy(graph = sc.graph ++ a)
        level.graph = sc.graph
        level.ownKeys = level.ownKeys ++ a.toMap.keySet

      // Record a default statement of `level`, and give its values.
      def declare(target: RDefault.Target, a: Attrs): Defaults =
        val isTop = level.nodeIds.isEmpty && level.edgeIdxs.isEmpty && level.children.isEmpty
        val place = if isTop then RDefault.Place.Top else RDefault.Place.After(level.children.length, nodes.size)
        defaults += RDefault(target, level.seq, a, place)
        Defaults(a, Vector(defaults.length - 1))

      stmts.foreach {
        case ast.Stmt.AttrStmt(target, as) =>
          val a = Attrs.of(as)
          target match
            case ast.AttrTarget.Node =>
              val d = declare(RDefault.Target.Node, a)
              sc = sc.copy(node = sc.node ++ d)
              level.localNode = level.localNode ++ d
            case ast.AttrTarget.Edge =>
              val d = declare(RDefault.Target.Edge, a)
              sc = sc.copy(edge = sc.edge ++ d)
              level.localEdge = level.localEdge ++ d
            case ast.AttrTarget.Graph =>
              as.foreach { case (k, _) => graphAttrKeys += k.value }
              setGraph(a)

        case ast.Stmt.Assign(k, v) =>
          graphAttrKeys += k.value
          setGraph(Attrs(Map(k.value -> v.value), if v.html then Set(k.value) else Set.empty))

        case ast.Stmt.NodeStmt(nid, as) =>
          mergeNode(nid.id.value, sc, Attrs.of(as))
          level.nodeIds += nid.id.value

        case ast.Stmt.EdgeStmt(ends, as) =>
          val ea = Attrs.of(as)
          val ids = ends.map {
            case ast.EdgeEnd.Node(n) =>
              // cgraph appendnode: an edge endpoint declares its node THE
              // MOMENT it is parsed — before any later subgraph end declares
              // its members (`A -> {B,C}` seq-numbers A before B/C).
              ensureNode(n.id.value, sc)
              List((n.id.value, n.port))
            case ast.EdgeEnd.Sub(sg) =>
              val sub = enterSub(sg, sc, level)
              // cgraph expands a subgraph endpoint via agfstnode/agnxtnode
              // over the subgraph's node SET — ordered by global node seq
              // (creation order), NOT brace order: `2 -> {3;T1}` creates the
              // T1 edge first when T1 predates 3. (`nodes` insertion order
              // IS seq order.) Subgraph ends carry no port. The set of a
              // subgraph that opens again also has the nodes of its earlier
              // bodies. cgraph puts a node in each outer subgraph too, so the
              // set also has the nodes of each inner subgraph:
              // `x -> subgraph s { subgraph t { a } b }` gives `x -> a` and
              // `x -> b`.
              val seqIdx = nodes.keysIterator.zipWithIndex.toMap
              allNodeIds(sub).distinct.toVector.sortBy(seqIdx).map((_, None))
          }
          // cgraph `agedge` puts the two ends of each edge in the subgraph of
          // the edge statement. Thus `level` gets each end, also a node of an
          // inner subgraph of a subgraph end. This is the same as an explicit
          // edge to that node.
          ids.foreach(_.foreach { case (nm, _) => level.nodeIds += nm })
          ids.zip(ids.drop(1)).foreach { case (tails, heads) =>
            for (t, tp) <- tails; (h, hp) <- heads do
              ensureNode(t, sc)
              ensureNode(h, sc)
              level.edgeIdxs += edges.length // record index before append
              // `tailport`/`headport` ATTRS are the same channel as `:port`
              // syntax (the DOT parser stores syntax ports into these attrs;
              // common_init_edge reads them back). The last write wins:
              // `newedge` copies the `edge [...]` values, then `mkport` writes
              // the syntax port, then `applyattrs` writes the attribute list
              // of the statement. An empty value in that list is also a write,
              // and it removes the port.
              // A single token stays a NAME; poly/record resolution decides
              // whether it is a compass (chkPort splits at the first ':').
              val eAttrs = sc.edge.values ++ ea
              def endPort(key: String, syntax: Option[ast.Port]): Option[ast.Port] =
                def attrPort = eAttrs.get(key).filter(_.nonEmpty).map(AttrResolver.chkPortSplit)
                if ea.get(key).isDefined then attrPort
                else syntax.map(AttrResolver.chkPort).orElse(attrPort)
              edges += REdge(t, h, eAttrs, endPort("tailport", tp), endPort("headport", hp),
                defaults = sc.edge.statements)
              anonCtr += 1                    // every edge is anonymous ⇒ tick
          }

        case ast.Stmt.SubStmt(sg) =>
          enterSub(sg, sc, level)
      }

    val root = Builder(g.id.fold("")(_.value), Attrs.empty)
    walk(g.stmts, Scope(Defaults.empty, Defaults.empty, Attrs.empty), root, isRoot = true)

    RGraph(
      strict    = g.strict,
      directed  = g.directed,
      name      = g.id.map(_.value),
      rootAttrs = rootAttrs,
      nodes     = nodes.iterator.map { case (id, a) => RNode(id, a, nodeReach(id)) }.toVector,
      edges     = edges.toVector,
      subgraphs = root.children.iterator.map(build).toVector,
      graphAttrKeys = graphAttrKeys.toVector,
      defaults      = defaults.toVector
    )

end AttrResolver
