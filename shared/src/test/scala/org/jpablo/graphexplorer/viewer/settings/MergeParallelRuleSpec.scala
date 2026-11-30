package org.jpablo.graphexplorer.viewer.settings

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{SimpleGraph, toViewerGraph}
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{Concentrate, Layout}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import upickle.default.read

/** When Merge parallel (`concentrate`) has an effect (ADR 0005).
  *
  * Outside the Hierarchical engine, Graphviz merges only parallel arrows: arrows with the same two ends. A diagram
  * with no parallel arrows does not change. The Hierarchical engine (the dot port) also merges arrows that share one
  * end, but it has nothing to merge when no node has two arrows at one end.
  *
  * The agent of the Node gap fix found this case: the rule was `engines(_ != patchwork)`, so the row showed for every
  * diagram.
  */
class MergeParallelRuleSpec extends FunSuite:

  private def graph(dot: String): ViewerGraph =
    val json = ScalaGraphviz.structureJson(dot).fold(e => fail(s"setup: could not read $dot: $e"), identity)
    toViewerGraph(read[SimpleGraph](json))

  private def effect(dot: String, drawing: Drawing): Effect =
    Settings.effect(Kind.Diagram, Concentrate, List(Contexts.diagram(drawing, Language.Dot, graph(dot)))).effect

  private def auto(engine: Layout) = Drawing(Drawer.ofEngine(engine), Mode.Auto)

  private val others = List(Layout.neato, Layout.fdp, Layout.sfdp, Layout.twopi, Layout.circo, Layout.osage)

  private def dot(body: String) = s"digraph G { $body }"

  private val noRepeat = dot("a -> b; a -> c; b -> c;")
  private val parallel = dot("a -> b; a -> c; a -> c;")
  private val chain    = dot("a -> b; b -> c; c -> d;")
  // The probe 316 of the corpus: the port merges these arrows (it is byte-exact against Graphviz).
  private val fan = dot("a -> {b c d}; b -> e; a -> e; a -> f; b -> f; e -> f; p -> q -> r -> s -> t; p -> t; p -> s; p -> r")

  private def assertApplies(dot: String, drawing: Drawing)(using munit.Location): Unit =
    assert(effect(dot, drawing).applies, s"Merge parallel must apply with $drawing in: $dot")

  private def assertNoEffect(dot: String, drawing: Drawing)(using munit.Location): Unit =
    assert(!effect(dot, drawing).applies, s"Merge parallel must have no effect with $drawing in: $dot")

  test("the other engines: no parallel arrows, no effect"):
    others.foreach(engine => assertNoEffect(noRepeat, auto(engine)))

  test("the other engines: parallel arrows, the merge applies"):
    others.foreach(engine => assertApplies(parallel, auto(engine)))

  test("the Hierarchical engine: a chain has nothing to merge"):
    assertNoEffect(chain, auto(Layout.dot))

  test("the Hierarchical engine: arrows that share ends are merged"):
    assertApplies(fan, auto(Layout.dot))
    assertApplies(parallel, auto(Layout.dot))

  // The cases below come from the drawings of viz-js 3.14 (Graphviz 13) and the dot port (SettingsOracleSpec,
  // SettingsBrowserOracleSpec).

  private def reason(dot: String, drawing: Drawing): String = effect(dot, drawing).why.fold("")(_.text)

  private val manual = Drawing(Drawer.GraphvizViz(FreeLayoutAttributes.engine), Mode.Manual)

  test("the other engines: opposite arrows, undirected edges and two loops on one node are merged"):
    val cases = List(
      dot("a -> b; b -> a"),
      "graph G { a -- b; b -- a }",
      dot("a -> b; b -> b; b -> b"),
      dot("a -> b; b:n -> b:s; b -> b"),
      // The orthogonal routing keeps one arrow for each pair of nodes, also with other ports.
      dot("splines=ortho; a:n -> b; a:s -> b")
    )
    for c <- cases; engine <- others do assertApplies(c, auto(engine))

  test("the other engines: one loop has nothing to merge"):
    others.foreach(engine => assertNoEffect(dot("a -> b; b -> b"), auto(engine)))

  test("the other engines: a routing that draws no arrows has nothing to merge"):
    others.foreach(engine => assertNoEffect(dot("splines=none; a -> b; a -> b"), auto(engine)))
    assertApplies(dot("splines=ortho; a -> b; a -> b"), auto(Layout.neato))

  test("the other engines: the reason names the parallel arrows"):
    assertEquals(reason(noRepeat, auto(Layout.neato)), "This engine merges only parallel arrows, and this diagram has none.")
    assertEquals(reason(dot("splines=none; a -> b; a -> b"), auto(Layout.neato)), "This routing draws no arrows.")

  test("the Manual mode draws with neato and splines=true, for each routing of the source"):
    assertNoEffect(noRepeat, manual)
    assertApplies(parallel, manual)
    assertApplies(dot("splines=none; a -> b; a -> b"), manual)

  test("the Hierarchical engine: opposite arrows, a port and the routing"):
    assertApplies(dot("a -> b; b -> a"), auto(Layout.dot))
    assertApplies("graph G { a -- b; b -- a }", auto(Layout.dot))
    // A flat arrow with a port between adjacent nodes gets a small layout of its own (make_flat_adj_edges).
    assertApplies(dot("{ rank=same; c; b } c:s -> b"), auto(Layout.dot))
    // The merge also moves the nodes, so a routing that draws no arrows does not turn it off.
    assertApplies(dot("splines=none; a -> b; a -> c; b -> d; c -> d; a -> d"), auto(Layout.dot))
    assertNoEffect(dot("a -> b; b -> b; b -> c"), auto(Layout.dot))
    assertNoEffect("graph G { a -- b; c -- a }", auto(Layout.dot))

  test("the Hierarchical engine: the reason names the arrows that share an end"):
    assertEquals(reason(chain, auto(Layout.dot)), "The Hierarchical engine merges only arrows that share an end, and this diagram has none.")

  test("patchwork draws no arrows"):
    assert(effect(parallel, auto(Layout.patchwork)).why.exists(_.text.contains("does not read the merge")))

end MergeParallelRuleSpec
