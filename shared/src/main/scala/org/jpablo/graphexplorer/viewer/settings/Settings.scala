package org.jpablo.graphexplorer.viewer.settings

import org.jpablo.graphexplorer.viewer.backends.mermaid.{MermaidBackground, MermaidFlowchartParser, MermaidFontFamily, MermaidFontSize, MermaidShape, MermaidShapes, MermaidTheme, toViewerGraph, viewerGraphToMermaidText}
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.*
import org.jpablo.graphexplorer.viewer.graph.{ViewerGraph, ViewerGraphElements}
import org.jpablo.graphexplorer.viewer.models.{AttributeId, Attributes, NodeId, ViewerNode}

import scala.collection.immutable.VectorMap

/** The values that show the effect of a setting in a drawing. The oracle test draws the element with `base`, and
  * again with `base` and each of `values`. The setting applies when one of the drawings differs (ADR 0005,
  * "Verification").
  *
  * An empty `values` means that a drawing cannot show the setting alone (the Engine row changes the drawer).
  *
  * @param byApp true when the app draws the setting and Graphviz ignores the value: a finish step of the viewer changes
  *              the drawing of Graphviz. The drawing of an engine alone does not show such a setting, so its oracle test
  *              draws with the app.
  */
final case class Probe(base: List[(String, String)], values: List[List[(String, String)]], byApp: Boolean = false)

object Probe:
  def apply(value: (String, String)*): Probe = Probe(Nil, value.toList.map(List(_)))

  /** The arrows of the diagram of a Diagram probe: parallel arrows and a loop, so that a setting that changes only
    * those shows.
    */
  val arrows: List[(String, String)] =
    List("a" -> "b", "a" -> "b", "a" -> "c", "b" -> "d", "c" -> "d", "d" -> "e", "a" -> "e", "e" -> "f", "c" -> "f", "f" -> "f", "a" -> "d")

  /** The structures of [[arrowsOf]]: with and without loops, and with and without parallel arrows. */
  val structures: List[Structure] =
    for l <- List(false, true); p <- List(false, true) yield Structure(loops = l, parallelArrows = p)

  /** The arrows of a Diagram probe with the structure `s`: [[arrows]] with no loop when `s` has none, and with no
    * parallel arrows when `s` has none. Only the loops and the parallel arrows of `s` count.
    */
  def arrowsOf(s: Structure): List[(String, String)] =
    val withLoop = if s.loops then arrows else arrows.filterNot((a, b) => a == b)
    if s.parallelArrows then withLoop else withLoop.distinct

  /** The places of the nodes of a Diagram probe in the Manual mode, in points. */
  val places: List[(String, (Int, Int))] =
    List("a" -> (0, 300), "b" -> (-100, 200), "c" -> (100, 200), "d" -> (0, 100), "e" -> (150, 50), "f" -> (50, 0))

  private def quote(v: String): String = "\"" + v.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

  private def attrs(as: Seq[(String, String)]): String = as.map((k, v) => s"$k=${quote(v)}").mkString(" ")

  /** The pseudo attribute of the Arrowheads row in a probe: `graphtype=graph` gives the text of an undirected graph.
    * The row changes the type of the graph (`digraph` or `graph`), and Graphviz has no attribute for it.
    */
  val graphType: String = GraphType.attrId.value

  /** The graph attributes `graph` with no [[graphType]], and the header and the edge operator of the graph. */
  private def typed(graph: Seq[(String, String)]): (Seq[(String, String)], String, String) =
    val directed = !graph.contains(graphType -> GraphType.graph.toString)
    (graph.filterNot(_._1 == graphType), if directed then "digraph" else "graph", if directed then "->" else "--")

  /** The DOT text of a Diagram probe with the graph attributes `graph` and the arrows `as`. */
  def diagramText(graph: Seq[(String, String)], as: List[(String, String)] = arrows): String =
    val (attrs, header, op) = typed(graph)
    val lines = attrs.map((k, v) => s"  $k=${quote(v)}") ++ as.map((s, t) => s"  $s $op $t")
    lines.mkString(s"$header G {\n", "\n", "\n}\n")

  /** The DOT text that the Manual mode draws for a Diagram probe: the graph attributes of the free layout, and a
    * pinned place for each node (as `FreeLayout.renderGraph` gives).
    */
  def manualText(graph: Seq[(String, String)], as: List[(String, String)] = arrows): String =
    val (attrs, header, op) = typed(graph)
    val pins  = places.map((n, p) => s"  $n [pos=${quote(s"${p._1},${p._2}!")}]")
    val lines = FreeLayoutAttributes.forRender(attrs).map((k, v) => s"  $k=${quote(v)}") ++ pins ++
      as.map((s, t) => s"  $s $op $t")
    lines.mkString(s"$header G {\n", "\n", "\n}\n")

  /** The graph attributes `graph` that a Mermaid flowchart keeps. After an edit, the app writes the graph as the text
    * of a flowchart (`viewerGraphToMermaidText`), and the next parse reads that text (`MermaidFlowchartParser`). Thus
    * a value that the text does not keep has no effect, also when Graphviz draws the flowchart. The node `a` gives the
    * flowchart a body.
    */
  def keptByFlowchart(graph: Seq[(String, String)]): List[(String, String)] =
    val a        = NodeId("a")
    val elements = ViewerGraphElements(
      nodes = VectorMap(a -> ViewerNode.nodeNoDefaults(a, Attributes.empty)),
      graphAttributes = Attributes.fromOrdered(graph.map((k, v) => AttributeId(k) -> AttrValue(v)))
    )
    val text = viewerGraphToMermaidText(ViewerGraph(elements))
    MermaidFlowchartParser.parse(text) match
      case Left(error)  => sys.error(s"the flowchart of the probe does not parse ($error):\n$text")
      case Right(graph) => toViewerGraph(graph).elements.graphAttributes.values.toList.map((k, v) => k.value -> v.toString)

  /** The DOT text of a node probe: one node with the shape `shape`, the label `text` and the attributes `node`. */
  def nodeText(shape: String, text: String, node: Seq[(String, String)], graph: Seq[(String, String)] = Nil): String =
    val g = graph.map((k, v) => s"  $k=${quote(v)}\n").mkString
    s"digraph G {\n$g  n [${attrs(("shape" -> shape) +: ("label" -> text) +: node)}]\n}\n"

/** The texts of the probes of the shape palette (ADR 0005, "Verification"). */
object ShapeProbe:
  /** The label of the node of a shape probe. */
  val label = "Node label"

  /** The DOT text of a shape probe: the node `n` with the shape `shape`, and an arrow to `m`. The arrow ends on the
    * outline of `n`, thus two shapes with no outline (`plaintext` and `plain`) draw differently too.
    */
  def dotText(shape: String, graph: Seq[(String, String)] = Nil): String =
    val g = graph.map((k, v) => s"  $k=\"$v\"\n").mkString
    s"digraph G {\n$g  n [shape=\"$shape\" label=\"$label\"]\n  n -> m\n}\n"

  /** The pairs of Graphviz shapes of the palette that draw the same figure: a `polygon` has 4 sides until the Sides row
    * changes it, thus it draws a box.
    */
  val sameDrawing: Set[Set[String]] = Set(Set("box", "polygon"))

/** The texts of the probes of the arrows and the groups (ADR 0005, "Verification"). */
object ElementProbe:
  private def quote(v: String): String = "\"" + v.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

  private def attrs(as: Seq[(String, String)]): String = as.map((k, v) => s"$k=${quote(v)}").mkString(" ")

  /** The nodes of a probe. */
  private val nodes = List("a", "b", "c", "d")

  /** The theme of the app for the arrows (`AttributesOps.defaultEdgeTheme`): a directed arrow has `dir=both`. */
  def edgeTheme(directed: Boolean): List[(String, String)] =
    ViewerGraph(tpe = GraphType.fromBoolean(directed)).defaultEdgeTheme.values.toList.map((k, v) => k.value -> v.toString)

  /** The DOT text of a probe with the graph attributes `graph` and the lines `body`. In the Manual mode, the text has
    * the graph attributes of the free layout and a pinned place for each node, as `FreeLayout.renderGraph` gives.
    */
  private def text(graph: Seq[(String, String)], body: Seq[String], directed: Boolean, manual: Boolean): String =
    val graphAttrs = if manual then FreeLayoutAttributes.forRender(graph) else graph
    val pins =
      if !manual then Nil
      else Probe.places.filter((n, _) => nodes.contains(n)).map((n, p) => s"$n [pos=${quote(s"${p._1},${p._2}!")}]")
    val lines = graphAttrs.map((k, v) => s"$k=${quote(v)}") ++ pins ++ body
    lines.mkString(if directed then "digraph G {\n  " else "graph G {\n  ", "\n  ", "\n}\n")

  /** The DOT text of an arrow probe: the arrow `a -> b` with the attributes `arrow`, and three other arrows. The
    * arrows have the theme of the app.
    */
  def arrowText(arrow: Seq[(String, String)], graph: Seq[(String, String)] = Nil, directed: Boolean = true, manual: Boolean = false): String =
    val op    = if directed then "->" else "--"
    val theme = s"edge [${attrs(edgeTheme(directed))}]"
    val probe = if arrow.isEmpty then s"a $op b" else s"a $op b [${attrs(arrow)}]"
    text(graph, List(theme, probe, s"a $op c", s"b $op d", s"c $op d", s"a $op d"), directed, manual)

  /** The arrow attributes of the cases of an arrow probe, and whether the graph is directed: a label, no text, an
    * external label only, each direction, an undirected graph, and the ends with no arrowhead.
    */
  val arrowCases: List[(List[(String, String)], Boolean)] =
    val label = "label" -> "Arrow label"
    List(
      List(label)                                              -> true,
      Nil                                                      -> true,
      List("xlabel" -> "X")                                    -> true,
      List(label, "dir" -> "forward")                          -> true,
      List(label, "dir" -> "back")                             -> true,
      List(label)                                              -> false,
      List(label, "arrowhead" -> "none")                       -> true,
      List(label, "arrowhead" -> "none", "arrowtail" -> "dot") -> true
    )

  /** The group attributes of the cases of a group probe: a cluster and a group that is not a cluster, with and without
    * a title.
    */
  val groupCases: List[List[(String, String)]] =
    for
      cluster <- List("true", "false")
      title   <- List(List("label" -> "Group label"), Nil)
    yield ("cluster" -> cluster) :: title

  /** `s` with only the probe values that the attributes `base` do not have already. None when no value is left: then
    * a drawing cannot show the setting (for example the option `arrowhead=none` on an arrow with `arrowhead=none`).
    */
  def newValues(s: Setting, base: Seq[(String, String)]): Option[Setting] =
    val values = s.probe.values.filterNot(_.forall(base.contains))
    Option.when(values.nonEmpty)(s.copy(probe = s.probe.copy(values = values)))

  /** The DOT text of a group probe: the group `k` of the nodes `a` and `b`, with the attributes `group`. The name `k`
    * is not a cluster name, so the `cluster` value of `group` decides.
    */
  def groupText(group: Seq[(String, String)], graph: Seq[(String, String)] = Nil, manual: Boolean = false): String =
    val g = group.map((k, v) => s"$k=${quote(v)}; ").mkString
    text(graph, List(s"subgraph k { ${g}a; b }", "a -> b", "a -> c", "b -> d", "c -> d"), directed = true, manual)

/** One setting that the UI offers: an attribute row of an element kind, or one option of the row.
  *
  * @param option a value of a choice row, for example `rounded` of the Corner row
  */
final case class Setting(kind: Kind, attr: DotAttribute[?], option: Option[String], probe: Probe):
  def id: AttributeId = attr.attrId

  /** The name in the golden file and in the messages: `node orientation`, `node cornerstyle=rounded`. */
  def name: String = s"${kind.noun} ${attr.attrId}${option.fold("")(o => s"=$o")}"

  /** The rule of the setting: the facts of Graphviz on the attribute, and the rules of the renderers. */
  def rule: Rule = Settings.ruleOf(kind, attr, option)

/** The registry of the settings (ADR 0005). The tests and the CLI read it.
  *
  * The rule of a setting has three parts:
  *   - the structural rules: the kind of the element, and a diagram with a graph;
  *   - the facts of Graphviz, on the attribute (`DotAttribute.appliesWhen`);
  *   - the rules of the renderers: the Manual mode (from [[FreeLayoutAttributes]]), Mermaid (from [[MermaidReads]])
  *     and the 3D view.
  */
object Settings:
  import Rule.{always, drawers, kinds, languages, notManual}

  private def setting(kind: Kind, attr: DotAttribute[?], probe: Probe, option: Option[String] = None) =
    Setting(kind, attr, option, probe)

  private def title = List("label" -> "Title")

  /** The base of an option of the gaps. */
  private def gap = List("crossings" -> "gap")

  /** The rows of the Diagram panel. */
  val diagram: List[Setting] =
    def d(attr: DotAttribute[?], probe: Probe) = setting(Kind.Diagram, attr, probe)
    List(
      d(Label, Probe("label" -> "Title")),
      d(RootGraphLabelLoc, Probe(title, List(List("labelloc" -> "t")))),
      d(LabelJust, Probe(title, List(List("labeljust" -> "l"), List("labeljust" -> "r")))),
      // The Engine row changes the drawer itself: no drawing can show it alone.
      d(Layout, Probe(Nil, Nil)),
      d(Rankdir, Probe("rankdir" -> "LR")),
      d(RankSep, Probe("ranksep" -> "1.5")),
      d(NodeSep, Probe("nodesep" -> "1.5")),
      // The nodes of the probe do not overlap. `sep` adds a margin around each node for the overlap removal, so that
      // the removal moves the nodes. With `overlap=true` (the default), the engine ignores `sep`.
      d(Overlap, Probe(List("sep" -> "+40"), List(List("overlap" -> "false"), List("overlap" -> "scale")))),
      d(Pad, Probe("pad" -> "0.5")),
      d(Splines, Probe("splines" -> "curved", "splines" -> "line", "splines" -> "polyline", "splines" -> "ortho")),
      d(Concentrate, Probe("concentrate" -> "true")),
      d(Fan, Probe("fan" -> "true").copy(byApp = true)),
      d(Crossings, Probe("crossings" -> "gap").copy(byApp = true)),
      d(GapWidth, Probe(gap, List(List("gapwidth" -> "6"))).copy(byApp = true)),
      d(GapOpacity, Probe(gap, List(List("gapopacity" -> "0.3"))).copy(byApp = true)),
      d(GapGroups, Probe(gap, List(List("gapgroups" -> "true"))).copy(byApp = true)),
      d(BgColor, Probe("bgcolor" -> "#ffff00")),
      // The Arrowheads row changes the type of the graph, not an attribute (see `Probe.graphType`).
      d(GraphType, Probe(Probe.graphType -> GraphType.graph.toString)),
      // The rows that only Mermaid reads: the init directive of the flowchart (`MermaidInitDirective`).
      d(MermaidTheme, Probe("mermaid_theme" -> "dark", "mermaid_theme" -> "forest")),
      d(MermaidFontFamily, Probe("mermaid_fontFamily" -> "Courier New")),
      d(MermaidFontSize, Probe("mermaid_fontSize" -> "24")),
      d(MermaidBackground, Probe("mermaid_background" -> "#ffff00"))
    )

  /** The rows of the node toolbar, and the options of its Corner row. */
  val node: List[Setting] =
    def n(attr: DotAttribute[?], probe: Probe, option: Option[String] = None) = setting(Kind.Node, attr, probe, option)
    List(
      n(Label, Probe("label" -> "Other text")),
      n(Shape, Probe("shape" -> "hexagon", "shape" -> "box")),
      // The Shape row of a Mermaid flowchart that Mermaid draws. Its options are in `shapes`.
      n(MermaidShape, Probe("mermaid_shape" -> "doc")),
      n(CornerStyle, Probe("style" -> "rounded", "style" -> "diagonals")),
      n(CornerStyle, Probe("style" -> "rounded"), Some("rounded")),
      n(CornerStyle, Probe("style" -> "diagonals"), Some("diagonals")),
      n(FillColor, Probe(Nil, List(List("style" -> "filled", "fillcolor" -> "red")))),
      n(Color, Probe("color" -> "red")),
      n(BorderStyle, Probe("style" -> "dashed")),
      n(PenWidth, Probe("penwidth" -> "3")),
      n(NodeLabelLoc, Probe(List("height" -> "2"), List(List("labelloc" -> "t"), List("labelloc" -> "b")))),
      n(FontColor, Probe("fontcolor" -> "red")),
      n(FontName, Probe("fontname" -> "Courier")),
      n(FontSize, Probe("fontsize" -> "20")),
      n(InvisibleStyle, Probe("style" -> "invis")),
      n(XLabel, Probe("xlabel" -> "X")),
      n(Sides, Probe("sides" -> "7")),
      n(Regular, Probe("regular" -> "true")),
      n(Orientation, Probe("orientation" -> "30")),
      n(Peripheries, Probe("peripheries" -> "3")),
      n(FixedSize, Probe("fixedsize" -> "true")),
      n(Width, Probe("width" -> "5")),
      n(Height, Probe("height" -> "3")),
      n(URL, Probe("URL" -> "https://example.com"))
    )

  /** The rows of the arrow toolbar, and the options of its Style, Head and Tail rows. Mermaid draws only some
    * options of these rows (see [[MermaidReads.readsOption]]).
    */
  val arrow: List[Setting] =
    def a(attr: DotAttribute[?], probe: Probe, option: Option[String] = None) = setting(Kind.Arrow, attr, probe, option)
    def options[A](attr: DotAttributeEnum[A], values: Seq[A]) =
      values.filter(_.toString != attr.default.toString).map(v => a(attr, Probe(attr.attrId.value -> v.toString), Some(v.toString)))
    List(
      a(Label, Probe("label" -> "Other text")),
      a(Color, Probe("color" -> "red")),
      a(EdgeStyle, Probe("style" -> "dashed", "style" -> "bold")),
      a(PenWidth, Probe("penwidth" -> "3")),
      a(Dir, Probe("dir" -> "forward", "dir" -> "back", "dir" -> "none")),
      a(ArrowTail, Probe("arrowtail" -> "dot", "arrowtail" -> "box")),
      a(ArrowHead, Probe("arrowhead" -> "dot")),
      a(FontColor, Probe("fontcolor" -> "red")),
      a(FontName, Probe("fontname" -> "Courier")),
      a(FontSize, Probe("fontsize" -> "20")),
      a(Decorate, Probe("decorate" -> "true")),
      a(Constraint, Probe("constraint" -> "false")),
      // twopi reads only weight=0: the arrow then does not count for the radial tree.
      a(Weight, Probe("weight" -> "10", "weight" -> "0")),
      a(ArrowSize, Probe("arrowsize" -> "2")),
      a(XLabel, Probe("xlabel" -> "X", "xlabel" -> "Other text")),
      a(URL, Probe("URL" -> "https://example.com")),
      a(TailPort, Probe("tailport" -> "s", "tailport" -> "e")),
      a(HeadPort, Probe("headport" -> "n", "headport" -> "w"))
    ) ++ options(EdgeStyle, EdgeStyle.valuesWithLabel.map(_._2).toSeq) ++ options(ArrowHead, ArrowType.values.toSeq) ++
      options(ArrowTail, ArrowType.values.toSeq)

  /** The rows of the group toolbar. */
  val group: List[Setting] =
    def g(attr: DotAttribute[?], probe: Probe) = setting(Kind.Group, attr, probe)
    List(
      g(Label, Probe("label" -> "Other text")),
      g(CornerStyle, Probe("style" -> "rounded")),
      g(FillColor, Probe(Nil, List(List("style" -> "filled", "fillcolor" -> "red")))),
      g(PenColor, Probe("pencolor" -> "red")),
      g(BorderStyle, Probe("style" -> "dashed", "style" -> "dotted")),
      g(PenWidth, Probe("penwidth" -> "3")),
      g(ClusterLabelLoc, Probe("labelloc" -> "b")),
      g(LabelJust, Probe("labeljust" -> "l", "labeljust" -> "r")),
      g(FontColor, Probe("fontcolor" -> "red")),
      g(FontName, Probe("fontname" -> "Courier")),
      g(FontSize, Probe("fontsize" -> "20")),
      g(InvisibleStyle, Probe("style" -> "invis")),
      // One of the two values is the value of the group, and the other changes it.
      g(Cluster, Probe("cluster" -> "true", "cluster" -> "false")),
      g(Rank, Probe("rank" -> "same", "rank" -> "min")),
      g(URL, Probe("URL" -> "https://example.com"))
    )

  /** The options of the two Shape rows (ADR 0005, the shape palette): each Graphviz shape of the palette
    * (`Shape.palette`), and each Mermaid figure (`MermaidShapes.palette`). The rules say which ones the drawer and the
    * source language offer ([[MermaidReads.rule]]).
    */
  val shapes: List[Setting] =
    Shape.palette.map(s => setting(Kind.Node, Shape, Probe("shape" -> s.toString), Some(s.toString))) ++
      MermaidShapes.palette.map(p => setting(Kind.Node, MermaidShape, Probe("mermaid_shape" -> p.name), Some(p.name)))

  val all: List[Setting] = diagram ++ node ++ shapes ++ arrow ++ group

  /** The structural rules: the kind of the element, and a diagram with a graph. */
  private def structural(kind: Kind): Rule =
    languages(Language.Dot, Language.MermaidFlowchart) && kinds(kind)

  /** The rules of the Manual mode (ADR 0004).
    *
    * For a graph attribute:
    *   - The free layout replaces or drops the attribute ([[FreeLayoutAttributes]]).
    *   - Else the engine of the free layout does not read it: the Manual mode places the nodes, and Arrange gives the
    *     engine of the source back. The facts of the attribute decide this, with the drawer of the Manual mode.
    *
    * For an attribute of an element, the free layout pins each node. Thus an attribute that the engine of the free
    * layout does not read (for example the constraint of an arrow, or the rank of a group) is suspended in the same
    * way: it only places the nodes in the other engines.
    */
  private def manual(kind: Kind, attr: DotAttribute[?], facts: Rule): Rule =
    val id       = attr.attrId.value
    val inManual = Context(kind, Language.Dot, Mode.Auto, Drawer.ofEngine(FreeLayoutAttributes.engine))
    val placed   = facts.check(inManual).exists(_.dim == Dim.Drawer)
    if kind == Kind.Diagram && FreeLayoutAttributes.replaced.exists(_._1 == id) then
      notManual(FreeLayoutAttributes.replacedReason(id))
    else if kind == Kind.Diagram && FreeLayoutAttributes.dropped.contains(id) then notManual(FreeLayoutAttributes.droppedReason)
    else if placed then notManual("The Manual mode places the nodes.")
    else always

  /** The rule of Mermaid: Mermaid draws only the attributes and the options that its printer writes, and the shapes
    * of its shape table ([[MermaidReads.rule]]).
    */
  private def mermaid(kind: Kind, attr: DotAttribute[?], option: Option[String]): Rule =
    MermaidReads.rule(kind, attr, option)

  /** The facts of Graphviz for each setting of a kind: patchwork draws no arrows. */
  private def kindFacts(kind: Kind): Rule = kind match
    case Kind.Arrow => Rule.enginesDraw(_ != Layout.patchwork, "arrows")
    case _          => always

  /** The rule of the 3D view: it draws the nodes, the arrows and their labels, and no other attribute. */
  private def threeD(attr: DotAttribute[?]): Rule =
    if attr.attrId.value == Label.attrId.value then always else drawers(_ != Drawer.ThreeD, "this setting")

  /** The rule of the attribute `attr` on an element of kind `kind`. An attribute with no entry in the registry gets
    * the structural rules and its own facts (`DotAttribute.appliesWhen`).
    */
  def ruleOf(kind: Kind, attr: DotAttribute[?], option: Option[String] = None): Rule =
    val facts = kindFacts(kind) && option.fold(attr.appliesWhenOn(kind))(attr.optionAppliesWhenOn(kind, _))
    if !all.exists(s => s.kind == kind && s.id.value == attr.attrId.value) then structural(kind) && facts
    else structural(kind) && manual(kind, attr, facts) && facts && mermaid(kind, attr, option) && threeD(attr)

  /** The options of the row `attr` of the kind `kind` in the registry. */
  def optionsOf(kind: Kind, attr: DotAttribute[?]): List[Setting] =
    all.filter(s => s.kind == kind && s.id.value == attr.attrId.value && s.option.isDefined)

  /** The options of the row `attr` that apply in the context `c`, in the order of the registry. */
  def offered(kind: Kind, attr: DotAttribute[?], c: Context): List[String] =
    optionsOf(kind, attr).filter(_.rule.effect(c).applies).flatMap(_.option)

  /** The effect of a row on the elements of a selection, one context for each element (law 4). */
  def effect(kind: Kind, attr: DotAttribute[?], contexts: Seq[Context]): SelectionEffect =
    val rule = ruleOf(kind, attr)
    SelectionEffect.of(contexts.map(rule.effect))
