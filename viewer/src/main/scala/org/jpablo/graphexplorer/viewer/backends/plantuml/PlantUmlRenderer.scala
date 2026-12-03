package org.jpablo.graphexplorer.viewer.backends.plantuml

import com.raquo.airstream.core.Signal
import org.jpablo.graphexplorer.viewer.backends.graphviz.SvgWithPositions
import org.jpablo.graphexplorer.viewer.backends.mermaid.MermaidBackend
import org.jpablo.graphexplorer.viewer.backends.{DiagramFormat, DiagramRenderInputs, RenderState, Renderer}
import org.jpablo.graphexplorer.viewer.components.selection.SelectableElementStrategy
import org.jpablo.graphexplorer.viewer.domUtils.parseSVG
import org.jpablo.graphexplorer.viewer.models.{ArrowId, GroupId, NodeId}
import org.jpablo.graphexplorer.viewer.settings.RendererChoice
import org.scalajs.dom

import scala.concurrent.{ExecutionContext, Future}

/** The renderer that draws a PlantUML source with the PlantUML engine (`@plantuml/core`). M.17.
  *
  * It only draws: the app has no graph of a PlantUML source ([[PlantUmlExtractor]]), so the canvas selects nothing,
  * as for a Mermaid sequence diagram. It always draws the source text, never the visible graph.
  *
  * It blocks each include that names a URL ([[PlantUmlSourceScan.remoteIncludes]]): it does not give the text to the
  * engine, and it draws a message that names the lines of the includes. The text of a diagram stays on the computer.
  */
class PlantUmlRenderer(using ExecutionContext) extends Renderer:

  override def id: String = RendererChoice.PlantUML.id

  override def label: String = "PlantUML"

  override def format: DiagramFormat = DiagramFormat.PlantUML

  /** PlantUML draws in CSS px: one user unit is one px. */
  override def naturalPxPerUnit: Double = 1.0

  override def selectionStrategy: SelectableElementStrategy = PlantUmlSelectionStrategy

  /** Draw a PlantUML source, or the message about its remote includes. */
  override def textToSvg(text: String): Future[SvgWithPositions] =
    PlantUmlRenderer.blockedIncludesLines(PlantUmlSourceScan.remoteIncludes(text)) match
      case Some(lines) => Future.successful(drawingOf(PlantUmlRenderer.messageSvg(lines)))
      case None =>
        val startedAt = dom.window.performance.now()
        PlantUmlEngine.renderToString(text).map: svg =>
          dom.console.info(s"[plantuml] drawn len=${text.length} ms=${(dom.window.performance.now() - startedAt).round}")
          drawingOf(svg)

  private def drawingOf(svgText: String): SvgWithPositions =
    val svg = parseSVG(svgText)
    // PlantUML draws with no background, as Mermaid. The sheet keeps the drawing readable on the grid and in the
    // dark theme of the app.
    MermaidBackend.addSheet(svg.ref)
    SvgWithPositions(svg, edgePositions = Map.empty)

  override def render(inputs: DiagramRenderInputs): Signal[RenderState] =
    // As MermaidRenderer: None is a render that is not complete, and the scanLeft keeps the drawing of an earlier
    // render while a new one runs, so that the canvas does not blank at each keystroke.
    inputs.sourceText.distinct
      .flatMapSwitch: text =>
        if text.trim.isEmpty then Signal.fromValue(Some(RenderState.NoDrawing(None)): Option[RenderState])
        else Signal.fromFuture(settled(textToSvg(text)))
      .scanLeft((first: Option[RenderState]) => first.getOrElse(RenderState.Pending(None))):
        (last, next) => next.getOrElse(RenderState.Pending(last.drawing))

  private def settled(result: Future[SvgWithPositions]): Future[RenderState] =
    result.map(RenderState.Drawn(_)).recover { case e =>
      dom.console.error(s"[plantuml] render failed: ${e.getMessage}")
      RenderState.NoDrawing(Option(e.getMessage))
    }

object PlantUmlRenderer:

  private val Intro = "Graph Explorer does not load a remote include. Thus it does not draw this diagram."
  private val Fix   = "Put the text of the include in the diagram, or remove the include."

  /** The lines of the message about the remote includes of a source. `None` when the source has none. */
  def blockedIncludesLines(includes: List[RemoteInclude]): Option[List[String]] =
    Option.when(includes.nonEmpty):
      Intro :: includes.map(i => s"On line ${i.line}: ${i.directive}") ::: List(Fix)

  /** The message about the remote includes of a source, in one paragraph, for the notice of the editor. */
  def blockedIncludesMessage(includes: List[RemoteInclude]): Option[String] =
    Option.when(includes.nonEmpty):
      val lines = includes.map(i => s"line ${i.line} (${i.directive})").mkString(", ")
      s"$Intro The remote includes are on $lines. $Fix"

  /** A drawing of the lines of a message, as PlantUML draws its own errors: text on a sheet. */
  private[plantuml] def messageSvg(lines: List[String]): String =
    val lineHeight = 20
    val width      = 40 + (lines.map(_.length).maxOption.getOrElse(0) * 7.5).toInt
    val height     = 24 + lineHeight * lines.size
    val texts = lines.zipWithIndex.map: (line, i) =>
      val fill = if i == 0 then "#a40000" else "#202020"
      s"""<text x="20" y="${30 + i * lineHeight}" font-family="sans-serif" font-size="13" fill="$fill">${escape(line)}</text>"""
    s"""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 $width $height" width="$width" height="$height">""" +
      s"""<g class="gx-plantuml-message">${texts.mkString}</g></svg>"""

  private def escape(text: String): String =
    text.flatMap:
      case '&' => "&amp;"
      case '<' => "&lt;"
      case '>' => "&gt;"
      case '"' => "&quot;"
      case c   => c.toString

/** The selection of a PlantUML drawing: none, because the app has no graph of the diagram (M.17). Each selector
  * matches no element.
  */
object PlantUmlSelectionStrategy extends SelectableElementStrategy:
  private val nothing = ":not(*)"

  override def nodeSelector: String    = nothing
  override def edgeSelector: String    = nothing
  override def clusterSelector: String = nothing

  override def extractNodeId(e: dom.Element): NodeId   = NodeId(e.id)
  override def extractArrowId(e: dom.Element): ArrowId = ArrowId(e.id)
  override def extractGroupId(e: dom.Element): GroupId = GroupId(e.id)
