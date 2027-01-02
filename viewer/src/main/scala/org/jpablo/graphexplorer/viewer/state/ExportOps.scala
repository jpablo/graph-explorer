package org.jpablo.graphexplorer.viewer.state

import org.jpablo.graphexplorer.viewer.backends.graphviz.{ArrowPath, Graphviz}
import org.jpablo.graphexplorer.viewer.backends.mermaid.MermaidBackend
import org.jpablo.graphexplorer.viewer.components.SvgElementOps
import org.jpablo.graphexplorer.viewer.components.svgCanvas.{DetourArrows, DiagramColors, RankGuides, XRayGuides}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph.viewerGraphToText
import upickle.default.*

trait ExportOps:
  this: ViewerState =>

  // NOTE: exports read the current value ONCE (xxxNow() shared handles). A
  // `finalSVG.foreach` here subscribed permanently, so every later render
  // silently re-copied the SVG over the user's clipboard.
  def copyAsFullDiagramSVG(): Unit =
    finalSVGNow().foreach(s => writeText(fullDiagramSVGText(s.ref)))

  /** The text of the full diagram for an export. It follows the setting for
    * the sheet behind a Mermaid drawing: with the setting off, the text has no
    * sheet. A selection export has no sheet, because the sheet is not a
    * selectable element. The text has the original colors, also on a dark
    * theme. A Graphviz drawing gets back the title with the name of the graph,
    * which the screen does not show (see `Graphviz.hideGraphName`).
    */
  private[viewer] def fullDiagramSVGText(svg: dom.svg.SVG): String =
    val copy = DiagramColors.lightCopy(svg)
    for layer <- Seq(RankGuides.layerClass, XRayGuides.layerClass, DetourArrows.layerClass) do
      Option(copy.querySelector(s".$layer")).foreach(_.remove())
    Graphviz.restoreGraphName(copy)
    ArrowPath.forget(copy)
    MermaidBackend.exportText(copy, keepSheet = mermaidSheet.now())

  def copySelectionAsSVG(): Unit =
    finalSVGNow().foreach: s =>
      writeText(SvgElementOps(s.ref).toSVGTextWithIds(selection.now(), selectionStrategyNow()))

  // DOT is an explicit export target, independent of the currently selected language.
  private def visibleDOT: String =
    viewerGraphToText(visibleGraphNow(), omitInternal = false)

  /** The text that "Copy as DOT" writes: the graph that the canvas draws, with the looks of its notation (ADR 0006).
    * It is the same graph that `gx export` prints, so plain Graphviz draws the text as the app does.
    */
  def dotExportText(): String =
    viewerGraphToText(drawnGraphNow(), omitInternal = false)

  def copyAsDOT(): Unit =
    writeText(dotExportText())

  /** The visible graph with the source values. It keeps the groups that the drawing shows in the labels
    * (`Notation.view` removes them), and each member of a stack, because they are data of the diagram.
    */
  def jsonExportText(): String =
    val graph = fullGraphNow()
    write(graph.toVisibleGraph(hiddenElements.now(), metadata.collapsedGroups.now(), openStacks = graph.nodeIds).elements)

  def copyAsJSON(): Unit =
    writeText(jsonExportText())

  /** The editor's text verbatim, in whatever language is selected — unlike copyAsDOT, which
    * re-serializes the VISIBLE graph and always emits DOT. What you see in the panel is what
    * lands on the clipboard, hidden elements and formatting included.
    */
  def copySourceText(): Unit =
    writeText(sourceText.now())

  def printVisibleGraphToConsole(): Unit =
    val graph = visibleGraphNow()
    // Don't remove this line!! it IS the actual functionality
    pprint.log(graph, showFieldNames = true)
    dom.console.log("Visible graph printed to the console")

  def printVisibleGraphJsonToConsole(): Unit =
    val graph = visibleGraphNow()
    // Don't remove this line!! it IS the actual functionality
    dom.console.log(write(graph.elements, indent = 2))
    dom.console.log("Visible graph printed to the console")

  def printVisibleDOTtoConsole(): Unit =
    // Don't remove this line!! it IS the actual functionality
    dom.console.log(visibleDOT)
    dom.console.log("Visible DOT printed to the console")

  def printVisibleSimpleGraphJSONtoConsole(): Unit =
    // Debug helper: SimpleGraph is a Graphviz/VizJS-specific representation, so it is
    // built from the VISIBLE graph serialized as DOT (matching the command's name),
    // and a failure is reported instead of silently printing nothing.
    graphviz
      .textToSimpleGraph(visibleDOT)
      .fold(
        err => dom.console.error("Could not build SimpleGraph JSON:", err.getMessage),
        graph =>
          // Don't remove this line!! it IS the actual functionality
          dom.console.log(scalajs.js.JSON.parse(write(graph)))
          dom.console.log("Visible SimpleGraph JSON printed to the console")
      )
