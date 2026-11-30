package org.jpablo.graphexplorer.viewer.settings

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{SimpleGraph, toViewerGraph}
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Layout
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

  private def structure(dot: String): Structure = Structure.of(graph(dot))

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

  test("the booleans of Graphviz"):
    List(Some("true"), Some("TRUE"), Some("yes"), Some("1"), Some("12")).foreach(v => assert(graphvizBool(v), v))
    List(None, Some(""), Some("false"), Some("no"), Some("0"), Some("foo")).foreach(v => assert(!graphvizBool(v), v))

end StructureSpec
