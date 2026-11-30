package org.jpablo.graphexplorer.viewer.settings

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{SimpleGraph, toViewerGraph}
import org.jpablo.graphexplorer.viewer.backends.mermaid.MermaidLinks
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.*
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.NodeId
import upickle.default.read

/** When a setting of the arrow toolbar has an effect (ADR 0005, "Arrows").
  *
  * The facts come from the drawings of viz-js 3.14 (Graphviz 13) and of the dot port (`SettingsOracleSpec`,
  * `SettingsBrowserOracleSpec`):
  *
  *   - Patchwork draws no arrows. Every other engine draws the label, the external label, the ends, the color, the
  *     width, the style, the URL and the ports.
  *   - Only the Hierarchical engine reads the constraint. The Hierarchical engine and fdp read the weight, and twopi
  *     reads `weight=0` (the arrow does not count for the radial tree).
  *   - The font and Decorate need text. The tail needs the direction `back` or `both`, the head `forward` or `both`.
  *   - The Manual mode pins the nodes, so the constraint and the weight have no effect there.
  *   - Mermaid draws the label, the color, the width, the font, the stroke and the ends that `MermaidLinks` maps.
  */
class ArrowRulesSpec extends FunSuite:

  private def graph(dot: String): ViewerGraph =
    val json = ScalaGraphviz.structureJson(dot).fold(e => fail(s"setup: could not read $dot: $e"), identity)
    toViewerGraph(read[SimpleGraph](json))

  /** The context of the arrow `a -> b` of `dot`, as the app makes it. */
  private def arrow(dot: String, drawing: Drawing = port, language: Language = Language.Dot): Context =
    val g  = graph(dot)
    val id = g.arrows.values.find(a => a.source == NodeId("a") && a.target == NodeId("b")).map(_.id)
      .getOrElse(fail(s"setup: no arrow a -> b in $dot"))
    Contexts.element(drawing, language, g, id).getOrElse(fail(s"setup: no context for $id"))

  private val port   = Drawing(Drawer.GraphvizPort, Mode.Auto)
  private val manual = Drawing(Drawer.GraphvizViz(Layout.neato), Mode.Manual)
  private def auto(engine: Layout) = Drawing(Drawer.ofEngine(engine), Mode.Auto)
  private def drawer(d: Drawer)    = Drawing(d, Mode.Auto)

  private val labeled   = "digraph G { a -> b [label=\"Arrow label\"]; b -> c }"
  private val unlabeled = "digraph G { a -> b; b -> c }"

  private def effect(attr: DotAttribute[?], c: Context): Effect = Settings.effect(Kind.Arrow, attr, List(c)).effect

  private def assertApplies(attr: DotAttribute[?], c: Context)(using munit.Location): Unit =
    assertEquals(effect(attr, c), Effect.Applies, s"${attr.attrId} in $c")

  private def assertInactive(attr: DotAttribute[?], c: Context, fix: Fix)(using munit.Location): Unit =
    effect(attr, c) match
      case Effect.Inactive(_, f) => assertEquals(f, fix, s"${attr.attrId} in $c")
      case Effect.Applies        => fail(s"${attr.attrId} applies in $c")

  private def assertNoEffect(attr: DotAttribute[?], c: Context)(using munit.Location): Unit =
    assert(!effect(attr, c).applies, s"${attr.attrId} applies in $c")

  private val rows: List[DotAttribute[?]] = Settings.arrow.filter(_.option.isEmpty).map(_.attr)

  test("each row of the arrow toolbar is in the registry, and the options of the ends and of the style"):
    val names = Settings.arrow.map(_.name).toSet
    List(
      "label", "color", "style", "penwidth", "dir", "arrowtail", "arrowhead", "fontcolor", "fontname", "fontsize",
      "decorate", "constraint", "weight", "arrowsize", "xlabel", "URL", "tailport", "headport", "style=dashed",
      "style=tapered", "arrowhead=dot", "arrowhead=box", "arrowtail=dot"
    ).foreach(n => assert(names.contains(s"arrow $n"), s"no arrow setting $n"))

  test("patchwork draws no arrows: every arrow setting has no effect, and the fix is another engine"):
    val c = arrow(labeled, auto(Layout.patchwork))
    rows.foreach: attr =>
      effect(attr, c) match
        case Effect.Inactive(reason, Fix.ChangeEngine(to)) =>
          assert(!to.contains(Drawer.GraphvizViz(Layout.patchwork)), s"${attr.attrId}: $to")
          assertEquals(reason.text, "The Squarified treemap engine draws no arrows.")
        case other => fail(s"${attr.attrId} in patchwork: $other")

  test("the other engines draw the label, the ends, the paint, the URL and the ports"):
    val drawn = List(Label, XLabel, Color, EdgeStyle, PenWidth, Dir, ArrowHead, ArrowTail, ArrowSize, URL, TailPort, HeadPort)
    for
      engine <- Layout.values.toList.filter(_ != Layout.patchwork)
      attr   <- drawn
    do assertApplies(attr, arrow(labeled, auto(engine)))
    drawn.foreach(attr => assertApplies(attr, arrow(labeled, manual)))

  test("only the Hierarchical engine reads the constraint"):
    assertApplies(Constraint, arrow(labeled))
    Layout.values.toList.filter(_ != Layout.dot).foreach(e => assertNoEffect(Constraint, arrow(labeled, auto(e))))
    assertInactive(Constraint, arrow(labeled, auto(Layout.neato)), Fix.ChangeEngine(List(Drawer.GraphvizPort)))

  test("the Hierarchical engine, fdp and twopi read the weight"):
    List(Layout.dot, Layout.fdp, Layout.twopi).foreach(e => assertApplies(Weight, arrow(labeled, auto(e))))
    List(Layout.neato, Layout.sfdp, Layout.circo, Layout.osage, Layout.patchwork).foreach(e => assertNoEffect(Weight, arrow(labeled, auto(e))))

  test("the Manual mode pins the nodes: the constraint and the weight have no effect, and the fix is Arrange"):
    assertInactive(Constraint, arrow(labeled, manual), Fix.Arrange)
    assertInactive(Weight, arrow(labeled, manual), Fix.Arrange)
    assertEquals(effect(Weight, arrow(labeled, manual)).why.map(_.text), Some("The Manual mode places the nodes."))

  test("the font and Decorate need text: a label or an external label"):
    List(FontColor, FontName, FontSize, Decorate).foreach: attr =>
      assertApplies(attr, arrow(labeled))
      assertInactive(attr, arrow(unlabeled), Fix.RemoveValue)
      assertApplies(attr, arrow("digraph G { a -> b [xlabel=\"X\"] }"))

  test("the app draws a directed arrow with both ends, so the head and the tail apply"):
    List(ArrowHead, ArrowTail, ArrowSize, Dir).foreach(attr => assertApplies(attr, arrow(unlabeled)))

  test("the tail needs the direction back or both, and the head forward or both"):
    assertInactive(ArrowTail, arrow("digraph G { a -> b [dir=forward] }"), Fix.RemoveValue)
    assertApplies(ArrowTail, arrow("digraph G { a -> b [dir=back] }"))
    assertInactive(ArrowHead, arrow("digraph G { a -> b [dir=back] }"), Fix.RemoveValue)
    assertApplies(ArrowHead, arrow("digraph G { a -> b [dir=forward] }"))

  test("an undirected graph draws no ends: the head, the tail and the arrow size have no effect"):
    val c = arrow("graph G { a -- b }")
    List(ArrowHead, ArrowTail, ArrowSize).foreach(attr => assertInactive(attr, c, Fix.RemoveValue))
    assertApplies(Dir, c)

  test("the arrow size needs an end that draws an arrowhead"):
    assertInactive(ArrowSize, arrow("digraph G { a -> b [arrowhead=none] }"), Fix.RemoveValue)
    assertApplies(ArrowSize, arrow("digraph G { a -> b [arrowhead=none, arrowtail=dot] }"))
    assertInactive(Dir, arrow("digraph G { a -> b [arrowhead=none] }"), Fix.RemoveValue)

  test("Mermaid draws the label, the paint, the font, the stroke and the ends"):
    val c = arrow(labeled, drawer(Drawer.Mermaid))
    List(Label, Color, PenWidth, FontColor, FontName, FontSize, EdgeStyle, Dir, ArrowHead, ArrowTail).foreach(assertApplies(_, c))
    List(XLabel, URL, ArrowSize, Constraint, Weight, Decorate, TailPort, HeadPort).foreach(assertNoEffect(_, c))

  test("a Mermaid flowchart drawn by Mermaid has the same rules"):
    val c = arrow(labeled, drawer(Drawer.Mermaid), Language.MermaidFlowchart)
    assertApplies(Color, c)
    assertNoEffect(Constraint, c)

  private def option(attr: DotAttribute[?], o: String) =
    Settings.arrow.find(s => s.id.value == attr.attrId.value && s.option.contains(o))
      .getOrElse(fail(s"no arrow option ${attr.attrId}=$o"))

  /** The options of the row `attr` that the toolbar offers in `c`, in the order of the row. The default of the row is
    * an option too: it has no entry in the registry, but the toolbar shows it.
    */
  private def offeredWithDefault(attr: DotAttributeEnum[?], c: Context): List[String] =
    attr.valuesWithLabel.map(_._2.toString).toList.filter(o => Settings.ruleOf(Kind.Arrow, attr, Some(o)).effect(c).applies)

  test("Mermaid draws one end for each mark of MermaidLinks, and one stroke for each stroke of MermaidLinks"):
    val c = arrow(labeled, drawer(Drawer.Mermaid))
    ArrowType.values.toList.map(_.toString).filter(_ != ArrowHead.default.toString).foreach: o =>
      val exact = MermaidLinks.dotArrow(MermaidLinks.endOf(o)).getOrElse(ArrowHead.default.toString) == o
      assertEquals(option(ArrowHead, o).rule.effect(c).applies, exact, s"arrowhead=$o")
    assert(!option(ArrowHead, "box").rule.effect(c).applies)
    assert(option(ArrowHead, "dot").rule.effect(c).applies)
    assert(!option(EdgeStyle, "tapered").rule.effect(c).applies)
    assert(option(EdgeStyle, "tapered").rule.effect(arrow(labeled)).applies)

  test("a Mermaid arrow offers exactly the ends and the strokes that MermaidLinks draws, with the default of each row"):
    // One option for each mark: the head point is the default (vee), the tail point is normal (as the Mermaid reader
    // writes it), the circle is dot, and the cross is tee. One option for each stroke: solid, dashed, bold, invis.
    val contexts = List(
      arrow(labeled, drawer(Drawer.Mermaid)),
      arrow(labeled, drawer(Drawer.Mermaid), Language.MermaidFlowchart),
      arrow(labeled, manual, Language.MermaidFlowchart)
    )
    contexts.foreach: c =>
      assertEquals(offeredWithDefault(ArrowHead, c), List("none", "vee", "dot", "tee"), s"the heads in $c")
      assertEquals(offeredWithDefault(ArrowTail, c), List("none", "normal", "dot", "tee"), s"the tails in $c")
      assertEquals(offeredWithDefault(EdgeStyle, c), List("solid", "dashed", "bold", "invis"), s"the strokes in $c")

  test("Mermaid draws odot as dot and dotted as dashed: the reason names the value that Mermaid draws"):
    val c = arrow(labeled, drawer(Drawer.Mermaid))
    assertEquals(option(ArrowHead, "odot").rule.effect(c).why.map(_.text), Some("Mermaid draws this value (odot) as dot."))
    assertEquals(option(EdgeStyle, "dotted").rule.effect(c).why.map(_.text), Some("Mermaid draws this value (dotted) as dashed."))
    assertEquals(option(ArrowTail, "box").rule.effect(c).why.map(_.text), Some("Mermaid draws this value (box) as normal."))
    assertEquals(option(ArrowHead, "normal").rule.effect(c).why.map(_.text), Some("Mermaid does not read this value (normal)."))

  test("a Mermaid flowchart drawn by Graphviz cannot keep odot: the reason is the language, and Graphviz draws DOT"):
    val flowchart = arrow(labeled, manual, Language.MermaidFlowchart)
    assertEquals(
      option(ArrowHead, "odot").rule.effect(flowchart).why.map(_.text),
      Some("A Mermaid flowchart has no link for this value (odot).")
    )
    assert(option(ArrowHead, "odot").rule.effect(arrow(labeled, manual)).applies, "odot in a DOT source, the Manual mode")
    assert(option(ArrowHead, "box").rule.effect(arrow(labeled)).applies, "box in a DOT source, the dot port")

  test("a Graphviz engine offers each end and each stroke of a DOT source"):
    val c = arrow(labeled)
    assertEquals(offeredWithDefault(ArrowHead, c), ArrowType.values.toList.map(_.toString))
    assertEquals(offeredWithDefault(ArrowTail, c), ArrowType.values.toList.map(_.toString))
    assertEquals(offeredWithDefault(EdgeStyle, c), EdgeStyle.valuesWithLabel.map(_._2.toString).toList)

  test("the options of the ends read the direction, also with Mermaid"):
    val back = arrow("digraph G { a -> b [dir=back] }", drawer(Drawer.Mermaid))
    assertEquals(offeredWithDefault(ArrowHead, back), Nil)
    assertEquals(offeredWithDefault(ArrowTail, back), List("none", "normal", "dot", "tee"))
    val forward = arrow("digraph G { a -> b [dir=forward] }")
    assertEquals(offeredWithDefault(ArrowTail, forward), Nil)

  test("the 3D view draws only the label of an arrow"):
    val c = arrow(labeled, drawer(Drawer.ThreeD))
    assertApplies(Label, c)
    assertInactive(Color, c, Fix.Leave3D)

  test("a selection of an arrow with a label and an arrow with none shows the font, with a note"):
    val g     = graph("digraph G { a -> b [label=\"L\"]; b -> c }")
    val ids   = g.arrows.keys.toList
    val cs    = ids.flatMap(id => Contexts.element(port, Language.Dot, g, id))
    val s     = Settings.effect(Kind.Arrow, FontName, cs)
    assertEquals(s.effect, Effect.Applies)
    assertEquals(s.note, Some("No effect on 1 of 2."))

  test("Mermaid draws only the label of an arrow: an external label alone gives no text to the font"):
    val c = arrow("digraph G { a -> b [xlabel=\"X\"] }", drawer(Drawer.Mermaid))
    List(FontColor, FontName, FontSize).foreach(attr => assertNoEffect(attr, c))
