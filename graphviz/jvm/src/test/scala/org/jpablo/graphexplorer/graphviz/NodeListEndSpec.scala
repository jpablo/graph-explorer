package org.jpablo.graphexplorer.graphviz

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.dotlang.{CstParser, DotParser}
import org.jpablo.graphexplorer.graphviz.model.{AttrResolver, REdge, RGraph}

/** A node list as an end of an edge statement (`a:n, b:s -> c`).
  *
  * For the parser of cgraph (grammar.y), a node list is not a subgraph. `appendnode` makes each node in the scope of the
  * statement and keeps its port. `endedge` then makes the edges in the order of the list. Thus a list makes no
  * anonymous subgraph and takes no anonymous id.
  *
  * The expected edges of each test are the edges of `dot -Tcanon` (Graphviz 14.1.5) for the text. The numbers and the
  * names of the subgraphs come from the `dot_json` of viz-js (Graphviz 13.0.1).
  */
class NodeListEndSpec extends FunSuite:

  private def resolve(dot: String): RGraph =
    AttrResolver.resolve(DotParser.parse(dot).fold(e => fail(s"parse: $e\n$dot"), identity))

  private def show(e: REdge): String =
    s"${e.tail}${e.tailPortStr.fold("")(":" + _)} ${e.head}${e.headPortStr.fold("")(":" + _)}"

  private val cases = Seq(
    ("each node of a tail list keeps its port", "digraph { a:n, b:s -> c }", Vector("a:n c", "b:s c")),
    (
      "each node of a head list keeps its port",
      "digraph { a, b -> c, d:w }",
      Vector("a c", "a d:w", "b c", "b d:w")
    ),
    ("a port can have a name and a compass point", "digraph { a:n:s, b:f:w -> c }", Vector("a:n:s c", "b:f:w c")),
    ("the order of the list gives the order of the edges", "digraph { b; a; a, b -> c }", Vector("a c", "b c")),
    ("a node can be in the list two times", "digraph { a, a -> b }", Vector("a b", "a b")),
    ("the list of attributes wins over the ports", "digraph { a:n, b -> c [tailport=e] }", Vector("a:e c", "b:e c")),
    (
      "a chain: the ports of a middle list go to the two sides",
      "graph { a:n, b -- c:s, d -- e }",
      Vector("a:n c:s", "a:n d", "b c:s", "b d", "c:s e", "d e")
    ),
    ("strict: the last port of a node wins", "strict digraph { a:n, a:s -> b }", Vector("a:s b")),
    (
      "strict: an undirected edge with the two orders of its ends",
      "strict graph { a:n, b:s -- a:e, b:w }",
      Vector("a:n a:e", "a:e b:s", "b:s b:w")
    )
  )

  for (name, dot, expected) <- cases do
    test(name):
      val g = resolve(dot)
      assertEquals(g.edges.map(show), expected)
      assertEquals(g.subgraphs, Vector.empty)

  test("a list takes no anonymous id"):
    def ids(dot: String) = resolve(dot).subgraphs.map(_.id)
    assertEquals(ids("digraph { a, b -> c; { z } }"), Vector("%7"))
    assertEquals(ids("digraph { a, b -> { c d } -> e:n, f }"), Vector("%3"))

  test("the nodes of a list are nodes of the subgraph of the statement"):
    val g = resolve("digraph { subgraph s { a, b -> c } d }")
    assertEquals(g.subgraphs.map(s => (s.id, s.nodeIds, s.edgeIdxs)), Vector(("s", Vector("a", "b", "c"), Vector(0, 1))))
    assertEquals(g.subgraphs.flatMap(_.children), Vector.empty)

  test("the nodes of a list get the node defaults of the statement"):
    val g = resolve("digraph { node [color=red]; a, b -> c; node [color=blue]; d, a -> e }")
    assertEquals(
      g.nodes.map(n => n.id -> n.attrs.get("color").getOrElse("")),
      Vector("a" -> "red", "b" -> "red", "c" -> "red", "d" -> "blue", "e" -> "blue")
    )

  test("the concrete tree gives the same graph"):
    for (_, dot, _) <- cases do
      assertEquals(CstParser.parse(dot).map(_.toAst), DotParser.parse(dot), dot)
