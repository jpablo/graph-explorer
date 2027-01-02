package org.jpablo.graphexplorer.viewer.settings

import munit.FunSuite
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.*
import org.jpablo.graphexplorer.viewer.models.{AttributeId, Attributes}

/** The registry of the settings (ADR 0005): examples of the rules of the Diagram panel and of the nodes. The golden
  * file (`SettingsGoldenSpec`, JVM) holds the whole table.
  */
class SettingsSpec extends FunSuite:
  import Drawer.*

  private val label = AttributeId("label")

  private def diagram(drawer: Drawer, mode: Mode = Mode.Auto, title: String = "Title") =
    Context(Kind.Diagram, Language.Dot, mode, drawer, values = Map(label -> title))

  private val manual = diagram(GraphvizViz(Layout.neato), Mode.Manual)

  private def node(shape: Shape, drawer: Drawer = GraphvizPort, text: String = "Node label") =
    Context(Kind.Node, Language.Dot, Mode.Auto, drawer, shape = Some(shape), values = Map(label -> text))

  private def effect(kind: Kind, attr: DotAttribute[?], c: Context): Effect =
    Settings.effect(kind, attr, List(c)).effect

  private def assertInactive(kind: Kind, attr: DotAttribute[?], c: Context, fix: Fix)(using munit.Location): Unit =
    effect(kind, attr, c) match
      case Effect.Inactive(_, f) => assertEquals(f, fix, s"${attr.attrId} in $c")
      case Effect.Applies        => fail(s"${attr.attrId} applies in $c")

  private def assertApplies(kind: Kind, attr: DotAttribute[?], c: Context)(using munit.Location): Unit =
    assertEquals(effect(kind, attr, c), Effect.Applies, s"${attr.attrId} in $c")

  test("each row of the Diagram panel is in the registry"):
    val ids = Settings.diagram.map(_.id.value).toSet
    List("label", "labelloc", "labeljust", "layout", "rankdir", "ranksep", "nodesep", "overlap", "pad", "splines", "concentrate", "fan",
      "crossings", "gapwidth", "gapopacity", "gapgroups", "bgcolor")
      .foreach(id => assert(ids.contains(id), s"no Diagram setting $id"))

  test("each row of the node toolbar is in the registry, and the options of the Corner row"):
    val names = Settings.node.map(_.name).toSet
    List(
      "label", "shape", "cornerstyle", "cornerstyle=rounded", "cornerstyle=diagonals", "fillcolor", "color", "borderstyle",
      "penwidth", "labelloc", "fontcolor", "fontname", "fontsize", "invisiblestyle", "xlabel", "sides", "regular",
      "orientation", "peripheries", "fixedsize", "width", "height", "URL"
    ).foreach(n => assert(names.contains(s"node $n"), s"no node setting $n"))

  test("the names of the settings are unique"):
    assertEquals(Settings.all.map(_.name).distinct.size, Settings.all.size)

  test("the Manual mode suspends Direction, Rank gap and Routing, and the fix is Arrange"):
    assertInactive(Kind.Diagram, Rankdir, manual, Fix.Arrange)
    assertInactive(Kind.Diagram, RankSep, manual, Fix.Arrange)
    assertInactive(Kind.Diagram, Splines, manual, Fix.Arrange)

  test("the Manual mode keeps Background, Margin and the title"):
    List(BgColor, Pad, Label, LabelJust, RootGraphLabelLoc).foreach(a => assertApplies(Kind.Diagram, a, manual))

  test("the Manual mode keeps Node gap for a loop, and not for parallel arrows, because it routes with splines=true"):
    val values = Contexts.diagramValues(Mode.Manual, Map(label -> "Title"))
    val loop   = manual.copy(structure = Structure(loops = true, parallelArrows = false), values = values)
    assertApplies(Kind.Diagram, NodeSep, loop)
    assertInactive(Kind.Diagram, NodeSep, loop.copy(structure = Structure(loops = false, parallelArrows = true)), Fix.RemoveValue)
    assertInactive(Kind.Diagram, NodeSep, manual, Fix.RemoveValue)

  test("Direction applies only with the Hierarchical engine and Mermaid"):
    assertApplies(Kind.Diagram, Rankdir, diagram(GraphvizPort))
    assertApplies(Kind.Diagram, Rankdir, diagram(Drawer.Mermaid))
    assertInactive(Kind.Diagram, Rankdir, diagram(GraphvizViz(Layout.circo)), Fix.ChangeEngine(List(GraphvizPort)))

  test("Rank gap applies with the Hierarchical and the Radial engines"):
    assertApplies(Kind.Diagram, RankSep, diagram(GraphvizPort))
    assertApplies(Kind.Diagram, RankSep, diagram(GraphvizViz(Layout.twopi)))
    assertInactive(Kind.Diagram, RankSep, diagram(GraphvizViz(Layout.fdp)), Fix.ChangeEngine(List(GraphvizPort, GraphvizViz(Layout.twopi))))

  test("Crossings applies with each engine of Graphviz that draws arrows, and in the Manual mode"):
    List(GraphvizPort, GraphvizViz(Layout.neato), GraphvizViz(Layout.fdp), GraphvizViz(Layout.osage)).foreach: d =>
      assertApplies(Kind.Diagram, Crossings, diagram(d))
    assertApplies(Kind.Diagram, Crossings, manual)
    val noArrows = diagram(GraphvizPort).copy(values = Map(Splines.attrId -> "none"))
    assertInactive(Kind.Diagram, Crossings, noArrows, Fix.RemoveValue)
    List(GraphvizViz(Layout.patchwork), Drawer.Mermaid).foreach: d =>
      effect(Kind.Diagram, Crossings, diagram(d)) match
        case Effect.Inactive(_, Fix.ChangeEngine(ds)) => assert(ds.contains(GraphvizPort) && !ds.contains(Drawer.Mermaid), s"$d: $ds")
        case other                                    => fail(s"Crossings with $d: $other")
    assertInactive(Kind.Diagram, Crossings, diagram(ThreeD), Fix.Leave3D)

  test("the value of Crossings: no value and an unknown value draw the plain crossings"):
    def of(value: String*) = Crossings.of(Attributes.of(value.map("crossings" -> _)*))
    assertEquals(of(), Crossings.none)
    assertEquals(of("gap"), Crossings.gap)
    assertEquals(of("none"), Crossings.none)
    assertEquals(of("bridge-of-sighs"), Crossings.none)

  private def gapOptions = List[DotAttribute[?]](GapWidth, GapOpacity, GapGroups)

  test("the options of the gaps apply when the crossings have gaps, and where the Crossings row applies"):
    def withGap(c: Context) = c.copy(values = c.values + (Crossings.attrId -> "gap"))
    for a <- gapOptions do
      List(diagram(GraphvizPort), diagram(GraphvizViz(Layout.fdp)), manual).foreach: c =>
        assertApplies(Kind.Diagram, a, withGap(c))
        assertInactive(Kind.Diagram, a, c, Fix.RemoveValue)
      assertInactive(Kind.Diagram, a, withGap(diagram(ThreeD)), Fix.Leave3D)
      effect(Kind.Diagram, a, withGap(diagram(GraphvizViz(Layout.patchwork)))) match
        case Effect.Inactive(_, Fix.ChangeEngine(_)) => ()
        case other                                   => fail(s"${a.attrId} with patchwork: $other")

  test("the look of the gaps: the defaults, the limits, and a text that is not a value"):
    def of(values: (String, String)*) = GapLook.of(Attributes.of(values*))
    val default = GapLook(width = 3, opacity = 0, groups = false)
    assertEquals(of(), default)
    assertEquals(of("gapwidth" -> "5.5", "gapopacity" -> "0.3", "gapgroups" -> "true"), GapLook(5.5, 0.3, true))
    assertEquals(of("gapwidth" -> "0", "gapopacity" -> "-1"), default.copy(width = 1))
    assertEquals(of("gapwidth" -> "1000", "gapopacity" -> "7"), default.copy(width = 10, opacity = 1))
    assertEquals(of("gapwidth" -> "wide", "gapopacity" -> "NaN", "gapgroups" -> "no"), default)

  test("Fan applies with the Hierarchical engine, a spline routing, and two arrows with a common end"):
    val shared = diagram(GraphvizPort).copy(structure = Structure(loops = false, parallelArrows = false, sharedEnds = true))
    def routed(splines: String) = shared.copy(values = Map(Splines.attrId -> splines))
    assertApplies(Kind.Diagram, Fan, shared)
    List("true", "spline", "compound").foreach(s => assertApplies(Kind.Diagram, Fan, routed(s)))
    List("ortho", "line", "polyline", "curved", "none").foreach(s => assertInactive(Kind.Diagram, Fan, routed(s), Fix.RemoveValue))
    assertInactive(Kind.Diagram, Fan, diagram(GraphvizPort), Fix.RemoveValue)
    assertInactive(Kind.Diagram, Fan, shared.copy(drawer = GraphvizViz(Layout.fdp)), Fix.ChangeEngine(List(GraphvizPort)))
    assertInactive(Kind.Diagram, Fan, manual, Fix.Arrange)

  test("the value of Fan: only true with the dot engine and a spline routing gives the fans"):
    def of(values: (String, String)*) = Fan.of(Attributes.of(values*))
    assert(!of(), "no value")
    assert(of("fan" -> "true") && of("fan" -> "true", "layout" -> "dot", "splines" -> "true"), "true")
    List("fan" -> "false", "fan" -> "wide").foreach(v => assert(!of(v), s"$v"))
    List("layout" -> "fdp", "splines" -> "ortho", "splines" -> "false").foreach(v => assert(!of("fan" -> "true", v), s"$v"))

  test("the position and the alignment of the title need a title"):
    assertInactive(Kind.Diagram, LabelJust, diagram(GraphvizPort, title = ""), Fix.RemoveValue)
    assertInactive(Kind.Diagram, RootGraphLabelLoc, diagram(GraphvizPort, title = ""), Fix.RemoveValue)

  test("the 3D view suspends the settings, and the fix is Leave3D"):
    assertInactive(Kind.Diagram, BgColor, diagram(ThreeD), Fix.Leave3D)
    assertInactive(Kind.Node, FillColor, node(Shape.box, ThreeD), Fix.Leave3D)
    assertApplies(Kind.Node, Label, node(Shape.box, ThreeD))

  test("a render-only diagram hides the rows"):
    val c = Context(Kind.Diagram, Language.RenderOnly, Mode.Auto, Drawer.Mermaid)
    assert(effect(Kind.Diagram, Rankdir, c).structural)

  test("an ellipse does not read Sides and Orientation"):
    assertInactive(Kind.Node, Sides, node(Shape.ellipse), Fix.RemoveValue)
    assertInactive(Kind.Node, Orientation, node(Shape.ellipse), Fix.RemoveValue)

  test("only a polygon reads Sides"):
    assertApplies(Kind.Node, Sides, node(Shape.polygon))
    assertInactive(Kind.Node, Sides, node(Shape.hexagon), Fix.RemoveValue)

  test("a plain shape draws no border"):
    List(Color, PenWidth, BorderStyle).foreach(a => assertInactive(Kind.Node, a, node(Shape.plaintext), Fix.RemoveValue))
    List(Color, PenWidth, BorderStyle).foreach(a => assertApplies(Kind.Node, a, node(Shape.box)))

  test("the font needs text"):
    assertInactive(Kind.Node, FontName, node(Shape.box, text = ""), Fix.RemoveValue)
    assertApplies(Kind.Node, FontName, node(Shape.box))

  test("the Corner row applies when one of its options applies"):
    assertApplies(Kind.Node, CornerStyle, node(Shape.ellipse)) // diagonals
    assertInactive(Kind.Node, CornerStyle, node(Shape.plaintext), Fix.RemoveValue)

  test("Mermaid does not draw the Graphviz geometry of a node"):
    assertInactive(Kind.Node, Orientation, node(Shape.box, Drawer.Mermaid), Fix.ChangeEngine(Drawer.all.filter(d => d != Drawer.Mermaid && d != ThreeD)))
    assertApplies(Kind.Node, FillColor, node(Shape.box, Drawer.Mermaid))

  test("Mermaid draws the Corner only as the rounded corners of a box, and never the diagonals"):
    // Real Mermaid 11.12 (`SettingsBrowserOracleSpec`, the node rules with Mermaid): the printer writes `( )` for a
    // rounded box (`MermaidShapes.formOf`), and nothing for the diagonals or for the corners of another shape.
    def option(o: String, c: Context): Effect =
      Settings.optionsOf(Kind.Node, CornerStyle).find(_.option.contains(o)).get.rule.effect(c)
    for language <- List(Language.Dot, Language.MermaidFlowchart) do
      def mermaid(shape: Shape) = node(shape, Drawer.Mermaid).copy(language = language)
      assertApplies(Kind.Node, CornerStyle, mermaid(Shape.box))
      assertEquals(option("rounded", mermaid(Shape.box)), Effect.Applies, s"rounded on a box, $language")
      for shape <- List(Shape.box, Shape.ellipse, Shape.diamond) do
        assert(!option("diagonals", mermaid(shape)).applies, s"diagonals on a $shape, $language")
      for shape <- List(Shape.ellipse, Shape.diamond, Shape.hexagon) do
        assert(!option("rounded", mermaid(shape)).applies, s"rounded on a $shape, $language")
        effect(Kind.Node, CornerStyle, mermaid(shape)) match
          case Effect.Inactive(reason, _) => assert(reason.text.contains("Mermaid"), s"$shape, $language: ${reason.text}")
          case Effect.Applies             => fail(s"the Corner row applies on a $shape with Mermaid, $language")
    // Graphviz keeps its own facts: the diagonals on an ellipse, the rounded corners on a diamond.
    assertEquals(option("diagonals", node(Shape.ellipse)), Effect.Applies)
    assertEquals(option("rounded", node(Shape.diamond)), Effect.Applies)

  test("a selection applies when one element applies, with a note"):
    val s = Settings.effect(Kind.Node, Orientation, List(node(Shape.box), node(Shape.ellipse)))
    assertEquals(s.effect, Effect.Applies)
    assertEquals(s.note, Some("No effect on 1 of 2."))

  test("a selection of a box and a hexagon: Orientation applies to both"):
    val s = Settings.effect(Kind.Node, Orientation, List(node(Shape.box), node(Shape.hexagon)))
    assertEquals(s, SelectionEffect(Effect.Applies, 0, 2))

  test("an attribute with no entry in the registry gets the facts of its kind: patchwork draws no arrows"):
    val arrow = Context(Kind.Arrow, Language.Dot, Mode.Auto, GraphvizViz(Layout.patchwork))
    assert(!Settings.all.exists(_.id.value == SameHead.attrId.value), "samehead is in the registry")
    assert(!Settings.effect(Kind.Arrow, SameHead, List(arrow)).effect.applies)
    assert(Settings.effect(Kind.Arrow, SameHead, List(arrow.copy(drawer = GraphvizPort))).effect.applies)

  test("the reasons name the drawer and the setting"):
    assertEquals(
      effect(Kind.Diagram, RankSep, diagram(GraphvizViz(Layout.fdp))).why.map(_.text),
      Some("The Force-directed placement engine does not read the rank gap.")
    )
    assertEquals(
      effect(Kind.Diagram, Rankdir, manual).why.map(_.text),
      Some("The Manual mode places the nodes.")
    )
