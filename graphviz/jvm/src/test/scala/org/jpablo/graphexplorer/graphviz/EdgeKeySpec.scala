package org.jpablo.graphexplorer.graphviz

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.dotlang.DotParser
import org.jpablo.graphexplorer.graphviz.model.{AttrResolver, REdge, RGraph}
import org.jpablo.graphexplorer.graphviz.output.Output

/** The attribute `key` in the list of an edge statement is the name of the edge.
  *
  * The parser gives the name to `agedge` (edge.c). `agedge` looks for an edge with the same two ends and the same name,
  * and the statement writes that edge. When there is no such edge, `agedge` makes one. In a strict graph it makes no
  * edge when the subgraph of the statement already has an edge from the same tail to the same head. Then the statement
  * writes nothing.
  *
  * The expected edges of each test are the edges of `dot -Tcanon` (Graphviz 14.1.5) for the text. The numbers and the
  * names of the subgraphs come from the `dot_json` of viz-js (Graphviz 13.0.1).
  */
class EdgeKeySpec extends FunSuite:

  private def resolve(dot: String): RGraph =
    AttrResolver.resolve(DotParser.parse(dot).fold(e => fail(s"parse: $e\n$dot"), identity))

  private def show(e: REdge): String =
    val attrs = (e.attrs.toMap.toVector ++ e.key.map(k => "key" -> (if k.html then s"<${k.value}>" else k.value)))
      .filter((k, v) => v.nonEmpty && k != "tailport" && k != "headport").sorted.map((k, v) => s"$k=$v")
    val list = if attrs.isEmpty then "" else attrs.mkString(" [", ", ", "]")
    s"${e.tail}${e.tailPortStr.fold("")(":" + _)} ${e.head}${e.headPortStr.fold("")(":" + _)}$list"

  for (name, dot, expected) <- Seq(
      (
        "two edges with the same key are one edge",
        "digraph { a -> b [key=x]; a -> b [key=x, color=red] }",
        Vector("a b [color=red, key=x]")
      ),
      (
        "two edges with different keys are two edges",
        "digraph { a -> b [key=x]; a -> b [key=y] }",
        Vector("a b [key=x]", "a b [key=y]")
      ),
      (
        "an edge with no key is a new edge",
        "digraph { a -> b [key=x]; a -> b; a -> b [key=x, color=red] }",
        Vector("a b [color=red, key=x]", "a b")
      ),
      ("an empty key is a name", "digraph { a -> b [key=\"\"]; a -> b [key=\"\", color=red] }", Vector("a b [color=red]")),
      ("the last key of the list counts", "digraph { a -> b [key=x, key=y]; a -> b [key=y, color=red] }", Vector("a b [color=red, key=y]")),
      (
        "the same key between other nodes is a different edge",
        "digraph { a -> b [key=x]; b -> a [key=x]; c -> d [key=x] }",
        Vector("a b [key=x]", "b a [key=x]", "c d [key=x]")
      ),
      (
        "an HTML-like key is different from a string",
        "digraph { a -> b [key=<x>]; a -> b [key=x, color=red] }",
        Vector("a b [key=<x>]", "a b [color=red, key=x]")
      ),
      (
        "a key of an edge statement `edge [...]` has no effect",
        "digraph { edge [key=x]; a -> b; a -> b }",
        Vector("a b", "a b")
      ),
      (
        "undirected: the other order of the ends is the same edge",
        "graph { a:s -- b [key=x]; b:n -- a [key=x, color=red] }",
        Vector("a:s b:n [color=red, key=x]")
      ),
      ("each edge of a chain has the key", "digraph { a -> b -> c [key=x]; a -> b [key=x, color=red] }", Vector("a b [color=red, key=x]", "b c [key=x]")),
      (
        "strict: a statement with no key writes the edge with a key",
        "strict digraph { a -> b [key=x]; a -> b [color=red] }",
        Vector("a b [color=red, key=x]")
      ),
      ("strict: a new key writes nothing", "strict digraph { a -> b [key=x]; a -> b [key=y, color=red] }", Vector("a b [key=x]")),
      ("strict: a key after an edge with no key writes nothing", "strict digraph { a -> b; a -> b [key=x, color=red] }", Vector("a b")),
      (
        "strict: a new key in the other direction makes an edge",
        "strict graph { a -- b; b -- a [key=x, color=red] }",
        Vector("a b", "b a [color=red, key=x]")
      ),
      (
        "strict: a statement with no key first looks for the edge with its own order of the ends",
        "strict graph { a -- b; b -- a [key=x, color=red]; a -- b [style=dashed]; b -- a [penwidth=2] }",
        Vector("a b [style=dashed]", "b a [color=red, key=x, penwidth=2]")
      )
    )
  do test(name)(assertEquals(resolve(dot).edges.map(show), expected))

  test("strict: a new key in a subgraph that does not have the edge makes an edge there"):
    val g = resolve("strict digraph { a -> b; subgraph s { a -> b [key=x, color=red]; a -> b [penwidth=2] } }")
    assertEquals(g.edges.map(show), Vector("a b", "a b [color=red, key=x, penwidth=2]"))
    assertEquals(g.subgraphs.map(s => s.id -> s.edgeIdxs), Vector("s" -> Vector(1)))

  test("an edge with a key can be in two subgraphs"):
    val g = resolve("digraph { subgraph s { a -> b [key=x] } subgraph t { a -> b [key=x, color=red] } }")
    assertEquals(g.edges.map(show), Vector("a b [color=red, key=x]"))
    assertEquals(g.subgraphs.map(s => s.id -> s.edgeIdxs), Vector("s" -> Vector(0), "t" -> Vector(0)))

  test("an edge with a key takes no anonymous id"):
    def ids(dot: String) = resolve(dot).subgraphs.map(_.id)
    assertEquals(ids("digraph { a -> b [key=x]; a -> b [key=y]; { z } }"), Vector("%3"))
    assertEquals(ids("digraph { a -> b [key=x]; a -> b; { z } }"), Vector("%5"))
    // cgraph keeps a name that starts with `%` for itself, and gives the edge an anonymous id.
    assertEquals(ids("digraph { a -> b [key=\"%5\"]; a -> b [key=\"%5\"]; { z } }"), Vector("%5"))

  test("a key that starts with % takes one anonymous id in the whole graph"):
    // `agmapnametoid` keeps one id for the name, also for an edge between other nodes.
    val g = resolve("digraph { a -> b [key=\"%k\"]; c -> d [key=\"%k\"]; { z } }")
    assertEquals(g.edges.map(show), Vector("a b [key=%k]", "c d [key=%k]"))
    assertEquals(g.subgraphs.map(_.id), Vector("%5"))

  test("the JSON of Graphviz has no key, and the structure has it"):
    val g = resolve("digraph { a -> b [key=x, color=red] }")
    def edge(json: String) = ujson.read(json)("edges")(0).obj
    assertEquals(edge(Output.dotJson(g)).get("key"), None)
    assertEquals(edge(Output.json0(g)).get("key"), None)
    assertEquals(edge(Output.dotJsonStructure(g)).get("key").map(_.str), Some("x"))
    assertEquals(edge(Output.dotJsonStructure(g)).get("_html"), None)

  test("the structure gives the form of an HTML-like key"):
    val g = resolve("digraph { a -> b [key=<x>, label=<l>] }")
    val edge = ujson.read(Output.dotJsonStructure(g))("edges")(0)
    assertEquals(edge("key").str, "x")
    assertEquals(edge("_html").arr.map(_.str).toSet, Set("key", "label"))
