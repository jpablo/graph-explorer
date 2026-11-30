package org.jpablo.graphexplorer.viewer.settings

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.Graphviz
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{SimpleGraph, toViewerGraph}
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{Label, NodeSep}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import upickle.default.read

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

  test("the Diagram rules agree with the drawings of the dot port, with and without loops and parallel arrows"):
    val port = Drawing(Drawer.GraphvizPort, Mode.Auto)
    val mismatches =
      for
        st <- Structure.all
        s  <- Settings.diagram if s.probe.values.nonEmpty
        m  <- checkDiagram(s, port, (b: Seq[(String, String)]) => Probe.diagramText(s.probe.base ++ b, Probe.arrowsOf(st)))
      yield m
    assert(mismatches.isEmpty, mismatches.mkString("\n", "\n", ""))

  test("the node gap rule agrees with the drawings of the dot port, for each routing and Merge parallel"):
    val port = Drawing(Drawer.GraphvizPort, Mode.Auto)
    val nodeSep = Settings.diagram.find(_.id.value == NodeSep.attrId.value).get
    val mismatches =
      for
        st    <- Structure.all
        attrs <- routingCases
        m     <- checkDiagram(nodeSep, port, (b: Seq[(String, String)]) => Probe.diagramText(attrs ++ b, Probe.arrowsOf(st)))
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
    Context(Kind.Diagram, Language.Dot, d.mode, d.drawer, values = if title.isEmpty then Map.empty else Map(Label.attrId -> title))

  /** The graph attributes of the routing cases of the node gap: each routing that changes the rule, and Merge
    * parallel.
    */
  val routingCases: List[List[(String, String)]] =
    List("spline", "polyline", "line", "curved", "ortho", "none").map(v => List("splines" -> v)) ++
      List(List("concentrate" -> "true"), List("splines" -> "spline", "overlap" -> "false"))

  /** The graph of a DOT text, as the app reads it. */
  def graphOf(dot: String): ViewerGraph =
    val json = Graphviz.structureJson(dot).fold(e => sys.error(s"could not read $dot: $e"), identity)
    toViewerGraph(read[SimpleGraph](json))

  /** A mismatch of the Diagram setting `s` in the drawing `d`. The context comes from the graph of the base text, as
    * the app makes it (`Contexts.diagram`).
    */
  def checkDiagram(s: Setting, d: Drawing, text: Seq[(String, String)] => String): Option[String] =
    val c = Contexts.diagram(d, Language.Dot, graphOf(text(Nil)))
    check(s, c, Some(text))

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
