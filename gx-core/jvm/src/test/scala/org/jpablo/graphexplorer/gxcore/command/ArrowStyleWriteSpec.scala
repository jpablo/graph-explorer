package org.jpablo.graphexplorer.gxcore.command

import munit.ScalaCheckSuite
import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.gxcore.patch.DotPatches
import org.jpablo.graphexplorer.viewer.backends.DiagramFormat
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{Color, Style}
import org.jpablo.graphexplorer.viewer.graph.{AttributesOps, ViewerGraph}
import org.jpablo.graphexplorer.viewer.models.*
import org.jpablo.graphexplorer.viewer.notation.Notation
import org.scalacheck.Gen
import org.scalacheck.Prop.forAllNoShrink

/** A write of a raw `style` gives the whole style of an arrow.
  *
  * The load keeps the style of an element as parts (the border, the bold flag, ...). The `style` attribute of the model
  * keeps only the tokens with no part, for example `tapered`.
  *
  * The laws, for an arrow with the style `s`, after a write of the style `t`:
  *   - The style of the arrow has the tokens of `t`, and no other token. An empty `t` is a reset.
  *   - The print does not change after a load and a second print.
  *   - The write has a text patch, and the patch gives the same drawing.
  *   - The Style row reads the same value before and after a load.
  *
  * Each law holds for each way of a write (see [[Way]]).
  */
class ArrowStyleWriteSpec extends ScalaCheckSuite:
  import ArrowStyleWriteSpec.*

  private def parse(text: String): ViewerGraph =
    DiagramText.parse(text).fold(e => fail(s"$e\n$text"), identity)

  private def print(text: String): String = DiagramText.render(parse(text))

  private def drawing(text: String): String =
    val result = ScalaGraphviz.renderFormats(text, Seq("svg"))
    result.output.getOrElse("svg", fail(s"no drawing: ${result.errors.map(_.message)}\n$text"))

  /** The canvas drawing of `text`: the source with the looks of its notation. */
  private def canvas(text: String): String = drawing(DiagramText.render(Notation.drawn(parse(text))))

  private def arrowIds(graph: ViewerGraph): Set[ElementId] = graph.arrows.keySet.map(id => id: ElementId)

  /** The `style` text that Graphviz reads for each arrow of `text`, in the order of the arrows. */
  private def styleTexts(text: String): Vector[String] =
    val json = ujson.read(ScalaGraphviz.structureJson(text).fold(e => fail(s"$e\n$text"), identity)).obj
    json.get("edges").fold(Vector.empty): edges =>
      edges.arr.toVector.sortBy(_("_gvid").num).map(_.obj.get("style").fold("")(_.str))

  /** The style tokens of each arrow of `text`. */
  private def tokens(text: String): Vector[Set[String]] = styleTexts(text).map(tokensOf)

  private def run(graph: ViewerGraph, commands: Seq[SourceCommand]): ViewerGraph =
    commands.foldLeft(graph): (g, command) =>
      SourceCommands.run(g, command).fold(e => fail(e.message), _.updatedGraph.getOrElse(fail("expected a graph")))

  /** The graph after a write of `updates` to `targets`. */
  private def written(way: Way, graph: ViewerGraph, targets: Set[ElementId], updates: AttributeUpdates): ViewerGraph =
    val lens = AttributesOps.elementAttributesUpdates(ElementIds(targets))
    val next = AttributeUpdates(lens.get(graph).statuses ++ updates.statuses)
    way match
      case Way.Direct   => graph.updateAttributes(ElementIds(targets), updates)
      case Way.Lens     => lens.update(graph, next)
      case Way.Commands => run(graph, AttributeForms.elements(graph, targets, next))

  /** The text of the text patch for the edit of `source` that gives `after`. */
  private def patched(source: String, after: ViewerGraph)(using munit.Location): String =
    DotPatches.plan(source, parse(source), after, DiagramText.parse).fold(f => fail(s"no patch: $f\n$source"), _.text)

  /** The value that the Style row reads for `targets`. */
  private def styleRow(graph: ViewerGraph, targets: Set[ElementId]): Option[AttrValueWithStatus] =
    AttributesOps.elementAttributesUpdates(ElementIds(targets)).get(graph).statuses.get(Style.attrId)

  /** Checks a write of `updates` to all the arrows of `source`: each way, and the patch of each way, give the canvas
    * drawing of `expected` and the style tokens of `expected`.
    */
  private def checkWrite(source: String, updates: AttributeUpdates, expected: String)(using munit.Location): Unit =
    for way <- Way.values do
      val before = parse(source)
      val after  = written(way, before, arrowIds(before), updates)
      for (name, text) <- Vector(s"$way" -> DiagramText.render(after), s"$way, patch" -> patched(source, after)) do
        assertEquals(tokens(text), tokens(expected), s"the write ($name) gives a wrong style:\n$source\n$text")
        assertNoDiff(canvas(text), canvas(expected), s"the write ($name) gives a wrong drawing:\n$source\n$text")
        assertNoDiff(print(print(text)), print(text), name)
      // The order of the attributes can change after a load, thus this check reads only the style.
      val first = DiagramText.render(after)
      assertEquals(styleTexts(print(first)), styleTexts(first), s"the second print has a different style ($way):\n$source\n$first")

  private def arrow(style: String): String = s"digraph G { a -> b [style=\"$style\"] }"

  // ------------------------------------------------- a new style

  for (name, source, style, expected) <- newStyles do
    test(s"a new style replaces the style of an arrow: $name"):
      checkWrite(arrow(source), setStyle(style), arrow(expected))

  test("an empty style of an arrow is not in the print, because the structure JSON has no empty style"):
    for way <- Way.values do
      val graph = parse(arrow("dashed"))
      val text  = DiagramText.render(written(way, graph, arrowIds(graph), setStyle("")))
      assert(!text.contains("style=\"\""), s"$way: $text")

  test("an empty style stops the default style of an arrow"):
    val source = "digraph G { edge [style=dashed]; a -> b }"
    checkWrite(source, setStyle(""), "digraph G { edge [style=dashed]; a -> b [style=\"\"] }")

  test("a new style replaces a style that comes from an `edge` statement"):
    val source = "digraph G { edge [style=\"tapered,dashed\"]; a -> b }"
    checkWrite(source, setStyle("tapered"), "digraph G { a -> b [style=tapered] }")

  property("a new style gives an arrow the tokens and the drawing of the text with this style"):
    forAllNoShrink(genStyle, genStyle, genRole): (oldStyle, newStyle, role) =>
      def text(style: String) = s"digraph G { ${role.graph}a -> b [${role.arrow}style=\"$style\"] }"
      // A write of an empty style is a reset, thus it also stops the look of the kind. The text `style=""` does not stop
      // it, because the structure JSON has no empty style.
      checkWrite(text(oldStyle), setStyle(newStyle), text(if newStyle.isEmpty then "solid" else newStyle))

  test("a new style of two arrows replaces the style of each arrow"):
    for styles <- Vector(("tapered", "tapered,dashed"), ("tapered,dashed", "tapered,dotted"), ("dashed", "bold")) do
      val source = s"digraph G { a -> b [style=\"${styles._1}\"]; b -> c [style=\"${styles._2}\"] }"
      checkWrite(source, setStyle("tapered"), "digraph G { a -> b [style=tapered]; b -> c [style=tapered] }")

  test("a write of an other attribute keeps the style of each arrow"):
    for style <- styles do
      val source = s"digraph G { a -> b [style=\"$style\"]; b -> c [style=\"tapered,dashed\"] }"
      checkWrite(source, AttributeUpdates.of(Color -> "red"), source.replace("[", "[color=red, "))

  test("a write of an other attribute adds no style to an arrow"):
    val source = "digraph G { a -> b }"
    for way <- Way.values do
      val graph = parse(source)
      val text  = DiagramText.render(written(way, graph, arrowIds(graph), AttributeUpdates.of(Color -> "red")))
      assert(!text.contains("style"), s"$way: $text")

  // ------------------------------------------------- the Style row

  for (style, value) <- rowValues do
    test(s"the Style row of an arrow reads the whole style: \"$style\""):
      val graph = parse(arrow(style))
      assertEquals(styleRow(graph, arrowIds(graph)), Some(AttrStatus.Single(AttrValue(value))))

  test("the Style row of an arrow with no style has no value"):
    for source <- Vector("digraph G { a -> b }", arrow("")) do
      val graph = parse(source)
      assertEquals(styleRow(graph, arrowIds(graph)), None, source)

  property("the Style row reads the same value before and after a load"):
    forAllNoShrink(genStyle, genStyle, Gen.oneOf(Way.values.toSeq)): (oldStyle, newStyle, way) =>
      val graph  = parse(arrow(oldStyle))
      val after  = written(way, graph, arrowIds(graph), setStyle(newStyle))
      val loaded = parse(DiagramText.render(after))
      assertEquals(styleRow(after, arrowIds(after)), styleRow(loaded, arrowIds(loaded)), s"$way, '$oldStyle' -> '$newStyle'")

  test("the reset of the Style row removes the whole style of an arrow"):
    for style <- styles do
      checkWrite(arrow(style), AttributeUpdates.remove(Set(Style.attrId)), "digraph G { a -> b }")

  test("the reset of the Style row gives the arrow the look of its kind again"):
    val source = "digraph G { notation=\"type-hierarchy\"; b -> a [kind=instance, style=\"tapered,dotted\"] }"
    checkWrite(source, AttributeUpdates.remove(Set(Style.attrId)), "digraph G { notation=\"type-hierarchy\"; b -> a [kind=instance] }")

  test("a new style of a Mermaid arrow gives the stroke of this style"):
    for (style, link) <- Vector("dashed" -> "-.->", "dotted" -> "-.->", "bold" -> "==>", "invis" -> "~~~", "solid" -> "-->", "" -> "-->") do
      for old <- Vector("-->", "-.->", "==>"); way <- Way.values do
        def mermaid(arrow: String): ViewerGraph = parse(s"flowchart LR\n  a $arrow b\n")
        val graph = mermaid(old)
        val text  = DiagramText.render(written(way, graph, arrowIds(graph), setStyle(style)), DiagramFormat.Mermaid)
        assertNoDiff(text, DiagramText.render(mermaid(link), DiagramFormat.Mermaid), s"$way, '$style' on $old")

  // ------------------------------------------------- a node and a group

  // The panel of a node and of a group has a row for each part, and no row for the raw `style`. `gx set` writes it.
  for (name, target, text) <- members do
    test(s"a direct write of a style equal to the tokens with no part removes the parts: $name"):
      val source = text("radial,dashed")
      val after  = parse(source).updateAttributes(ElementIds.from(target), setStyle("radial"))
      for (way, result) <- Vector("direct" -> DiagramText.render(after), "patch" -> patched(source, after)) do
        assertNoDiff(drawing(result), drawing(text("radial")), s"$way:\n$result")
        assertNoDiff(print(print(result)), print(result))

    test(s"a panel write of an other attribute keeps the parts and the tokens with no part: $name"):
      for way <- Way.values; style <- Vector("radial,dashed", "radial", "dashed") do
        val source = text(style)
        val after  = written(way, parse(source), Set(target), AttributeUpdates.of(Color -> "red"))
        for result <- Vector(DiagramText.render(after), patched(source, after)) do
          assertNoDiff(drawing(result), drawing(source.replace("fillcolor", "color=red; fillcolor")), s"$way:\n$result")
end ArrowStyleWriteSpec

private object ArrowStyleWriteSpec:

  /** The ways to write the values of an element.
    *
    *   - `Direct`: a write of only the new values, as `gx set` does it.
    *   - `Lens`: a write of all the values that the panel read, with the new values.
    *   - `Commands`: the commands that the panel of the app sends (`AttributeForms`).
    */
  enum Way derives CanEqual:
    case Direct, Lens, Commands

  def setStyle(text: String): AttributeUpdates =
    AttributeUpdates(Map(Style.attrId -> AttrStatus.Single(AttrValue(text))))

  /** The tokens of a style text. `solid` is the default, thus it is equal to no token. */
  def tokensOf(style: String): Set[String] =
    style.split(",").iterator.map(_.trim).filter(t => t.nonEmpty && t != "solid").toSet

  val styles: Vector[String] =
    Vector(
      "", "solid", "dashed", "dotted", "bold", "invis", "filled", "tapered", "setlinewidth(3)", "tapered,dashed", "dashed,tapered",
      "tapered,dotted", "bold,dashed", "filled,dashed", "tapered,setlinewidth(3)"
    )

  val genStyle: Gen[String] = Gen.oneOf(styles)

  /** The texts that give an arrow a kind: a statement of the graph, and an attribute of the arrow. */
  final case class Role(graph: String, arrow: String)

  val genRole: Gen[Role] =
    val roles = Role("", "") +: Role("", "kind=call, ") +:
      Notation.all.toVector.flatMap: n =>
        (n.arrows.kinds.map(_.name).toVector :+ "other").map(k => Role(s"notation=\"${n.id}\"; ", s"kind=\"$k\", "))
    Gen.oneOf(roles)

  /** The name of the case, the old style, the new style, and the expected style. */
  val newStyles: Vector[(String, String, String, String)] = Vector(
    ("the token with no part of the old style", "tapered,dashed", "tapered", "tapered"),
    ("the part of the old style", "tapered,dashed", "dashed", "dashed"),
    ("the same style in a different order", "tapered,dashed", "dashed,tapered", "tapered,dashed"),
    ("an empty style", "dashed", "", ""),
    ("an empty style on a token with no part", "tapered", "", ""),
    ("a part and a token with no part", "dashed", "tapered,dotted", "tapered,dotted"),
    ("a token with no part on a part", "dashed", "tapered", "tapered"),
    ("solid", "tapered,dashed", "solid", "solid")
  )

  /** A style of the text, and the value that the Style row reads. The order is the order of the print. */
  val rowValues: Vector[(String, String)] = Vector(
    "dashed"         -> "dashed",
    "bold"           -> "bold",
    "invis"          -> "invis",
    "solid"          -> "solid",
    "tapered"        -> "tapered",
    "tapered,dashed" -> "dashed,tapered"
  )

  /** The name of the case, the element, and the text of a graph with the style of the element. */
  val members: Vector[(String, ElementId, String => String)] = Vector(
    ("a node", NodeId("a"), style => s"digraph G { a [style=\"$style\"; fillcolor=\"red:blue\"] }"),
    ("a group", GroupId("a"), style => s"digraph G { subgraph cluster_a { style=\"$style\"; fillcolor=\"red:blue\"; x } }")
  )
end ArrowStyleWriteSpec
