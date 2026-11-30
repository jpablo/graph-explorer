package org.jpablo.graphexplorer.viewer.settings

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{SimpleGraph, toViewerGraph}
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{Layout, NodeSep}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import upickle.default.read

/** When Node gap (`nodesep`) has an effect (ADR 0005).
  *
  * The Hierarchical engine (the dot port) uses the node gap between the nodes of a rank. The other engines that read
  * it (neato, fdp, sfdp, twopi, circo, osage, and the Manual mode, which is neato) do not move the nodes with it. They
  * use it only for the loops on one node, and for the parallel arrows between two nodes (viz-js 3.14, Graphviz 13):
  *
  *   - A loop changes with the node gap for every routing.
  *   - Parallel arrows change only when the routing keeps them apart: no `splines` value, `line`, `false` or
  *     `curved`. With `true`/`spline` and `polyline`, Graphviz draws them on one path. With `ortho`, the node gap has
  *     no effect on them.
  *
  * The person found this case: a neato diagram with `splines="spline"` and two arrows `a -> c` showed a Node gap row
  * that did nothing.
  */
class NodeGapRuleSpec extends FunSuite:

  private def graph(dot: String): ViewerGraph =
    val json = ScalaGraphviz.structureJson(dot).fold(e => fail(s"setup: could not read $dot: $e"), identity)
    toViewerGraph(read[SimpleGraph](json))

  private def effect(dot: String, drawing: Drawing): Effect =
    Settings.effect(Kind.Diagram, NodeSep, List(Contexts.diagram(drawing, Language.Dot, graph(dot)))).effect

  private def auto(engine: Layout) = Drawing(Drawer.ofEngine(engine), Mode.Auto)
  private val manual               = Drawing(Drawer.GraphvizViz(Layout.neato), Mode.Manual)

  /** A DOT graph with `body` and the graph attributes `attrs`. */
  private def dot(attrs: String, body: String) = s"digraph G { graph [$attrs]; $body }"

  private val parallel = "a -> b; a -> c; a -> c;"
  private val noRepeat = "a -> b; a -> c; b -> c;"
  private val loop     = "a -> b; a -> c; b -> b;"

  private def assertApplies(dot: String, drawing: Drawing)(using munit.Location): Unit =
    assert(effect(dot, drawing).applies, s"Node gap must apply with $drawing in: $dot")

  private def assertNoEffect(dot: String, drawing: Drawing)(using munit.Location): Unit =
    assert(!effect(dot, drawing).applies, s"Node gap must have no effect with $drawing in: $dot")

  test("the case of the person: neato, splines=spline and two arrows a -> c"):
    val source =
      """digraph "G" {
        |  graph [splines="spline", concentrate="false", layout="neato", nodesep="1.07"];
        |  "a" [label="abc", style="filled,rounded"];
        |  "b"; "c";
        |  "a" -> "b" [label="fa", style="dashed"];
        |  "a" -> "c";
        |  "a" -> "c";
        |}""".stripMargin
    assertNoEffect(source, auto(Layout.neato))

  test("the Hierarchical engine always reads the node gap"):
    assertApplies(dot("", noRepeat), auto(Layout.dot))
    assertApplies(dot("splines=spline", parallel), auto(Layout.dot))

  test("with no loop and no parallel arrows, the other engines do not read the node gap"):
    List(Layout.neato, Layout.fdp, Layout.circo, Layout.twopi).foreach: engine =>
      assertNoEffect(dot("", noRepeat), auto(engine))
    assertNoEffect(dot("", noRepeat), manual)

  test("parallel arrows: the node gap applies when the routing keeps them apart"):
    List("", "splines=line", "splines=false", "splines=curved").foreach: attrs =>
      List(Layout.neato, Layout.fdp, Layout.circo, Layout.twopi).foreach: engine =>
        assertApplies(dot(attrs, parallel), auto(engine))
      // The Manual mode replaces the routing of the source with `splines=true` (`FreeLayoutAttributes.replaced`), so
      // it draws the parallel arrows on one path (viz-js 3.14, with the pinned nodes of the Manual mode).
      assertNoEffect(dot(attrs, parallel), manual)

  test("parallel arrows: no effect when the routing draws them on one path, or with ortho"):
    List("splines=true", "splines=spline", "splines=polyline", "splines=ortho").foreach: attrs =>
      List(Layout.neato, Layout.fdp, Layout.circo, Layout.twopi).foreach: engine =>
        assertNoEffect(dot(attrs, parallel), auto(engine))

  test("a loop: the node gap applies with every routing"):
    List("", "splines=true", "splines=spline", "splines=polyline", "splines=line", "splines=curved").foreach: attrs =>
      List(Layout.neato, Layout.fdp, Layout.circo, Layout.twopi).foreach: engine =>
        assertApplies(dot(attrs, loop), auto(engine))
      assertApplies(dot(attrs, loop), manual)

end NodeGapRuleSpec
