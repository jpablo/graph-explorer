package org.jpablo.graphexplorer.graphviz

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.dotlang.DotParser
import org.jpablo.graphexplorer.graphviz.model.{AttrResolver, REdge, RGraph, RSubgraph}
import org.jpablo.graphexplorer.graphviz.output.{Output, Svg}

/** A `strict` graph has at most one edge between the same two nodes.
  *
  * For each pair of ends, the parser (`newedge` in grammar.y) calls `agedge`. In a strict graph, `agedge` first looks
  * for an edge with these ends. In an undirected graph, it looks for the two orders of the ends. When it finds one, the
  * parser writes the ports and the attribute list on that edge, and makes no new edge. The edge keeps each value that
  * the statement does not write, and it does not get the `edge [...]` values of the later statement.
  *
  * The expected edges of each test are the edges of `dot -Tcanon` (Graphviz 14.1.5) for the text. Graphviz 13.0.1
  * (viz-js) gives the same edges.
  */
class StrictEdgeSpec extends FunSuite:

  private def resolve(dot: String): RGraph =
    AttrResolver.resolve(DotParser.parse(dot).fold(e => fail(s"parse: $e\n$dot"), identity))

  /** The edge as `dot -Tcanon` prints it: the ports at the ends, and the other values that are not empty. */
  private def show(e: REdge): String =
    val attrs = e.attrs.toMap.toVector
      .filter((k, v) => v.nonEmpty && k != "tailport" && k != "headport").sorted.map((k, v) => s"$k=$v")
    val list = if attrs.isEmpty then "" else attrs.mkString(" [", ", ", "]")
    s"${e.tail}${e.tailPortStr.fold("")(":" + _)} ${e.head}${e.headPortStr.fold("")(":" + _)}$list"

  private def edges(dot: String): Vector[String] = resolve(dot).edges.map(show)

  /** Each subgraph, in preorder, with its edges. */
  private def subgraphs(g: RGraph): Vector[(String, Vector[String])] =
    def walk(s: RSubgraph): Vector[(String, Vector[String])] =
      (s.id -> s.edgeIdxs.map(i => s"${g.edges(i).tail} ${g.edges(i).head}")) +: s.children.flatMap(walk)
    g.subgraphs.flatMap(walk)

  for (name, dot, expected) <- Seq(
      ("a duplicate is not a new edge", "strict digraph { a -> b; a -> b }", Vector("a b")),
      ("a duplicate writes its port", "strict digraph { a:s -> b; a -> b [tailport=n] }", Vector("a:n b")),
      ("the port of the later arrow end wins", "strict digraph { a -> b [tailport=n]; a:s -> b }", Vector("a:s b")),
      ("an end with no port keeps the port of the edge", "strict digraph { a:s -> b; a -> b:e }", Vector("a:s b:e")),
      ("an empty port in the list removes the port", "strict digraph { a:s -> b; a -> b [tailport=\"\"] }", Vector("a b")),
      (
        "the last value of an attribute wins, and the other values stay",
        "strict digraph { a -> b [color=red, label=x]; a -> b [color=blue, style=dashed] }",
        Vector("a b [color=blue, label=x, style=dashed]")
      ),
      ("an empty value is a write", "strict digraph { a -> b [color=red]; a -> b [color=\"\"] }", Vector("a b")),
      ("the opposite direction is a different edge", "strict digraph { a -> b; b -> a [color=red] }", Vector("a b", "b a [color=red]")),
      (
        "an edge statement between the two duplicates does not change the edge",
        "strict digraph { a -> b; edge [color=red, tailport=n]; a -> b; a -> c }",
        Vector("a b", "a:n c [color=red]")
      ),
      (
        "the edge keeps the edge statement of its first arrow",
        "strict digraph { edge [color=red, tailport=e]; a -> b; edge [color=blue, tailport=w]; a -> b [label=q] }",
        Vector("a:e b [color=red, label=q]")
      ),
      (
        "a chain and a subgraph end write the edges that they find",
        "strict digraph { a -> b -> a -> b [color=red]; {a b} -> {a b} [label=k] }",
        Vector("a b [color=red, label=k]", "b a [color=red, label=k]", "a a [label=k]", "b b [label=k]")
      ),
      ("a duplicate self-loop", "strict digraph { a:s -> a:n; a -> a [headport=e, color=red] }", Vector("a:s a:e [color=red]")),
      ("a duplicate self-loop does not change its ports over", "strict graph { a:s -- a:n; a:w -- a }", Vector("a:w a:n")),
      ("undirected: the other order of the ends is the same edge", "strict graph { a -- b; b -- a [color=red] }", Vector("a b [color=red]")),
      ("undirected: the ports of the ends change over", "strict graph { a:s -- b; b:n -- a:e }", Vector("a:e b:n")),
      ("undirected: an end with no port keeps the port of the edge", "strict graph { a:s -- b; b:n -- a }", Vector("a:s b:n")),
      // `tailport` is the port of the tail of the edge, and not of the first end of the statement.
      ("undirected: the attributes of the ports do not change over", "strict graph { a:s -- b; b:n -- a [tailport=w] }", Vector("a:w b:n")),
      (
        "undirected: headport is the port of the head of the edge",
        "strict graph { a -- b [color=red]; b -- a [color=blue, headport=e] }",
        Vector("a b:e [color=blue]")
      ),
      ("a graph that is not strict keeps each duplicate", "digraph { a -> b; a -> b [color=red] }", Vector("a b", "a b [color=red]")),
      ("an undirected graph that is not strict keeps each duplicate", "graph { a -- b; b -- a }", Vector("a b", "b a"))
    )
  do test(name)(assertEquals(edges(dot), expected))

  test("a duplicate in a subgraph puts the edge in that subgraph also"):
    val g = resolve("""strict digraph {
      a -> b
      subgraph s { a -> b [color=red]; a -> b; c }
      subgraph cluster_t { subgraph u { a -> b } d }
    }""")
    assertEquals(g.edges.map(show), Vector("a b [color=red]"))
    assertEquals(subgraphs(g), Vector("s" -> Vector("a b"), "cluster_t" -> Vector.empty, "u" -> Vector("a b")))

  // cgraph takes an anonymous id only for a new edge. `dot_json` of viz-js gives these names.
  test("a duplicate takes no anonymous id"):
    val dot = "digraph { a -> b; a -> b; { x }; a -> b; { y -> z }; { w } }"
    assertEquals(resolve(s"strict $dot").subgraphs.map(_.id), Vector("%5", "%7", "%11"))
    assertEquals(resolve(dot).subgraphs.map(_.id), Vector("%7", "%11", "%15"))

  // The writers read the ports and the attributes of the edge. The two must agree.
  for (name, merged, plain) <- Seq(
      ("a duplicate", "strict digraph { a:s -> b [color=red]; a -> b [tailport=n, label=x] }", "strict digraph { a:n -> b [color=red, label=x] }"),
      ("an undirected duplicate", "strict graph { a:s -- b; b:n -- a [tailport=w] }", "strict graph { a:w -- b:n }")
    )
  do
    test(s"$name gives the drawing of the graph with one statement"):
      val (a, b) = (resolve(merged), resolve(plain))
      assertEquals(Output.dotJson(a), Output.dotJson(b))
      assertEquals(Output.json0(a), Output.json0(b))
      assertEquals(Svg.svg(a), Svg.svg(b))
