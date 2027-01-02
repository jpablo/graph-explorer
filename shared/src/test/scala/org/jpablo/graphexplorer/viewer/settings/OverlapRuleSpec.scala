package org.jpablo.graphexplorer.viewer.settings

import munit.FunSuite
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{Layout, Overlap}
import org.jpablo.graphexplorer.viewer.models.AttributeId

/** When Overlap (`overlap`) has an effect, and the values that the row offers (ADR 0005).
  *
  * The engines neato, fdp, sfdp, twopi and circo read `overlap` (viz-js 3.14, Graphviz 13). The Hierarchical engine,
  * osage and patchwork do not. The Manual mode sets `overlap=true` itself (`FreeLayoutAttributes.replaced`), so the
  * row has no effect there, and the fix is Arrange.
  *
  * The values come from test renders with viz-js 3.14 in each engine that reads `overlap` (see
  * `SettingsBrowserOracleSpec`). No value makes a render fail, but some values do nothing new:
  *   - `prism` and `prism0`: viz-js has no triangulation library. Graphviz writes "Overlap value "prism" unsupported -
  *     ignored" and draws as `false`.
  *   - `voronoi` is the same as `false`.
  *   - `ipsep` has an effect only in neato with `mode=ipsep`, and `compress` only with `size`. Else they draw as
  *     `true`.
  */
class OverlapRuleSpec extends FunSuite:
  import Drawer.*

  private val label = AttributeId("label")

  private def diagram(drawer: Drawer, mode: Mode = Mode.Auto, language: Language = Language.Dot) =
    Context(Kind.Diagram, language, mode, drawer, values = Map(label -> "Title"))

  private def effect(c: Context): Effect = Settings.effect(Kind.Diagram, Overlap, List(c)).effect

  private val readers = List(Layout.neato, Layout.fdp, Layout.sfdp, Layout.twopi, Layout.circo)

  /** The values that render with no message in each engine that reads `overlap`, and that change the drawing of a
    * graph with overlaps, one value for each drawing (viz-js 3.14). `SettingsBrowserOracleSpec` checks this list.
    */
  private val working =
    List("true", "false", "scale", "scalexy", "vpsc", "ortho", "orthoxy", "orthoyx", "portho", "porthoxy", "porthoyx")

  test("Overlap is a row of the Diagram panel in the registry, with a probe"):
    val s = Settings.diagram.find(_.id.value == "overlap")
    assert(s.isDefined, "no Diagram setting overlap")
    assert(s.exists(_.probe.values.nonEmpty), "the Overlap setting has no probe")

  test("the row applies with the engines that read overlap"):
    readers.foreach: e =>
      assertEquals(effect(diagram(GraphvizViz(e))), Effect.Applies, s"overlap with $e")

  test("the row has no effect with the Hierarchical engine, osage and patchwork"):
    val inside = readers.map(GraphvizViz(_))
    List(GraphvizPort, GraphvizViz(Layout.osage), GraphvizViz(Layout.patchwork)).foreach: d =>
      effect(diagram(d)) match
        case Effect.Inactive(_, fix) => assertEquals(fix, Fix.ChangeEngine(inside), s"overlap with $d")
        case Effect.Applies          => fail(s"overlap applies with $d")

  test("the row has no effect in the Manual mode, and the fix is Arrange"):
    effect(diagram(GraphvizViz(Layout.neato), Mode.Manual)) match
      case Effect.Inactive(_, fix) => assertEquals(fix, Fix.Arrange, "overlap in the Manual mode")
      case Effect.Applies          => fail("overlap applies in the Manual mode")
    // A Mermaid flowchart does not keep the value, so the reason is the language (ADR 0005, the Diagram panel follows
    // the drawer).
    effect(diagram(GraphvizViz(Layout.neato), Mode.Manual, Language.MermaidFlowchart)) match
      case Effect.Inactive(_, fix) => assertEquals(fix, Fix.RemoveValue, "overlap in the Manual mode of a flowchart")
      case Effect.Applies          => fail("overlap applies in the Manual mode of a flowchart")

  test("the row has no effect with Mermaid and in the 3D view"):
    List(diagram(Mermaid), diagram(Mermaid, language = Language.MermaidFlowchart), diagram(ThreeD)).foreach: c =>
      assert(!effect(c).applies, s"overlap applies in $c")
    effect(diagram(ThreeD)) match
      case Effect.Inactive(_, fix) => assertEquals(fix, Fix.Leave3D)
      case Effect.Applies          => fail("overlap applies in the 3D view")

  test("a render-only diagram hides the row"):
    assert(effect(diagram(Mermaid, language = Language.RenderOnly)).structural)

  test("the row offers exactly the values that work in each engine that reads overlap, and true is the default"):
    assertEquals(Overlap.valuesWithLabel.map(_._2.toString).toList, working)
    assertEquals(Overlap.values.map(_.toString).toList, working)
    assertEquals(Overlap.default.toString, "true")
    List("compress", "prism", "prism0", "ipsep", "voronoi").foreach: v =>
      assert(Overlap.fromString(v).isEmpty, s"the row offers $v")

  test("the row reads each spelling of a value: Graphviz ignores the case, and it also reads a boolean"):
    // viz-js 3.14, in neato: each spelling gives the drawing of its value.
    working.foreach: v =>
      assertEquals(Overlap.fromString(v).map(_.toString), Some(v))
      assertEquals(Overlap.fromString(v.toUpperCase).map(_.toString), Some(v))
    List("yes", "Yes", "1").foreach(v => assertEquals(Overlap.fromString(v), Some(Overlap.`true`), v))
    List("no", "0").foreach(v => assertEquals(Overlap.fromString(v), Some(Overlap.`false`), v))
    List("", "foo").foreach(v => assertEquals(Overlap.fromString(v), None, v))

  test("each value has a label that a person understands, and no value label says default"):
    // The default is not the same in each engine (see the next test), so the label of a value does not say it.
    val labels = Overlap.valuesWithLabel.map(_._1).toList
    assertEquals(labels.distinct.size, labels.size, s"two values have one label: $labels")
    labels.zip(working).foreach: (l, v) =>
      assert(l != v, s"the label of $v is the Graphviz value")
      assert(!l.toLowerCase.contains("default"), s"the label of $v is '$l'")

  test("with no value, fdp removes the overlaps with its own step, and the other engines allow the overlaps"):
    // viz-js 3.14, a graph with overlaps (`sep=+40`): with no value, neato, sfdp, twopi and circo draw as
    // `overlap=true`. fdp draws as none of the values. `SettingsBrowserOracleSpec` checks this.
    readers.filter(_ != Layout.fdp).foreach: e =>
      assertEquals(Overlap.drawnDefault(GraphvizViz(e)), Some(Overlap.`true`), s"no value in $e")
      assertEquals(Overlap.noValueLabel(GraphvizViz(e)), "Default (allow overlaps)", s"no value in $e")
    assertEquals(Overlap.drawnDefault(GraphvizViz(Layout.fdp)), None)
    assertEquals(Overlap.noValueLabel(GraphvizViz(Layout.fdp)), "Default (fdp removes)")

  test("each label of the row is short enough to show in full in the select of the Diagram panel"):
    // The select of the panel has about 130 px for its text, at 11 px (measured on 2026-11-30 in the browser). A label
    // of 24 characters is about 120 px. Before, the label "Default: fdp removes the overlaps with its own step" was cut.
    val noValue = readers.map(e => Overlap.noValueLabel(GraphvizViz(e)))
    val labels  = Overlap.valuesWithLabel.map(_._1).toList ++ noValue
    val long    = labels.filter(_.length > 24)
    assert(long.isEmpty, s"these labels are longer than 24 characters: $long")

end OverlapRuleSpec
