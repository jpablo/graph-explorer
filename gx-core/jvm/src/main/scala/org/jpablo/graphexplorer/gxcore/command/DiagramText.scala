package org.jpablo.graphexplorer.gxcore.command

import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.viewer.backends.DiagramFormat
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{SimpleGraph, toViewerGraph}
import org.jpablo.graphexplorer.viewer.backends.mermaid.{MermaidFlowchartParser, toViewerGraph as mermaidToViewerGraph, viewerGraphToMermaidText}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import upickle.default.read

import scala.util.control.NonFatal

/** Diagram text ↔ `ViewerGraph`, for headless callers.
  *
  * ## D2.3 is met (P8)
  *
  * D2.3 says command and query implementations use the parser directly, because
  * `renderFormats(text, Seq("dot_json"))` runs a full `dot` layout — 91ms on a
  * 500-edge graph against 8.5ms for parsing alone — and layout is needed to
  * *render*, never to answer "what nodes exist".
  *
  * This does not need a second DOT reader. `dot_json` is
  * *structure only* apart from one field: `bb`, the bounding box, which is the
  * sole reason a query was paying for a full layout. `Graphviz.structureJson`
  * emits the same document with a degenerate box, and `SimpleGraph` has no
  * `bb` field — `ExtraAttrs.layoutOnlyKeys` drops the key before capture — so
  * no reader downstream can tell the difference.
  *
  * Everything that was feared hard was already done and oracle-verified:
  * `AttrResolver` handles scoping, node dedup, edge chains, ports and clusters,
  * and `Output.doc` assigns `_gvid` in cgraph's `agfstout` order, which is what
  * `Arrow.seq` — and therefore every `ArrowId` — depends on.
  *
  * `StructureAgreementSpec` sweeps all 168 corpus files and asserts both paths
  * read the same `ViewerGraph`.
  */
object DiagramText:

  /** A parsed diagram, with the names of its elements (plan §2.1). */
  final case class Named(graph: ViewerGraph, format: DiagramFormat, names: ElementNames)

  /** Parse without layout or a browser. DOT uses the shared Graphviz structure reader. Mermaid
    * flowcharts use the platform-independent declaration reader; other Mermaid kinds are
    * render-only and return an explicit error. A PlantUML text has no graph in Graph Explorer
    * (M.17), so it also returns an explicit error.
    *
    * The names of the DOT groups come from the structure that the reader
    * gives, before `toViewerGraph`. `ViewerGraph` keeps only the id of a
    * group, and the id has no `cluster` prefix.
    */
  def parseNamed(text: String): Either[String, Named] =
    DiagramFormat.detect(text) match
      case DiagramFormat.PlantUML => Left(plantUmlRefusal)
      case DiagramFormat.Mermaid =>
        MermaidFlowchartParser.parse(text).map: mermaid =>
          val graph = mermaidToViewerGraph(mermaid)
          Named(graph, DiagramFormat.Mermaid, ElementNames(graph, DiagramFormat.Mermaid, ElementNames.mermaidGroupNames(mermaid)))
      case DiagramFormat.DOT =>
        // P8: the STRUCTURE, without a layout. `parse -> resolve` is shared
        // with the layout path verbatim — same scoping, same node dedup, same
        // cgraph edge ordering — so this is not a second reading of DOT.
        // `StructureAgreementSpec` sweeps all 168 corpus files to say so out
        // loud rather than on the strength of having read the code.
        try
          ScalaGraphviz.structureJson(text) match
            case Right(json) =>
              val structure = read[SimpleGraph](json)
              val graph     = toViewerGraph(structure)
              Right(Named(graph, DiagramFormat.DOT, ElementNames(graph, DiagramFormat.DOT, ElementNames.dotGroupNames(structure))))
            case Left(err) => Left(s"could not parse the diagram: $err")
        catch case NonFatal(e) => Left(s"could not parse the diagram: ${e.getMessage}")

  def parse(text: String): Either[String, ViewerGraph] = parseNamed(text).map(_.graph)

  /** As [[parseNamed]], for the text of the file at `path`. A `.puml` file is PlantUML also when its text has other
    * lines before its `@startuml` line (`DiagramFormat.ofFile`).
    */
  def parseNamedFile(path: String, text: String): Either[String, Named] =
    if DiagramFormat.ofFile(path, text).contains(DiagramFormat.PlantUML) then Left(plantUmlRefusal)
    else parseNamed(text)

  /** Why gx does not read a PlantUML diagram. */
  val plantUmlRefusal: String =
    "this is a PlantUML diagram. Graph Explorer only draws PlantUML: it does not read its elements, " +
      "so gx cannot read or change them. Edit the text of the file, and use `gx open` to show it."

  /** Print a graph back to DOT.
    *
    * `omitInternal` because a round trip must not leak the layout's own
    * bookkeeping (`_gvid` and friends) into the user's file — those are
    * artifacts of how the graph was read, not of what it says.
    *
    * Goes through `viewerGraphToText` rather than calling the printer directly,
    * which is not a stylistic preference — the printer is the LAST step of
    * three, and this used to skip the other two:
    *
    *   - `combineStyleAttributes` folds the synthetic sub-attributes
    *     (`fillstyle` and friends) back into a real `style="filled"`. Without
    *     it `gx` wrote `fillstyle="true"` into the user's file, and then could
    *     not read that file back: sub-attributes are not DOT, so the reader
    *     rejected its own output. Two commands were enough to break a diagram.
    *   - `graph.id` and `graph.tpe` carry the graph's NAME and whether it is
    *     directed. Defaulting them silently rewrote `graph MyNet { a -- b }`
    *     into `digraph "G" { "a" -> "b" }`, which is a different diagram.
    */
  def render(graph: ViewerGraph): String =
    ViewerGraph.viewerGraphToText(graph, omitInternal = true)

  /** Print a graph in `format`. A PlantUML text never gives a graph ([[parseNamed]]), so no caller prints a graph as
    * PlantUML. The empty PlantUML diagram is the only text that gx can write for it.
    */
  def render(graph: ViewerGraph, format: DiagramFormat): String = format match
    case DiagramFormat.DOT      => render(graph)
    case DiagramFormat.Mermaid  => viewerGraphToMermaidText(graph)
    case DiagramFormat.PlantUML => "@startuml\n@enduml\n"
