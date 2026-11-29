package org.jpablo.graphexplorer.viewer.settings

import org.jpablo.graphexplorer.viewer.backends.DiagramFormat
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{Layout, Shape}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.{AttributeId, ElementId}

/** What draws the diagram, after the renderer choice (ADR 0005). */
enum Drawer derives CanEqual:
  /** The `dot` engine: the Scala port of Graphviz. */
  case GraphvizPort

  /** Another engine of Graphviz, drawn by viz-js. The Manual mode draws with `neato`. */
  case GraphvizViz(engine: Layout)

  case Mermaid
  case ThreeD

  /** The name of the drawer in a reason: "The Radial engine", "Mermaid". */
  def name: String = this match
    case GraphvizPort        => "The Hierarchical engine"
    case GraphvizViz(engine) => s"The ${Drawer.engineLabel(engine)} engine"
    case Mermaid             => "Mermaid"
    case ThreeD              => "The 3D view"

object Drawer:
  /** Each drawer that the app has. viz-js `dot` is not one: the port draws `dot`. */
  val all: List[Drawer] =
    GraphvizPort :: Layout.values.toList.filter(_ != Layout.dot).map(GraphvizViz(_)) ::: List(Mermaid, ThreeD)

  /** The drawer of a Graphviz engine. */
  def ofEngine(engine: Layout): Drawer =
    if engine == Layout.dot then GraphvizPort else GraphvizViz(engine)

  /** The drawer of the `layout` value of a source: no value and `dot` give the port. An unknown name also gives the
    * port.
    */
  def ofLayout(layout: Option[String]): Drawer = ???

  /** The label of an engine in the Engine row: "Hierarchical", "Radial". */
  def engineLabel(engine: Layout): String =
    Layout.valuesWithLabel.find(_._2 == engine).fold(engine.toString)(_._1)

/** Whether the Manual mode draws the diagram (ADR 0004). It is `Manual` only when the free layout draws: the drawer
  * is then `GraphvizViz(neato)`. A diagram with manual positions that Mermaid or the 3D view draws is `Auto`.
  */
enum Mode derives CanEqual:
  case Auto, Manual

/** The language of the source. A render-only kind of diagram (a Mermaid sequence diagram) has no graph. */
enum Language derives CanEqual:
  case Dot, MermaidFlowchart, MermaidRenderOnly

object Language:
  def of(format: DiagramFormat, noGraph: Boolean): Language = ???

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
  def of(shape: Shape): ShapeFamily = ???

/** What decides the effect of a setting (ADR 0005, "The context").
  *
  * The fields are in the order of the dimensions ([[Dim]]).
  *
  * @param shape  the effective shape of a node: its own `shape`, else the `node [...]` defaults, else the theme of the
  *               app. Another kind of element has no shape.
  * @param values the effective values of the element, by attribute
  */
final case class Context(
    kind:     Kind,
    language: Language,
    mode:     Mode,
    drawer:   Drawer,
    shape:    Option[Shape] = None,
    values:   Map[AttributeId, String] = Map.empty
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
  ): Drawing = ???

/** The renderers of the app, by id (ADR 0002). */
enum RendererChoice(val id: String) derives CanEqual:
  case Graphviz extends RendererChoice("graphviz")
  case Mermaid  extends RendererChoice("mermaid")

object RendererChoice:
  /** The renderer of a language. */
  def of(format: DiagramFormat): RendererChoice = ???

  def byId(id: String): Option[RendererChoice] = values.find(_.id == id)

  /** The rule of the renderer choice, for any type of renderer `R`. [[Drawing.of]] and `DiagramLanguages.rendererFor`
    * (viewer) both use it, so the two cannot drift.
    *
    * A kind of diagram with no graph has only the renderer of its language. Else the renderer that the person
    * selected wins. Else the Manual mode goes to `freeLayout`, and each other diagram to the renderer of its language.
    */
  def choose[R](ofLanguage: R, selected: Option[R], freeLayout: R, noGraph: Boolean, manual: Boolean): R = ???

  /** The renderer that draws a diagram. An unknown id counts as no selection. */
  def forDiagram(format: DiagramFormat, selected: Option[String], noGraph: Boolean, manual: Boolean): RendererChoice =
    choose(of(format), selected.flatMap(byId), Graphviz, noGraph, manual)

/** The contexts of the elements of a graph. */
object Contexts:
  /** The context of the diagram: the root graph and its attributes. */
  def diagram(drawing: Drawing, language: Language, graph: ViewerGraph): Context = ???

  /** The context of an element of `graph`. None for an id that the graph does not have. */
  def element(drawing: Drawing, language: Language, graph: ViewerGraph, id: ElementId): Option[Context] = ???

  /** A context with no element: for example a table cell. */
  def of(drawing: Drawing, language: Language, kind: Kind): Context =
    Context(kind, language, drawing.mode, drawing.drawer)
