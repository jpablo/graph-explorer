package org.jpablo.graphexplorer.viewer.backends.plantuml

import org.jpablo.graphexplorer.viewer.backends.{DiagramFormat, DiagramLanguageInfo, Extractor, RenderOnlyDiagram}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph

import scala.concurrent.Future

/** The extractor of a PlantUML source (M.17).
  *
  * The app has no graph of a PlantUML source: [[PlantUmlRenderer]] only draws it, as the Mermaid renderer draws a
  * Mermaid sequence diagram. Thus each parse fails with [[RenderOnlyDiagram]], and the editor shows its details as an
  * information notice. The person edits the diagram in the source editor.
  */
class PlantUmlExtractor extends Extractor:

  override def id: String            = "plantuml"
  override def format: DiagramFormat = DiagramFormat.PlantUML

  override def info: DiagramLanguageInfo = DiagramLanguageInfo(
    selectorLabel = "PlantUML",
    editorPlaceholder = "PlantUML source",
    documentationUrl = "https://plantuml.com/",
    documentationTitle = "Visit the PlantUML documentation for more information"
  )

  override def textToGraph(text: String): Future[ViewerGraph] =
    Future.failed(RenderOnlyDiagram("plantuml", PlantUmlExtractor.renderOnlyDetails(text)))

  override def extractTitle(text: String): Option[String] = PlantUmlSourceScan.diagramTitle(text)

  override def diagramKind(text: String): Option[String] = PlantUmlSourceScan.diagramKind(text)

  override def declaresRenderOnlyKind(text: String): Boolean = true

object PlantUmlExtractor:

  /** The notice of a PlantUML source. It tells the person about each remote include that the renderer blocks. */
  def renderOnlyDetails(text: String): String =
    val renderOnly =
      "PlantUML diagrams are render-only: Graph Explorer draws them with the PlantUML engine, and you edit them in the source."
    PlantUmlRenderer.blockedIncludesMessage(PlantUmlSourceScan.remoteIncludes(text)).fold(renderOnly)(renderOnly + " " + _)
