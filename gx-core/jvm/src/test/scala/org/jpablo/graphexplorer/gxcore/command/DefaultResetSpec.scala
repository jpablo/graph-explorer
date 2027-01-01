package org.jpablo.graphexplorer.gxcore.command

import munit.ScalaCheckSuite
import org.jpablo.graphexplorer.graphviz.dotlang.{AttrTarget, Cst, CstParser}
import org.jpablo.graphexplorer.gxcore.patch.DotPatches
import org.jpablo.graphexplorer.viewer.attributes.styleSubAttributes.StyleSubAttributes
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.*
import org.jpablo.graphexplorer.viewer.graph.{AttributesOps, ViewerGraph}
import org.jpablo.graphexplorer.viewer.models.*
import org.scalacheck.Gen
import org.scalacheck.Prop.forAllNoShrink

/** A reset goes back to the values of the `node [...]` and `edge [...]` statements of the text (ADR 0007, step 2).
  *
  * The oracle of the generated tests is a second text. A reset of `k` on `a` must give the load of the same text with no
  * own `k` on `a`. The load of a text is the work of the engine, thus the oracle does not use the code of the reset.
  */
class DefaultResetSpec extends ScalaCheckSuite:
  import DefaultResetSpec.*

  override def scalaCheckTestParameters = super.scalaCheckTestParameters.withMinSuccessfulTests(300)

  private def parse(text: String): ViewerGraph = DiagramText.parse(text).fold(e => fail(s"$e\n$text"), identity)

  private def run(graph: ViewerGraph, command: SourceCommand): ViewerGraph =
    SourceCommands.run(graph, command).fold(e => fail(e.message), _.updatedGraph.getOrElse(fail("expected a graph")))

  private def patched(text: String, after: ViewerGraph): String =
    DotPatches.plan(text, parse(text), after, DiagramText.parse).fold(f => fail(s"no patch: ${f.message}\n$text"), _.text)

  /** The text after `command`, as a patch. */
  private def edited(text: String, command: SourceCommand): String = patched(text, run(parse(text), command))

  private def reset(target: ElementId, key: String): SourceCommand = SourceCommand.RemoveAttribute(Set(target), key)
  private def set(target: ElementId, key: String, value: String): SourceCommand =
    SourceCommand.SetAttribute(Set(target), key, value)
  private def resetAll(target: ElementId): SourceCommand = SourceCommand.ResetAttributes(Set(target))

  private def arrow(text: String, source: String, target: String): ElementId =
    parse(text).arrows.values.find(a => a.source == NodeId(source) && a.target == NodeId(target)).get.id

  private val a = NodeId("a")
  private val b = NodeId("b")
  private val c = NodeId("c")

  // ------------------------------------------------- the evidence of the ADR

  private def nodes(ofA: String, ofB: String = "") = s"digraph { node [color=red, style=dashed]; a$ofA; b$ofB; a -> b; }"

  for (name, command, before, after) <- Vector(
      ("the color of a node with an own color", reset(a, "color"), nodes(" [color=blue]"), nodes("")),
      ("the color that a node only inherits", reset(b, "color"), nodes(" [color=blue]"), nodes(" [color=blue]")),
      ("all the values of a node", resetAll(a), nodes(" [color=blue]"), nodes("")),
      ("all the values of a node with no own value", resetAll(b), nodes(" [color=blue]"), nodes(" [color=blue]")),
      ("the style that a node only inherits", reset(b, "style"), nodes(" [color=blue]"), nodes(" [color=blue]")),
      ("the own style of a node", reset(a, "style"), nodes(" [color=blue, style=bold]"), nodes(" [color=blue]"))
    )
  do test(s"a reset gives the value of the statement: $name")(assertNoDiff(edited(before, command), after))

  test("a new value that is equal to the statement removes the own value"):
    assertNoDiff(edited(nodes(" [color=blue]"), set(a, "color", "red")), nodes(""))
    assertNoDiff(edited(nodes(" [color=blue]"), set(b, "color", "red")), nodes(" [color=blue]"))
    assertNoDiff(edited(nodes(" [style=bold]"), set(a, "style", "dashed")), nodes(""))

  test("a new value that is different from the statement is an own value"):
    assertNoDiff(edited(nodes(" [color=blue]"), set(b, "color", "green")), nodes(" [color=blue]", " [color=green]"))

  private def arrows(ofAB: String) = s"digraph { edge [style=dashed]; a -> b$ofAB; b -> c; }"

  test("a reset of the style of an arrow gives the style of the statement"):
    val text = arrows(" [style=dotted]")
    assertNoDiff(edited(text, reset(arrow(text, "a", "b"), "style")), arrows(""))
    assertNoDiff(edited(text, reset(arrow(text, "b", "c"), "style")), text)
    assertNoDiff(edited(text, set(arrow(text, "a", "b"), "style", "solid")), arrows(" [style=solid]"))
    assertNoDiff(edited(text, resetAll(arrow(text, "a", "b"))), arrows(""))

  private def inSubgraph(ofB: String) =
    s"digraph { node [shape=box]; a; subgraph cluster_x { node [color=green]; b$ofB; c; } node [color=red]; d; }"

  test("a reset gives the value of the statement of the subgraph"):
    val text = inSubgraph(" [color=blue]")
    assertNoDiff(edited(text, reset(b, "color")), inSubgraph(""))
    assertNoDiff(edited(text, reset(c, "color")), text)
    assertNoDiff(edited(text, resetAll(b)), inSubgraph(""))
    assertNoDiff(edited(inSubgraph(" [shape=oval, color=blue]"), resetAll(b)), inSubgraph(""))

  // ------------------------------------------------- statements of more than one element

  test("a reset of a value that a node list sets gives the one node an explicit value"):
    val text = "digraph { node [color=red]; a, b [color=blue]; }"
    assertNoDiff(edited(text, reset(a, "color")), "digraph { node [color=red]; a, b [color=blue]; a [color=red]; }")

  test("a reset on one arrow of a chain splits the chain"):
    val text = "digraph { edge [color=red]; a -> b -> c [color=blue]; }"
    assertNoDiff(edited(text, reset(arrow(text, "a", "b"), "color")), "digraph { edge [color=red]; a -> b; b -> c [color=blue]; }")

  test("a reset on one arrow of a chain keeps a comment in the list of the chain"):
    val text  = "digraph { edge [color=red]; a -> b -> c [color=blue /* why */]; }"
    val after = run(parse(text), reset(arrow(text, "a", "b"), "color"))
    assert(DotPatches.plan(text, parse(text), after, DiagramText.parse).isLeft)

  test("a removal under an empty value of a statement removes the own value"):
    val text = "digraph { node [color=red]; node [color=\"\"]; a [color=blue]; edge [style=bold]; edge [style=\"\"]; a -> b [style=dashed]; }"
    assertNoDiff(edited(text, reset(a, "color")), text.replace(" [color=blue]", ""))
    assertNoDiff(edited(text, reset(arrow(text, "a", "b"), "style")), text.replace(" [style=dashed]", ""))

  test("a reset of all the values keeps the place of the element"):
    val text = "digraph { subgraph cluster_x { a; b [color=blue]; c; } }"
    assertNoDiff(DiagramText.render(run(parse(text), resetAll(b))), DiagramText.render(parse(text.replace(" [color=blue]", ""))))

  test("a reset of a selection gives each element its own base"):
    val text = "digraph { node [color=red]; a [color=gray]; subgraph s { node [color=green]; b [color=gray]; } c [color=gray]; }"
    assertNoDiff(
      edited(text, SourceCommand.RemoveAttribute(Set(a, b, c), "color")),
      "digraph { node [color=red]; a; subgraph s { node [color=green]; b; } c; }"
    )

  // ------------------------------------------------- care case 1: the parts of a style

  private def styled(base: String, own: String) = s"digraph { node [style=\"$base\"]; a [style=\"$own\"]; }"

  /** The text with the own style `own`, or with no own style. */
  private def afterPartReset(base: String, own: String, part: AttributeId): String =
    edited(styled(base, own), reset(a, part.value))

  test("a reset of one part of the style gives that part of the statement"):
    assertNoDiff(afterPartReset("dashed", "filled,dotted", BorderStyle.attrId), styled("dashed", "filled,dashed"))
    assertNoDiff(afterPartReset("dashed", "rounded,dotted", CornerStyle.attrId), styled("dashed", "dotted"))

  test("a reset of the last part that is different removes the own style"):
    assertNoDiff(afterPartReset("rounded,dashed", "rounded,dotted", BorderStyle.attrId), "digraph { node [style=\"rounded,dashed\"]; a; }")

  test("a reset of a part that the statement does not have keeps the other parts of the drawing"):
    // The own `rounded` replaces the whole `dashed`, thus `a` has a solid border before and after the reset.
    assertNoDiff(afterPartReset("dashed", "rounded", CornerStyle.attrId), styled("dashed", "solid"))

  test("a reset of the style gives the tokens with no part of the statement"):
    val text = "digraph { edge [style=\"tapered,dashed\"]; a -> b [style=bold]; }"
    assertNoDiff(edited(text, reset(arrow(text, "a", "b"), "style")), "digraph { edge [style=\"tapered,dashed\"]; a -> b; }")

  test("an edit of a different value does not write a style on an element that stops the style of the statement"):
    val text = "digraph { node [style=dashed]; a [style=\"\"]; }"
    assertNoDiff(edited(text, set(a, "color", "red")), "digraph { node [style=dashed]; a [style=\"\", color=red]; }")

  // ------------------------------------------------- care case 2: a fill color with no fill

  private def fill(statement: String, own: String) = s"digraph { node [$statement]; a$own; }"

  test("a new fill uses the fill color of the statement"):
    val text  = fill("fillcolor=red", "")
    val after = run(parse(text), set(a, "style", "filled"))
    assertEquals(after.getAttributesById(a).get(FillColor).map(_.toString), Some("red"))
    assertNoDiff(patched(text, after), fill("fillcolor=red", " [style=filled]"))

  test("a reset or an edit of an other value does not fill a node with the fill color of the statement"):
    val text = fill("fillcolor=red", " [color=blue]")
    for command <- Vector(reset(a, "fillcolor"), reset(a, "color"), set(a, "color", "green"), resetAll(a)) do
      val after = run(parse(text), command)
      assertEquals(after.getAttributesById(a).get(FillColor), None, command.toString)
      patched(text, after): Unit

  test("a reset of the fill color gives the fill color of the statement"):
    assertNoDiff(edited(fill("fillcolor=red", " [style=filled, fillcolor=blue]"), reset(a, "fillcolor")), fill("fillcolor=red", " [style=filled]"))
    assertNoDiff(edited(fill("style=filled, fillcolor=red", " [fillcolor=blue]"), reset(a, "fillcolor")), fill("style=filled, fillcolor=red", ""))

  // The reader drops the `fillcolor` of a node with no fill. When the reset fills the node, the text must lose it too.
  test("a reset that fills the node removes an unused fill color from the text"):
    val text = fill("style=filled", " [style=dashed, fillcolor=blue, color=red]")
    assertNoDiff(edited(text, reset(a, "style")), fill("style=filled", " [color=red]"))
    assertNoDiff(edited(text, resetAll(a)), fill("style=filled", ""))
    assertNoDiff(edited(text, reset(a, "fillcolor")), fill("style=filled", " [style=\"filled,dashed\", color=red]"))

  test("a reset of a part of the style keeps an empty fill color, because it stops the color of the statement"):
    val text = fill("style=\"filled,rounded\", fillcolor=red", " [style=filled, fillcolor=\"\"]")
    assertNoDiff(edited(text, reset(a, "cornerstyle")), fill("style=\"filled,rounded\", fillcolor=red", " [fillcolor=\"\"]"))

  test("a reset of the fill color of an arrow does not change the style of the arrow"):
    val text = "digraph { edge [style=filled]; a -> b [style=solid, fillcolor=blue]; }"
    assertNoDiff(edited(text, reset(arrow(text, "a", "b"), "fillcolor")), text.replace(", fillcolor=blue", ""))

  test("a node with no fill, and then a reset of the fill color, has the fill of the statement again"):
    val text   = fill("style=filled, fillcolor=red", "")
    val noFill = edited(text, set(a, "fillcolor", "none"))
    assertNoDiff(noFill, fill("style=filled, fillcolor=red", " [style=solid]"))
    assertNoDiff(edited(noFill, reset(a, "fillcolor")), text)

  // ------------------------------------------------- care case 3: the ports

  private def ports(own: String) = s"digraph { edge [tailport=e]; a -> b$own; }"

  test("a reset of a port gives the port of the statement"):
    val text = ports(" [tailport=s]")
    assertNoDiff(edited(text, reset(arrow(text, "a", "b"), "tailport")), ports(""))
    assertNoDiff(edited(ports(""), reset(arrow(ports(""), "a", "b"), "tailport")), ports(""))
    assertNoDiff(edited(ports(""), set(arrow(ports(""), "a", "b"), "tailport", "n")), ports(" [tailport=n]"))

  // The list of the arrow wins over the port of the arrow end, and that port wins over the statement. Thus the patch
  // writes the port of the statement in the list.
  test("a reset of a port that is in the arrow end gives the port of the statement"):
    val text = "digraph { edge [tailport=e]; a:s -> b; }"
    assertNoDiff(
      edited(text, reset(arrow(text, "a", "b"), "tailport")),
      "digraph { edge [tailport=e]; a:s -> b [tailport=e]; }"
    )

  test("a reset of a port that is in the arrow end and in the list writes the port of the statement in the list"):
    val tail = "digraph { edge [tailport=e]; a:s -> b [tailport=n]; }"
    assertNoDiff(
      edited(tail, reset(arrow(tail, "a", "b"), "tailport")),
      "digraph { edge [tailport=e]; a:s -> b [tailport=e]; }"
    )
    val head = "digraph { edge [headport=e]; a -> b:s [headport=n, color=red]; }"
    assertNoDiff(
      edited(head, reset(arrow(head, "a", "b"), "headport")),
      "digraph { edge [headport=e]; a -> b:s [headport=e, color=red]; }"
    )

  test("a reset of a port in the list of a chain: only the arrow with a port in its end keeps a value"):
    val text = "digraph { edge [tailport=e]; a:s -> b -> c [tailport=n]; }"
    assertNoDiff(
      edited(text, reset(arrow(text, "a", "b"), "tailport")),
      "digraph { edge [tailport=e]; a:s -> b [tailport=e]; b -> c [tailport=n]; }"
    )
    assertNoDiff(
      edited(text, reset(arrow(text, "b", "c"), "tailport")),
      "digraph { edge [tailport=e]; a:s -> b [tailport=n]; b -> c; }"
    )

  test("a reset of a port with no statement for the port removes the port"):
    val text = "digraph { a -> b [tailport=e]; subgraph cluster_x { edge [tailport=s]; c -> d; } }"
    assertNoDiff(edited(text, reset(arrow(text, "a", "b"), "tailport")), text.replace(" [tailport=e]", ""))

  test("two edits of a port in one session, with no load between them"):
    val first  = run(parse(ports("")), set(arrow(ports(""), "a", "b"), "tailport", "n"))
    val second = run(first, reset(arrow(ports(""), "a", "b"), "tailport"))
    val plan   = DotPatches.plan(ports(" [tailport=n]"), first, second, DiagramText.parse)
    assertNoDiff(plan.fold(f => fail(f.message), _.text), ports(""))

  // ------------------------------------------------- the label

  test("a removal of the label gives the label of the statement, and a reset of all the values keeps the label"):
    val text = "digraph { node [label=X]; a [label=Y, color=red]; }"
    assertNoDiff(edited(text, reset(a, "label")), "digraph { node [label=X]; a [color=red]; }")
    assertNoDiff(edited(text, resetAll(a)), "digraph { node [label=X]; a [label=Y]; }")

  // ------------------------------------------------- the panel

  test("the lens of the panel resets a row to the value of the statement"):
    val text = nodes(" [color=blue]")
    val lens = AttributesOps.elementAttributesUpdates(ElementIds(Set[ElementId](a)))
    val next = AttributeUpdates(lens.get(parse(text)).statuses ++ AttributeUpdates.remove(Set(Color.attrId)).statuses)
    assertNoDiff(patched(text, lens.update(parse(text), next)), nodes(""))
    val commands = AttributeForms.elements(parse(text), Set(a), next)
    assertNoDiff(patched(text, commands.foldLeft(parse(text))(run)), nodes(""))

  // ------------------------------------------------- generated texts

  /** The values that a drawing uses, for each element: `style` as one text, and the drawn ports. The model keeps an arrow
    * with no port as an empty port attribute (see `Arrow.withDrawnSourcePort`), so this reads no raw port attribute.
    */
  private def look(graph: ViewerGraph): Map[String, Map[String, String]] =
    val e = graph.elements.combineStyleAttributes
    def values(attrs: Attributes) =
      attrs.values.iterator.map((k, v) => k.value -> v.toString)
        .filterNot((k, v) => k.startsWith("_") || k == "name" || k.endsWith("port") || (k == "label" && v.isEmpty)).toMap
    def ports(x: Arrow) = Map("tailport" -> x.drawnSourcePort, "headport" -> x.drawnTargetPort).collect { case (k, Some(p)) if p.nonEmpty => k -> p }
    (e.nodes.map((id, n) => id.toSvg -> values(n.attributes)) ++
      e.arrows.values.map(x => s"${x.source}->${x.target}" -> (values(x.attributes) ++ ports(x)))).toMap

  /** The text of each default statement. */
  private def statements(text: String): Vector[String] =
    def of(stmts: Vector[Cst.Stmt]): Vector[String] = stmts.flatMap:
      case s @ Cst.Stmt.Attr(AttrTarget.Node | AttrTarget.Edge, _, _, _) => Vector(s.span.text(text))
      case Cst.Stmt.Sub(sg, _, _, _)                                     => of(sg.body.stmts)
      case _                                                              => Vector.empty
    of(CstParser.parse(text).fold(e => fail(e), _.body.stmts))

  /** Checks the laws of an edit of `text`:
    *   - the edited model has the values of `expected` (I6);
    *   - the edit has a patch, and the load of the patched text gives the edited model (I7);
    *   - each default statement of the patched text is a default statement of `text` (I8).
    */
  private def checkEdit(text: String, command: SourceCommand, expected: Map[String, Map[String, String]]): Unit =
    val after = run(parse(text), command)
    assertEquals(look(after), expected, s"$command\n$text")
    val out = patched(text, after)
    assertEquals(look(parse(out)), expected, s"the load of the patch: $command\n$text\n$out")
    assertEquals(statements(out), statements(text), s"$command\n$text\n$out")

  property("a reset of one value gives the text with no own value"):
    forAllNoShrink(genText, genElement): (source, element) =>
      forAllNoShrink(Gen.oneOf(keysOf(element))): key =>
        val text = source.text
        // The model does not have the `fillcolor` of a node with no fill. Thus a reset of the style does not bring it back.
        // A filled node with no color is different: its text has an empty value, and that value stays.
        val before = parse(text).getAttributesById(idOf(text, element))
        val unused = key == "style" && !isArrow(element) && !before.contains(FillColor.attrId) && !StyleSubAttributes.fillsNode(before)
        val oracle = (if unused then source.without(element, "fillcolor") else source).without(element, key).text
        // The Fill row is the pair of the color and the fill. The next property checks it.
        if key != "fillcolor" || isArrow(element) then checkEdit(text, reset(idOf(text, element), key), look(parse(oracle)))

  property("a reset of the fill color gives the color and the fill of the statement"):
    forAllNoShrink(genText, Gen.oneOf(elements.filterNot(isArrow))): (source, element) =>
      val text   = source.text
      val bare   = parse(source.withNoOwn(element).text).getAttributesById(idOf(text, element))
      val after  = run(parse(text), reset(idOf(text, element), "fillcolor"))
      val result = after.getAttributesById(idOf(text, element))
      def fills(attrs: Attributes) = attrs.get(FillStyle).exists(_.isTrue)
      if fills(bare) then
        assert(fills(result), text)
        assertEquals(result.get(FillColor), bare.get(FillColor), text)
      else assertEquals(look(after), look(parse(source.without(element, "fillcolor").text)), text)
      assertEquals(look(parse(patched(text, after))), look(after), text)
      assertEquals(statements(patched(text, after)), statements(text))

  property("a reset of all the values gives the text with no own value except the label and the port"):
    forAllNoShrink(genText, genElement): (source, element) =>
      val keep = source.own(element).filter((k, _) => k == "label" || k == "tailport")
      checkEdit(source.text, resetAll(idOf(source.text, element)), look(parse(source.withOwn(element, keep).text)))

  property("a new value is the value of the element, also when a statement has the same value"):
    forAllNoShrink(genText, genElement): (source, element) =>
      forAllNoShrink(Gen.oneOf(keysOf(element).filterNot(Set("fillcolor", "style")))): key =>
        forAllNoShrink(Gen.oneOf(valuesOf(key).filter(_.nonEmpty))): value =>
          val oracle = source.withOwn(element, source.own(element) + (key -> value)).text
          checkEdit(source.text, set(idOf(source.text, element), key, value), look(parse(oracle)))

  property("a reset of one part of the style gives that part of the statement and keeps the other parts"):
    forAllNoShrink(genText, genElement, Gen.oneOf(StyleSubAttributes.subAttributeIds.toSeq)): (source, element, part) =>
      val text = source.text
      val id   = idOf(text, element)
      def parts(attrs: Attributes) =
        val all = StyleSubAttributes.fromExpandedScope(attrs).combine(StyleSubAttributes.default).toAttributes
        all.values.map((k, v) => k.value -> v.toString).toMap
      val before   = parts(parse(text).getAttributesById(id))
      val base     = parts(parse(text).elements.baseOf(id))
      val after    = run(parse(text), reset(id, part.value))
      // A node with a fill color and no fill is not possible, thus a node with an own fill color keeps its fill.
      val keepsFill = part.value == FillStyle.attrId.value && !isArrow(element) && parse(text).getAttributesById(id).contains(FillColor.attrId)
      if !keepsFill then
        assertEquals(parts(after.getAttributesById(id)), before + (part.value -> base(part.value)), s"$part\n$text")
      assertEquals(look(parse(patched(text, after))), look(after), text)
end DefaultResetSpec

private object DefaultResetSpec:

  type Values = Map[String, String]

  val elements: Vector[String] = Vector("a", "b", "c", "d", "e", "a->d", "b->c", "e->a")

  def isArrow(element: String): Boolean = element.contains("->")

  /** The own values of each element, and the values of the default statements `node1`, `edge1`, ... */
  final case class Source(values: Map[String, Values]):
    def own(element: String): Values                          = values.getOrElse(element, Map.empty)
    def withOwn(element: String, own: Values): Source         = Source(values + (element -> own))
    def without(element: String, key: String): Source         = withOwn(element, own(element) - key)
    def withNoOwn(element: String): Source                    = withOwn(element, Map.empty)

    /** A text with default statements in the root graph and in a subgraph with two bodies. The second body gets the
      * statements of the first body (G5), and `node4` comes before it in the root graph (G4).
      */
    def text: String =
      def list(name: String): String =
        val vs = own(name)
        if vs.isEmpty then "" else vs.toVector.sorted.map((k, v) => s"$k=\"$v\"").mkString(" [", ", ", "]")
      def default(name: String): String = if own(name).isEmpty then "" else s"${name.dropRight(1)}${list(name)}; "
      s"""digraph G {
         |  ${default("node1")}${default("edge1")}a${list("a")};
         |  subgraph cluster_x {
         |    ${default("node2")}${default("edge2")}b${list("b")};
         |    ${default("node3")}c${list("c")};
         |    b -> c${list("b->c")};
         |  }
         |  ${default("node4")}${default("edge3")}d${list("d")};
         |  a -> d${list("a->d")};
         |  subgraph cluster_x { e${list("e")}; e -> a${list("e->a")}; }
         |}""".stripMargin

  val nodeKeys: Vector[String]  = Vector("color", "style", "fillcolor", "shape", "penwidth", "label")
  val arrowKeys: Vector[String] = Vector("color", "style", "fillcolor", "arrowhead", "penwidth", "tailport")

  def keysOf(element: String): Vector[String] = if isArrow(element) then arrowKeys else nodeKeys

  /** The values of `key`. The empty value stops a default. */
  def valuesOf(key: String): Vector[String] = key match
    case "color" | "fillcolor" => Vector("red", "blue", "green", "")
    case "style"               => Vector("dashed", "filled", "filled,dashed", "rounded,dotted", "bold", "solid", "setlinewidth(3)", "")
    case "shape"               => Vector("box", "oval")
    case "penwidth"            => Vector("1", "2", "")
    case "label"               => Vector("X", "Y")
    case "arrowhead"           => Vector("dot", "vee")
    case "tailport"            => Vector("n", "e", "s")

  private def genValues(keys: Vector[String], size: Int): Gen[Values] =
    for
      n      <- Gen.choose(0, size)
      names  <- Gen.pick(n, keys)
      values <- Gen.sequence[List[(String, String)], (String, String)](names.map(k => Gen.oneOf(valuesOf(k)).map(k -> _)))
    yield values.toMap

  val genText: Gen[Source] =
    val statements = Vector("node1", "node2", "node3", "node4").map(_ -> nodeKeys) ++ Vector("edge1", "edge2", "edge3").map(_ -> arrowKeys)
    val names      = statements ++ elements.map(e => e -> keysOf(e))
    Gen.sequence[List[(String, Values)], (String, Values)](names.map((n, keys) => genValues(keys, 3).map(n -> _)))
      .map(values => Source(values.toMap))

  val genElement: Gen[String] = Gen.oneOf(elements)

  def idOf(text: String, element: String): ElementId =
    if !isArrow(element) then NodeId(element)
    else
      val Array(source, target) = element.split("->"): @unchecked
      DiagramText.parse(text).toOption.get.arrows.values
        .find(a => a.source == NodeId(source) && a.target == NodeId(target)).get.id
end DefaultResetSpec
