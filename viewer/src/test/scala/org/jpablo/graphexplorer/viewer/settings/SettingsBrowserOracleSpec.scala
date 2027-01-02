package org.jpablo.graphexplorer.viewer.settings

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.viewer.backends.graphviz.Graphviz
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.{RenderOptions, VizJS}
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{SimpleGraph, toViewerGraph}
import org.jpablo.graphexplorer.viewer.backends.mermaid.{MermaidPrinter, MermaidRenderer, MermaidShape}
import org.jpablo.graphexplorer.viewer.backends.mermaid.RealMermaid.oneByOne
import org.jpablo.graphexplorer.viewer.formats.dot.DotText
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{Concentrate, Label, Layout, NodeSep, Overlap, Shape}
import org.jpablo.graphexplorer.viewer.graph.{ViewerGraph, ViewerGraphElements}
import org.jpablo.graphexplorer.viewer.models.{ArrowId, Attributes, GroupId, NodeId, ViewerNode}
import org.jpablo.graphexplorer.viewer.utils.TestHelpers

import scala.collection.immutable.VectorMap
import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.concurrent.duration.*
import scala.util.Try
import scala.util.matching.Regex
import upickle.default.read

/** The oracle of the rules for viz-js and the Manual mode (ADR 0005, "Verification").
  *
  * The same test as `SettingsOracleSpec` (shared, JVM) for the drawers that the JVM does not have: each viz-js engine
  * and the Manual mode (`neato` with pinned nodes, as `FreeLayout` draws). For each setting and context, the test
  * draws the element with the base attributes of the probe, and with each probe value. The drawings differ if and only
  * if the rule says `Applies`.
  *
  * Law 3 keeps the matrix small. The node rules name the drawer only for patchwork, Mermaid and the 3D view, and the
  * JVM test covers each shape family with the dot port. Thus the nodes need one engine inside (`neato`) and one outside
  * (`patchwork`), with a few shapes.
  *
  * The arrows and the groups have the same test, also with real Mermaid: the app prints the graph of a DOT source as a
  * Mermaid flowchart (`MermaidRenderer.graphToSvg`), and Mermaid draws it. The arrow rules name the drawer only for
  * patchwork, the constraint, the weight, Mermaid and the 3D view (law 3). Thus each engine draws the rows of the arrow
  * toolbar with and without text, and `neato`, the Manual mode and Mermaid also draw each direction and end, and the
  * options of the rows.
  */
class SettingsBrowserOracleSpec extends FunSuite with TestHelpers:
  override val munitTimeout = 180.seconds

  private def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[SettingsBrowserOracleSpec] $clue")

  private val label = Label.attrId

  private def normalize(svg: String): String =
    svg.replaceAll("(?s)<!--.*?-->", "").replaceAll("""\sid="[^"]*"""", "").trim

  private def render(graphviz: Graphviz, dot: String): Option[String] =
    graphviz.textToSvgOnly(DotText(dot)).toOption.map(svg => normalize(svg.outerHTML))

  /** The mismatch of `s` in `c`, or None. `text` gives the DOT text for the extra attributes. */
  private def mismatch(graphviz: Graphviz, s: Setting, c: Context, where: String, text: Seq[(String, String)] => String): Option[String] =
    val base    = render(graphviz, text(Nil))
    val probes  = s.probe.values.map(v => render(graphviz, text(v)))
    val differs = probes.exists(p => p.isDefined && p != base)
    val applies = s.rule.effect(c).applies
    Option.when(applies != differs):
      val what = if applies then "the rule says Applies, and no probe changes the drawing"
                 else "the rule says Inactive, and a probe changes the drawing"
      s"${s.name} in $where: $what${if base.isEmpty || probes.exists(_.isEmpty) then " (a render failed)" else ""}"

  /** The graph of a DOT text, as the app reads it. */
  private def graphOf(dot: String): ViewerGraph =
    val json = ScalaGraphviz.structureJson(dot).fold(e => throw AssertionError(s"could not read $dot: $e"), identity)
    toViewerGraph(read[SimpleGraph](json))

  /** The context of a Diagram probe, as the app makes it (`Contexts.diagram`) from the source text: the graph
    * attributes `attrs` and the arrows `arrows`. In the Manual mode, the app draws another text (`Probe.manualText`).
    */
  private def diagramContext(d: Drawing, attrs: Seq[(String, String)], arrows: List[(String, String)]): Context =
    Contexts.diagram(d, Language.Dot, graphOf(Probe.diagramText(attrs, arrows)))

  /** The text that `d` draws for a Diagram probe. `layout` is the engine in the source (Auto mode only). */
  private def drawnText(d: Drawing, attrs: Seq[(String, String)], arrows: List[(String, String)]): String =
    if d.mode == Mode.Manual then Probe.manualText(attrs, arrows) else Probe.diagramText(attrs, arrows)

  /** The mismatches of the Diagram settings `ss` with the graph attributes `attrs` and the arrows `arrows`. */
  private def diagramMismatches(
      graphviz: Graphviz,
      d:        Drawing,
      ss:       List[Setting],
      attrs:    Seq[(String, String)],
      arrows:   List[(String, String)],
      where:    String
  ): List[String] =
    ss.filter(_.probe.values.nonEmpty).flatMap: s =>
      val base = attrs ++ s.probe.base
      mismatch(graphviz, s, diagramContext(d, base, arrows), where, extra => drawnText(d, base ++ extra, arrows))

  /** The Diagram settings that the drawing of an engine shows. `CrossingStepSpec` has the oracle of the look of the
    * crossings, which the app draws.
    */
  private val drawnByGraphviz = Settings.diagram.filterNot(_.probe.byApp)

  private val nodeSep = Settings.diagram.filter(_.id.value == NodeSep.attrId.value)

  /** The routing cases of the node gap: each routing that changes the rule, Merge parallel, and the overlaps of sfdp. */
  private val routingCases: List[List[(String, String)]] =
    List(Nil) ++ List("spline", "polyline", "line", "curved", "ortho", "none").map(v => List("splines" -> v)) ++
      List(List("concentrate" -> "true"), List("splines" -> "spline", "overlap" -> "false"))

  /** The mismatches of the node gap with and without loops and parallel arrows, for each routing case. A case with a
    * new drawing for each render (sfdp, defect 4 of the ADR) is not compared.
    */
  private def nodeGapMismatches(graphviz: Graphviz, d: Drawing, layout: Seq[(String, String)], where: String): List[String] =
    for
      st    <- Probe.structures
      attrs <- routingCases
      arrows = Probe.arrowsOf(st)
      if stable(graphviz, drawnText(d, layout ++ attrs, arrows))
      m     <- diagramMismatches(graphviz, d, nodeSep, layout ++ attrs, arrows, s"$where, $st, ${attrs.mkString(" ")}")
    yield m

  /** True when two drawings of the same text are the same. sfdp gives a new drawing for each render in one viz-js
    * instance (defect 4 of the ADR), and then the oracle cannot compare.
    */
  private def stable(graphviz: Graphviz, dot: String): Boolean = render(graphviz, dot) == render(graphviz, dot)

  private val vizEngines = Layout.values.toList.filter(_ != Layout.dot)

  vizEngines.foreach: engine =>
    val layout = List("layout" -> engine.toString)
    val d      = Drawing(Drawer.GraphvizViz(engine), Mode.Auto)

    test(s"the Diagram rules agree with the drawings of viz-js $engine"):
      withGraphviz: graphviz =>
        if !stable(graphviz, Probe.diagramText(layout)) then
          println(s"[SettingsBrowserOracleSpec] $engine gives a new drawing for each render: the oracle skips it")
        else
          val ms = diagramMismatches(graphviz, d, drawnByGraphviz, layout, Probe.arrows, engine.toString)
          check(ms.isEmpty, ms.mkString("\n", "\n", ""))

    test(s"the node gap rule agrees with the drawings of viz-js $engine, with and without loops and parallel arrows"):
      withGraphviz: graphviz =>
        if !stable(graphviz, Probe.diagramText(layout)) then
          println(s"[SettingsBrowserOracleSpec] $engine gives a new drawing for each render: the oracle skips it")
        else
          val ms = nodeGapMismatches(graphviz, d, layout, engine.toString)
          check(ms.isEmpty, ms.mkString("\n", "\n", ""))

  private val manual = Drawing(Drawer.GraphvizViz(FreeLayoutAttributes.engine), Mode.Manual)

  private val concentrate = Settings.diagram.find(_.id.value == Concentrate.attrId.value).get

  /** The SVG of `dot` from a new viz-js instance, or None when the render fails. An instance keeps some state from its
    * first render (fdp with a group, sfdp), so each drawing of the Merge parallel oracle gets its own instance. The
    * instance draws `dot` too, so this is also the oracle of the Hierarchical engine against Graphviz.
    */
  private def freshSvg(dot: String): Future[Option[String]] =
    VizJS
      .instance()
      .toFuture
      .map(viz => Try(viz.render(dot, RenderOptions(format = "svg"))).toOption.filter(_.status == "success").map(r => normalize(r.output)))
      .recover(_ => None)

  /** The mismatches of the Merge parallel rule on generated graphs, and the number of graphs that the oracle compared.
    *
    * The rule must never say Inactive when the merge changes the drawing. With `exact`, the rule must also say Inactive
    * when the merge does not change the drawing of a graph with no ports. (The rule does not read the ports for these
    * engines: two arrows between the same two nodes at other ports show the row, and Graphviz merges them only with
    * the orthogonal routing.)
    */
  private def mergeMismatches(d: Drawing, layout: Seq[(String, String)], exact: Boolean): Future[(List[String], Int)] =
    def drawn(g: ProbeGraphs.Graph, extra: Seq[(String, String)]) =
      if d.mode == Mode.Manual then g.manualText(extra) else g.text(layout ++ extra)
    val probe = concentrate.probe.values.head
    ProbeGraphs.generate(seed = 7, n = 80).foldLeft(Future.successful((List.empty[String], 0))): (acc, g) =>
      acc.flatMap: (ms, compared) =>
        for
          base  <- freshSvg(drawn(g, Nil))
          again <- freshSvg(drawn(g, Nil))
          merge <- freshSvg(drawn(g, probe))
        yield (base, again, merge) match
          case (Some(b), Some(a), Some(m)) if a == b =>
            val applies = concentrate.rule.effect(Contexts.diagram(d, Language.Dot, graphOf(g.text(layout)))).applies
            val differs = b != m
            val wrong   = (!applies && differs) || (exact && !g.hasPorts && applies && !differs)
            val what    = if applies then "the rule says Applies, and the merge does not change the drawing"
                          else "the rule says Inactive, and the merge changes the drawing"
            (if wrong then s"$what:\n${drawn(g, Nil)}" :: ms else ms, compared + 1)
          case _ => (ms, compared)

  private def checkMerge(d: Drawing, layout: Seq[(String, String)], exact: Boolean, where: String): Future[Unit] =
    mergeMismatches(d, layout, exact).map: (ms, compared) =>
      check(compared >= 60, s"$where: only $compared of 80 generated graphs gave a stable drawing")
      check(ms.isEmpty, s"$where:${ms.reverse.take(3).mkString("\n", "\n", "")}")

  // sfdp is not exact: it sometimes draws two parallel arrows on one line, and then the merge has no effect.
  vizEngines.foreach: engine =>
    test(s"the Merge parallel rule agrees with the drawings of viz-js $engine, on generated graphs"):
      checkMerge(Drawing(Drawer.GraphvizViz(engine), Mode.Auto), List("layout" -> engine.toString), exact = engine != Layout.sfdp, engine.toString)

  test("the Merge parallel rule never hides the row when Graphviz dot (viz-js) merges arrows, on generated graphs"):
    // The app draws dot with the port. This test reads Graphviz itself, also for constraint=false (a port defect).
    checkMerge(Drawing(Drawer.GraphvizPort, Mode.Auto), Nil, exact = false, "viz-js dot")

  test("the Merge parallel rule agrees with the drawings of the Manual mode, on generated graphs"):
    checkMerge(manual, Nil, exact = true, "the Manual mode")

  test("the Diagram rules agree with the drawings of the Manual mode"):
    withGraphviz: graphviz =>
      val ms = diagramMismatches(graphviz, manual, drawnByGraphviz, Nil, Probe.arrows, "the Manual mode")
      check(ms.isEmpty, ms.mkString("\n", "\n", ""))

  test("the node gap rule agrees with the drawings of the Manual mode, with and without loops and parallel arrows"):
    withGraphviz: graphviz =>
      val ms = nodeGapMismatches(graphviz, manual, Nil, "the Manual mode")
      check(ms.isEmpty, ms.mkString("\n", "\n", ""))

  /** The context of a node with the shape `shape`, from a graph, as the app makes it. */
  private def nodeContext(d: Drawing, shape: Shape): Context =
    val n     = NodeId("n")
    val graph = ViewerGraph(
      ViewerGraphElements(nodes = VectorMap(n -> ViewerNode.nodeNoDefaults(n, Attributes.of("shape" -> shape.toString, "label" -> "Node label"))))
    )
    Contexts.element(d, Language.Dot, graph, n).get

  private val nodeCases: List[(Layout, Shape)] =
    List(Layout.neato -> Shape.box, Layout.neato -> Shape.ellipse) ++
      List(Shape.box, Shape.ellipse, Shape.polygon, Shape.plaintext).map(Layout.patchwork -> _)

  nodeCases.foreach: (engine, shape) =>
    test(s"the node rules agree with the drawings of viz-js $engine, for a $shape"):
      withGraphviz: graphviz =>
        val d = Drawing(Drawer.GraphvizViz(engine), Mode.Auto)
        val ms =
          Settings.node
            .filter(_.probe.values.nonEmpty)
            .flatMap: s =>
              mismatch(
                graphviz,
                s,
                nodeContext(d, shape),
                s"$engine, $shape",
                extra => Probe.nodeText(shape.toString, "Node label", s.probe.base ++ extra, graph = List("layout" -> engine.toString))
              )
        check(ms.isEmpty, ms.mkString("\n", "\n", ""))

  // ------------------------------------------------------------------ the shape palette

  /** The shape cases of the palette oracle: each engine that draws the shapes, patchwork, and the Manual mode of a
    * DOT source and of a Mermaid flowchart (the free layout draws with neato).
    */
  private val shapeCases: List[(Drawing, Language)] =
    List(Layout.dot, Layout.neato, Layout.fdp, Layout.circo, Layout.osage, Layout.patchwork)
      .map(e => Drawing(Drawer.GraphvizViz(e), Mode.Auto) -> Language.Dot) ++
      List(manual -> Language.Dot, manual -> Language.MermaidFlowchart)

  shapeCases.foreach: (d, language) =>
    test(s"each Graphviz shape that the palette offers draws its own figure with viz-js, in $d, $language"):
      // ADR 0005, the shape palette. Each offered shape gives a drawing of its own: not the drawing of the default
      // box, and not the drawing of another offered shape. A shape that the palette does not offer draws as the box
      // when the drawer does not read the shape (patchwork). viz-js `dot` is Graphviz itself (the app draws `dot` with
      // the port, see SettingsOracleSpec).
      withGraphviz: graphviz =>
        val c       = Context(Kind.Node, language, d.mode, d.drawer, shape = Some(Shape.box))
        val offered = Settings.offered(Kind.Node, Shape, c)
        val layout  = d.drawer match
          case Drawer.GraphvizViz(e) => List("layout" -> e.toString)
          case _                     => Nil
        val drawn = Shape.palette.map(_.toString).map(s => s -> render(graphviz, ShapeProbe.dotText(s, layout)))
        val failed = drawn.collect { case (s, None) => s }
        check(failed.isEmpty, s"viz-js fails on $failed")
        val same = drawn.filter((s, _) => offered.contains(s)).groupBy(_._2).values.map(_.map(_._1).toSet).filter(_.size > 1).toSet
        check(same.subsetOf(ShapeProbe.sameDrawing), s"these offered shapes draw the same figure: $same")
        if d.drawer == Drawer.GraphvizViz(Layout.patchwork) then
          check(offered.isEmpty, s"patchwork offers $offered")
          check(drawn.map(_._2).distinct.size == 1, "patchwork draws a shape")

  // ------------------------------------------------------------------ the arrows and the groups

  /** A drawer of DOT texts: the SVG with no comments and no ids, or None when the render fails. */
  private type Draw = String => Future[Option[String]]

  private def shared(graphviz: Graphviz): Draw = dot => Future.successful(render(graphviz, dot))

  /** A new viz-js instance for each drawing: sfdp gives a new drawing for each render in one instance, and fdp keeps
    * some state from the first render of a group.
    */
  private val fresh: Draw = freshSvg

  /** Real Mermaid: the app prints the visible graph of the DOT text as a Mermaid flowchart, and Mermaid draws it.
    *
    * The comparison removes four things that do not change the drawing: the id of the render (it changes with each
    * drawing), the ids that the app stamps on the elements (`data-arrow-id` has the ports), the text declarations
    * (`color`, `font-*`) on the style of a path, and the class `clickable` of a subgraph. A path draws no text, so
    * `linkStyle` with a color and no label draws nothing new. The style of a path also loses `fill:none`, see
    * `noEffect`. An empty label (a box of size 0) loses its content.
    *
    * Mermaid gives the class `clickable` to a subgraph with a `click` line, and it draws no link there. The CSS of a
    * flowchart has a rule for this class only on a node.
    */
  private val mermaid: Draw = dot =>
    MermaidRenderer()
      .graphToSvg(graphOf(dot).toVisibleGraph())
      .map(r => Some(normalizeMermaid(normalize(r.svg.ref.outerHTML))))
      .recover: e =>
        println(s"[SettingsBrowserOracleSpec] Mermaid fails: ${e.getMessage}")
        None

  private def normalizeMermaid(svg: String): String =
    val textProperties = Set("color", "font-family", "font-size", "font-weight", "font-style")
    // Mermaid adds `fill:none` to the style of each link with a `linkStyle` line. The CSS of a link has it already.
    def noEffect(declaration: String): Boolean =
      val (property, value) = declaration.span(_ != ':')
      textProperties.contains(property.trim.toLowerCase) ||
        (property.trim.toLowerCase == "fill" && value.drop(1).replace("!important", "").trim == "none") ||
        declaration.trim.isEmpty
    def withoutText(style: String): String = style.split(';').filterNot(noEffect).mkString(";")
    // An empty label has a box of size 0, and its style draws nothing.
    val ids = svg
      .replaceAll("mermaid-render-[A-Za-z0-9]+-[0-9]+", "R")
      .replaceAll("""\sdata-(arrow|node|group)-id="[^"]*"""", "")
      .replaceAll("""(\sclass="cluster [^"]*)\bclickable\b""", "$1")
      .replaceAll("""(?s)<foreignObject width="0" height="0">.*?</foreignObject>""", """<foreignObject width="0" height="0"/>""")
    val pathStyle = """(<path\b[^>]*\sstyle=")([^"]*)(")""".r
    pathStyle.replaceAllIn(ids, m => Regex.quoteReplacement(m.group(1) + withoutText(m.group(2)) + m.group(3)))

  /** The mismatch of `s` in `c`, or None. `text` gives the DOT text that `draw` draws for the extra attributes. */
  private def mismatchF(draw: Draw, s: Setting, c: Context, where: String, text: Seq[(String, String)] => String): Future[Option[String]] =
    for
      base   <- draw(text(Nil))
      probes <- oneByOne(s.probe.values)(v => draw(text(v)))
    yield
      val differs = probes.exists(p => p.isDefined && p != base)
      val applies = s.rule.effect(c).applies
      Option.when(applies != differs):
        val what = if applies then "the rule says Applies, and no probe changes the drawing"
                   else "the rule says Inactive, and a probe changes the drawing"
        s"${s.name} in $where: $what${if base.isEmpty || probes.exists(_.isEmpty) then " (a render failed)" else ""}"

  /** The values of a context, for a message. */
  private def describe(c: Context): String =
    c.values.toList.filterNot(_._1.value == "_gvid").sortBy(_._1.value).map((k, v) => s"$k=$v").mkString(" ")

  private def arrowId(g: ViewerGraph): ArrowId =
    g.arrows.values.find(a => a.source.value == "a" && a.target.value == "b").map(_.id)
      .getOrElse(throw AssertionError("[SettingsBrowserOracleSpec] no arrow a -> b"))

  /** The mismatches of the arrow settings `ss` in the drawing `d`, for each case of `cases`. The context comes from the
    * source text, as the app makes it (`Contexts.element`). In the Manual mode the app draws another text.
    */
  private def arrowMismatches(
      draw:   Draw,
      d:      Drawing,
      layout: Seq[(String, String)],
      ss:     List[Setting],
      cases:  List[(List[(String, String)], Boolean)],
      where:  String
  ): Future[List[String]] =
    val checks =
      for
        (caseAttrs, directed) <- cases
        s0                    <- ss
        s                     <- ElementProbe.newValues(s0, s0.probe.base ++ caseAttrs).toList
      yield (s, s0.probe.base ++ caseAttrs, directed)
    oneByOne(checks): (s, base, directed) =>
      val source = ElementProbe.arrowText(base, layout, directed)
      val g      = graphOf(source)
      val c      = Contexts.element(d, Language.Dot, g, arrowId(g)).get
      val text   = (extra: Seq[(String, String)]) =>
        ElementProbe.arrowText(base ++ extra, layout, directed, manual = d.mode == Mode.Manual)
      mismatchF(draw, s, c, s"$where, ${describe(c)}", text)
    .map(_.flatten.toList)

  /** The mismatches of the group settings in the drawing `d`, for each case of [[ElementProbe.groupCases]]. */
  private def groupMismatches(draw: Draw, d: Drawing, layout: Seq[(String, String)], where: String): Future[List[String]] =
    val checks = for base <- ElementProbe.groupCases; s <- Settings.group yield (s, s.probe.base ++ base)
    oneByOne(checks): (s, base) =>
      val g    = graphOf(ElementProbe.groupText(base, layout))
      val c    = Contexts.element(d, Language.Dot, g, GroupId("k")).get
      val text = (extra: Seq[(String, String)]) => ElementProbe.groupText(base ++ extra, layout, manual = d.mode == Mode.Manual)
      mismatchF(draw, s, c, s"$where, ${describe(c)}", text)
    .map(_.flatten.toList)

  private def checked(ms: Future[List[String]]): Future[Unit] = ms.map(m => check(m.isEmpty, m.mkString("\n", "\n", "")))

  private val arrowRows    = Settings.arrow.filter(_.option.isEmpty)
  private val arrowOptions = Settings.arrow.filter(_.option.isDefined)
  private val textCases    = ElementProbe.arrowCases.take(2)

  /** The drawers of the arrow and group oracles: each viz-js engine, and viz-js `dot` for the Hierarchical engine (the
    * JVM oracle draws the port). sfdp and fdp draw with a new instance for each drawing.
    */
  private val engineCases: List[(Layout, Drawing)] =
    Layout.values.toList.map(e => e -> Drawing(Drawer.ofEngine(e), Mode.Auto))

  private def drawOf(engine: Layout): Future[Draw] =
    if engine == Layout.sfdp || engine == Layout.fdp then Future.successful(fresh)
    else TestHelpers.sharedGraphviz.map(shared)

  engineCases.foreach: (engine, d) =>
    val layout = List("layout" -> engine.toString)
    test(s"the arrow rules agree with the drawings of viz-js $engine, with and without text"):
      drawOf(engine).flatMap(draw => checked(arrowMismatches(draw, d, layout, arrowRows, textCases, s"viz-js $engine")))

    test(s"the group rules agree with the drawings of viz-js $engine"):
      drawOf(engine).flatMap(draw => checked(groupMismatches(draw, d, layout, s"viz-js $engine")))

  test("the arrow rules agree with the drawings of viz-js neato, for each text, direction and end, and each option"):
    val d      = Drawing(Drawer.GraphvizViz(Layout.neato), Mode.Auto)
    val layout = List("layout" -> "neato")
    drawOf(Layout.neato).flatMap: draw =>
      checked:
        for
          rows    <- arrowMismatches(draw, d, layout, arrowRows, ElementProbe.arrowCases, "viz-js neato")
          options <- arrowMismatches(draw, d, layout, arrowOptions, textCases.take(1), "viz-js neato")
        yield rows ++ options

  test("the arrow rules agree with the drawings of the Manual mode, for each text, direction and end"):
    drawOf(Layout.neato).flatMap(draw => checked(arrowMismatches(draw, manual, Nil, arrowRows, ElementProbe.arrowCases, "the Manual mode")))

  test("the group rules agree with the drawings of the Manual mode"):
    drawOf(Layout.neato).flatMap(draw => checked(groupMismatches(draw, manual, Nil, "the Manual mode")))

  private val mermaidDrawing = Drawing(Drawer.Mermaid, Mode.Auto)

  test("the arrow rules agree with the drawings of Mermaid, for each text, direction and end"):
    checked(arrowMismatches(mermaid, mermaidDrawing, Nil, arrowRows, ElementProbe.arrowCases, "Mermaid"))

  /** The options of the ends and the strokes that Mermaid draws as another value of the row, not as the default:
    * (the option, the value that Mermaid draws). Example: `odot` draws as `dot` (`MermaidReads.linkValue`).
    */
  private val drawnAsAnother: List[(Setting, String)] =
    arrowOptions.flatMap: s =>
      s.option.flatMap(o => MermaidReads.linkValue(Kind.Arrow, s.attr, o).filter(v => v != o && v != s.attr.default.toString))
        .map(s -> _)

  test("the rules of the ends and the strokes agree with the drawings of Mermaid (MermaidLinks)"):
    // An option that Mermaid draws as another value has an effect, but the toolbar offers only the other value. The
    // next test checks these options.
    val others = drawnAsAnother.map(_._1).toSet
    checked(arrowMismatches(mermaid, mermaidDrawing, Nil, arrowOptions.filterNot(others), textCases.take(1), "Mermaid"))

  test("Mermaid draws each inexact end and stroke as the value that the toolbar offers in its place (odot as dot)"):
    check(drawnAsAnother.nonEmpty, "no option draws as another value")
    val (base, directed) = textCases.head
    checked:
      oneByOne(drawnAsAnother): (s, value) =>
        val text = (v: String) => ElementProbe.arrowText(base :+ (s.attr.attrId.value -> v), Nil, directed)
        for
          drawn <- mermaid(text(s.option.get))
          as    <- mermaid(text(value))
        yield Option.when(drawn.isEmpty || drawn != as)(s"${s.name} does not draw as $value in Mermaid")
      .map(_.flatten.toList)

  test("the group rules agree with the drawings of Mermaid"):
    checked(groupMismatches(mermaid, mermaidDrawing, Nil, "Mermaid"))

  // ------------------------------------------------------------------ the Diagram panel follows the drawer

  /** Real Mermaid draws a source text, as the app draws a Mermaid flowchart (`MermaidRenderer.textToSvg`). */
  private val mermaidSource: Draw = text =>
    MermaidRenderer()
      .textToSvg(text)
      .map(r => Some(normalizeMermaid(normalize(r.svg.ref.outerHTML))))
      .recover: e =>
        println(s"[SettingsBrowserOracleSpec] Mermaid fails: ${e.getMessage}")
        None

  /** The text of the Mermaid flowchart that the app writes after an edit of the graph attributes `attrs`. */
  private def flowchartText(attrs: Seq[(String, String)]): String =
    MermaidPrinter.graphToText(graphOf(Probe.diagramText(attrs)), omitInternal = true)

  /** The mismatches of the Diagram rows in the drawing `d` of a source in `language`. `drawn` gives the text that
    * `draw` draws for the graph attributes of the source. The context comes from the graph of the source, as the app
    * makes it (`Contexts.diagram`): a Mermaid flowchart has the graph attributes that it keeps.
    */
  private def diagramDrawerMismatches(
      draw:     Draw,
      d:        Drawing,
      language: Language,
      drawn:    Seq[(String, String)] => String,
      where:    String
  ): Future[List[String]] =
    val checks =
      for
        s     <- Settings.diagram if s.probe.values.nonEmpty
        title <- if s.rule.valueIds.contains(label) then List("Title", "") else List("Title")
      yield (s, if title.isEmpty then s.probe.base.filterNot(_._1 == "label") else s.probe.base)
    oneByOne(checks): (s, base) =>
      val source = if language == Language.Dot then base else Probe.keptByFlowchart(base)
      val c      = Contexts.diagram(d, language, graphOf(Probe.diagramText(source)))
      mismatchF(draw, s, c, where, extra => drawn(base ++ extra))
    .map(_.flatten.toList)

  test("the Diagram rules agree with the drawings of Mermaid, for a DOT source"):
    // The app prints the graph of the DOT source as a flowchart, and Mermaid draws it. Mermaid draws the title, the
    // direction and the init directive (the Mermaid rows), and no Graphviz layout row.
    checked(diagramDrawerMismatches(mermaid, mermaidDrawing, Language.Dot, Probe.diagramText(_), "Mermaid, a DOT source"))

  test("the Diagram rules agree with the drawings of Mermaid, for a Mermaid flowchart"):
    // After an edit, the app writes the text of the flowchart, and Mermaid draws that text.
    checked(diagramDrawerMismatches(mermaidSource, mermaidDrawing, Language.MermaidFlowchart, flowchartText, "Mermaid, a flowchart"))

  // ------------------------------------------------------------------ the nodes with Mermaid

  /** The shapes of the node oracle with Mermaid: the box (the representative of the golden file), and two shapes that
    * Mermaid draws exactly and that are not a box. The Corner rows read the shape.
    */
  private val mermaidNodeShapes = List(Shape.box, Shape.ellipse, Shape.diamond)

  /** The SVG `svg` with only the end points of the curves of each path, rounded to one decimal. Mermaid draws some
    * figures (for example the ellipse) with rough.js, and a curve of rough.js has control points with a random part.
    * The end points of each segment are on the figure, so two drawings of one figure have the same end points.
    */
  private def endPointsOnly(svg: String): String =
    val number  = """-?(?:\d+\.?\d*|\.\d+)(?:[eE][-+]?\d+)?""".r
    val command = """([MmLlHhVvCcSsQqTtAaZz])([^MmLlHhVvCcSsQqTtAaZz]*)""".r
    def num(d: Double): String = (math.round(d * 10) / 10.0).toString
    def ends(d: String): String =
      command.findAllMatchIn(d).toList.map: m =>
        val c    = m.group(1)
        val args = number.findAllIn(m.group(2)).toList.map(_.toDouble)
        def last(n: Int, to: String) = args.grouped(n).map(g => s"$to ${g.takeRight(2).map(num).mkString(" ")}").mkString(" ")
        c match
          case "C" => last(6, "L")
          case "c" => last(6, "l")
          case "S" | "Q" => last(4, "L")
          case "s" | "q" => last(4, "l")
          case _ => (c :: args.map(num)).mkString(" ")
      .mkString(" ")
    """(\sd=")([^"]*)(")""".r.replaceAllIn(svg, m => Regex.quoteReplacement(m.group(1) + ends(m.group(2)) + m.group(3)))

  /** The mismatches of the node rows with real Mermaid, for a source in `language`. A DOT source: the app prints the
    * graph as a flowchart, and Mermaid draws it. A Mermaid flowchart: after an edit, the app writes the text of the
    * flowchart, and Mermaid draws that text. The context comes from the graph of the probe, as the app makes it
    * (`Contexts.element`).
    */
  private def mermaidNodeMismatches(language: Language): Future[List[String]] =
    val source: Draw =
      if language == Language.Dot then mermaid
      else dot => mermaidSource(MermaidPrinter.graphToText(graphOf(dot), omitInternal = true))
    val draw: Draw = dot => source(dot).map(_.map(endPointsOnly))
    // The two Shape rows are not here. The shape palette has its own oracles (`MermaidShapePreviewSpec` and the
    // palette tests above): a pick of a Mermaid figure writes its DOT form and its name together (`MermaidShapes.pick`),
    // and the Mermaid Shape row replaces the Shape row in a flowchart that Mermaid draws.
    val shapeRows = Set(Shape.attrId.value, MermaidShape.attrId.value)
    val checks =
      for
        shape <- mermaidNodeShapes
        s     <- Settings.node if s.probe.values.nonEmpty && !shapeRows.contains(s.id.value)
      yield (shape, s)
    oneByOne(checks): (shape, s) =>
      val text = (extra: Seq[(String, String)]) => Probe.nodeText(shape.toString, "Node label", s.probe.base ++ extra)
      val c    = Contexts.element(mermaidDrawing, language, graphOf(text(Nil)), NodeId("n")).get
      mismatchF(draw, s, c, s"Mermaid, $language, $shape", text)
    .map(_.flatten.toList)

  test("the node rules agree with the drawings of Mermaid, for a DOT source"):
    checked(mermaidNodeMismatches(Language.Dot))

  test("the node rules agree with the drawings of Mermaid, for a Mermaid flowchart"):
    checked(mermaidNodeMismatches(Language.MermaidFlowchart))

  test("the Diagram rules agree with the drawings of the Manual mode, for a Mermaid flowchart"):
    // Graphviz draws the flowchart with the graph attributes that the text keeps. Graphviz ignores the Mermaid rows.
    drawOf(Layout.neato).flatMap: draw =>
      val drawn = (attrs: Seq[(String, String)]) => Probe.manualText(Probe.keptByFlowchart(attrs))
      checked(diagramDrawerMismatches(draw, manual, Language.MermaidFlowchart, drawn, "the Manual mode, a flowchart"))

  // ------------------------------------------------------------------ Overlap

  private lazy val overlap = Settings.diagram.find(_.id.value == Overlap.attrId.value)
    .getOrElse(throw AssertionError("[SettingsBrowserOracleSpec] no Overlap setting"))

  /** The values of `overlap` that Graphviz 13 knows. The row offers only some of them. */
  private val overlapCandidates = List(
    "true", "false", "scale", "scalexy", "vpsc", "voronoi", "ortho", "orthoxy", "orthoyx", "portho", "porthoxy",
    "porthoyx", "ipsep", "compress", "prism", "prism0"
  )

  /** The engines where the Overlap row shows: the rule decides, not the test. */
  private lazy val overlapEngines: List[Layout] =
    vizEngines.filter(e => overlap.rule.effect(Context(Kind.Diagram, Language.Dot, Mode.Auto, Drawer.GraphvizViz(e))).applies)

  /** The SVG and the messages of `dot` from a new viz-js instance, or None when the render fails. */
  private def freshWithMessages(dot: String): Future[Option[(String, Set[String])]] =
    VizJS
      .instance()
      .toFuture
      .map: viz =>
        Try(viz.render(dot, RenderOptions(format = "svg"))).toOption
          .filter(_.status == "success")
          .map(r => (normalize(r.output), r.errors.toList.map(e => s"${e.level.getOrElse("")}: ${e.message.trim}").toSet))
      .recover(_ => None)

  test("the Overlap row offers exactly the values that work in each engine where it shows"):
    // A value works in an engine when the render succeeds with no new message, and it changes the drawing of `true`
    // (the probe gives the nodes overlaps). A value that does not work, or that draws as a value of the row in each
    // engine (a synonym), stays out of the row.
    check(overlapEngines.nonEmpty, "the Overlap row shows in no engine")
    val offered = Overlap.values.map(_.toString).toList
    def text(e: Layout, v: Option[String]) =
      Probe.diagramText(overlap.probe.base ++ List("layout" -> e.toString) ++ v.map("overlap" -> _).toList)
    oneByOne(overlapEngines): e =>
      for
        base  <- freshWithMessages(text(e, None))
        drawn <- oneByOne(overlapCandidates)(v => freshWithMessages(text(e, Some(v))).map(v -> _))
      yield e -> (base, drawn.toMap)
    .map: results =>
      val works: Map[Layout, Set[String]] = results.map:
        case (e, (base, drawn)) =>
          val baseMessages = base.fold(Set.empty[String])(_._2)
          val keep         = drawn.get("true").flatten.map(_._1)
          val ok = drawn.collect:
            case (v, Some((svg, messages))) if messages.subsetOf(baseMessages) && (v == "true" || !keep.contains(svg)) => v
          e -> ok.toSet
      .toMap
      val svgs: Map[Layout, Map[String, Option[String]]] = results.map:
        case (e, (_, drawn)) => e -> drawn.map((v, d) => v -> d.map(_._1))
      .toMap
      def synonym(v: String): Option[String] =
        offered.find(o => o != v && overlapEngines.forall(e => svgs(e)(v).isDefined && svgs(e)(v) == svgs(e)(o)))
      val broken = for v <- offered; e <- overlapEngines if !works(e).contains(v) yield s"$v does not work in $e"
      check(broken.isEmpty, broken.mkString("\n", "\n", ""))
      val missing = overlapCandidates.filterNot(offered.contains).filter(v => overlapEngines.forall(works(_).contains(v)))
        .filter(synonym(_).isEmpty)
      check(missing.isEmpty, s"these values work in each engine, and the row does not offer them: $missing")
      check(Overlap.default.toString == "true", s"the default is ${Overlap.default}")

  test("the Overlap rule agrees with the drawings of each viz-js engine and of the Manual mode, with new instances"):
    // The Diagram test above skips sfdp, because one instance gives a new drawing for each render. Here each drawing
    // gets its own instance. viz-js dot draws the Hierarchical engine as Graphviz does.
    val cases = Layout.values.toList.map(e => (Drawing(Drawer.ofEngine(e), Mode.Auto), List("layout" -> e.toString))) :+
      (manual, Nil)
    checked:
      oneByOne(cases): (d, layout) =>
        val base = layout ++ overlap.probe.base
        mismatchF(fresh, overlap, diagramContext(d, base, Probe.arrows), s"$d", extra => drawnText(d, base ++ extra, Probe.arrows))
      .map(_.flatten.toList)

  test("with no Overlap value, each engine draws Overlap.drawnDefault, and fdp draws as none of the values"):
    // The row shows the effect of no value (`Overlap.noValueLabel`). A graph with overlaps (`sep=+40`), a new viz-js
    // instance for each drawing.
    def text(e: Layout, v: Option[String]) =
      Probe.diagramText(overlap.probe.base ++ List("layout" -> e.toString) ++ v.map("overlap" -> _).toList)
    checked:
      oneByOne(overlapEngines): e =>
        val drawer = Drawer.GraphvizViz(e)
        for
          none  <- fresh(text(e, None))
          drawn <- oneByOne(Overlap.values.toList.map(_.toString))(v => fresh(text(e, Some(v))).map(v -> _))
        yield
          val same = drawn.collect { case (v, d) if d.isDefined && d == none => v }.toSet
          Overlap.drawnDefault(drawer) match
            case Some(v) => Option.when(none.isEmpty || !same.contains(v.toString))(s"no value in $e does not draw as $v: $same")
            case None    => Option.when(none.isEmpty || same.nonEmpty)(s"no value in $e draws as $same")
      .map(_.flatten.toList)
