package org.jpablo.graphexplorer.graphviz

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.dotlang.DotParser
import org.jpablo.graphexplorer.graphviz.model.{AttrResolver, REdge, RGraph}
import org.jpablo.graphexplorer.graphviz.output.{Output, Svg}

/** The three places that can give the port of an arrow end, and their order.
  *
  * cgraph keeps one string for each end (`tailport`/`headport`). The parser
  * (`newedge` in grammar.y) makes the edge with the values of the `edge [...]`
  * statements. Then it writes the port of the arrow end (`mkport`), and after
  * that the attribute list of the statement (`applyattrs`). The last write
  * wins. An empty value is also a write: the end then has no port.
  *
  * The expected arrows of each test are the arrows of `dot -Tcanon` (Graphviz
  * 14.1.5) for the text.
  */
class EdgePortOrderSpec extends FunSuite:

  private def resolve(dot: String): RGraph =
    AttrResolver.resolve(DotParser.parse(dot).fold(e => fail(s"parse: $e\n$dot"), identity))

  private def arrow(e: REdge): String =
    s"${e.tail}${e.tailPortStr.fold("")(":" + _)}->${e.head}${e.headPortStr.fold("")(":" + _)}"

  for (name, dot, expected) <- Seq(
      ("tailport wins over the port of the arrow end", "c:s -> d [tailport=n]", Vector("c:n->d")),
      ("headport wins over the port of the arrow end", "a -> b:n [headport=e]", Vector("a->b:e")),
      ("each end has its own attribute", "a:s -> b:n [headport=e, tailport=w]", Vector("a:w->b:e")),
      ("the attribute replaces the cell and the compass point", "a:f0:s -> b [tailport=\"f1:n\"]", Vector("a:f1:n->b")),
      ("the attribute with only a compass point removes the cell", "a:f0:s -> b [tailport=n]", Vector("a:n->b")),
      ("the last value of the list wins", "a:s -> b [tailport=n, tailport=w]", Vector("a:w->b")),
      ("an empty tailport removes the port of the arrow end", "c:s -> d [tailport=\"\"]", Vector("c->d")),
      ("an empty headport removes the port of the arrow end", "c -> d:s [headport=\"\"]", Vector("c->d")),
      ("tailport applies to each arrow of a chain", "a:s -> b:n -> c [tailport=e]", Vector("a:e->b:n", "b:e->c")),
      ("headport applies to each arrow of a chain", "a:s -> b:n -> c:w [headport=e]", Vector("a:s->b:e", "b:n->c:e")),
      (
        "the attributes apply to each arrow of a subgraph end",
        "{a b} -> c:n [tailport=e, headport=w]",
        Vector("a:e->c:w", "b:e->c:w")
      ),
      ("the port of the arrow end wins over the edge statement", "edge [tailport=e]; a:s -> b", Vector("a:s->b")),
      ("the edge statement gives the port of an end with no port", "edge [tailport=e]; a -> b", Vector("a:e->b")),
      (
        "tailport wins over the arrow end and the edge statement",
        "edge [tailport=e]; a:s -> b [tailport=n]",
        Vector("a:n->b")
      ),
      (
        "an empty tailport removes the port of the edge statement",
        "edge [tailport=e]; c -> d [tailport=\"\"]",
        Vector("c->d")
      ),
      (
        "an empty tailport removes the ports of the arrow end and the edge statement",
        "edge [tailport=e]; c:s -> d [tailport=\"\"]",
        Vector("c->d")
      )
    )
  do
    test(name):
      assertEquals(resolve(s"digraph { $dot }").edges.map(arrow), expected)

  test("in an undirected graph, tailport wins over the port of the first end"):
    assertEquals(resolve("graph { a:s -- b; b:n -- a [tailport=w] }").edges.map(arrow), Vector("a:s->b", "b:w->a"))

  // The writers read the ports and the attributes of the edge. The two must agree.
  for (name, own, plain) <- Seq(
      ("tailport", "c:s -> d [tailport=n]", "c:n -> d"),
      ("headport", "c -> d:s [headport=e]", "c -> d:e"),
      ("an empty tailport", "c:s -> d [tailport=\"\"]", "c -> d")
    )
  do
    test(s"$name over the arrow end gives the drawing of the arrow with that port"):
      val (a, b) = (resolve(s"digraph { $own }"), resolve(s"digraph { $plain }"))
      assertEquals(Output.dotJson(a), Output.dotJson(b))
      assertEquals(Output.json0(a), Output.json0(b))
      assertEquals(Svg.svg(a), Svg.svg(b))
