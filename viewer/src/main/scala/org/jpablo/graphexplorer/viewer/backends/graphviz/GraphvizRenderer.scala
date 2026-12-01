package org.jpablo.graphexplorer.viewer.backends.graphviz

import com.raquo.airstream.core.Signal
import org.jpablo.graphexplorer.gxcore.layout.{FreeLayout, FreePlacement}
import org.jpablo.graphexplorer.gxcore.model.{DiagramLayout, LayoutPoint}
import org.jpablo.graphexplorer.viewer.backends.{DiagramFormat, DiagramRenderInputs, LocalImages, RenderState, Renderer}
import org.jpablo.graphexplorer.viewer.components.selection.{GraphvizSelectionStrategy, SelectableElementStrategy}
import org.jpablo.graphexplorer.viewer.formats.dot.DotText
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.ArrowId
import org.jpablo.graphexplorer.viewer.state.ManualLayoutOps

import scala.concurrent.Future
import scala.util.{Failure, Success, Try}

/** The renderer that draws DOT text with Graphviz.
  *
  * This wraps the existing Graphviz class to provide the Renderer interface.
  * Since Graphviz operations are synchronous, results are wrapped in Future.fromTry.
  */
class GraphvizRenderer(graphviz: Graphviz) extends Renderer:

  override def id: String = org.jpablo.graphexplorer.viewer.settings.RendererChoice.Graphviz.id

  override def label: String = "Graphviz"

  override def format: DiagramFormat = DiagramFormat.DOT

  /** Graphviz draws in points: one user unit is one point, and one point is 4/3 CSS px. */
  override def naturalPxPerUnit: Double = ManualLayoutOps.NaturalPxPerPoint

  override def textToSvg(text: String): Future[SvgWithPositions] =
    Future.fromTry(graphviz.textToSvg(DotText(text)))

  override def selectionStrategy: SelectableElementStrategy = GraphvizSelectionStrategy

  override def render(inputs: DiagramRenderInputs): Signal[RenderState] =
    // Graphviz is synchronous, so render the visible graph's DOT directly (via map) rather than through
    // a Future. This keeps downstream reads synchronous with the graph edit that triggered them.
    // The DOT text keeps each id of the graph, so the SVG has the ids of the graph.
    // A render is never pending. A failed render gives no drawing, and the message of the error is the cause.
    // An image with a path relative to the diagram is drawn from its URL, with the size from its header (see
    // LocalImages). The DOT text for Graphviz has the URL, and the source keeps the path.
    // In the manual mode, a stored position pins its node, and neato places each other node (the free layout,
    // ADR 0004). The pins go only into this text. A layout that is not manual gives the same graph, so an automatic
    // diagram draws as before.
    // An arrow with bend points goes through them (part 4). neato honours the `pos` of an arrow only with its `-n2`
    // option, and viz-js does not give that option. Thus the renderer draws the path of such an arrow again in the SVG
    // of neato (see BendRender).
    // neato draws each group as a tight box around its nodes, with no room for the label. In a free layout, each box
    // gets the room for its label, as in dot (see ClusterLabelRoom). The nodes do not move.
    inputs.visibleGraph
      .combineWith(inputs.localImages.distinct, inputs.layout.distinct, inputs.bends.distinct)
      .map: (graph, images, layout, bends) =>
        // The old drawing is still in the page, and the new svg does not exist yet.
        inputs.beforeDraw(selectionStrategy)
        GraphvizRenderer.drawGraph(graphviz, graph, layout, bends, images) match
          case Success(drawn) => RenderState.Drawn(drawn)
          case Failure(error) => RenderState.NoDrawing(Option(error.getMessage))

object GraphvizRenderer:

  /** The warning of `neato` when two nodes touch. It then draws each arrow as a straight line. */
  private val TouchWarning = "touch - falling back to straight line edges"

  /** Draw `graph` with Graphviz in its layout. The view of a diagram and the thumbnail of the library both use this
    * function, so that the two show the same drawing (ADR 0004).
    *
    * In the manual mode, a stored position pins its node, and neato places each other node. Each arrow of `bends`
    * goes through its bend points (see [[BendRender]]), and each group box gets the room for its label (see
    * [[ClusterLabelRoom]]). A layout that is not manual gives the drawing of the engine of the graph.
    *
    * A drawn node with no stored position gets a place that the app computes (`FreePlacement.placeNew`): the nearest
    * free place on the grid to the place of neato, outside each group box that does not hold it, and inside the box of
    * its own group. Then a second render pins it there. The drawing gives these places (`SvgWithPositions.placed`),
    * and the state stores them. Thus the next render draws the same picture, and the node stays where the person sees
    * it.
    *
    * When nodes touch, neato draws each arrow as a straight line. The drawing then names two nodes that touch
    * (`SvgWithPositions.touching`).
    *
    * @param bends the bend points of each arrow: `FreeLayout.bendsByArrow` of the full graph and the layout.
    * @param images the images next to the file of the diagram. The DOT text has their URLs.
    */
  def drawGraph(
      graphviz: Graphviz,
      graph:    ViewerGraph,
      layout:   DiagramLayout,
      bends:    Map[ArrowId, Vector[LayoutPoint]],
      images:   LocalImages = LocalImages.empty
  ): Try[SvgWithPositions] =
    drawOnce(graphviz, graph, layout, bends, images).flatMap: first =>
      if !layout.isManual then Success(first)
      else
        val places = FreePlaces.computed(graph, layout, first)
        val drawn =
          if places.isEmpty then Success(first)
          else drawOnce(graphviz, graph, layout.placed(places), bends, images).map(_.copy(placed = places))
        drawn.map(withTouching)

  /** One render: Graphviz, and in a free layout the bends, the nested group boxes and the room of the labels. */
  private def drawOnce(
      graphviz: Graphviz,
      graph:    ViewerGraph,
      layout:   DiagramLayout,
      bends:    Map[ArrowId, Vector[LayoutPoint]],
      images:   LocalImages
  ): Try[SvgWithPositions] =
    val drawn = FreeLayout.renderGraph(images.graph(graph), layout)
    val dot   = DotText(DotPrinter.graphToText(drawn, omitInternal = false))
    graphviz.textToSvg(dot, images.table).map: drawnSvg =>
      val svg      = drawnSvg.copy(layout = Some(layout))
      val rerouted = BendRender.applyTo(svg, graph, layout, bends)
      // neato draws only the top group boxes. In a free layout, more passes draw the nested boxes (see
      // NestedGroupBoxes), and then each box gets the room for its label.
      // neato ignores `lhead` and `ltail`. In a free layout, such an arrow ends at the border of the drawn group box,
      // as in dot (see BendRender.clipAtGroupBoxes).
      if layout.isManual then
        BendRender.clipAtGroupBoxes(ClusterLabelRoom.applyTo(NestedGroupBoxes.addTo(graphviz, drawn, rerouted, images)), graph)
      else rerouted

  /** The drawing with the ids of two nodes that touch, when neato drew each arrow straight because nodes touch. */
  private def withTouching(drawn: SvgWithPositions): SvgWithPositions =
    if !drawn.warnings.contains(TouchWarning) then drawn
    else
      val boxes = drawn.nodePositions.map: (id, p) =>
        val (w, h) = drawn.nodeSizes.getOrElse(id, (54.0, 36.0))
        id -> FreePlacement.Box.around(LayoutPoint(p.x, p.y), w, h)
      drawn.copy(touching = Some(FreePlacement.touchingPair(boxes).fold(Seq.empty)((a, b) => Seq(a, b))))

