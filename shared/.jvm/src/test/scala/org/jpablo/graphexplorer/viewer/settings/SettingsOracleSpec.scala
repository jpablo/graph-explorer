package org.jpablo.graphexplorer.viewer.settings

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.Graphviz
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{SimpleGraph, toViewerGraph}
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{Concentrate, Label, NodeSep, Overlap, Shape}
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

  // A test renders 2,000 generated graphs with the dot port. Here it takes about 5 s, but a GitHub runner can be 4 to 7
  // times slower next to the other modules, and the default limit of munit is 30 s. The limit is for a test that
  // hangs, not for a slow runner.
  override val munitTimeout = scala.concurrent.duration.Duration(120, "s")
  import SettingsOracle.*

  test("each setting of the registry has a probe, except the Engine row"):
    val missing = Settings.all.filter(s => s.probe.values.isEmpty).map(_.name)
    assertEquals(missing, List("diagram layout"))

  test("the Diagram rules agree with the drawings of the dot port"):
    val port = Drawing(Drawer.GraphvizPort, Mode.Auto)
    val mismatches =
      for
        s     <- drawnByGraphviz
        title <- if s.rule.valueIds.contains(Label.attrId) then List("Title", "") else List("Title")
        base  <- withTitle(s.probe.base, title)
        m     <- checkDiagram(s, port, (b: Seq[(String, String)]) => Probe.diagramText(base ++ b))
      yield m
    assert(mismatches.isEmpty, mismatches.mkString("\n", "\n", ""))

  test("the Diagram rules agree with the drawings of the dot port, with and without loops and parallel arrows"):
    val port = Drawing(Drawer.GraphvizPort, Mode.Auto)
    val mismatches =
      for
        st <- Probe.structures
        s  <- drawnByGraphviz
        m  <- checkDiagram(s, port, (b: Seq[(String, String)]) => Probe.diagramText(s.probe.base ++ b, Probe.arrowsOf(st)))
      yield m
    assert(mismatches.isEmpty, mismatches.mkString("\n", "\n", ""))

  test("the Diagram rules agree with the drawings of the dot port, for a Mermaid flowchart (the Graphviz renderer)"):
    // ADR 0005: the Diagram panel follows the drawer. The flowchart keeps only the graph attributes that its printer
    // writes (`Probe.keptByFlowchart`), and the Graphviz renderer draws the graph of the flowchart with the port. Thus a
    // row applies only when the flowchart keeps its value and the port draws it.
    val port = Drawing(Drawer.GraphvizPort, Mode.Auto)
    val mismatches =
      for
        s     <- drawnByGraphviz
        title <- if s.rule.valueIds.contains(Label.attrId) then List("Title", "") else List("Title")
        base  <- withTitle(s.probe.base, title)
        text   = (b: Seq[(String, String)]) => Probe.diagramText(Probe.keptByFlowchart(base ++ b))
        m     <- checkDiagram(s, port, text, Language.MermaidFlowchart)
      yield m
    assert(mismatches.isEmpty, mismatches.mkString("\n", "\n", ""))

  test("the dot port ignores each Diagram setting that the app draws, so the engine stays strict"):
    val byApp = Settings.diagram.filter(_.probe.byApp)
    assertEquals(byApp.map(_.name), List("fan", "crossings", "gapwidth", "gapopacity", "gapgroups").map("diagram " + _))
    for s <- byApp; v <- s.probe.values.map(s.probe.base ++ _); extra <- List(Nil, List("splines" -> "ortho"), List("concentrate" -> "true")) do
      assertEquals(render(Probe.diagramText(extra ++ v)), render(Probe.diagramText(extra)), s"${s.name}, $v, $extra")

  test("a Mermaid flowchart keeps exactly the Diagram rows that Mermaid draws"):
    // The printer of a flowchart writes the title, the direction and the init directive. A Graphviz row is lost at the
    // next parse of the text, so the rule of the language hides it.
    val kept =
      for
        s <- Settings.diagram if s.probe.values.nonEmpty
        v <- s.probe.values
        if Probe.keptByFlowchart(s.probe.base ++ v).exists(v.contains)
      yield s.id.value
    assertEquals(kept.distinct.toSet, MermaidReads.diagram.map(_.value))

  test("the node gap rule agrees with the drawings of the dot port, for each routing and Merge parallel"):
    val port = Drawing(Drawer.GraphvizPort, Mode.Auto)
    val nodeSep = Settings.diagram.find(_.id.value == NodeSep.attrId.value).get
    val mismatches =
      for
        st    <- Probe.structures
        attrs <- routingCases
        m     <- checkDiagram(nodeSep, port, (b: Seq[(String, String)]) => Probe.diagramText(attrs ++ b, Probe.arrowsOf(st)))
      yield m
    assert(mismatches.isEmpty, mismatches.mkString("\n", "\n", ""))

  test("the Overlap rule agrees with the drawings of the dot port, for each value of the row"):
    // The Hierarchical engine does not read overlap. Each value of the row is a probe here, with and without loops and
    // parallel arrows.
    val port    = Drawing(Drawer.GraphvizPort, Mode.Auto)
    val setting = Settings.diagram.find(_.id.value == Overlap.attrId.value).get
    val values  = Overlap.values.toList.filter(_ != Overlap.default).map(v => List("overlap" -> v.toString))
    val each    = setting.copy(probe = setting.probe.copy(values = values))
    val mismatches =
      for
        st <- Probe.structures
        m  <- checkDiagram(each, port, (b: Seq[(String, String)]) => Probe.diagramText(each.probe.base ++ b, Probe.arrowsOf(st)))
      yield m
    assert(mismatches.isEmpty, mismatches.mkString("\n", "\n", ""))

  test("the Merge parallel rule never hides the row when the dot port merges arrows, on generated graphs"):
    val port    = Drawing(Drawer.GraphvizPort, Mode.Auto)
    val setting = Settings.diagram.find(_.id.value == Concentrate.attrId.value).get
    // constraint=false is a port defect (see portDefects): the port merges arrows that Graphviz does not merge.
    val graphs  = ProbeGraphs.generate(seed = 5, n = generatedGraphs, constraintFalse = false)
    val results =
      for
        g    <- graphs
        base <- render(g.text()).toList
        conc <- setting.probe.values.flatMap(v => render(g.text(v)))
      yield (g, setting.rule.effect(Contexts.diagram(port, Language.Dot, graphOf(g.text()))).applies, base != conc)
    val hidden = results.collect { case (g, false, true) => g.text() }
    assert(hidden.isEmpty, s"the rule says Inactive, and the merge changes the drawing:\n${hidden.take(5).mkString("\n")}")
    // The check is not empty: the generated graphs have both effects.
    val effects  = results.count(_._3)
    val inactive = results.count(!_._2)
    assert(results.size > generatedGraphs * 9 / 10, s"only ${results.size} of $generatedGraphs graphs rendered")
    assert(effects > generatedGraphs / 10 && inactive > generatedGraphs / 10, s"effects=$effects inactive=$inactive")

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

  test("each Graphviz shape that the palette offers draws its own figure in the dot port"):
    // ADR 0005, the shape palette: the palette offers a shape only when the drawer draws it. Each offered shape must
    // give a drawing of its own: not the drawing of the default box, and not the drawing of another offered shape.
    val offered  = Settings.offered(Kind.Node, Shape, SettingsTable.nodeContext(Shape.box))
    val drawings = offered.map(s => s -> render(ShapeProbe.dotText(s)))
    val failed   = drawings.collect { case (s, None) => s }
    assert(failed.isEmpty, s"the port fails on $failed")
    val same = drawings.groupBy(_._2).values.map(_.map(_._1).toSet).filter(_.size > 1).toSet
    assertEquals(same, ShapeProbe.sameDrawing)

  test("the arrow rules agree with the drawings of the dot port, for each text, direction and end"):
    val port = Drawing(Drawer.GraphvizPort, Mode.Auto)
    val mismatches =
      for
        s                <- Settings.arrow if s.probe.values.nonEmpty
        (base, directed) <- ElementProbe.arrowCases
        m                <- checkArrow(s, port, s.probe.base ++ base, directed)
      yield m
    assert(mismatches.isEmpty, mismatches.mkString("\n", "\n", ""))

  test("the group rules agree with the drawings of the dot port, for a cluster and a group, with and without a title"):
    val port = Drawing(Drawer.GraphvizPort, Mode.Auto)
    val mismatches =
      for
        s    <- Settings.group if s.probe.values.nonEmpty
        base <- ElementProbe.groupCases
        m    <- checkGroup(s, port, s.probe.base ++ base)
      yield m
    assert(mismatches.isEmpty, mismatches.mkString("\n", "\n", ""))

object SettingsOracle:

  /** A mismatch of the arrow setting `s` in the drawing `d`, for the arrow `a -> b` with the attributes `base`. The
    * context comes from the graph of the base text, as the app makes it (`Contexts.element`).
    */
  def checkArrow(s: Setting, d: Drawing, base: Seq[(String, String)], directed: Boolean): Option[String] =
    ElementProbe.newValues(s, base).flatMap(checkArrowWith(_, d, base, directed))

  private def checkArrowWith(s: Setting, d: Drawing, base: Seq[(String, String)], directed: Boolean): Option[String] =
    val text  = (b: Seq[(String, String)]) => ElementProbe.arrowText(base ++ b, directed = directed)
    val graph = graphOf(text(Nil))
    val id    = graph.arrows.values.find(a => a.source.value == "a" && a.target.value == "b").map(_.id)
    val c     = id.flatMap(Contexts.element(d, Language.Dot, graph, _)).getOrElse(sys.error(s"no arrow a -> b in ${text(Nil)}"))
    check(s, c, Some(text))

  /** A mismatch of the group setting `s` in the drawing `d`, for the group `k` with the attributes `base`. */
  def checkGroup(s: Setting, d: Drawing, base: Seq[(String, String)]): Option[String] =
    val text  = (b: Seq[(String, String)]) => ElementProbe.groupText(base ++ b)
    val graph = graphOf(text(Nil))
    val id    = graph.groups.keys.find(_.value == "k")
    val c     = id.flatMap(Contexts.element(d, Language.Dot, graph, _)).getOrElse(sys.error(s"no group k in ${text(Nil)}"))
    check(s, c, Some(text))

  /** The cases where the port draws differently from Graphviz (viz-js 3.14, Graphviz 13.0.1). The rules hold the facts
    * of Graphviz, so the port disagrees with them here. Each one is a defect of the port.
    *
    *   - Graphviz draws a point with no line style. The port writes `stroke-dasharray` for `style=dashed`.
    *
    * Other defects do not show here:
    *   - The rule leaves the case out: the port fails ("Infinite or NaN") on a `cylinder` with `style=diagonals`, and
    *     Graphviz draws NaN points for it.
    *   - The port places some graphs with a `constraint=false` arrow differently from Graphviz, and `concentrate=true`
    *     changes the drawing of the port there (for example `g -> b; b -> a [constraint=false]`). Graphviz draws the
    *     same graph with and without the merge. The generated graphs of the Merge parallel oracle have no
    *     `constraint=false`. The browser oracle checks them with viz-js `dot`.
    *   - Graphviz merges a flat arrow with a port between two adjacent nodes (`make_flat_adj_edges` lays out these
    *     arrows again, and the merge reads that layout). The port does not. The rule shows the row there, because it
    *     holds the fact of Graphviz.
    */
  val portDefects: List[String] = List(
    "node borderstyle in dot auto dot shape=point "
  )

  /** The Diagram settings that the drawing of an engine shows. */
  val drawnByGraphviz: List[Setting] = Settings.diagram.filter(s => s.probe.values.nonEmpty && !s.probe.byApp)

  /** The number of generated graphs of the Merge parallel oracle. */
  val generatedGraphs = 2000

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
  def checkDiagram(s: Setting, d: Drawing, text: Seq[(String, String)] => String, language: Language = Language.Dot): Option[String] =
    val c = Contexts.diagram(d, language, graphOf(text(Nil)))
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
