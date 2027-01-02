package org.jpablo.graphexplorer.viewer.settings

import org.jpablo.graphexplorer.viewer.backends.DiagramFormat
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{Label, Layout, Shape}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.{Arrow as ViewerArrow, ArrowId, AttributeId, Attributes, ElementId, GroupId, NodeId}

/** What draws the diagram, after the renderer choice (ADR 0005). */
enum Drawer derives CanEqual:
  /** The `dot` engine: the Scala port of Graphviz. */
  case GraphvizPort

  /** Another engine of Graphviz, drawn by viz-js. The Manual mode draws with `neato`. */
  case GraphvizViz(engine: Layout)

  case Mermaid
  case ThreeD

  /** The PlantUML engine (M.17). It draws only a PlantUML source, which has no graph. */
  case PlantUML

  /** The name of the drawer in a reason: "The Radial engine", "Mermaid". */
  def name: String = this match
    case GraphvizPort        => "The Hierarchical engine"
    case GraphvizViz(engine) => s"The ${Drawer.engineLabel(engine)} engine"
    case Mermaid             => "Mermaid"
    case ThreeD              => "The 3D view"
    case PlantUML            => "PlantUML"

object Drawer:
  /** Each drawer that can draw a graph. A rule offers a change to one of them as a fix. viz-js `dot` is not one: the
    * port draws `dot`. [[PlantUML]] is not one: it draws only its own source, so it cannot draw the graph of a
    * diagram.
    */
  val all: List[Drawer] =
    GraphvizPort :: Layout.values.toList.filter(_ != Layout.dot).map(GraphvizViz(_)) ::: List(Mermaid, ThreeD)

  /** The drawer of a Graphviz engine. */
  def ofEngine(engine: Layout): Drawer =
    if engine == Layout.dot then GraphvizPort else GraphvizViz(engine)

  /** The drawer of the `layout` value of a source: no value and `dot` give the port. An unknown name also gives the
    * port.
    */
  def ofLayout(layout: Option[String]): Drawer =
    layout.map(_.trim.toLowerCase).flatMap(Layout.fromString).fold(GraphvizPort)(ofEngine)

  /** The label of an engine in the Engine row: "Hierarchical", "Radial". */
  def engineLabel(engine: Layout): String =
    Layout.valuesWithLabel.find(_._2 == engine).fold(engine.toString)(_._1)

/** Whether the Manual mode draws the diagram (ADR 0004). It is `Manual` only when the free layout draws: the drawer
  * is then `GraphvizViz(neato)`. A diagram with manual positions that Mermaid or the 3D view draws is `Auto`.
  */
enum Mode derives CanEqual:
  case Auto, Manual

/** The language of the source. A render-only kind of diagram (a Mermaid sequence diagram, each PlantUML diagram) has
  * no graph.
  */
enum Language derives CanEqual:
  case Dot, MermaidFlowchart, RenderOnly

object Language:
  def of(format: DiagramFormat, noGraph: Boolean): Language = format match
    case DiagramFormat.DOT                => Dot
    case DiagramFormat.Mermaid if noGraph => RenderOnly
    case DiagramFormat.Mermaid            => MermaidFlowchart
    // The app has no graph of a PlantUML source (M.17).
    case DiagramFormat.PlantUML => RenderOnly

/** The kind of element that a setting belongs to. */
enum Kind derives CanEqual:
  case Node, Arrow, Group, Diagram, Cell

  def noun: String = this match
    case Node    => "node"
    case Arrow   => "arrow"
    case Group   => "group"
    case Diagram => "diagram"
    case Cell    => "table cell"

/** The shape families of Graphviz (ADR 0005, "The rules, by area").
  *
  * The shapes of one family behave the same for the rules. A rule that needs one shape of a family names the shape
  * (`exceptShapes`, `onlyShapes`). The test renders one representative of each family, and each shape that a rule
  * names.
  */
enum ShapeFamily derives CanEqual:
  /** The rectangles: `box`, `rect`, `rectangle`, `square`. */
  case Box

  /** The polygons: `polygon`, `triangle` to `octagon`, the quadrilaterals, `egg`, `star`, the double and triple
    * octagons.
    */
  case Polygon

  case Ellipse
  case Circle
  case Point

  /** The shapes with no outline: `plaintext`, `none`, `plain`. */
  case Plain

  case Record

  /** The shapes with an outline of their own: the note family, the SBOL family, `underline`, `cylinder` and the M
    * shapes.
    */
  case Special

  /** The shapes of the family, in the order of the [[Shape]] enum. */
  def members: List[Shape] = Shape.values.toList.filter(ShapeFamily.of(_) == this)

  /** The shape that the tests render for the family. */
  def representative: Shape = this match
    case Box     => Shape.box
    case Polygon => Shape.hexagon
    case Ellipse => Shape.ellipse
    case Circle  => Shape.circle
    case Point   => Shape.point
    case Plain   => Shape.plaintext
    case Record  => Shape.record
    case Special => Shape.note

object ShapeFamily:
  def of(shape: Shape): ShapeFamily =
    import Shape.*
    shape match
      case `box` | `rectangle` | `rect` | `square` => Box
      case `polygon` | `pentagon` | `hexagon` | `septagon` | `octagon` | `triangle` | `diamond` | `star` |
          `invtriangle` | `invtrapezium` | `invhouse` | `trapezium` | `parallelogram` | `house` | `doubleoctagon` |
          `tripleoctagon` | `egg` =>
        Polygon
      case `ellipse` | `oval`                => Ellipse
      case `circle` | `doublecircle`         => Circle
      case `point`                           => Point
      case `none` | `plaintext` | `plain`    => Plain
      case `record` | `Mrecord`              => Record
      case `Mdiamond` | `Msquare` | `Mcircle` | `underline` | `box3d` | `cylinder` | `note` | `tab` | `folder` |
          `rarrow` | `larrow` | `component` | `signature` | `assembly` | `promoter` | `lpromoter` | `rpromoter` |
          `cds` | `terminator` | `utr` | `insulator` | `ribosite` | `rnastab` | `proteasesite` | `proteinstab` |
          `primersite` | `restrictionsite` | `fivepoverhang` | `threepoverhang` | `noverhang` =>
        Special

/** The facts of the drawn graph that a rule can read (ADR 0005). Only the Diagram has them.
  *
  * The engines other than the Hierarchical one do not move the nodes with the node gap (`nodesep`). They use it only
  * for loops and parallel arrows. Merge parallel (`concentrate`) merges only the arrows that join the same two nodes in
  * these engines. The Hierarchical engine also merges the arrows that share an end (viz-js 3.14, Graphviz 13).
  *
  * @param loops          the graph has an arrow from a node to the same node
  * @param parallelArrows the graph has two arrows between the same two ends, in the same or in opposite directions.
  *                       An end is a node and its port. Graphviz draws these arrows as one group.
  * @param nodePairs      the graph has two arrows that join the same two nodes, but not at the same ends: the ports
  *                       are different, or the two arrows are loops on one node. See [[sameNodes]].
  * @param sharedEnds     a node is the tail of two arrows, or the head of two arrows. A loop does not count.
  * @param ports          an arrow between two different nodes has a port
  */
final case class Structure(
    loops:          Boolean,
    parallelArrows: Boolean,
    nodePairs:      Boolean = false,
    sharedEnds:     Boolean = false,
    ports:          Boolean = false
) derives CanEqual:
  def any: Boolean = loops || parallelArrows

  /** Two arrows join the same two nodes, at any ports, in the same or in opposite directions. Two loops on one node
    * count. Parallel arrows always join the same two nodes.
    */
  def sameNodes: Boolean = parallelArrows || nodePairs

object Structure:
  /** A graph with no loop and no parallel arrows. The context of an element other than the Diagram has this value. */
  val none: Structure = Structure(loops = false, parallelArrows = false)

  /** Each value of the dimension. */
  val all: List[Structure] =
    val bools = List(false, true)
    for l <- bools; p <- bools; n <- bools; s <- bools; ps <- bools yield Structure(l, p, n, s, ps)

  /** The structure of the arrows of `graph`. */
  def of(graph: ViewerGraph): Structure =
    val arrows = graph.arrows.values.toList
    val (selfArrows, between) = arrows.partition(a => a.source == a.target)
    def port(p: Option[String]): String = p.getOrElse("")
    // Graphviz puts two arrows in one group when they have the same two ends, in either direction (`equivEdge`).
    def ends(a: ViewerArrow): ((String, String), (String, String)) =
      val tail = (a.source.value, port(a.drawnSourcePort))
      val head = (a.target.value, port(a.drawnTargetPort))
      if Ordering[(String, String)].lteq(tail, head) then (tail, head) else (head, tail)
    def nodes(a: ViewerArrow): Set[String] = Set(a.source.value, a.target.value)
    val allEnds = between.map(ends)
    def repeats[A](as: List[A]): Boolean = as.distinct.size < as.size
    Structure(
      loops = selfArrows.nonEmpty,
      parallelArrows = repeats(allEnds),
      nodePairs = repeats(selfArrows.map(_.source)) || between.groupBy(nodes).values.exists(g => g.map(ends).distinct.size > 1),
      sharedEnds = repeats(between.map(_.source)) || repeats(between.map(_.target)),
      ports = between.exists(a => port(a.drawnSourcePort).nonEmpty || port(a.drawnTargetPort).nonEmpty)
    )

/** The routing of the arrows (`splines`), as Graphviz reads the value (`setEdgeType` and `edgeType` in
  * `lib/common/utils.c`).
  */
enum Routing derives CanEqual:
  /** The attribute has no value: the default of the engine. For each engine except `dot`, the default is `Line`. */
  case Default
  case NoArrows, Line, Curved, Polyline, Spline, Ortho, Compound

  /** False when Graphviz draws no arrows. */
  def drawsArrows: Boolean = this != NoArrows

object Routing:
  /** The routing of a `splines` value. An unknown name gives the default of the engine, as in Graphviz. */
  def of(value: Option[String]): Routing = value match
    case None     => Default
    case Some("") => NoArrows
    case Some(s)  =>
      s.head match
        case '0'            => Line
        case c if c.isDigit => Spline
        case _ =>
          s.toLowerCase match
            case "false" | "line" | "no"   => Line
            case "spline" | "true" | "yes" => Spline
            case "curved"                  => Curved
            case "compound"                => Compound
            case "none"                    => NoArrows
            case "ortho"                   => Ortho
            case "polyline"                => Polyline
            case _                         => Default

/** The boolean that the text `s` means in Graphviz (`mapBool` in `lib/common/utils.c`): `true`, `yes`, `false`, `no`, or a
  * number. The number 0 is `false`. None for another text.
  */
def graphvizBoolOf(s: String): Option[Boolean] =
  s.toLowerCase match
    case "true" | "yes" => Some(true)
    case "false" | "no" => Some(false)
    case _              => s.takeWhile(_.isDigit).toIntOption.map(_ != 0)

/** A boolean value of Graphviz ([[graphvizBoolOf]]). Another text, and no value, give `false`. */
def graphvizBool(value: Option[String]): Boolean = value.flatMap(graphvizBoolOf).getOrElse(false)

/** What decides the effect of a setting (ADR 0005, "The context").
  *
  * The fields are in the order of the dimensions ([[Dim]]).
  *
  * @param structure the loops and the parallel arrows of the drawn graph. Only the Diagram has them.
  * @param shape     the effective shape of a node: its own `shape`, else the `node [...]` defaults, else the theme of
  *                  the app. Another kind of element has no shape.
  * @param values    the effective values of the element, by attribute
  */
final case class Context(
    kind:      Kind,
    language:  Language,
    mode:      Mode,
    drawer:    Drawer,
    structure: Structure = Structure.none,
    shape:     Option[Shape] = None,
    values:    Map[AttributeId, String] = Map.empty
):
  def family: Option[ShapeFamily] = shape.map(ShapeFamily.of)

/** The drawer and the mode of a diagram. */
final case class Drawing(drawer: Drawer, mode: Mode) derives CanEqual

object Drawing:
  /** What draws a diagram (law 5). The UI, the renderer and the CLI use this function.
    *
    * @param format   the language of the source
    * @param selected the id of the renderer that the person selected, if any
    * @param noGraph  true for a kind of diagram with no graph
    * @param manual   true when the diagram is in the Manual mode (ADR 0004)
    * @param threeD   true when the 3D view shows
    * @param layout   the `layout` value of the source
    */
  def of(
      format:   DiagramFormat,
      selected: Option[String],
      noGraph:  Boolean,
      manual:   Boolean,
      threeD:   Boolean,
      layout:   Option[String]
  ): Drawing =
    RendererChoice.forDiagram(format, selected, noGraph, manual) match
      case _ if threeD && !noGraph => Drawing(Drawer.ThreeD, Mode.Auto)
      case RendererChoice.Mermaid  => Drawing(Drawer.Mermaid, Mode.Auto)
      case RendererChoice.PlantUML => Drawing(Drawer.PlantUML, Mode.Auto)
      case RendererChoice.Graphviz =>
        if manual then Drawing(Drawer.ofEngine(FreeLayoutAttributes.engine), Mode.Manual)
        else Drawing(Drawer.ofLayout(layout), Mode.Auto)

/** The renderers of the app, by id (ADR 0002).
  *
  * @param drawsAGraph true for a renderer that can draw the graph of any diagram. A person can select only such a
  *                    renderer for a diagram.
  */
enum RendererChoice(val id: String, val drawsAGraph: Boolean) derives CanEqual:
  case Graphviz extends RendererChoice("graphviz", drawsAGraph = true)
  case Mermaid  extends RendererChoice("mermaid", drawsAGraph = true)

  /** The PlantUML engine (M.17). It draws only a PlantUML source: it has no graph to draw. */
  case PlantUML extends RendererChoice("plantuml", drawsAGraph = false)

object RendererChoice:
  /** The renderer of a language. */
  def of(format: DiagramFormat): RendererChoice = format match
    case DiagramFormat.DOT      => Graphviz
    case DiagramFormat.Mermaid  => Mermaid
    case DiagramFormat.PlantUML => PlantUML

  /** The renderer that a person can select with this id. A renderer that cannot draw a graph is not a selection, as
    * in `DiagramLanguages.rendererById` (viewer), which looks only in the renderers of the select.
    */
  def byId(id: String): Option[RendererChoice] = values.find(c => c.drawsAGraph && c.id == id)

  /** The rule of the renderer choice, for any type of renderer `R`. [[Drawing.of]] and `DiagramLanguages.rendererFor`
    * (viewer) both use it, so the two cannot drift.
    *
    * A kind of diagram with no graph has only the renderer of its language. Else the renderer that the person
    * selected wins. Else the Manual mode goes to `freeLayout`, and each other diagram to the renderer of its language.
    */
  def choose[R](ofLanguage: R, selected: Option[R], freeLayout: R, noGraph: Boolean, manual: Boolean): R =
    if noGraph then ofLanguage
    else selected.getOrElse(if manual then freeLayout else ofLanguage)

  /** The renderer that draws a diagram. An unknown id counts as no selection. */
  def forDiagram(format: DiagramFormat, selected: Option[String], noGraph: Boolean, manual: Boolean): RendererChoice =
    choose(of(format), selected.flatMap(byId), Graphviz, noGraph, manual)

/** The contexts of the elements of a graph. */
object Contexts:
  /** The context of the diagram: the root graph and its attributes.
    *
    * In the Manual mode, the values are the values that the free layout draws ([[FreeLayoutAttributes.forRender]]).
    * For example, the free layout always routes with `splines=true`.
    *
    * @param drawn the graph that the canvas draws (with the hidden elements removed and the groups collapsed). The
    *              structure comes from it.
    */
  def diagram(drawing: Drawing, language: Language, graph: ViewerGraph, drawn: Option[ViewerGraph] = None): Context =
    of(drawing, language, Kind.Diagram).copy(
      structure = Structure.of(drawn.getOrElse(graph)),
      values = diagramValues(drawing.mode, strings(graph.elements.graphAttributes))
    )

  /** The effective values of the root graph with the graph attributes `source`. The Manual mode draws the values of
    * [[FreeLayoutAttributes.forRender]].
    */
  def diagramValues(mode: Mode, source: Map[AttributeId, String]): Map[AttributeId, String] =
    if mode != Mode.Manual then source
    else FreeLayoutAttributes.forRender(source.toSeq.map((k, v) => k.value -> v)).map((k, v) => AttributeId(k) -> v).toMap

  /** The context of an element of `graph`. None for an id that the graph does not have.
    *
    * A node gets its effective attributes: the theme of the app, then the `node [...]` defaults, then its own
    * attributes (as the canvas draws it, see `AttributesOps.withDefaultTheme`). A node with no `label` shows its name
    * (`\N` in DOT). An unknown shape name counts as `box`, as Graphviz draws it. Patchwork draws each node as a box.
    *
    * An arrow gets its effective attributes in the same order: the theme of the app (`AttributesOps.defaultEdgeTheme`:
    * the app draws a directed arrow with `dir=both`), then the `edge [...]` defaults, then its own attributes.
    */
  def element(drawing: Drawing, language: Language, graph: ViewerGraph, id: ElementId): Option[Context] =
    id match
      case n: NodeId =>
        graph.nodes.get(n).map: node =>
          val attrs = strings(graph.defaultNodeTheme ++ graph.elements.defaultNodeAttributes ++ node.attributes)
          val shape =
            if drawing.drawer == Drawer.GraphvizViz(Layout.patchwork) then Shape.box
            else attrs.get(Shape.attrId).flatMap(Shape.fromString).getOrElse(Shape.box)
          of(drawing, language, Kind.Node).copy(
            shape = Some(shape),
            values = attrs.updatedWith(Label.attrId)(_.orElse(Some(n.value)))
          )
      case a: ArrowId =>
        graph.arrows.get(a).map: arrow =>
          val attrs = graph.defaultEdgeTheme ++ graph.elements.defaultArrowAttributes ++ arrow.attributes
          of(drawing, language, Kind.Arrow).copy(values = strings(attrs))
      case g: GroupId => graph.groups.get(g).map(group => of(drawing, language, Kind.Group).copy(values = strings(group.attributes)))

  private def strings(attrs: Attributes): Map[AttributeId, String] = attrs.values.map((k, v) => k -> v.toString)

  /** A context with no element: for example a table cell. */
  def of(drawing: Drawing, language: Language, kind: Kind): Context =
    Context(kind, language, drawing.mode, drawing.drawer)
