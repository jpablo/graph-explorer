package org.jpablo.graphexplorer.viewer.settings

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.Graphviz
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Label

/** The oracle of the rules for the dot port (ADR 0005, "Verification").
  *
  * For each setting and each representative context of the dot port, the test draws the element two times: with the
  * base attributes of the probe, and with each probe value. The drawings differ if and only if the rule says
  * `Applies`. The viz-js engines and the Manual mode have the same test in the browser (`SettingsBrowserOracleSpec`,
  * viewer).
  *
  * Law 3 keeps the matrix small: the dot port, one shape of each family and each shape that a rule names, and a
  * context with no text when the rule reads the text.
  */
class SettingsOracleSpec extends FunSuite:
  import SettingsOracle.*

  test("each setting of the registry has a probe, except the Engine row"):
    val missing = Settings.all.filter(s => s.probe.values.isEmpty).map(_.name)
    assertEquals(missing, List("diagram layout"))

  test("the Diagram rules agree with the drawings of the dot port"):
    val port = Drawing(Drawer.GraphvizPort, Mode.Auto)
    val mismatches =
      for
        s     <- Settings.diagram if s.probe.values.nonEmpty
        title <- if s.rule.valueIds.contains(Label.attrId) then List("Title", "") else List("Title")
        m     <- check(s, diagramContext(port, title), withTitle(s.probe.base, title).map(diagram => (b: Seq[(String, String)]) => Probe.diagramText(diagram ++ b)))
      yield m
    assert(mismatches.isEmpty, mismatches.mkString("\n", "\n", ""))

  test("the node rules agree with the drawings of the dot port, for each shape family"):
    val mismatches =
      for
        s     <- Settings.node if s.probe.values.nonEmpty
        shape <- SettingsTable.nodeShapes
        text  <- if s.rule.valueIds.contains(Label.attrId) then List("Node label", "") else List("Node label")
        m     <- check(s, SettingsTable.nodeContext(shape, text = text), Some((b: Seq[(String, String)]) => Probe.nodeText(shape.toString, text, s.probe.base ++ b)))
      yield m
    val unknown = mismatches.filterNot(m => portDefects.exists(m.startsWith))
    assert(unknown.isEmpty, unknown.mkString("\n", "\n", ""))
    // A fix of the port makes a known defect go away. Then remove it from the list.
    val fixed = portDefects.filterNot(d => mismatches.exists(_.startsWith(d)))
    assert(fixed.isEmpty, s"the port draws these cases as Graphviz now; remove them from portDefects: $fixed")

object SettingsOracle:

  /** The cases where the port draws differently from Graphviz (viz-js 3.14, Graphviz 13.0.1). The rules hold the facts
    * of Graphviz, so the port disagrees with them here. Each one is a defect of the port.
    *
    *   - Graphviz draws a point with no line style. The port writes `stroke-dasharray` for `style=dashed`.
    *
    * Another defect does not show here, because the rule leaves the case out: the port fails ("Infinite or NaN") on a
    * `cylinder` with `style=diagonals`, and Graphviz draws NaN points for it.
    */
  val portDefects: List[String] = List(
    "node borderstyle in dot auto dot shape=point "
  )

  def diagramContext(d: Drawing, title: String): Context =
    Context(Kind.Diagram, Language.Dot, d.mode, d.drawer, None, if title.isEmpty then Map.empty else Map(Label.attrId -> title))

  /** The base attributes of a Diagram probe, with the title `title` or with no title. */
  def withTitle(base: List[(String, String)], title: String): Option[List[(String, String)]] =
    Some(if title.isEmpty then base.filterNot(_._1 == "label") else base)

  /** The SVG of `dot` from the dot port, with no comments and no ids. None when the port fails. */
  def render(dot: String): Option[String] =
    val r = Graphviz.renderFormats(dot, Seq("svg"))
    Option.when(r.status == "success")(r.output("svg")).map(normalize)

  def normalize(svg: String): String =
    svg.replaceAll("(?s)<!--.*?-->", "").replaceAll("""\sid="[^"]*"""", "").trim

  /** A mismatch between the rule of `s` in `c` and the drawings, or None when they agree.
    *
    * @param text the DOT text for the extra attributes (empty for the base drawing)
    */
  def check(s: Setting, c: Context, text: Option[Seq[(String, String)] => String]): Option[String] =
    text.flatMap: t =>
      val base     = render(t(Nil))
      val probes   = s.probe.values.map(v => v -> render(t(v)))
      val differs  = probes.exists((_, svg) => svg.isDefined && svg != base)
      val failed   = base.isEmpty || probes.exists(_._2.isEmpty)
      val applies  = s.rule.effect(c).applies
      Option.when(applies != differs):
        val what = if applies then "the rule says Applies, and no probe changes the drawing"
                   else "the rule says Inactive, and a probe changes the drawing"
        s"${s.name} in ${SettingsTable.describe(c)}: $what${if failed then " (a render failed)" else ""}"
