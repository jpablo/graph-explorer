package org.jpablo.graphexplorer.gxcore.command

import munit.ScalaCheckSuite
import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.gxcore.patch.DotPatches
import org.jpablo.graphexplorer.viewer.backends.mermaid.MermaidAttrKeys.{MermaidDiagramAttr, StateDiagramHeader}
import org.jpablo.graphexplorer.viewer.backends.mermaid.viewerGraphToMermaidText
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{BorderStyle, FillColor, FontColor, Style}
import org.jpablo.graphexplorer.viewer.graph.{AttributesOps, CollapseOps, ViewerGraph}
import org.jpablo.graphexplorer.viewer.models.{AttrStatus, AttributeUpdates, ElementIds, GroupId}
import org.jpablo.graphexplorer.viewer.notation.Notation
import org.scalacheck.Gen
import org.scalacheck.Prop.forAllNoShrink

/** A print keeps the fill of a cluster when the fill and the color come from different scopes.
  *
  * A subgraph copies the graph attributes of its parent when the parser makes it. Thus `style=filled` and `fillcolor`
  * of one drawn cluster can be in two scopes: the root graph gives the fill and the cluster gives the color, or the
  * reverse. The `fillcolor` of a scope with no fill of its own is then not a useless value.
  *
  * The laws, for a DOT text `t`, with `first = render(parse(t))`:
  *   - Graphviz draws `first` as it draws `t`.
  *   - `render(parse(first)) == first`.
  *
  * The panel shows the fill color of a group only when Graphviz fills the group. A panel edit of an other row does not
  * change the fill.
  */
class ClusterFillScopeSpec extends ScalaCheckSuite:
  import ClusterFillScopeSpec.*

  private def parse(text: String): ViewerGraph =
    DiagramText.parse(text).fold(e => fail(s"$e\n$text"), identity)

  private def print(text: String): String = DiagramText.render(parse(text))

  private def drawing(text: String): String =
    val result = ScalaGraphviz.renderFormats(text, Seq("svg"))
    result.output.getOrElse("svg", fail(s"no drawing: ${result.errors.map(_.message)}\n$text"))

  /** `print(source)`, after a check of the two laws. */
  private def checkedPrint(source: String)(using munit.Location): String =
    val first = print(source)
    assertNoDiff(drawing(first), drawing(source), s"the print changed the drawing:\n$source\n$first")
    assertNoDiff(print(first), first)
    first

  // ------------------------------------------------- the fill and the color are in different scopes

  for (name, source) <- sources do
    test(s"the print keeps the drawing: $name"):
      val _ = checkedPrint(source)

  test("the print gives no scope a style or a color that the source does not give it"):
    val fromRoot = checkedPrint(rootFill)
    assertEquals("style=".r.findAllIn(fromRoot).size, 1, fromRoot)
    val toChild = checkedPrint(rootColor)
    assertEquals("fillcolor=".r.findAllIn(toChild).size, 1, toChild)

  // ------------------------------------------------- the panel

  /** The value of the Fill row of the group `id`. */
  private def fillRow(source: String, id: String): Option[AttrStatus[AttrValue]] =
    AttributesOps.elementAttributesUpdates(ElementIds.from(GroupId(id))).get(parse(source)).statuses.get(FillColor.attrId)

  /** The graph after a panel edit of the group `id`. A panel write gives back all the values that it read. */
  private def edited(source: String, id: String, updates: AttributeUpdates): ViewerGraph =
    val graph = parse(source)
    val lens  = AttributesOps.elementAttributesUpdates(ElementIds.from(GroupId(id)))
    lens.update(graph, AttributeUpdates(lens.get(graph).statuses ++ updates.statuses))

  /** Checks a panel edit of the group `id`: the whole print and the patch both give the drawing of `expected`. */
  private def checkEdit(source: String, id: String, updates: AttributeUpdates, expected: String)(using munit.Location): Unit =
    val after = edited(source, id, updates)
    val whole = DiagramText.render(after)
    assertNoDiff(drawing(whole), drawing(expected), s"the edit gives a wrong drawing:\n$source\n$whole")
    val patch = DotPatches.plan(source, parse(source), after, DiagramText.parse).fold(f => fail(s"no patch: $f"), _.text)
    assertNoDiff(drawing(patch), drawing(expected), s"the patch gives a wrong drawing:\n$source\n$patch")

  test("the Fill row shows the color of a group that inherits its fill"):
    assertEquals(fillRow(rootFill, "a"), Some(AttrStatus.Single(AttrValue("blue"))))

  test("the Fill row shows no color for a group that Graphviz does not fill"):
    assertEquals(fillRow(unusedColor, "a"), None)
    assertEquals(fillRow(colorOfUnfilledParent, "p"), None)

  test("an edit of an other row keeps the inherited style of a group with a color of its own"):
    checkEdit(
      "digraph G { style=\"filled,rounded\"; subgraph cluster_a { fillcolor=blue; label=A; x } }", "a", red,
      "digraph G { style=\"filled,rounded\"; subgraph cluster_a { fillcolor=blue; fontcolor=red; label=A; x } }")

  test("an edit of an other row does not fill a group with an unused color"):
    checkEdit(
      "digraph G { subgraph cluster_a { fillcolor=blue; label=A; x } }", "a", red,
      "digraph G { subgraph cluster_a { fillcolor=blue; fontcolor=red; label=A; x } }")

  test("an edit of an other row does not fill a group whose color only fills its nested group"):
    checkEdit(
      "digraph G { subgraph cluster_p { fillcolor=blue; label=P; x; subgraph cluster_a { style=filled; y } } }", "p", red,
      "digraph G { subgraph cluster_p { fillcolor=blue; fontcolor=red; label=P; x; subgraph cluster_a { style=filled; y } } }")

  test("a direct write of an other attribute does not fill a group with an unused color"):
    val text = DiagramText.render(parse(unusedColor).updateAttributes(ElementIds.from(GroupId("a")), red))
    assertNoDiff(drawing(text), drawing(unusedColor), text)

  test("the Fill row fills a group with the color that the text already has"):
    checkEdit(
      unusedColor, "a", AttributeUpdates.of(FillColor -> "blue"),
      "digraph G { subgraph cluster_a { style=filled; fillcolor=blue; x } }")

  test("the Fill row removes an inherited fill"):
    checkEdit(rootFill, "a", AttributeUpdates.of(FillColor -> FillColor.none),
      "digraph G { color=red; subgraph cluster_a { x } }")

  test("a dashed border keeps the fill of a group that inherits it and has a color of its own"):
    checkEdit(rootFill, "a", AttributeUpdates.of(BorderStyle -> BorderStyle.dashed),
      "digraph G { color=red; subgraph cluster_a { style=\"filled,dashed\"; fillcolor=blue; x } }")

  test("a new color of a group that inherits its fill keeps the inherited style"):
    checkEdit(
      "digraph G { style=\"filled,rounded\"; subgraph cluster_a { x } }", "a", AttributeUpdates.of(FillColor -> "blue"),
      "digraph G { style=\"filled,rounded\"; subgraph cluster_a { fillcolor=blue; x } }")

  test("an edit of an other row of a group with fillcolor=none keeps the fill of its nested group"):
    checkEdit(
      "digraph G { subgraph cluster_p { style=filled; fillcolor=none; label=P; x; subgraph cluster_a { fillcolor=blue; y } } }",
      "p", red,
      "digraph G { subgraph cluster_p { style=filled; fillcolor=none; fontcolor=red; label=P; x; subgraph cluster_a { fillcolor=blue; y } } }")

  for (name, source) <- Vector("own" -> ownFill, "inherited" -> rootFill, "missing" -> unusedColor) do
    test(s"a new style replaces the $name fill of a group, and its color stays in the text"):
      val dashed = AttributeUpdates(Map(Style.attrId -> AttrStatus.Single(AttrValue("dashed"))))
      val direct = DiagramText.render(parse(source).updateAttributes(ElementIds.from(GroupId("a")), dashed))
      val panel  = DiagramText.render(edited(source, "a", dashed))
      for text <- Vector(direct, panel) do
        assertNoDiff(drawing(text), drawing(source.replace("x }", "style=dashed; x }")), text)
        assert(text.contains("fillcolor=\"blue\""), text)

  test("the patch that fills a nested group keeps the unused color of its parent"):
    val source = "digraph G { subgraph cluster_p { fillcolor=blue; x; subgraph cluster_a { y } } }"
    val before = parse(source)
    val after  = before.updateAttributes(ElementIds.from(GroupId("a")), AttributeUpdates.of(FillColor -> "red"))
    val text   = DotPatches.plan(source, before, after, DiagramText.parse).fold(f => fail(s"no patch: $f"), _.text)
    assert(text.contains("subgraph cluster_p { fillcolor=blue; x;"), text)

  // ------------------------------------------------- a notation

  test("a notation keeps the color of a group that inherits its fill, and of a group whose color fills a nested group"):
    def drawnColor(source: String, id: String): Option[AttrValue] =
      Notation.drawn(parse(source)).groups(GroupId(id)).attributes.get(FillColor)
    val notation = "digraph G { notation=\"type-hierarchy\"; "
    assertEquals(drawnColor(rootFill.replace("digraph G { ", notation), "a"), Some(AttrValue("blue")))
    assertEquals(drawnColor(colorOfUnfilledParent.replace("digraph G { ", notation), "p"), Some(AttrValue("blue")))

  test("the Fill row shows the color of a group with a kind and no style, because the look can fill the group"):
    val source = "digraph G { notation=\"type-hierarchy\"; subgraph cluster_a { kind=package; fillcolor=blue; x } }"
    assertEquals(fillRow(source, "a"), Some(AttrStatus.Single(AttrValue("blue"))))

  // The look of `package` is `rounded`, with no fill. It replaces the inherited style, as an own style does.
  test("a new color fills a group in a filled group when the look of its kind has a style with no fill"):
    val source =
      "digraph G { notation=\"type-hierarchy\"; subgraph cluster_p { style=filled; x; subgraph cluster_a { kind=package; y } } }"
    val drawn = Notation.drawn(edited(source, "a", AttributeUpdates.of(FillColor -> "blue")))
    assertEquals(drawn.elements.isFilled(GroupId("a")), true)
    assertEquals(drawn.elements.ownFillColor(GroupId("a")), Some(AttrValue("blue")))

  // ------------------------------------------------- the other readers of the fill of a group

  /** The text of the style line of the group `id` in the Mermaid text of `graph`. */
  private def mermaidStyle(graph: ViewerGraph, id: String): Option[String] =
    viewerGraphToMermaidText(graph).linesIterator.map(_.trim).find(_.startsWith(s"style $id "))

  test("a Mermaid text gives a group a fill only when Graphviz fills the group"):
    assertEquals(mermaidStyle(parse(rootFill), "a"), Some("style a fill:blue"))
    assertEquals(mermaidStyle(parse(unusedColor), "a"), None)
    assertEquals(mermaidStyle(parse(colorOfUnfilledParent), "p"), None)

  test("a Mermaid state diagram gives a group a fill only when Graphviz fills the group"):
    def stateDiagram(source: String): ViewerGraph =
      parse(source).modifyElements.using: e =>
        e.copy(graphAttributes = e.graphAttributes + (MermaidDiagramAttr -> AttrValue(StateDiagramHeader)))
    assertEquals(mermaidStyle(stateDiagram(rootFill), "a"), Some("style a fill:blue"))
    assertEquals(mermaidStyle(stateDiagram(unusedColor), "a"), None)

  test("the box of a collapsed group has the color of the group only when Graphviz fills the group"):
    def boxColor(source: String, id: String): Option[AttrValue] =
      parse(source).collapseGroups(Set(GroupId(id))).nodes(CollapseOps.proxyIdFor(GroupId(id))).attributes.get(FillColor)
    assertEquals(boxColor(rootFill, "a"), Some(AttrValue("blue")))
    assertEquals(boxColor(unusedColor, "a"), None)
    assertEquals(boxColor(colorOfUnfilledParent, "p"), None)

  // ------------------------------------------------- generated texts

  property("the laws hold for nested clusters with a style and colors at each place"):
    forAllNoShrink(genDot): source =>
      val _ = checkedPrint(source)
end ClusterFillScopeSpec

private object ClusterFillScopeSpec:

  val rootFill  = "digraph G { color=red; style=filled; subgraph cluster_a { fillcolor=blue; x } }"
  val ownFill   = "digraph G { subgraph cluster_a { style=filled; fillcolor=blue; x } }"
  val rootColor = "digraph G { fillcolor=blue; subgraph cluster_a { style=filled; x } }"

  val red: AttributeUpdates = AttributeUpdates.of(FontColor -> "red")

  val unusedColor           = "digraph G { subgraph cluster_a { fillcolor=blue; x } }"
  val colorOfUnfilledParent = "digraph G { subgraph cluster_p { fillcolor=blue; x; subgraph cluster_a { style=filled; y } } }"

  val sources = Vector(
    "the root graph gives the fill"  -> rootFill,
    "the root graph gives the color" -> rootColor,
    "the parent cluster gives the fill" ->
      "digraph G { subgraph cluster_p { color=red; style=filled; x; subgraph cluster_a { fillcolor=blue; y } } }",
    "the parent cluster gives the color, and it has no fill" -> colorOfUnfilledParent,
    "the fill and the color go through a cluster with no values" ->
      "digraph G { style=filled; subgraph cluster_p { x; subgraph cluster_a { fillcolor=blue; y; subgraph cluster_b { z } } } }",
    "the color of the root graph comes after the first cluster" ->
      "digraph G { subgraph cluster_a { style=filled; x } fillcolor=blue; subgraph cluster_b { style=filled; y } }",
    "a cluster resets the color of the root graph" ->
      "digraph G { fillcolor=blue; color=red; subgraph cluster_c { style=filled; z } subgraph cluster_a { style=filled; fillcolor=\"\"; x } subgraph cluster_b { style=filled; y } }",
    "a cluster with a color in a filled cluster with fillcolor=none" ->
      "digraph G { subgraph cluster_p { style=filled; fillcolor=none; x; subgraph cluster_a { fillcolor=blue; y } } }",
    "a cluster with a color in a filled cluster with color=none" ->
      "digraph G { subgraph cluster_p { style=filled; color=none; x; subgraph cluster_a { color=red; y } } }",
    "the root graph gives a striped fill" -> "digraph G { style=striped; subgraph cluster_a { fillcolor=\"red:blue\"; x } }",
    "the root graph gives a radial fill"  -> "digraph G { style=radial; subgraph cluster_a { fillcolor=\"red:blue\"; x } }",
    "a cluster with a color that nothing uses" -> unusedColor
  )

  private val statements = List(
    "style=filled", "style=solid", "style=\"\"", "style=rounded", "style=\"filled,rounded\"", "style=radial",
    "fillcolor=blue", "fillcolor=yellow", "fillcolor=\"\"", "fillcolor=none", "color=red", "color=green", "color=none"
  )

  /** A DOT text with nested clusters. The root graph and each cluster have zero to three statements between their nested
    * clusters.
    */
  val genDot: Gen[String] =
    def body(depth: Int): Gen[String] =
      for
        clusters <- if depth == 0 then Gen.const(Nil) else Gen.choose(0, 3).flatMap(Gen.listOfN(_, cluster(depth - 1)))
        stmts    <- Gen.choose(0, 3).flatMap(Gen.listOfN(_, Gen.oneOf(statements)))
        places   <- Gen.listOfN(stmts.size, Gen.choose(0, clusters.size))
      yield
        val placed = places.zip(stmts)
        (0 to clusters.size).toList
          .flatMap(i => placed.collect { case (`i`, stmt) => stmt } ++ clusters.lift(i))
          .mkString("; ")
    def cluster(depth: Int): Gen[String] =
      body(depth).map(b => s"subgraph cluster_ID { ${if b.isEmpty then "" else s"$b; "}nID }")
    body(3).map: text =>
      // Each cluster gets a name of its own, and a node of its own.
      val ids = Iterator.from(1)
      s"digraph G { n0; ${"ID".r.replaceAllIn(text, _ => ids.next().toString)} }"
end ClusterFillScopeSpec
