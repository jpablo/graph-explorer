package org.jpablo.graphexplorer.gxcore.command

import munit.FunSuite
import org.jpablo.graphexplorer.gxcore.model.DiagramMetadata
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.{ArrowId, AttributeId, ElementIds, GroupId, NodeId}

/** The parts of the metadata that change the drawing of a diagram. The app, its thumbnails and `gx export` use this
  * one rule.
  */
class MetadataViewSpec extends FunSuite:

  private def parse(text: String): ViewerGraph = DiagramText.parse(text).fold(e => fail(e), identity)

  private val Types =
    """digraph G { notation="type-hierarchy"; A [kind="trait"]; B [kind="class"]; B -> A [kind="extends"] }"""

  test("the hidden elements and the collapsed groups are the refs that this build can parse"):
    val m = DiagramMetadata(hiddenElements = Set("node:A", "arrow:x", "nonsense"), collapsedGroups = Set("group:g", "node:B"))
    assertEquals(MetadataView.hiddenIn(m), ElementIds(Set(NodeId("A"), ArrowId("x"))))
    assertEquals(MetadataView.collapsedIn(m), Set(GroupId("g")))

  test("the drawn graph has no hidden element, and it has the looks of the notation"):
    val drawn = MetadataView.drawn(parse(Types), DiagramMetadata(hiddenElements = Set("node:B")))
    assertEquals(drawn.nodeIds.map(_.value), Set("A"))
    assertEquals(drawn.nodes(NodeId("A")).attributes.get(AttributeId("fillcolor")).map(_.toString), Some("#56B4E9"))

  test("with no metadata, the drawn graph has each element"):
    val drawn = MetadataView.drawn(parse(Types), DiagramMetadata.empty)
    assertEquals(drawn.nodeIds.map(_.value), Set("A", "B"))
    assertEquals(drawn.arrows.size, 1)

  test("a collapsed group draws with the look of its kind"):
    val g     = parse("""digraph G { notation="type-hierarchy"; subgraph cluster_p { kind="package"; label="p"; A; B } }""")
    val group = g.groups
      .collectFirst { case (id, grp) if grp.attributes.get(AttributeId("kind")).exists(_.toString == "package") => id }
      .getOrElse(fail(s"no package group in ${g.groupIds}"))
    val drawn = MetadataView.drawn(g, DiagramMetadata(collapsedGroups = Set(ElementRef.render(group))))
    val proxy = drawn.nodeIds.find(id => drawn.proxyOrigin(id).isDefined).getOrElse(fail(s"no box in ${drawn.nodeIds}"))
    assertEquals(drawn.nodes(proxy).attributes.get(AttributeId("color")).map(_.toString), Some("#999999"))

  /** `base` has five overrides, so they draw as one node. */
  private def Overrides =
    (1 to 5).map(i => s"""o$i [kind="function"]; base -> o$i [kind="dispatch"];""")
      .mkString("""digraph G { notation="call-graph"; base [kind="function"]; """, " ", " }")

  test("the overrides of a method draw as one node, and an open stack draws each override"):
    val g    = parse(Overrides)
    val open = DiagramMetadata(openStacks = Set("node:base", "group:base", "nonsense"))
    assertEquals(MetadataView.openStacksIn(open), Set(NodeId("base")))
    assertEquals(MetadataView.drawn(g, DiagramMetadata.empty).nodeIds.size, 2)
    assertEquals(MetadataView.drawn(g, open).nodeIds, g.nodeIds)

  /** `a` and `b` call the focus `f`, and `a` also calls `b`. With the columns, `a -> b` is on no shortest way. */
  private def calls(more: String = ""): ViewerGraph =
    parse(s"""digraph G { notation="call-graph"; $more f [focus="true"]; a -> f; b -> f; a -> b }""")

  test("with the columns, the drawn graph has no detour, and the count tells how many"):
    val columns = DiagramMetadata(columns = true)
    assertEquals(MetadataView.drawn(calls(), columns).arrows.size, 2)
    assertEquals(MetadataView.detourCount(calls(), columns), 1)
    assertEquals(MetadataView.drawn(calls(), DiagramMetadata.empty).arrows.size, 3)
    assertEquals(MetadataView.detourCount(calls(), DiagramMetadata.empty), 0)

  test("an engine that makes no columns draws each arrow: Mermaid, a manual layout, and neato"):
    val columns = DiagramMetadata(columns = true)
    val mermaid = columns.copy(renderer = Some("mermaid"))
    val neato   = calls("layout=neato;")
    for (name, graph, metadata, freeLayout) <- List(
        ("Mermaid", calls(), mermaid, false),
        ("manual", calls(), columns, true),
        ("neato", neato, columns, false)
      )
    do
      assertEquals(MetadataView.drawn(graph, metadata, freeLayout).arrows.size, 3, name)
      assertEquals(MetadataView.detourCount(graph, metadata, freeLayout), 0, name)

  test("the view that shows all has each stack open"):
    val g = parse(Overrides)
    assertEquals(MetadataView.drawn(g, MetadataView.showingAll(g)).nodeIds, g.nodeIds)
    assertEquals(MetadataView.showingAll(parse(Types)), DiagramMetadata.empty)
