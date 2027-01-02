package org.jpablo.graphexplorer.viewer.settings

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{SimpleGraph, toViewerGraph}
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{Layout, Splines}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.AttributeId
import upickle.default.read

/** The facts of the graph that the rule of the node gap reads (ADR 0005): the loops, the parallel arrows, the routing
  * and the booleans of Graphviz. The expected values come from viz-js 3.14 (Graphviz 13): an arrow pair counts as
  * parallel when the node gap moves the two arrows apart.
  */
class StructureSpec extends FunSuite:

  private def graph(dot: String): ViewerGraph =
    val json = ScalaGraphviz.structureJson(dot).fold(e => fail(s"setup: could not read $dot: $e"), identity)
    toViewerGraph(read[SimpleGraph](json))

  private def full(dot: String): Structure = Structure.of(graph(dot))

  /** The facts that the node gap reads: the loops and the parallel arrows. */
  private def structure(dot: String): Structure =
    val s = full(dot)
    Structure(loops = s.loops, parallelArrows = s.parallelArrows)

  private val loop     = Structure(loops = true, parallelArrows = false)
  private val parallel = Structure(loops = false, parallelArrows = true)

  test("a graph with no loop and no repeated pair of ends"):
    assertEquals(structure("digraph { a -> b; a -> c; b -> c }"), Structure.none)

  test("an arrow from a node to the same node is a loop, also with two ports"):
    assertEquals(structure("digraph { a -> b; b -> b }"), loop)
    assertEquals(structure("digraph { a -> b; b:n -> b:s }"), loop)

  test("two arrows with the same ends are parallel"):
    assertEquals(structure("digraph { a -> b; a -> c; a -> c }"), parallel)

  test("two arrows in opposite directions are parallel"):
    assertEquals(structure("digraph { a -> b; a -> c; c -> a }"), parallel)

  test("two edges of an undirected graph with the same ends are parallel, in either order"):
    assertEquals(structure("graph { a -- b; a -- c; a -- c }"), parallel)
    assertEquals(structure("graph { a -- b; a -- c; c -- a }"), parallel)

  test("an end is a node and its port"):
    assertEquals(structure("digraph { a -> b; a:n -> c; a:s -> c }"), Structure.none)
    assertEquals(structure("digraph { a -> b; a:n -> c; a -> c }"), Structure.none)
    assertEquals(structure("digraph { a -> b; a:n -> c; a:n -> c }"), parallel)
    assertEquals(structure("digraph { a -> b; a -> c [tailport=n]; a:n -> c }"), parallel)

  test("the arrows of a group count"):
    assertEquals(structure("digraph { subgraph cluster_x { a; c; a -> c } a -> c }"), parallel)

  test("two arrows join the same two nodes at other ports, or two loops are on one node"):
    assert(!full("digraph { a -> b; a -> c; b -> c }").nodePairs)
    assert(!full("digraph { a -> b; a -> b }").nodePairs, "the same ends are parallel arrows, not a node pair")
    assert(full("digraph { a -> b; a -> b }").sameNodes)
    assert(full("digraph { a:n -> b; a:s -> b }").nodePairs)
    assert(full("digraph { a:n -> b; b -> a }").nodePairs)
    assert(full("digraph { a -> a; a -> a }").nodePairs)
    assert(full("digraph { a:n -> a:s; a -> a }").nodePairs)
    assert(!full("digraph { a -> a; b -> b }").nodePairs)
    assert(!full("digraph { a -> a; b -> b }").sameNodes)

  test("a node is the tail of two arrows, or the head of two arrows"):
    assert(!full("digraph { a -> b; b -> c; c -> d }").sharedEnds)
    assert(full("digraph { a -> b; a -> c }").sharedEnds)
    assert(full("digraph { a -> c; b -> c }").sharedEnds)
    assert(!full("digraph { a -> b; c -> a }").sharedEnds, "a is the tail of one arrow and the head of the other")
    assert(!full("digraph { a -> b; b -> a }").sharedEnds, "two opposite arrows share no end")
    assert(!full("digraph { a -> b; a -> a; b -> b }").sharedEnds, "a loop does not count")
    assert(full("graph { a -- b; a -- c }").sharedEnds)
    assert(!full("graph { a -- b; c -- a }").sharedEnds)

  test("an arrow between two different nodes has a port"):
    assert(!full("digraph { a -> b; b:n -> b:s }").ports, "a loop does not count")
    assert(full("digraph { a:s -> b }").ports)
    assert(full("digraph { a -> b:n }").ports)
    assert(full("digraph { a -> b [tailport=e] }").ports)
    assert(!full("digraph { a -> b }").ports)

  test("the context of the Diagram has the structure of the drawn graph"):
    val full  = graph("digraph { a -> b; b -> b }")
    val drawn = graph("digraph { a -> b }")
    val d     = Drawing(Drawer.GraphvizViz(Layout.neato), Mode.Auto)
    assertEquals(Contexts.diagram(d, Language.Dot, full).structure, loop)
    assertEquals(Contexts.diagram(d, Language.Dot, full, drawn = Some(drawn)).structure, Structure.none)

  test("the Manual mode has the values that the free layout draws"):
    val g      = graph("""digraph { splines=ortho; label="T"; a -> b }""")
    val manual = Contexts.diagram(Drawing(Drawer.GraphvizViz(Layout.neato), Mode.Manual), Language.Dot, g)
    val auto   = Contexts.diagram(Drawing(Drawer.GraphvizViz(Layout.neato), Mode.Auto), Language.Dot, g)
    assertEquals(manual.values.get(AttributeId("splines")), Some("true"))
    assertEquals(manual.values.get(AttributeId("label")), Some("T"))
    assertEquals(auto.values.get(AttributeId("splines")), Some("ortho"))

  test("the routing of a splines value, as Graphviz reads it"):
    val cases = List(
      None             -> Routing.Default,
      Some("")         -> Routing.NoArrows,
      Some("none")     -> Routing.NoArrows,
      Some("NONE")     -> Routing.NoArrows,
      Some("line")     -> Routing.Line,
      Some("LINE")     -> Routing.Line,
      Some("false")    -> Routing.Line,
      Some("no")       -> Routing.Line,
      Some("0")        -> Routing.Line,
      Some("true")     -> Routing.Spline,
      Some("yes")      -> Routing.Spline,
      Some("2")        -> Routing.Spline,
      Some("spline")   -> Routing.Spline,
      Some("polyline") -> Routing.Polyline,
      Some("curved")   -> Routing.Curved,
      Some("Curved")   -> Routing.Curved,
      Some("ortho")    -> Routing.Ortho,
      Some("compound") -> Routing.Compound,
      Some("foo")      -> Routing.Default
    )
    cases.foreach((v, r) => assertEquals(Routing.of(v), r, s"splines=$v"))
    // The Routing row shows the value with the same routing. It has no value for `compound` and for an unknown name.
    val noValue = Set(Routing.Compound, Routing.Default)
    cases.collect { case (Some(v), r) => (v, r) }.foreach: (v, r) =>
      assertEquals(Splines.fromString(v).map(s => Routing.of(Some(s.toString))), Option.when(!noValue(r))(r), s"splines=$v")

  test("each value of the Routing row has its own routing, so the row shows the value that a person picks"):
    Splines.values.foreach(v => assertEquals(Splines.fromString(v.toString).map(_.toString), Some(v.toString)))

  test("the booleans of Graphviz"):
    List(Some("true"), Some("TRUE"), Some("yes"), Some("1"), Some("12")).foreach(v => assert(graphvizBool(v), v))
    List(None, Some(""), Some("false"), Some("no"), Some("0"), Some("foo")).foreach(v => assert(!graphvizBool(v), v))
    List("false", "FALSE", "no", "0").foreach(v => assertEquals(graphvizBoolOf(v), Some(false), v))
    List("", "foo").foreach(v => assertEquals(graphvizBoolOf(v), None, v))

end StructureSpec
