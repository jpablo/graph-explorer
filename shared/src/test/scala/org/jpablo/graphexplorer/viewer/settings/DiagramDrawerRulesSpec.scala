package org.jpablo.graphexplorer.viewer.settings

import munit.FunSuite
import org.jpablo.graphexplorer.viewer.backends.mermaid.{MermaidBackground, MermaidFontFamily, MermaidFontSize, MermaidTheme}
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{GraphType, Label, Layout}
import org.jpablo.graphexplorer.viewer.models.AttributeId

/** The Diagram panel follows the drawer, not the source language (ADR 0005, "What the UI does").
  *
  * A row applies when the drawer draws it and the source language keeps it:
  *   - Mermaid draws only what the printer of a flowchart writes: the title, the direction, and the theme, the font,
  *     the font size and the background of the init directive. A DOT source keeps these values as graph attributes.
  *   - Graphviz ignores the values of the init directive.
  *   - A Mermaid flowchart keeps only what its printer writes. Thus a flowchart that Graphviz draws (the Graphviz
  *     renderer, or the Manual mode) shows the title, and the direction while the Hierarchical engine draws it.
  *   - The Engine row offers the engines of Graphviz only when the source keeps an engine and Graphviz draws it.
  */
class DiagramDrawerRulesSpec extends FunSuite:
  import Drawer.*

  private val label = Label.attrId

  private def ctx(language: Language, drawer: Drawer, mode: Mode = Mode.Auto) =
    Context(Kind.Diagram, language, mode, drawer, values = Map(label -> "Title"))

  private val neato = GraphvizViz(Layout.neato)

  private val dotPort      = ctx(Language.Dot, GraphvizPort)
  private val dotManual    = ctx(Language.Dot, neato, Mode.Manual)
  private val dotMermaid   = ctx(Language.Dot, Mermaid)
  private val dot3D        = ctx(Language.Dot, ThreeD)
  private val flowMermaid  = ctx(Language.MermaidFlowchart, Mermaid)
  private val flowPort     = ctx(Language.MermaidFlowchart, GraphvizPort)
  private val flowManual   = ctx(Language.MermaidFlowchart, neato, Mode.Manual)
  private val flow3D       = ctx(Language.MermaidFlowchart, ThreeD)
  private val renderOnly   = ctx(Language.RenderOnly, Mermaid)

  private val mermaidRows = List(MermaidTheme, MermaidFontFamily, MermaidFontSize, MermaidBackground).map(_.attrId.value)

  /** The rows of the Diagram panel that apply in `c`, by attribute name. */
  private def applying(c: Context): Set[String] =
    Settings.diagram.filter(_.rule.effect(c).applies).map(_.id.value).toSet

  private def effect(id: AttributeId, c: Context): Effect =
    Settings.diagram.find(_.id.value == id.value).getOrElse(fail(s"no Diagram setting $id")).rule.effect(c)

  test("the Mermaid rows and the Arrowheads row are rows of the Diagram panel in the registry"):
    val ids = Settings.diagram.map(_.id.value)
    (mermaidRows :+ GraphType.attrId.value).foreach(id => assert(ids.contains(id), s"no Diagram setting $id"))
    mermaidRows.foreach: id =>
      assert(Settings.diagram.exists(s => s.id.value == id && s.probe.values.nonEmpty), s"the setting $id has no probe")

  test("a Mermaid flowchart that Mermaid draws shows the title, the direction and the Mermaid rows"):
    assertEquals(applying(flowMermaid), Set("label", "rankdir") ++ mermaidRows)

  test("a Mermaid flowchart that the Hierarchical engine draws (the Graphviz renderer) shows the title and the direction"):
    assertEquals(applying(flowPort), Set("label", "rankdir"))

  test("a Mermaid flowchart in the Manual mode shows the title only"):
    assertEquals(applying(flowManual), Set("label"))

  test("a DOT source that Mermaid draws shows the title, the direction and the Mermaid rows"):
    assertEquals(applying(dotMermaid), Set("label", "rankdir") ++ mermaidRows)

  test("a DOT source that Graphviz draws keeps its Graphviz rows, and hides the Mermaid rows"):
    assertEquals(applying(dotPort), Set("label", "labelloc", "labeljust", "layout", "rankdir", "ranksep", "nodesep", "pad", "splines", "crossings", "bgcolor", "graphtype"))
    assertEquals(applying(dotManual), Set("label", "labelloc", "labeljust", "pad", "crossings", "bgcolor", "graphtype"))

  test("the 3D view shows the title only, in each language"):
    assertEquals(applying(dot3D), Set("label"))
    assertEquals(applying(flow3D), Set("label"))

  test("a render-only diagram hides each row of the Diagram panel, as a structural reason"):
    Settings.diagram.foreach: s =>
      val e = s.rule.effect(renderOnly)
      assert(e.structural, s"${s.name} in a render-only diagram: $e")

  test("Graphviz does not read the Mermaid rows: the reason names the drawer, and the fix is a change to Mermaid"):
    List(dotPort, flowPort, dotManual, flowManual, ctx(Language.Dot, GraphvizViz(Layout.circo))).foreach: c =>
      mermaidRows.foreach: id =>
        effect(AttributeId(id), c) match
          case Effect.Inactive(reason, Fix.ChangeEngine(List(Mermaid))) =>
            assert(reason.text.contains("does not read the Mermaid"), s"$id in $c: $reason")
          case other => fail(s"$id in $c: $other")
    mermaidRows.foreach: id =>
      assertEquals(effect(AttributeId(id), dot3D).why.isDefined, true)
      assert(effect(AttributeId(id), dot3D) match { case Effect.Inactive(_, Fix.Leave3D) => true; case _ => false })

  test("a Mermaid flowchart does not keep a Graphviz row: the reason names the language, before the drawer"):
    val kept = Set("label", "rankdir") ++ mermaidRows
    List(flowPort, flowManual, flowMermaid).foreach: c =>
      Settings.diagram.filterNot(s => kept.contains(s.id.value)).foreach: s =>
        s.rule.effect(c) match
          case Effect.Inactive(reason, Fix.RemoveValue) =>
            assertEquals(reason.text, "A Mermaid flowchart does not keep this setting.", s"${s.name} in $c")
          case other => fail(s"${s.name} in $c: $other")

  test("the Manual mode suspends the direction of a Mermaid flowchart (Arrange), as for a DOT source"):
    assert(effect(AttributeId("rankdir"), flowManual) match { case Effect.Inactive(_, Fix.Arrange) => true; case _ => false })

  test("the Engine row offers the engines of Graphviz only for a DOT source that Graphviz draws"):
    assert(EngineRow.offersEngines(List(dotPort)), "a DOT source with the Hierarchical engine")
    assert(EngineRow.offersEngines(List(ctx(Language.Dot, GraphvizViz(Layout.circo)))), "a DOT source with circo")
    // A pick of an engine leaves the Manual mode (Arrange), so the engines stay in the row.
    assert(EngineRow.offersEngines(List(dotManual)), "a DOT source in the Manual mode")
    List(dotMermaid, dot3D, flowMermaid, flowPort, flowManual, flow3D, renderOnly).foreach: c =>
      assert(!EngineRow.offersEngines(List(c)), s"the engines in $c")

  test("the Engine row hides only for a render-only diagram"):
    List(dotPort, dotManual, dotMermaid, dot3D, flowMermaid, flowPort, flowManual, flow3D).foreach: c =>
      assert(EngineRow.shows(List(c)), s"the Engine row in $c")
    assert(!EngineRow.shows(List(renderOnly)), "the Engine row of a render-only diagram")
