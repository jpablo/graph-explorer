package org.jpablo.graphexplorer.viewer.settings

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{SimpleGraph, toViewerGraph}
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Layout
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.{ElementId, ElementIds, GroupId, NodeId}
import upickle.default.read

/** When a command has an effect (ADR 0005, "Commands"): the rules of [[CommandEffects]] and the laws of
  * [[CommandRule]].
  *
  * The evidence for each rule is in the code of the command (the viewer):
  *   - Freeze (`ManualLayoutOps.freezeLayout`) stores the places and sets the Manual mode. In the Manual mode the
  *     drawing does not change. With Mermaid as the selected renderer, Freeze also removes the selection of the
  *     renderer, so it has an effect there.
  *   - Arrange (`arrangeLayout`) removes the stored layout. It has an effect only when the stored layout is manual,
  *     also when Mermaid draws the diagram.
  *   - A render-only diagram keeps a placeholder graph out of sync, and the app refuses each edit of the graph
  *     (`InternalPhases.graphEditApplies`). Freeze there only shows "Positions do not apply to this kind of diagram."
  *   - The 3D view places the nodes with its own layout, so Freeze, Arrange and the nudge change nothing on the screen.
  *   - The Select commands select the visible elements of one kind (`selectAllVisibleNodes` and the others).
  *   - Collapse all and Expand all set the collapsed groups (`collapseAllGroups`, `expandAllGroups`).
  *   - Show roots only, Show all and Hide all change the hidden elements (`VisibilityOps`).
  *   - Delete hidden elements shows "No hidden elements to delete" when the view hides nothing.
  *   - Copy as DOT and as JSON write the visible graph: in a render-only diagram that is the placeholder graph.
  *   - Match width writes `width`, and a Mermaid flowchart does not keep it.
  */
class CommandEffectsSpec extends FunSuite:
  import CommandEffects.*

  private val dotAuto    = Drawing(Drawer.GraphvizPort, Mode.Auto)
  private val manual     = Drawing(Drawer.ofEngine(FreeLayoutAttributes.engine), Mode.Manual)
  private val mermaid    = Drawing(Drawer.Mermaid, Mode.Auto)
  private val threeD     = Drawing(Drawer.ThreeD, Mode.Auto)
  private val someGraph  = GraphFacts(nodes = true, arrows = true, shownNodes = true, shownNonRoots = true)

  private def ctx(
      language:     Language = Language.Dot,
      drawing:      Drawing = dotAuto,
      manualLayout: Boolean = false,
      graph:        GraphFacts = someGraph,
      canUndo:      Boolean = false,
      canRedo:      Boolean = false,
      sourceParses: Boolean = true
  ) = CommandContext(language, drawing, manualLayout, graph, canUndo, canRedo, sourceParses)

  /** The contexts of a diagram with a graph, in each language and with each drawer, the mode and the layout. */
  private val contexts: List[CommandContext] =
    for
      language <- List(Language.Dot, Language.MermaidFlowchart, Language.RenderOnly)
      (drawing, stored) <- List(dotAuto -> false, manual -> true, mermaid -> false, mermaid -> true, threeD -> false,
        threeD -> true, Drawing(Drawer.GraphvizViz(Layout.neato), Mode.Auto) -> false)
      undo <- List(false, true)
      parses <- List(true, false)
    yield ctx(language, drawing, stored, someGraph, undo, !undo, parses)

  private val named: List[(String, CommandRule)] = List(
    "graph"             -> graph,
    "freeze"            -> freeze,
    "arrange"           -> arrange,
    "columns"           -> columns,
    "nudge"             -> nudge,
    "matchWidth"        -> matchWidth,
    "selectAll"         -> selectAll,
    "selectAllNodes"    -> selectAllNodes,
    "selectAllArrows"   -> selectAllArrows,
    "selectAllGroups"   -> selectAllGroups,
    "collapseAllGroups" -> collapseAllGroups,
    "expandAllGroups"   -> expandAllGroups,
    "rootsOnly"         -> rootsOnly,
    "showAll"           -> showAll,
    "hideAllNodes"      -> hideAllNodes,
    "deleteHidden"      -> deleteHidden,
    "exportGraph"       -> exportGraph,
    "undo"              -> undo,
    "redo"              -> redo
  )

  private val clustered = "digraph { subgraph cluster_x { a; b } a -> b; c }"

  // ---------------------------------------------------------------- the laws

  test("law 1: an Inactive effect has a reason that is not empty"):
    for (name, rule) <- named; c <- contexts; g <- List(GraphFacts.empty, someGraph) do
      rule.effect(c.copy(graph = g)) match
        case Effect.Inactive(reason, _) => assert(reason.text.trim.nonEmpty, s"$name has an empty reason in $c")
        case Effect.Applies             => ()

  test("law 2: a && b applies if and only if a and b apply; always is the identity"):
    for (n1, a) <- named; (n2, b) <- named; c <- contexts do
      assertEquals((a && b).applies(c), a.applies(c) && b.applies(c), s"$n1 && $n2 in $c")
    for (name, rule) <- named; c <- contexts do
      assertEquals((rule && CommandRule.always).effect(c), rule.effect(c), s"$name && always in $c")
      assertEquals((CommandRule.always && rule).effect(c), rule.effect(c), s"always && $name in $c")

  test("law 3: a rule that does not name the history does not change with the history"):
    for (name, rule) <- named if !rule.dims.contains(CommandRule.On.History); c <- contexts do
      assertEquals(rule.effect(c.copy(canUndo = !c.canUndo)), rule.effect(c), s"$name with the undo history in $c")

  test("law 3: a rule that does not name the layout or the mode does not change with them"):
    val free = Set(CommandRule.On.Layout, CommandRule.On.Mode)
    for (name, rule) <- named if (rule.dims & free).isEmpty; c <- contexts do
      assertEquals(rule.effect(c.copy(manualLayout = !c.manualLayout)), rule.effect(c), s"$name with the layout in $c")

  // ---------------------------------------------------------------- Freeze and Arrange

  test("Freeze has an effect in the Auto mode, and Arrange has none"):
    val c = ctx()
    assert(freeze.applies(c), s"Freeze: ${freeze.effect(c)}")
    assert(!arrange.applies(c), "Arrange applies in the Auto mode")
    assert(!nudge.applies(c), "a nudge applies in the Auto mode")

  test("in the Manual mode, Arrange and the nudge have an effect, and Freeze has none"):
    val c = ctx(drawing = manual, manualLayout = true)
    assert(!freeze.applies(c), "Freeze applies in the Manual mode")
    assert(arrange.applies(c), s"Arrange: ${arrange.effect(c)}")
    assert(nudge.applies(c), s"nudge: ${nudge.effect(c)}")

  test("with Mermaid as the renderer of a manual layout, both Freeze and Arrange have an effect"):
    // Freeze removes the selection of the renderer, and the free layout draws. Arrange removes the stored layout.
    val c = ctx(language = Language.MermaidFlowchart, drawing = mermaid, manualLayout = true)
    assert(freeze.applies(c), s"Freeze: ${freeze.effect(c)}")
    assert(arrange.applies(c), s"Arrange: ${arrange.effect(c)}")

  test("the 3D view hides Freeze, Arrange and the nudge, with the fix Leave3D"):
    for stored <- List(false, true); rule <- List(freeze, arrange, nudge) do
      rule.effect(ctx(drawing = threeD, manualLayout = stored)) match
        case Effect.Inactive(_, fix) => assertEquals(fix, Fix.Leave3D)
        case Effect.Applies          => fail(s"a layout command applies in the 3D view (stored manual: $stored)")

  // ---------------------------------------------------------------- the columns of a call graph

  test("the columns have an effect only with a focus in the view and with the dot engine"):
    val focus = someGraph.copy(columns = true)
    assert(columns.applies(ctx(graph = focus)), s"${columns.effect(ctx(graph = focus))}")
    assert(!columns.applies(ctx()), "a graph with no focus has columns")
    for d <- List(manual, mermaid, threeD, Drawing(Drawer.GraphvizViz(Layout.neato), Mode.Auto)) do
      assert(!columns.applies(ctx(drawing = d, graph = focus)), s"$d makes columns")

  // ---------------------------------------------------------------- the language

  test("a render-only diagram offers no command that reads or changes the graph"):
    val c = ctx(language = Language.RenderOnly, drawing = mermaid, graph = someGraph.copy(hidden = true))
    for (name, rule) <- named if name != "undo" && name != "redo" do
      rule.effect(c) match
        case Effect.Inactive(_, fix) => assertEquals(fix, Fix.Hide, name)
        case Effect.Applies          => fail(s"$name applies in a render-only diagram")

  test("the history commands do not read the language"):
    val c = ctx(language = Language.RenderOnly, drawing = mermaid, canUndo = true, canRedo = true)
    assert(undo.applies(c) && redo.applies(c), "the history commands do not apply in a render-only diagram")

  // ---------------------------------------------------------------- a failed parse

  test("a source that does not parse offers no command that reads or changes the graph"):
    // After a failed parse, the app keeps a placeholder graph out of sync with the source, and it refuses each edit
    // of the graph (`InternalPhases.graphEditApplies`). The language is not render-only.
    for
      language <- List(Language.Dot, Language.MermaidFlowchart)
      (drawing, stored) <- List(dotAuto -> false, manual -> true, mermaid -> false, mermaid -> true)
      c = ctx(language, drawing, stored, someGraph.copy(hidden = true, expandedGroups = true), sourceParses = false)
      (name, rule) <- named if name != "undo" && name != "redo"
    do
      rule.effect(c) match
        case Effect.Inactive(reason, fix) =>
          assertEquals(fix, Fix.Hide, s"$name in $c")
          // A reason of the language comes first (Match width in a Mermaid flowchart).
          val byLanguage = rule.effect(c.copy(sourceParses = true)) == Effect.Inactive(reason, fix)
          assert(byLanguage || reason.text.contains("does not parse"), s"$name in $c has the reason ${reason.text}")
        case Effect.Applies => fail(s"$name applies when the source does not parse: $c")

  test("a render-only diagram gives its own reason, also when the source does not parse"):
    graph.effect(ctx(language = Language.RenderOnly, drawing = mermaid, sourceParses = false)) match
      case Effect.Inactive(reason, _) => assert(reason.text.contains("no graph"), reason.text)
      case Effect.Applies             => fail("a graph command applies in a render-only diagram")

  test("the history commands do not read whether the source parses"):
    val c = ctx(canUndo = true, canRedo = true, sourceParses = false)
    assert(undo.applies(c) && redo.applies(c), "the history commands do not apply after a failed parse")

  test("law 3: a rule that does not name the source does not change when the source parses or not"):
    for (name, rule) <- named if !rule.dims.contains(CommandRule.On.Source); c <- contexts do
      assertEquals(rule.effect(c.copy(sourceParses = !c.sourceParses)), rule.effect(c), s"$name with the parse in $c")

  test("Match width has an effect only in a DOT source"):
    assert(matchWidth.applies(ctx()), "Match width in DOT")
    assert(matchWidth.applies(ctx(drawing = mermaid)), "Match width in DOT drawn by Mermaid")
    assert(!matchWidth.applies(ctx(language = Language.MermaidFlowchart)), "Match width in a Mermaid flowchart")

  // ---------------------------------------------------------------- the graph

  test("the Select commands need an element of their kind on the canvas"):
    assert(!selectAll.applies(ctx(graph = GraphFacts.empty)), "Select all in an empty graph")
    assert(selectAll.applies(ctx(graph = GraphFacts(groups = true))), "Select all with only a group")
    assert(selectAllNodes.applies(ctx(graph = GraphFacts(nodes = true))), "Select all nodes")
    assert(!selectAllNodes.applies(ctx(graph = GraphFacts(arrows = true, groups = true))), "Select all nodes, no node")
    assert(selectAllArrows.applies(ctx(graph = GraphFacts(arrows = true))), "Select all arrows")
    assert(!selectAllArrows.applies(ctx(graph = GraphFacts(nodes = true))), "Select all arrows, no arrow")
    assert(selectAllGroups.applies(ctx(graph = GraphFacts(groups = true))), "Select all groups")
    assert(!selectAllGroups.applies(ctx(graph = GraphFacts(nodes = true))), "Select all groups, no group")

  test("Collapse all needs an expanded group, and Expand all needs a collapsed group"):
    assert(collapseAllGroups.applies(ctx(graph = GraphFacts(expandedGroups = true))))
    assert(!collapseAllGroups.applies(ctx(graph = GraphFacts(collapsedGroups = true))))
    assert(expandAllGroups.applies(ctx(graph = GraphFacts(collapsedGroups = true))))
    assert(!expandAllGroups.applies(ctx(graph = GraphFacts(expandedGroups = true))))

  test("Show all and Delete hidden elements need a hidden element; Hide all and Show roots only need a shown node"):
    assert(showAll.applies(ctx(graph = GraphFacts(hidden = true))))
    assert(!showAll.applies(ctx(graph = GraphFacts(nodes = true))))
    assert(deleteHidden.applies(ctx(graph = GraphFacts(hidden = true))))
    assert(!deleteHidden.applies(ctx(graph = GraphFacts(nodes = true))))
    assert(hideAllNodes.applies(ctx(graph = GraphFacts(shownNodes = true))))
    assert(!hideAllNodes.applies(ctx(graph = GraphFacts(hidden = true))))
    assert(rootsOnly.applies(ctx(graph = GraphFacts(shownNodes = true, shownNonRoots = true))))
    assert(!rootsOnly.applies(ctx(graph = GraphFacts(shownNodes = true))))

  test("Undo and Redo need a step of the history"):
    assert(undo.applies(ctx(canUndo = true)) && !undo.applies(ctx(canRedo = true)))
    assert(redo.applies(ctx(canRedo = true)) && !redo.applies(ctx(canUndo = true)))

  // ---------------------------------------------------------------- the facts of a graph

  private def graphOf(dot: String): ViewerGraph =
    val json = ScalaGraphviz.structureJson(dot).fold(e => fail(s"setup: could not read $dot: $e"), identity)
    toViewerGraph(read[SimpleGraph](json))

  private def facts(dot: String, hidden: Set[ElementId] = Set.empty, collapsed: Set[GroupId] = Set.empty) =
    val g   = graphOf(dot)
    val ids = ElementIds(hidden)
    GraphFacts.of(g, g.toVisibleGraph(ids, collapsed), ids, collapsed)

  test("the facts of a graph with a group, an arrow and a root"):
    assertEquals(
      facts(clustered),
      GraphFacts(nodes = true, arrows = true, groups = true, shownNodes = true, shownNonRoots = true,
        expandedGroups = true)
    )

  test("a call graph has the columns fact while the view shows its focus"):
    val calls = """digraph { notation="call-graph"; f [focus="true"]; a -> f }"""
    assert(facts(calls).columns, "the focus is in the view")
    assert(!facts(calls, hidden = Set(NodeId("f"))).columns, "the focus is hidden")
    assert(!facts("digraph { f [focus=true]; a -> f }").columns, "the graph has no notation")

  test("a graph with no group has no group fact: the root graph does not count"):
    val f = facts("digraph { a -> b }")
    assert(!f.groups && !f.expandedGroups && !f.collapsedGroups, s"$f")

  test("a hidden element is a fact; an unknown hidden id is not"):
    assert(facts(clustered, hidden = Set(NodeId("c"))).hidden)
    assert(!facts(clustered, hidden = Set(NodeId("zz"))).hidden)

  test("a graph whose non-root nodes are hidden has no shown non-root"):
    val f = facts("digraph { a -> b }", hidden = Set(NodeId("b")))
    assert(f.shownNodes && !f.shownNonRoots, s"$f")
    val all = facts("digraph { a -> b }", hidden = Set(NodeId("a"), NodeId("b")))
    assert(!all.shownNodes && !all.nodes, s"$all")

  test("a collapsed group is a collapsed fact, and its box counts as a group of the canvas"):
    val f = facts(clustered, collapsed = Set(GroupId("x")))  // the reader names the group of `cluster_x` "x"
    assert(f.collapsedGroups && !f.expandedGroups && f.groups, s"$f")
