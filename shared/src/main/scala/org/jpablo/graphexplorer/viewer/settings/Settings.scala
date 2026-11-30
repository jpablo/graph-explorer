package org.jpablo.graphexplorer.viewer.settings

import org.jpablo.graphexplorer.viewer.formats.dot.attributes.*
import org.jpablo.graphexplorer.viewer.models.AttributeId

/** The values that show the effect of a setting in a drawing. The oracle test draws the element with `base`, and
  * again with `base` and each of `values`. The setting applies when one of the drawings differs (ADR 0005,
  * "Verification").
  *
  * An empty `values` means that a drawing cannot show the setting alone (the Engine row changes the drawer).
  */
final case class Probe(base: List[(String, String)], values: List[List[(String, String)]])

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

  /** The DOT text of a Diagram probe with the graph attributes `graph` and the arrows `as`. */
  def diagramText(graph: Seq[(String, String)], as: List[(String, String)] = arrows): String =
    val lines = graph.map((k, v) => s"  $k=${quote(v)}") ++ as.map((s, t) => s"  $s -> $t")
    lines.mkString("digraph G {\n", "\n", "\n}\n")

  /** The DOT text that the Manual mode draws for a Diagram probe: the graph attributes of the free layout, and a
    * pinned place for each node (as `FreeLayout.renderGraph` gives).
    */
  def manualText(graph: Seq[(String, String)], as: List[(String, String)] = arrows): String =
    val pins  = places.map((n, p) => s"  $n [pos=${quote(s"${p._1},${p._2}!")}]")
    val lines = FreeLayoutAttributes.forRender(graph).map((k, v) => s"  $k=${quote(v)}") ++ pins ++
      as.map((s, t) => s"  $s -> $t")
    lines.mkString("digraph G {\n", "\n", "\n}\n")

  /** The DOT text of a node probe: one node with the shape `shape`, the label `text` and the attributes `node`. */
  def nodeText(shape: String, text: String, node: Seq[(String, String)], graph: Seq[(String, String)] = Nil): String =
    val g = graph.map((k, v) => s"  $k=${quote(v)}\n").mkString
    s"digraph G {\n$g  n [${attrs(("shape" -> shape) +: ("label" -> text) +: node)}]\n}\n"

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
      d(Pad, Probe("pad" -> "0.5")),
      d(Splines, Probe("splines" -> "curved", "splines" -> "line", "splines" -> "polyline", "splines" -> "ortho")),
      d(Concentrate, Probe("concentrate" -> "true")),
      d(BgColor, Probe("bgcolor" -> "#ffff00"))
    )

  /** The rows of the node toolbar, and the options of its Corner row. */
  val node: List[Setting] =
    def n(attr: DotAttribute[?], probe: Probe, option: Option[String] = None) = setting(Kind.Node, attr, probe, option)
    List(
      n(Label, Probe("label" -> "Other text")),
      n(Shape, Probe("shape" -> "hexagon", "shape" -> "box")),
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

  val all: List[Setting] = diagram ++ node

  /** The structural rules: the kind of the element, and a diagram with a graph. */
  private def structural(kind: Kind): Rule =
    languages(Language.Dot, Language.MermaidFlowchart) && kinds(kind)

  /** The rules of the Manual mode for a graph attribute (ADR 0004).
    *
    *   - The free layout replaces or drops the attribute ([[FreeLayoutAttributes]]).
    *   - Else the engine of the free layout does not read it: the Manual mode places the nodes, and Arrange gives the
    *     engine of the source back. The facts of the attribute decide this, with the drawer of the Manual mode.
    */
  private def manual(kind: Kind, attr: DotAttribute[?], facts: Rule): Rule =
    val id = attr.attrId.value
    if kind != Kind.Diagram then always
    else if FreeLayoutAttributes.replaced.exists(_._1 == id) then notManual(FreeLayoutAttributes.replacedReason(id))
    else if FreeLayoutAttributes.dropped.contains(id) then notManual(FreeLayoutAttributes.droppedReason)
    else
      val inManual = Context(kind, Language.Dot, Mode.Auto, Drawer.ofEngine(FreeLayoutAttributes.engine))
      if facts.check(inManual).exists(_.dim == Dim.Drawer) then notManual("The Manual mode places the nodes.")
      else always

  /** The rule of Mermaid: Mermaid draws only the attributes that its printer writes ([[MermaidReads]]). */
  private def mermaid(kind: Kind, attr: DotAttribute[?]): Rule =
    if MermaidReads.reads(kind, attr.attrId) then always
    else drawers(_ != Drawer.Mermaid, "this setting")

  /** The rule of the 3D view: it draws the nodes, the arrows and their labels, and no other attribute. */
  private def threeD(attr: DotAttribute[?]): Rule =
    if attr.attrId.value == Label.attrId.value then always else drawers(_ != Drawer.ThreeD, "this setting")

  /** The rule of the attribute `attr` on an element of kind `kind`. An attribute with no entry in the registry gets
    * the structural rules and its own facts (`DotAttribute.appliesWhen`).
    */
  def ruleOf(kind: Kind, attr: DotAttribute[?], option: Option[String] = None): Rule =
    val facts = option.fold(attr.appliesWhen)(attr.optionAppliesWhen)
    if !all.exists(s => s.kind == kind && s.id.value == attr.attrId.value) then structural(kind) && facts
    else structural(kind) && manual(kind, attr, facts) && facts && mermaid(kind, attr) && threeD(attr)

  /** The effect of a row on the elements of a selection, one context for each element (law 4). */
  def effect(kind: Kind, attr: DotAttribute[?], contexts: Seq[Context]): SelectionEffect =
    val rule = ruleOf(kind, attr)
    SelectionEffect.of(contexts.map(rule.effect))
