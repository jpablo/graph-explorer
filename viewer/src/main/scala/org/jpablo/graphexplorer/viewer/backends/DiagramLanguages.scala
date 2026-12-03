package org.jpablo.graphexplorer.viewer.backends

import org.jpablo.graphexplorer.viewer.backends.graphviz.{DotExtractor, DotPatcher, DotPrinter, Graphviz, GraphvizRenderer}
import org.jpablo.graphexplorer.viewer.backends.mermaid.{MermaidExtractor, MermaidPrinter, MermaidRenderer}
import org.jpablo.graphexplorer.viewer.backends.plantuml.{PlantUmlExtractor, PlantUmlPrinter, PlantUmlRenderer}
import org.jpablo.graphexplorer.viewer.settings.RendererChoice

import scala.concurrent.ExecutionContext

/** Registry of the extractors, the printers, and the renderers that the application has
  * (ADR 0002).
  *
  * This is the abstraction that decouples consumers (e.g.
  * [[org.jpablo.graphexplorer.viewer.state.InternalPhases]]) from the construction of each part and
  * from `match`-on-format dispatch. A consumer depends on this trait alone; it never names
  * `Graphviz`, `MermaidRenderer`, or a specific selection strategy.
  *
  * The three parts are apart, so that a consumer asks only for the part that it uses. An
  * extractor and a printer belong to a language. A renderer does not: a person can select a
  * renderer for a diagram ([[rendererById]]), and [[renderer]] gives the renderer of a language
  * for a diagram with no selection.
  */
trait DiagramLanguages:
  /** All available extractors, in display order. Drives the format selector UI. */
  def extractors: List[Extractor]

  /** The extractor that reads a source in the given language. */
  def extractor(format: DiagramFormat): Extractor

  /** The extractor with the given id (`Extractor.id`). None for an id that this build does not
    * have.
    */
  def extractorById(id: String): Option[Extractor] = extractors.find(_.id == id)

  /** The printer that writes a graph as text in the given language. */
  def printer(format: DiagramFormat): Printer

  /** The patcher that writes an attribute edit as a small change of a text in the given language (design D2). None
    * for a language with no patcher: then each edit uses the [[printer]].
    */
  def patcher(format: DiagramFormat): Option[Patcher] = None

  /** The renderers that a person can select, in display order. Drives the renderer selector UI. Each one can draw
    * the graph of any diagram. The renderer of a language with no graph (PlantUML) is not in the list.
    */
  def renderers: List[Renderer]

  /** The renderer of a source in the given language, when the person selected no renderer. It
    * draws text in that language.
    */
  def renderer(format: DiagramFormat): Renderer

  /** The renderer with the given id (`Renderer.id`). None for an id that this build does not
    * have.
    */
  def rendererById(id: String): Option[Renderer] = renderers.find(_.id == id)

  /** The renderer of a diagram in the manual mode, when the person selected no renderer (ADR 0004). It can pin a
    * node at a position.
    */
  def freeLayoutRenderer: Renderer = renderer(DiagramFormat.DOT)

  /** The renderer that draws a diagram (ADR 0002, ADR 0004). The view and the thumbnail of the library both use
    * this rule, so the two draw with the same renderer.
    *
    * A kind of diagram with no graph (a Mermaid sequence diagram) has only the renderer of its language, which draws
    * the source. Else the renderer that the person selected wins. Else a diagram in the manual mode goes to
    * [[freeLayoutRenderer]], and each other diagram to the renderer of its language. An id that this build does not
    * have counts as no selection.
    *
    * @param noGraph true for a kind of diagram with no graph.
    * @param freeLayout true for a diagram in the manual mode.
    */
  def rendererFor(format: DiagramFormat, selected: Option[String], noGraph: Boolean, freeLayout: Boolean): Renderer =
    // The rule is shared code (ADR 0005, law 5): `Drawing.of` gives the drawer with the same function.
    RendererChoice.choose(renderer(format), selected.flatMap(rendererById), freeLayoutRenderer, noGraph, freeLayout)

/** Default registry wiring the concrete Graphviz, Mermaid and PlantUML parts.
  *
  * The construction of each part is side-effect-free (Mermaid.js itself is initialized lazily
  * on the first parse/render, and the PlantUML engine loads at its first draw), so building the
  * registry is cheap.
  */
class DefaultDiagramLanguages(graphviz: Graphviz)(using ExecutionContext) extends DiagramLanguages:
  private val dotExtractor      = DotExtractor(graphviz)
  private val dotPatcher        = DotPatcher(dotExtractor.parseNow)
  private val graphvizRenderer  = GraphvizRenderer(graphviz)
  private val mermaidExtractor  = MermaidExtractor()
  private val mermaidRenderer   = MermaidRenderer()
  private val plantUmlExtractor = PlantUmlExtractor()
  private val plantUmlRenderer  = PlantUmlRenderer()

  // Display order: Mermaid first (the order the format selector always used).
  override def extractors: List[Extractor] = List(mermaidExtractor, dotExtractor, plantUmlExtractor)

  override def extractor(format: DiagramFormat): Extractor = format match
    case DiagramFormat.DOT      => dotExtractor
    case DiagramFormat.Mermaid  => mermaidExtractor
    case DiagramFormat.PlantUML => plantUmlExtractor

  override def printer(format: DiagramFormat): Printer = format match
    case DiagramFormat.DOT      => DotPrinter
    case DiagramFormat.Mermaid  => MermaidPrinter
    case DiagramFormat.PlantUML => PlantUmlPrinter

  // Only DOT has patches now. The statement splice of Mermaid comes later (M.15, question 4).
  override def patcher(format: DiagramFormat): Option[Patcher] = format match
    case DiagramFormat.DOT                             => Some(dotPatcher)
    case DiagramFormat.Mermaid | DiagramFormat.PlantUML => None

  // The PlantUML renderer cannot draw a graph, so a person cannot select it (M.17).
  override def renderers: List[Renderer] = List(graphvizRenderer, mermaidRenderer)

  override def renderer(format: DiagramFormat): Renderer = format match
    case DiagramFormat.DOT      => graphvizRenderer
    case DiagramFormat.Mermaid  => mermaidRenderer
    case DiagramFormat.PlantUML => plantUmlRenderer
