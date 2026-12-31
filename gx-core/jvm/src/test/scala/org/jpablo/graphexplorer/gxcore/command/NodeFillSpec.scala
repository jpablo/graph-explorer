package org.jpablo.graphexplorer.gxcore.command

import munit.ScalaCheckSuite
import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.gxcore.patch.DotPatches
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{BorderStyle, Color, FillColor, Style}
import org.jpablo.graphexplorer.viewer.graph.{AttributesOps, ViewerGraph}
import org.jpablo.graphexplorer.viewer.models.{AttrStatus, AttributeUpdates, ElementIds, NodeId}
import org.scalacheck.Gen
import org.scalacheck.Prop.forAllNoShrink

/** A print keeps the fill of a node.
  *
  * Graphviz fills a node with a `filled` style. The fill color is the `fillcolor`, or else the `color`. Thus
  * `color=none` removes the fill only when the node has no `fillcolor`.
  *
  * The laws, for a DOT text `t`, with `first = render(parse(t))`:
  *   - Graphviz draws `first` as it draws `t`.
  *   - `render(parse(first)) == first`.
  */
class NodeFillSpec extends ScalaCheckSuite:
  import NodeFillSpec.*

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

  for (name, source) <- sources do
    test(s"the print keeps the drawing: $name"):
      val _ = checkedPrint(source)

  // ------------------------------------------------- an edit

  /** The graph after a panel edit of the node `a`. A panel write gives back all the values that it read. */
  private def edited(source: String, updates: AttributeUpdates): ViewerGraph =
    val graph = parse(source)
    val lens  = AttributesOps.elementAttributesUpdates(ElementIds.from(NodeId("a")))
    lens.update(graph, AttributeUpdates(lens.get(graph).statuses ++ updates.statuses))

  /** Checks an edit of the node `a`: a panel write, a direct write and a text patch each give the drawing of `expected`. */
  private def checkEdit(source: String, updates: AttributeUpdates, expected: String)(using munit.Location): Unit =
    val panel  = edited(source, updates)
    val direct = parse(source).updateAttributes(ElementIds.from(NodeId("a")), updates)
    val patch  = DotPatches.plan(source, parse(source), panel, DiagramText.parse).fold(f => fail(s"no patch: $f"), _.text)
    for (name, text) <- Vector("panel" -> DiagramText.render(panel), "direct" -> DiagramText.render(direct), "patch" -> patch) do
      assertNoDiff(drawing(text), drawing(expected), s"the $name write gives a wrong drawing:\n$source\n$text")

  private def style(text: String): AttributeUpdates =
    AttributeUpdates(Map(Style.attrId -> AttrStatus.Single(AttrValue(text))))

  test("an edit that removes the line of a filled node keeps its fill"):
    checkEdit(filled, AttributeUpdates.of(Color -> "none"), "digraph G { a [style=filled, fillcolor=blue, color=none] }")

  // A new raw style replaces the whole style of a node, also its fill (a decision of the owner, 2026-12-30).
  for (name, source, text, expected) <- newStyles do
    test(s"a new style replaces the style of a node: $name"):
      checkEdit(source, style(text), expected)

  test("a new style with no fill removes the unused fill color of a node"):
    val text = DiagramText.render(edited(filled, style("dashed")))
    assert(text.contains("style=\"dashed\""), text)
    assert(!text.contains("fillcolor"), text)

  test("a new style and a new fill color in one write give the two values to a node"):
    checkEdit(
      filled, AttributeUpdates(style("dashed").statuses ++ AttributeUpdates.of(FillColor -> "red").statuses),
      "digraph G { a [style=\"filled,dashed\", fillcolor=red] }")

  test("a fill color after a new style keeps the new style of a node"):
    val ids  = ElementIds.from(NodeId("a"))
    val text = DiagramText.render(parse(filled).updateAttributes(ids, style("dashed")).updateAttributes(ids, AttributeUpdates.of(FillColor -> "red")))
    assertNoDiff(drawing(text), drawing("digraph G { a [style=\"filled,dashed\", fillcolor=red] }"), text)

  property("a new style gives a node the drawing of the text with a last statement that sets this style"):
    forAllNoShrink(genDot, Gen.oneOf(newStyleTexts)): (source, text) =>
      // The print of the source: the load removes a fill color that the old style does not use.
      val before   = print(source)
      val expected = drawing(before.stripTrailing.stripSuffix("}") + s"\"a\" [style=\"$text\"] }")
      val panel    = edited(before, style(text))
      val direct   = parse(before).updateAttributes(ElementIds.from(NodeId("a")), style(text))
      val patch    = DotPatches.plan(before, parse(before), panel, DiagramText.parse).fold(f => fail(s"no patch: $f"), _.text)
      for (name, result) <- Vector("panel" -> DiagramText.render(panel), "direct" -> DiagramText.render(direct), "patch" -> patch) do
        assertNoDiff(drawing(result), expected, s"the $name write gives a wrong drawing:\n$before\n$result")
        assertNoDiff(print(print(result)), print(result))

  // The Style row of the panel of a node writes the border part, not a raw style.
  test("the Style row of the panel keeps the fill of a node"):
    checkEdit(filled, AttributeUpdates.of(BorderStyle -> BorderStyle.dashed), "digraph G { a [style=\"filled,dashed\", fillcolor=blue] }")

  // ------------------------------------------------- generated texts

  property("the laws hold for nodes with a style and colors in the defaults and in the statement of the node"):
    forAllNoShrink(genDot): source =>
      val _ = checkedPrint(source)
end NodeFillSpec

private object NodeFillSpec:

  val filled = "digraph G { a [style=filled, fillcolor=blue] }"

  /** The name of the case, the text, the new style of the node `a`, and a text with the expected drawing. */
  val newStyles: Vector[(String, String, String, String)] = Vector(
    ("dashed on a filled node", filled, "dashed", "digraph G { a [style=dashed] }"),
    ("solid on a filled node", filled, "solid", "digraph G { a }"),
    ("filled and dashed on a filled node", filled, "filled,dashed", "digraph G { a [style=\"filled,dashed\", fillcolor=blue] }"),
    ("radial on a filled node", filled, "radial", "digraph G { a [style=radial, fillcolor=blue] }"),
    ("filled on a dashed node", "digraph G { a [style=dashed] }", "filled", "digraph G { a [style=filled] }"),
    (
      "dashed on a node with a filled default",
      "digraph G { node [style=filled, fillcolor=blue]; a; b }", "dashed",
      "digraph G { a [style=dashed]; b [style=filled, fillcolor=blue] }"
    ),
    ("an empty style on a filled node", filled, "", "digraph G { a }"),
    (
      "an empty style on a node with a filled default",
      "digraph G { node [style=filled, fillcolor=blue]; a; b }", "",
      "digraph G { a; b [style=filled, fillcolor=blue] }"
    ),
    (
      "filled and dashed on a node with fillcolor=none",
      "digraph G { a [style=filled, fillcolor=none] }", "filled,dashed",
      "digraph G { a [style=\"filled,dashed\", fillcolor=none] }"
    )
  )

  private val newStyleTexts =
    List("", "solid", "dashed", "filled", "filled,dashed", "radial", "filled,radial", "rounded,filled", "bold", "setlinewidth(3)")

  val sources = Vector(
    "a node with a fill color and color=none"   -> "digraph G { a [style=filled, fillcolor=blue, color=none] }",
    "a node with color=none and no fill color"  -> "digraph G { a [style=filled, color=none] }",
    "a node with fillcolor=none and a color"    -> "digraph G { a [style=filled, fillcolor=none, color=red] }",
    "the defaults give the fill and color=none" -> "digraph G { node [style=filled, color=none]; a [fillcolor=blue]; b }",
    "the defaults give the fill color"          -> "digraph G { node [style=filled, fillcolor=blue]; a [color=none]; b }",
    "an arrow with a fill color and color=none" -> "digraph G { a -> b [style=filled, fillcolor=blue, color=none] }"
  )

  private val attributes = List(
    "style=filled", "style=solid", "style=\"\"", "style=dashed", "style=\"filled,dashed\"", "style=radial",
    "fillcolor=blue", "fillcolor=yellow", "fillcolor=none", "color=red", "color=green", "color=none"
  )

  /** A DOT text with nodes before and after two default statements, in the root graph and in a cluster. No value is an
    * empty color: for `color=""` and `fillcolor=""` of a node, the Scala engine draws an empty color, and the real `dot`
    * draws the default color.
    */
  val genDot: Gen[String] =
    val list = Gen.choose(0, 3).flatMap(Gen.listOfN(_, Gen.oneOf(attributes))).map(_.mkString("[", ", ", "]"))
    Gen.listOfN(7, list).map: lists =>
      val Seq(a, default1, b, default2, c, default3, d) = lists: @unchecked
      s"digraph G { a $a; node $default1; b $b; node $default2; c $c; subgraph cluster_x { node $default3; d $d } }"
end NodeFillSpec
