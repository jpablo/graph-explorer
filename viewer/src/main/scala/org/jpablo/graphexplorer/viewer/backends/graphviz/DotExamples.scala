package org.jpablo.graphexplorer.viewer.backends.graphviz

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.gxcore.model.DiagramLayout
import org.jpablo.graphexplorer.viewer.backends.DiagramFormat
import org.scalajs.dom

import scala.collection.immutable.VectorMap

object DotExamples:

  /** A built-in example.
    *
    * @param layout the path of the layout file of the example (ADR 0004). An example with a layout file opens in the
    *   manual mode, with the positions and the bend points of the file.
    */
  case class ExampleSource(path: String, format: DiagramFormat, layout: Option[String] = None)

  val emptyGraph: ExampleSource = ExampleSource("/examples/empty-graph.dot", DiagramFormat.DOT)
  val emptyMermaidGraph: ExampleSource = ExampleSource("/examples/empty-mermaid.mmd", DiagramFormat.Mermaid)

  private def layoutExample(name: String): ExampleSource =
    ExampleSource(s"/examples/layouts/$name.dot", DiagramFormat.DOT)

  /** One example for each entry of the Engine list, in the order of the list. The name of each example starts with
    * the label of its entry, and its source sets the engine. Each example uses data that suits its engine, and the
    * attributes that the engine needs to look good. The graph label tells when to use the engine.
    */
  val layoutExamples: VectorMap[String, ExampleSource] = VectorMap(
    "Manual: Cellular respiration" -> layoutExample("manual-cellular-respiration")
      .copy(layout = Some("/examples/layouts/manual-cellular-respiration.dot.layout.json")),
    "Hierarchical: CI/CD pipeline"                         -> layoutExample("hierarchical-ci-cd-pipeline"),
    "Spring model: Rail travel times"                      -> layoutExample("spring-model-rail-travel-times"),
    "Force-directed placement: Services by team"           -> layoutExample("force-directed-placement-services-by-team"),
    "Multilevel force-directed placement: npm dependencies" ->
      layoutExample("multilevel-force-directed-placement-npm-dependencies"),
    "Radial: Blast radius of a change"                     -> layoutExample("radial-blast-radius-of-a-change"),
    "Circular: Hash ring"                                  -> layoutExample("circular-hash-ring"),
    "Clustered: Cloud deployment"                          -> layoutExample("clustered-cloud-deployment"),
    "Squarified treemap: Cloud bill"                       -> layoutExample("squarified-treemap-cloud-bill")
  )

  private def notationExample(name: String): ExampleSource =
    ExampleSource(s"/examples/notations/$name.dot", DiagramFormat.DOT)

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
    "Finite State Machine"        -> ExampleSource("/examples/finite-state-machine.dot", DiagramFormat.DOT),
    "Groups"                      -> ExampleSource("/examples/groups.dot", DiagramFormat.DOT),
    // Fixme:
    // "Color Wheel"          -> "/examples/glitches/color-wheel.dot",
    "Data Structures"            -> ExampleSource("/examples/data-structures.dot", DiagramFormat.DOT),
    "HTML"                       -> ExampleSource("/examples/html.dot", DiagramFormat.DOT),
    // Fix performance when selecting
    // "Network Map"      -> "/examples/glitches/network-map.dot",
    "sbt dependencies"           -> ExampleSource("/examples/sbt-project-dependencies.dot", DiagramFormat.DOT),
    "Logo"                       -> ExampleSource("/examples/logo.dot", DiagramFormat.DOT),
    "Colors"                     -> ExampleSource("/examples/neato/colors.dot", DiagramFormat.DOT),
    "Twelve Colors"              -> ExampleSource("/examples/neato/twelve-colors.dot", DiagramFormat.DOT),
    // Mermaid examples — flowcharts have full model support
    "Mermaid: Microservices"     -> ExampleSource("/examples/mermaid-microservices.mmd", DiagramFormat.Mermaid),
    "Mermaid: Feature Showcase"  -> ExampleSource("/examples/mermaid-showcase.mmd", DiagramFormat.Mermaid),
    // One example per remaining Mermaid diagram kind. These are RENDER-ONLY: the
    // graph model (selection/editing/attributes) reads mermaid's flowchart parse
    // db, which no other type exposes (MermaidBackend.hasFlowchartAccessors) —
    // they draw and live-update from source, but the canvas is inert.
    "Sequence Diagram"           -> ExampleSource("/examples/mermaid-sequence.mmd", DiagramFormat.Mermaid),
    "Class Diagram"              -> ExampleSource("/examples/mermaid-class.mmd", DiagramFormat.Mermaid),
    "State Diagram"              -> ExampleSource("/examples/mermaid-state.mmd", DiagramFormat.Mermaid),
    "ER Diagram"                 -> ExampleSource("/examples/mermaid-er.mmd", DiagramFormat.Mermaid),
    "User Journey"               -> ExampleSource("/examples/mermaid-journey.mmd", DiagramFormat.Mermaid),
    "Gantt Chart"                -> ExampleSource("/examples/mermaid-gantt.mmd", DiagramFormat.Mermaid),
    "Pie Chart"                  -> ExampleSource("/examples/mermaid-pie.mmd", DiagramFormat.Mermaid),
    "Mindmap"                    -> ExampleSource("/examples/mermaid-mindmap.mmd", DiagramFormat.Mermaid),
    "Timeline"                   -> ExampleSource("/examples/mermaid-timeline.mmd", DiagramFormat.Mermaid),
    "Git Graph"                  -> ExampleSource("/examples/mermaid-gitgraph.mmd", DiagramFormat.Mermaid),
    "Quadrant Chart"             -> ExampleSource("/examples/mermaid-quadrant.mmd", DiagramFormat.Mermaid),
    "XY Chart"                   -> ExampleSource("/examples/mermaid-xychart.mmd", DiagramFormat.Mermaid),
    "Sankey"                     -> ExampleSource("/examples/mermaid-sankey.mmd", DiagramFormat.Mermaid),
    "Requirement Diagram"        -> ExampleSource("/examples/mermaid-requirement.mmd", DiagramFormat.Mermaid),
    "C4 Context"                 -> ExampleSource("/examples/mermaid-c4.mmd", DiagramFormat.Mermaid),
    "Block Diagram"              -> ExampleSource("/examples/mermaid-block.mmd", DiagramFormat.Mermaid),
    "Kanban"                     -> ExampleSource("/examples/mermaid-kanban.mmd", DiagramFormat.Mermaid),
    "Packet Diagram"             -> ExampleSource("/examples/mermaid-packet.mmd", DiagramFormat.Mermaid),
    "Radar Chart"                -> ExampleSource("/examples/mermaid-radar.mmd", DiagramFormat.Mermaid),
    "Architecture"               -> ExampleSource("/examples/mermaid-architecture.mmd", DiagramFormat.Mermaid),
    "Treemap"                    -> ExampleSource("/examples/mermaid-treemap.mmd", DiagramFormat.Mermaid)
  )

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
