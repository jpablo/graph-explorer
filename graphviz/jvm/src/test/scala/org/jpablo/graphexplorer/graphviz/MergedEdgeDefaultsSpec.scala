package org.jpablo.graphexplorer.graphviz

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.dotlang.DotParser
import org.jpablo.graphexplorer.graphviz.model.{AttrResolver, REdge, RGraph}

/** The default statements of an edge that more than one statement writes: an edge of a strict graph, or an edge with a
  * `key`.
  *
  * cgraph gives the `edge [...]` values only when it makes the edge (`agedge`, edge.c). A later statement finds the edge
  * and writes only its own list. Thus the statements that reach the edge are those before the statement that makes it.
  * Each expected value of an attribute is the value that `dot -Tcanon` of Graphviz 14.1.5 and viz-js 3.14.0 give.
  */
class MergedEdgeDefaultsSpec extends FunSuite:

  private def resolve(dot: String): RGraph =
    AttrResolver.resolve(DotParser.parse(dot).fold(e => fail(s"parse: $e\n$dot"), identity))

  /** The values of the default statements that reach `edge`, in order. */
  private def reach(g: RGraph, edge: REdge): Vector[Map[String, String]] = edge.defaults.map(g.defaults(_).attrs.toMap)

  private def only(g: RGraph): REdge =
    assertEquals(g.edges.length, 1)
    g.edges.head

  private val red   = Map("color" -> "red")
  private val green = Map("color" -> "green")

  for (name, dot, values, statements) <- Vector(
      (
        "a strict graph",
        "strict digraph { edge [color=red]; a -> b; edge [color=green]; a -> b [style=dashed] }",
        Map("color" -> "red", "style" -> "dashed"),
        Vector(red)
      ),
      (
        "the same key",
        "digraph { edge [color=red]; a -> b [key=x]; edge [color=green]; a -> b [key=x] }",
        red,
        Vector(red)
      ),
      (
        "the ends in the other order",
        "strict graph { edge [color=red]; a -- b; edge [color=green]; b -- a }",
        red,
        Vector(red)
      ),
      (
        "no statement before the first one",
        "strict digraph { a -> b [style=dashed]; edge [color=green]; a -> b }",
        Map("style" -> "dashed"),
        Vector.empty
      ),
      (
        "two subgraphs",
        "digraph { subgraph s { edge [color=red]; a -> b [key=x] } subgraph t { edge [color=green]; a -> b [key=x] } }",
        red,
        Vector(red)
      ),
      (
        "an own value in the later statement",
        "strict digraph { edge [color=red]; a -> b [color=blue]; edge [color=green]; a -> b [color=pink] }",
        Map("color" -> "pink"),
        Vector(red)
      ),
      (
        "an empty own value in the first statement",
        "strict digraph { edge [color=red]; a -> b [color=\"\"]; edge [color=green]; a -> b }",
        Map("color" -> ""),
        Vector(red)
      )
    )
  do
    test(s"only the statements before the first statement of the edge reach it: $name"):
      val g    = resolve(dot)
      val edge = only(g)
      assertEquals(edge.attrs.toMap, values)
      assertEquals(reach(g, edge), statements)

  test("the default port comes from the statement before the first statement of the edge"):
    val g    = resolve("strict graph { edge [tailport=n]; a -- b; edge [tailport=s]; b -- a }")
    val edge = only(g)
    assertEquals(edge.tailPortName, Some("n"))
    assertEquals(reach(g, edge), Vector(Map("tailport" -> "n")))

  test("the key of an edge [...] statement is not a default value"):
    val g = resolve("digraph { edge [key=x, color=red]; a -> b; a -> b }")
    assertEquals(g.edges.map(_.key), Vector(None, None))
    assertEquals(g.defaults.map(_.attrs.toMap), Vector(red))
    val json = ujson.read(Graphviz.structureJson("digraph { edge [key=x, color=red]; a -> b [key=y] }").fold(fail(_), identity))
    assertEquals(json("_defaults")(0)("values"), ujson.Obj("color" -> "red"))
    assertEquals(json("edges")(0)("key").str, "y")
    assertEquals(json("edges")(0)("_reach"), ujson.Arr(0))

  test("each arrow of a node list gets the statements at the place of its statement"):
    val g = resolve("digraph { edge [color=red]; a:n, b -> c; edge [color=green]; d, a -> c }")
    val rows = g.edges.map(e => (e.tail, e.tailPortName, reach(g, e)))
    assertEquals(
      rows,
      Vector(
        ("a", Some("n"), Vector(red)),
        ("b", None, Vector(red)),
        ("d", None, Vector(red, green)),
        ("a", None, Vector(red, green))
      )
    )
