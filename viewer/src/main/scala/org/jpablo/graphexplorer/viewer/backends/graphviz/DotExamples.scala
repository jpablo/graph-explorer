package org.jpablo.graphexplorer.viewer.backends.graphviz

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.gxcore.model.DiagramLayout
import org.jpablo.graphexplorer.viewer.backends.DiagramFormat
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Layout
import org.scalajs.dom

import scala.collection.immutable.VectorMap

object DotExamples:

  /** The engine that draws an example. It is the first facet of the Examples tab. */
  enum ExampleEngine derives CanEqual:
    case Graphviz, Mermaid, PlantUML

  object ExampleEngine:
    def of(format: DiagramFormat): ExampleEngine = format match
      case DiagramFormat.DOT      => Graphviz
      case DiagramFormat.Mermaid  => Mermaid
      case DiagramFormat.PlantUML => PlantUML

  /** The kind of a Mermaid diagram, from the keyword on the first line of its source. The label is the layout type of
    * a Mermaid example. The word is the kind in one word, in lower case: the layout word of a Mermaid example.
    */
  enum MermaidKind(val label: String, val word: String) derives CanEqual:
    case Flowchart    extends MermaidKind("Flowchart", "flowchart")
    case Sequence     extends MermaidKind("Sequence", "sequence")
    case Class        extends MermaidKind("Class", "class")
    case State        extends MermaidKind("State", "state")
    case ER           extends MermaidKind("ER", "er")
    case Journey      extends MermaidKind("User journey", "journey")
    case Gantt        extends MermaidKind("Gantt", "gantt")
    case Pie          extends MermaidKind("Pie", "pie")
    case Mindmap      extends MermaidKind("Mindmap", "mindmap")
    case Timeline     extends MermaidKind("Timeline", "timeline")
    case GitGraph     extends MermaidKind("Git graph", "gitgraph")
    case Quadrant     extends MermaidKind("Quadrant", "quadrant")
    case XYChart      extends MermaidKind("XY chart", "xychart")
    case Sankey       extends MermaidKind("Sankey", "sankey")
    case Requirement  extends MermaidKind("Requirement", "requirement")
    case C4           extends MermaidKind("C4", "c4")
    case Block        extends MermaidKind("Block", "block")
    case Kanban       extends MermaidKind("Kanban", "kanban")
    case Packet       extends MermaidKind("Packet", "packet")
    case Radar        extends MermaidKind("Radar", "radar")
    case Architecture extends MermaidKind("Architecture", "architecture")
    case Treemap      extends MermaidKind("Treemap", "treemap")

  /** The kind of a PlantUML example. The label is the layout type of the example, and the word is the second badge of
    * its card. A kind that Mermaid has too has the same label, so that one group holds the examples of both engines.
    */
  enum PlantUmlKind(val label: String, val word: String) derives CanEqual:
    case Sequence   extends PlantUmlKind("Sequence", "sequence")
    case Class      extends PlantUmlKind("Class", "class")
    case Activity   extends PlantUmlKind("Activity", "activity")
    case State      extends PlantUmlKind("State", "state")
    case UseCase    extends PlantUmlKind("Use case", "usecase")
    case Component  extends PlantUmlKind("Component", "component")
    case Deployment extends PlantUmlKind("Deployment", "deployment")
    case ER         extends PlantUmlKind("ER", "er")
    case Timing     extends PlantUmlKind("Timing", "timing")
    case Mindmap    extends PlantUmlKind("Mindmap", "mindmap")
    case Gantt      extends PlantUmlKind("Gantt", "gantt")
    case WBS        extends PlantUmlKind("Work breakdown", "wbs")
    case JSON       extends PlantUmlKind("JSON", "json")
    case Wireframe  extends PlantUmlKind("Wireframe", "salt")

  /** The layout type of an example with a layout file. */
  val manualLayoutType = "Manual"

  /** The layout word of an example with a layout file. */
  val manualLayoutWord = "manual"

  /** The layout type of a Graphviz example: the label of its engine in the Engine row. */
  def layoutTypeOf(engine: Layout): String =
    Layout.valuesWithLabel.collectFirst { case (label, l) if l == engine => label }.getOrElse(engine.toString)

  /** The layout types of the Graphviz examples, in the order of the groups: Manual, then the order of the Engine row. */
  val graphvizLayoutTypes: Seq[String] = manualLayoutType +: Layout.valuesWithLabel.map(_._1).toSeq

  /** A built-in example.
    *
    * @param layoutType the second facet of the Examples tab. For Graphviz, it is the label of the engine of the source
    *   in the Engine row, or Manual for an example with a layout file. For Mermaid and PlantUML, it is the kind of the
    *   diagram.
    * @param layoutWord the layout as one word, for the second badge of the card. For Graphviz, it is the value of the
    *   `layout` attribute of the source (dot, neato, ...), or manual for an example with a layout file. For Mermaid and
    *   PlantUML, it is the kind of the diagram as one word in lower case.
    * @param layout the path of the layout file of the example (ADR 0004). An example with a layout file opens in the
    *   manual mode, with the positions and the bend points of the file.
    */
  case class ExampleSource(
      path: String,
      format: DiagramFormat,
      layoutType: String,
      layoutWord: String,
      layout: Option[String] = None
  ):
    def engine: ExampleEngine = ExampleEngine.of(format)

  /** A DOT example. `engine` is the `layout` attribute of the source, and dot when the source has none. */
  private def dotExample(path: String, engine: Layout = Layout.dot): ExampleSource =
    ExampleSource(path, DiagramFormat.DOT, layoutTypeOf(engine), engine.toString)

  private def mermaidExample(path: String, kind: MermaidKind): ExampleSource =
    ExampleSource(path, DiagramFormat.Mermaid, kind.label, kind.word)

  /** A PlantUML example: the file `/examples/plantuml-<file>.puml`. The app only draws it (M.17). */
  private def plantUmlExample(file: String, kind: PlantUmlKind): ExampleSource =
    ExampleSource(s"/examples/plantuml-$file.puml", DiagramFormat.PlantUML, kind.label, kind.word)

  /** One PlantUML example for each main kind of diagram, in the order of [[PlantUmlKind]]. Each example is complete
    * in its file: it includes no other file, because the app loads no file from the network.
    */
  val plantUmlExamples: VectorMap[String, ExampleSource] = VectorMap(
    "PlantUML: Checkout sequence"      -> plantUmlExample("sequence", PlantUmlKind.Sequence),
    "PlantUML: Online shop classes"    -> plantUmlExample("class", PlantUmlKind.Class),
    "PlantUML: Pull request activity"  -> plantUmlExample("activity", PlantUmlKind.Activity),
    "PlantUML: Order states"           -> plantUmlExample("state", PlantUmlKind.State),
    "PlantUML: Library use cases"      -> plantUmlExample("use-case", PlantUmlKind.UseCase),
    "PlantUML: Web app components"     -> plantUmlExample("component", PlantUmlKind.Component),
    "PlantUML: Cloud deployment"       -> plantUmlExample("deployment", PlantUmlKind.Deployment),
    "PlantUML: Blog entities"          -> plantUmlExample("er", PlantUmlKind.ER),
    "PlantUML: Traffic light timing"   -> plantUmlExample("timing", PlantUmlKind.Timing),
    "PlantUML: Release mind map"       -> plantUmlExample("mindmap", PlantUmlKind.Mindmap),
    "PlantUML: Release plan"           -> plantUmlExample("gantt", PlantUmlKind.Gantt),
    "PlantUML: Website work breakdown" -> plantUmlExample("wbs", PlantUmlKind.WBS),
    "PlantUML: Package JSON"           -> plantUmlExample("json", PlantUmlKind.JSON),
    "PlantUML: Sign-in wireframe"      -> plantUmlExample("salt", PlantUmlKind.Wireframe)
  )

  val emptyGraph: ExampleSource        = dotExample("/examples/empty-graph.dot")
  val emptyMermaidGraph: ExampleSource = mermaidExample("/examples/empty-mermaid.mmd", MermaidKind.Flowchart)

  private def layoutExample(name: String, engine: Layout): ExampleSource =
    dotExample(s"/examples/layouts/$name.dot", engine)

  /** One example for each entry of the Engine list, in the order of the list. The name of each example starts with
    * the label of its entry, and its source sets the engine. Each example uses data that suits its engine, and the
    * attributes that the engine needs to look good. The graph label tells when to use the engine.
    */
  val layoutExamples: VectorMap[String, ExampleSource] = VectorMap(
    "Manual: Cellular respiration" -> ExampleSource(
      "/examples/layouts/manual-cellular-respiration.dot",
      DiagramFormat.DOT,
      manualLayoutType,
      manualLayoutWord,
      layout = Some("/examples/layouts/manual-cellular-respiration.dot.layout.json")
    ),
    "Hierarchical: CI/CD pipeline"               -> layoutExample("hierarchical-ci-cd-pipeline", Layout.dot),
    "Spring model: Rail travel times"            -> layoutExample("spring-model-rail-travel-times", Layout.neato),
    "Force-directed placement: Services by team" -> layoutExample("force-directed-placement-services-by-team", Layout.fdp),
    "Multilevel force-directed placement: npm dependencies" ->
      layoutExample("multilevel-force-directed-placement-npm-dependencies", Layout.sfdp),
    "Radial: Blast radius of a change" -> layoutExample("radial-blast-radius-of-a-change", Layout.twopi),
    "Circular: Hash ring"              -> layoutExample("circular-hash-ring", Layout.circo),
    "Clustered: Cloud deployment"      -> layoutExample("clustered-cloud-deployment", Layout.osage),
    "Squarified treemap: Cloud bill"   -> layoutExample("squarified-treemap-cloud-bill", Layout.patchwork)
  )

  private def notationExample(name: String): ExampleSource =
    dotExample(s"/examples/notations/$name.dot")

  /** One example for each use of a notation (ADR 0006). The source names the kind of each element, and the app draws
    * the look of the kind.
    */
  val notationExamples: VectorMap[String, ExampleSource] = VectorMap(
    "Type hierarchy: Scala ADTs"        -> notationExample("type-hierarchy-scala-adts"),
    "Type hierarchy: Java collections"  -> notationExample("type-hierarchy-java-collections"),
    "Type hierarchy: Cats type classes" -> notationExample("type-hierarchy-cats-type-classes"),
    "Call graph: Graph Explorer"        -> notationExample("call-graph-graph-explorer")
  )

  val examples: VectorMap[String, ExampleSource] = VectorMap(
    "Empty Graph (Graphviz)"      -> emptyGraph,
    "Empty Graph (MermaidJS)"     -> emptyMermaidGraph
  ) ++ layoutExamples ++ notationExamples ++ VectorMap(
    "Finite State Machine"        -> dotExample("/examples/finite-state-machine.dot"),
    "Groups"                      -> dotExample("/examples/groups.dot"),
    // Fixme:
    // "Color Wheel"          -> "/examples/glitches/color-wheel.dot",
    "Data Structures"            -> dotExample("/examples/data-structures.dot"),
    "HTML"                       -> dotExample("/examples/html.dot"),
    // Fix performance when selecting
    // "Network Map"      -> "/examples/glitches/network-map.dot",
    "sbt dependencies"           -> dotExample("/examples/sbt-project-dependencies.dot"),
    "Logo"                       -> dotExample("/examples/logo.dot", Layout.dot),
    "Colors"                     -> dotExample("/examples/neato/colors.dot", Layout.neato),
    "Twelve Colors"              -> dotExample("/examples/neato/twelve-colors.dot", Layout.neato),
    // Mermaid examples — flowcharts have full model support
    "Mermaid: Microservices"     -> mermaidExample("/examples/mermaid-microservices.mmd", MermaidKind.Flowchart),
    "Mermaid: Feature Showcase"  -> mermaidExample("/examples/mermaid-showcase.mmd", MermaidKind.Flowchart),
    // One example per remaining Mermaid diagram kind. These are RENDER-ONLY: the
    // graph model (selection/editing/attributes) reads mermaid's flowchart parse
    // db, which no other type exposes (MermaidBackend.hasFlowchartAccessors) —
    // they draw and live-update from source, but the canvas is inert.
    "Sequence Diagram"           -> mermaidExample("/examples/mermaid-sequence.mmd", MermaidKind.Sequence),
    "Class Diagram"              -> mermaidExample("/examples/mermaid-class.mmd", MermaidKind.Class),
    "State Diagram"              -> mermaidExample("/examples/mermaid-state.mmd", MermaidKind.State),
    "ER Diagram"                 -> mermaidExample("/examples/mermaid-er.mmd", MermaidKind.ER),
    "User Journey"               -> mermaidExample("/examples/mermaid-journey.mmd", MermaidKind.Journey),
    "Gantt Chart"                -> mermaidExample("/examples/mermaid-gantt.mmd", MermaidKind.Gantt),
    "Pie Chart"                  -> mermaidExample("/examples/mermaid-pie.mmd", MermaidKind.Pie),
    "Mindmap"                    -> mermaidExample("/examples/mermaid-mindmap.mmd", MermaidKind.Mindmap),
    "Timeline"                   -> mermaidExample("/examples/mermaid-timeline.mmd", MermaidKind.Timeline),
    "Git Graph"                  -> mermaidExample("/examples/mermaid-gitgraph.mmd", MermaidKind.GitGraph),
    "Quadrant Chart"             -> mermaidExample("/examples/mermaid-quadrant.mmd", MermaidKind.Quadrant),
    "XY Chart"                   -> mermaidExample("/examples/mermaid-xychart.mmd", MermaidKind.XYChart),
    "Sankey"                     -> mermaidExample("/examples/mermaid-sankey.mmd", MermaidKind.Sankey),
    "Requirement Diagram"        -> mermaidExample("/examples/mermaid-requirement.mmd", MermaidKind.Requirement),
    "C4 Context"                 -> mermaidExample("/examples/mermaid-c4.mmd", MermaidKind.C4),
    "Block Diagram"              -> mermaidExample("/examples/mermaid-block.mmd", MermaidKind.Block),
    "Kanban"                     -> mermaidExample("/examples/mermaid-kanban.mmd", MermaidKind.Kanban),
    "Packet Diagram"             -> mermaidExample("/examples/mermaid-packet.mmd", MermaidKind.Packet),
    "Radar Chart"                -> mermaidExample("/examples/mermaid-radar.mmd", MermaidKind.Radar),
    "Architecture"               -> mermaidExample("/examples/mermaid-architecture.mmd", MermaidKind.Architecture),
    "Treemap"                    -> mermaidExample("/examples/mermaid-treemap.mmd", MermaidKind.Treemap)
  ) ++ plantUmlExamples

  /** The examples of the Examples tab: all but the two empty graphs. */
  val shownExamples: VectorMap[String, ExampleSource] =
    examples.filterNot((_, e) => e.path == emptyGraph.path || e.path == emptyMermaidGraph.path)

  /** The engines of the Engine facet: each engine with a shown example, in the order of [[ExampleEngine]]. */
  val shownEngines: Seq[ExampleEngine] =
    ExampleEngine.values.toSeq.filter(engine => shownExamples.values.exists(_.engine == engine))

  /** The layout types of `examples`, in the order of the groups: the Graphviz layout types in the order of
    * [[graphvizLayoutTypes]], then the Mermaid and PlantUML kinds in the order of the examples. A kind of both
    * engines (Sequence, Class...) is one group.
    */
  def layoutTypesOf(examples: Seq[ExampleSource]): Seq[String] =
    val present = examples.map(_.layoutType).toSet
    graphvizLayoutTypes.filter(present.contains) ++
      examples.filter(_.engine != ExampleEngine.Graphviz).map(_.layoutType).distinct

  /** URL slug for an example, so `/example/<slug>` is a real, shareable route.
    *
    * Derived from the display name rather than stored beside it: adding an entry
    * to `examples` then needs no second registration to stay linkable, and a
    * renamed example simply gets a new URL instead of a stale mapping. Uniqueness
    * is what makes this safe, and DotExamplesSpec asserts it — `bySlug` is a Map,
    * so a collision would silently swallow an example rather than fail.
    */
  /** The text and the layout of an example, from the server. An example with no layout file has the empty layout. A
    * layout file that this build cannot read gives the empty layout too, with a warning in the console, as a share
    * link does: the example then opens with the automatic layout.
    */
  def fetch(example: ExampleSource): EventStream[(String, DiagramLayout)] =
    FetchStream
      .get(example.path)
      .flatMapSwitch: text =>
        example.layout match
          case None => EventStream.fromValue(text -> DiagramLayout.empty)
          case Some(path) =>
            FetchStream
              .get(path)
              .map: layoutText =>
                DiagramLayout.parse(layoutText) match
                  case Right(layout) => text -> layout
                  case Left(message) =>
                    dom.console.warn(s"The layout of the example ${example.path} does not load: $message")
                    text -> DiagramLayout.empty

  def slugFor(name: String): String =
    name.toLowerCase
      .map(c => if c.isLetterOrDigit then c else '-')
      .split('-')
      .filter(_.nonEmpty)
      .mkString("-")

  /** slug → (display name, source). */
  lazy val bySlug: Map[String, (String, ExampleSource)] =
    examples.map((name, source) => slugFor(name) -> (name, source)).toMap
