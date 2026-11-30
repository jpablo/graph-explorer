package org.jpablo.graphexplorer.viewer.settings

import munit.FunSuite
import org.jpablo.graphexplorer.viewer.backends.DiagramFormat
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{Rankdir, Shape}

/** The effects of written values (ADR 0005, "The CLI"). The CLI reads the rules of the registry, not a copy. */
class WrittenEffectsSpec extends FunSuite:

  /** A value that is not an option of a row. */
  private val other = "a-value-that-is-not-an-option"

  /** The contexts of each element kind with each drawer, mode and language that has a graph. */
  private def contexts(kind: Kind): List[Context] =
    for
      drawer   <- Drawer.all.filter(_ != Drawer.ThreeD)
      mode     <- List(Mode.Auto, Mode.Manual)
      language <- List(Language.Dot, Language.MermaidFlowchart)
      shape    <- if kind == Kind.Node then List(Some(Shape.box), Some(Shape.ellipse), Some(Shape.plaintext)) else List(None)
    yield Context(kind, language, mode, drawer, shape = shape)

  test("a value of a row has the effect of the row in the registry, in each context"):
    val rows = Settings.all.filter(s => s.option.isEmpty && s.kind != Kind.Diagram && s.id.value != "style")
    assert(rows.nonEmpty)
    for s <- rows; c <- contexts(s.kind) do
      val rules = WrittenEffects.rules(s.kind, s.id.value, other)
      assertEquals(rules.map(_._1), Vector(other), s.name)
      assertEquals(rules.head._2.effect(c), s.rule.effect(c), s"${s.name} in $c")

  test("an option of a row has the effect of the row and of the option"):
    val options = Settings.all.filter(s => s.option.isDefined && s.kind != Kind.Diagram && s.id.value != "style")
    for s <- options; c <- contexts(s.kind) do
      val row      = Settings.all.find(r => r.kind == s.kind && r.id.value == s.id.value && r.option.isEmpty).map(_.rule)
      val expected = row.fold(s.rule)(_ && s.rule).effect(c)
      val rules    = WrittenEffects.rules(s.kind, s.id.value, s.option.get)
      val got      = rules.head._2.effect(c)
      // A Graphviz shape with an exact Mermaid figure also applies where the Mermaid Shape row applies.
      if got != expected then
        assert(s.id.value == Shape.attrId.value && got.applies, s"${s.name} in $c: $got, expected $expected")

  test("an attribute with no setting in the registry has no rule"):
    assertEquals(WrittenEffects.rules(Kind.Node, "tooltip", "x"), Vector.empty)
    assertEquals(WrittenEffects.rules(Kind.Arrow, "samehead", "x"), Vector.empty)

  test("each part of the style of a node reads its own row, and filled has no row"):
    val parts = WrittenEffects.rules(Kind.Node, "style", "filled, rounded,dashed,invis").map(_._1)
    assertEquals(parts, Vector("rounded", "dashed", "invis"))
    val ellipse = Context(Kind.Node, Language.Dot, Mode.Auto, Drawer.GraphvizPort, shape = Some(Shape.ellipse))
    val effects = WrittenEffects.rules(Kind.Node, "style", "rounded,dashed").map((p, r) => p -> r.effect(ellipse).applies)
    assertEquals(effects, Vector("rounded" -> false, "dashed" -> true))

  test("a written value with no effect has the reason and the fix of its rule; a removal has none"):
    val a     = DrawingSpec.b // an ellipse
    val graph = DrawingSpec.graph
    val draw  = Drawing.of(DiagramFormat.DOT, None, noGraph = false, manual = false, threeD = false, layout = Some("neato"))
    val sides = WrittenEffects.noEffect(draw, Language.Dot, graph, Seq(Written(Some(a), "sides", "7"), Written(Some(a), "sides", "")))
    assertEquals(sides.map(e => (e.attribute, e.value, e.fix)), Vector(("sides", "7", Fix.RemoveValue)))

  test("the diagram has the same path: rankdir in the Manual mode has the fix Arrange"):
    val graph  = DrawingSpec.graph
    val manual = Drawing.of(DiagramFormat.DOT, None, noGraph = false, manual = true, threeD = false, layout = None)
    val got    = WrittenEffects.noEffect(manual, Language.Dot, graph, Seq(Written(None, Rankdir.attrId.value, "LR")))
    assertEquals(got.map(_.fix), Vector(Fix.Arrange))
    val auto = Drawing.of(DiagramFormat.DOT, None, noGraph = false, manual = false, threeD = false, layout = None)
    assertEquals(WrittenEffects.noEffect(auto, Language.Dot, graph, Seq(Written(None, Rankdir.attrId.value, "LR"))), Vector.empty)
