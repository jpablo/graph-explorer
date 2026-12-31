package org.jpablo.graphexplorer.gxcore.command

import munit.ScalaCheckSuite
import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.gxcore.patch.DotPatches
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{Color, FillColor, Style}
import org.jpablo.graphexplorer.viewer.graph.{AttributesOps, ViewerGraph}
import org.jpablo.graphexplorer.viewer.models.{ArrowId, AttrStatus, AttributeUpdates, ElementIds}
import org.jpablo.graphexplorer.viewer.notation.Notation
import org.scalacheck.Gen
import org.scalacheck.Prop.forAllNoShrink

/** A print keeps the fill color of an arrow.
  *
  * Graphviz fills the head and the tail of an arrow with its `fillcolor`, or else with its `color`. The `style` does not
  * decide: `a -> b [fillcolor=red]` has a red head with no `filled`. This is different from a node, which uses its
  * `fillcolor` only with a style that fills.
  *
  * The laws, for a DOT text `t`, with `first = render(parse(t))`:
  *   - Graphviz draws `first` as it draws `t`.
  *   - `render(parse(first)) == first`.
  */
class ArrowFillSpec extends ScalaCheckSuite:
  import ArrowFillSpec.*

  private def parse(text: String): ViewerGraph =
    DiagramText.parse(text).fold(e => fail(s"$e\n$text"), identity)

  private def print(text: String): String = DiagramText.render(parse(text))

  /** The two colors that Graphviz draws each arrow with, from the values that cgraph gives to the arrow (its own values
    * and the `edge [...]` defaults). The rule is from `emit_edge_graphics` (emit.c). An empty color is the default.
    */
  private def arrowColors(text: String): Vector[String] =
    val json = ujson.read(ScalaGraphviz.structureJson(text).fold(e => fail(s"$e\n$text"), identity)).obj
    val names = json.get("objects").fold(Map.empty[Int, String]): objects =>
      objects.arr.map(o => o("_gvid").num.toInt -> o("name").str).toMap
    json.get("edges").fold(Vector.empty[String]): edges =>
      edges.arr.toVector.map: e =>
        def color(key: String): Option[String] = e.obj.get(key).map(_.str).filter(_.nonEmpty)
        val line = color("color").getOrElse("black")
        s"${names(e("tail").num.toInt)} -> ${names(e("head").num.toInt)}: line $line, ends ${color("fillcolor").getOrElse(line)}"
      .sorted

  /** The drawing of `text`. The Scala engine does not draw the `fillcolor` of an arrow, so its SVG alone does not show a
    * lost color. Thus the drawing also has the colors of each arrow (see [[arrowColors]]).
    *
    * The SVG has no arrow numbers (`id="edge1"`). A number is the place of the arrow in the text, and the print writes a
    * cluster before the arrows of the root graph.
    */
  private def drawing(text: String): String =
    val result = ScalaGraphviz.renderFormats(text, Seq("svg"))
    val svg    = result.output.getOrElse("svg", fail(s"no drawing: ${result.errors.map(_.message)}\n$text"))
    (arrowColors(text) :+ svg.replaceAll("id=\"edge\\d+\"", "id=\"edge\"")).mkString("\n")

  /** `print(source)`, after a check of the two laws. */
  private def checkedPrint(source: String)(using munit.Location): String =
    val first = print(source)
    assertNoDiff(drawing(first), drawing(source), s"the print changed the drawing:\n$source\n$first")
    assertNoDiff(print(first), first)
    first

  for (name, source) <- sources do
    test(s"the print keeps the drawing: $name"):
      val _ = checkedPrint(source)

  test("the print adds no style to an arrow with a fill color"):
    val text = checkedPrint("digraph G { a -> b [fillcolor=red] }")
    assert(text.contains("\"a\" -> \"b\" [fillcolor=\"red\"]"), text)

  // ------------------------------------------------- an edit

  private def arrowOf(graph: ViewerGraph): ArrowId = graph.arrows.keys.head

  /** The graph after a panel edit of the arrow. A panel write gives back all the values that it read. */
  private def edited(source: String, updates: AttributeUpdates): ViewerGraph =
    val graph = parse(source)
    val lens  = AttributesOps.elementAttributesUpdates(ElementIds.from(arrowOf(graph)))
    lens.update(graph, AttributeUpdates(lens.get(graph).statuses ++ updates.statuses))

  /** Checks an edit of the arrow: a panel write, a direct write and a text patch each give the drawing of `expected`. */
  private def checkEdit(source: String, updates: AttributeUpdates, expected: String)(using munit.Location): Unit =
    val before = parse(source)
    val panel  = edited(source, updates)
    val direct = before.updateAttributes(ElementIds.from(arrowOf(before)), updates)
    val patch  = DotPatches.plan(source, before, panel, DiagramText.parse).fold(f => fail(s"no patch: $f\n$source"), _.text)
    for (name, text) <- Vector("panel" -> DiagramText.render(panel), "direct" -> DiagramText.render(direct), "patch" -> patch) do
      assertNoDiff(drawing(text), drawing(expected), s"the $name write gives a wrong drawing:\n$source\n$text")
      assertNoDiff(print(print(text)), print(text))

  private def style(text: String): AttributeUpdates =
    AttributeUpdates(Map(Style.attrId -> AttrStatus.Single(AttrValue(text))))

  test("an edit of an other attribute keeps the fill color of an arrow"):
    checkEdit("digraph G { a -> b [fillcolor=red] }", AttributeUpdates.of(Color -> "blue"), "digraph G { a -> b [fillcolor=red, color=blue] }")

  test("a new fill color changes the ends of an arrow and adds no style"):
    val source  = "digraph G { a -> b }"
    val updates = AttributeUpdates.of(FillColor -> "red")
    checkEdit(source, updates, "digraph G { a -> b [fillcolor=red] }")
    val text = DiagramText.render(edited(source, updates))
    assert(!text.contains("style"), text)

  test("fillcolor=none on an arrow stays, because it gives the arrow open ends"):
    checkEdit("digraph G { a -> b [color=blue] }", AttributeUpdates.of(FillColor -> "none"), "digraph G { a -> b [color=blue, fillcolor=none] }")

  test("a removal of the fill color gives the ends of an arrow the color of the line"):
    checkEdit(
      "digraph G { a -> b [style=dashed, fillcolor=red, color=blue] }", AttributeUpdates.remove(Set(FillColor.attrId)),
      "digraph G { a -> b [style=dashed, color=blue] }")

  property("a new style keeps the colors of an arrow"):
    forAllNoShrink(Gen.option(genEditStyle), genEditStyle, genColors): (oldStyle, newStyle, colors) =>
      def text(style: Option[String]) = s"digraph G { a -> b ${attributeList(style.map(styleAttribute).toList ++ colors)} }"
      checkEdit(text(oldStyle), style(newStyle), text(Some(newStyle)))

  // ------------------------------------------------- a notation

  for n <- Notation.all do
    test(s"the look of the notation ${n.id} keeps the fill color of an arrow of the source"):
      for
        kind  <- n.arrows.kinds.map(k => s"kind=\"${k.name}\", ") :+ ""
        style <- Vector("", "style=dashed, ", "style=filled, ", "style=\"\", ")
        color <- Vector("red", "none")
      do
        val source = s"digraph G { notation=\"${n.id}\"; a -> b [$kind${style}color=blue, fillcolor=$color] }"
        val _      = checkedPrint(source)
        val drawn  = Notation.drawn(parse(source))
        assertEquals(drawn.arrows.values.map(_.attributes.get(FillColor).map(_.toString)).toList, List(Some(color)), source)
        assertEquals(arrowColors(DiagramText.render(drawn)), Vector(s"a -> b: line blue, ends $color"), source)

  // ------------------------------------------------- generated texts

  property("the laws hold for arrows with a style and colors in the defaults and in the statement of the arrow"):
    forAllNoShrink(genDot): source =>
      val _ = checkedPrint(source)
end ArrowFillSpec

private object ArrowFillSpec:

  val sources = Vector(
    "a fill color"                            -> "digraph G { a -> b [fillcolor=red] }",
    "a fill color and a dashed line"          -> "digraph G { a -> b [fillcolor=red, style=dashed] }",
    "a fill color and a filled style"         -> "digraph G { a -> b [fillcolor=red, style=filled] }",
    "a fill color and an empty style"         -> "digraph G { a -> b [fillcolor=red, style=\"\"] }",
    "a fill color and a tapered line"         -> "digraph G { a -> b [fillcolor=red, style=tapered, penwidth=5] }",
    "a fill color and a line color"           -> "digraph G { a -> b [fillcolor=red, color=blue] }",
    "a fill color and no line"                -> "digraph G { a -> b [fillcolor=red, color=none] }",
    "fillcolor=none"                          -> "digraph G { a -> b [fillcolor=none] }",
    "a fill color on the two ends"            -> "digraph G { a -> b [fillcolor=red, dir=both, arrowtail=dot] }",
    "a fill color from the defaults"          -> "digraph G { edge [fillcolor=red]; a -> b; b -> c [style=dashed] }",
    "a default fill color that a value stops" -> "digraph G { edge [fillcolor=red]; a -> b [fillcolor=\"\"]; b -> c }",
    "a fill color in a cluster"               -> "digraph G { subgraph cluster_x { edge [fillcolor=red]; a -> b } b -> c }",
    "two arrows with the same ends"           -> "digraph G { a -> b [fillcolor=red]; a -> b [fillcolor=blue, style=dotted] }",
    "an arrow with a kind and no notation"    -> "digraph G { a -> b [kind=call, fillcolor=red] }",
    "an undirected graph"                     -> "graph G { a -- b [fillcolor=red, dir=forward] }"
  )

  private val editStyles = List("solid", "dashed", "dotted", "bold", "filled", "filled,dashed", "tapered", "setlinewidth(3)")

  /** One style of a text. An empty style is a reset. */
  val genStyle: Gen[String] = Gen.oneOf("" :: "tapered,dashed" :: editStyles)

  /** One style for an edit. An arrow keeps the raw style of a write until the next load. Thus an empty style, or a style
    * with a line and `tapered`, has a different form after the load. This difference has no relation to the colors.
    */
  val genEditStyle: Gen[String] = Gen.oneOf(editStyles)

  def styleAttribute(style: String): String = s"style=\"$style\""

  /** Zero to two colors, with at most one value for each key. No value is `color=""`: the Scala engine then draws an empty
    * color, and the real `dot` draws the default color.
    */
  val genColors: Gen[List[String]] =
    for
      fill <- Gen.option(Gen.oneOf("red", "yellow", "none", "\"\"").map(c => s"fillcolor=$c"))
      line <- Gen.option(Gen.oneOf("blue", "green", "none").map(c => s"color=$c"))
    yield List(fill, line).flatten

  def attributeList(attributes: List[String]): String = attributes.mkString("[", ", ", "]")

  /** A DOT text with arrows before and after two default statements, in the root graph and in a cluster. */
  val genDot: Gen[String] =
    val list =
      for
        style  <- Gen.option(genStyle)
        colors <- genColors
      yield attributeList(style.map(styleAttribute).toList ++ colors)
    Gen.listOfN(7, list).map: lists =>
      val Seq(a, default1, b, default2, c, default3, d) = lists: @unchecked
      s"digraph G { a -> b $a; edge $default1; b -> c $b; edge $default2; c -> d $c; subgraph cluster_x { edge $default3; d -> e $d } }"
end ArrowFillSpec
