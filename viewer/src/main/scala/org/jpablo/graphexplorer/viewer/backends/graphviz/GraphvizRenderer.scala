package org.jpablo.graphexplorer.viewer.backends.graphviz

import com.raquo.airstream.core.Signal
import com.raquo.airstream.state.Var
import org.jpablo.graphexplorer.graphviz.html.ImageDim
import org.jpablo.graphexplorer.gxcore.layout.{FreeLayout, FreePlacement}
import org.jpablo.graphexplorer.gxcore.model.{DiagramLayout, LayoutPoint}
import org.jpablo.graphexplorer.viewer.backends.{DiagramFormat, DiagramRenderInputs, LocalImages, RenderState, Renderer}
import org.jpablo.graphexplorer.viewer.components.selection.{GraphvizSelectionStrategy, SelectableElementStrategy}
import org.jpablo.graphexplorer.viewer.formats.dot.DotText
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.ArrowId
import org.jpablo.graphexplorer.viewer.state.ManualLayoutOps

import scala.concurrent.{ExecutionContext, Future}
import scala.scalajs.concurrent.JSExecutionContext
import scala.util.{Failure, Success, Try}

/** The renderer that draws DOT text with Graphviz.
  *
  * The layout runs in the layout service of `graphviz` (see [[LayoutService]]): in the app, a Web Worker. The parse
  * of the SVG runs on the page.
  */
class GraphvizRenderer(graphviz: Graphviz) extends Renderer:

  override def id: String = org.jpablo.graphexplorer.viewer.settings.RendererChoice.Graphviz.id

  override def label: String = "Graphviz"

  override def format: DiagramFormat = DiagramFormat.DOT

  /** Graphviz draws in points: one user unit is one point, and one point is 4/3 CSS px. */
  override def naturalPxPerUnit: Double = ManualLayoutOps.NaturalPxPerPoint

  override def textToSvg(text: String): Future[SvgWithPositions] =
    graphviz.textToSvgAsync(DotText(text))

  override def selectionStrategy: SelectableElementStrategy = GraphvizSelectionStrategy

  override def render(inputs: DiagramRenderInputs): Signal[RenderState] =
    // The DOT text keeps each id of the graph, so the SVG has the ids of the graph.
    // A failed render gives no drawing, and the message of the error is the cause.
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
    //
    // A layout of the inline form is complete in the call. Then the drawing comes in the same transaction as the
    // change of the inputs, as before the worker: this keeps downstream reads synchronous with the graph edit that
    // triggered them. A layout of the worker completes later. Then the state is Pending with the old drawing, and the
    // drawing comes when the layout is complete, as for Mermaid. Each render takes a new turn of `consumer`, so the
    // service drops the layouts of an older render, and an old result never replaces a newer drawing.
    val consumer = LayoutConsumer()
    val settled  = Var(Option.empty[(LayoutTurn, RenderState)])
    val requests: Signal[Either[RenderState, LayoutTurn]] =
      inputs.visibleGraph
        .combineWith(inputs.localImages.distinct, inputs.layout.distinct, inputs.bends.distinct)
        .map: (graph, images, layout, bends) =>
          val turn = consumer.next()
          // The old drawing is still in the page, and the new svg does not exist yet. Only a render that builds its
          // drawing in this task calls the hook (see DiagramRenderInputs.beforeDraw).
          if graphviz.layouts.synchronous then inputs.beforeDraw(selectionStrategy)
          val drawn = GraphvizRenderer.drawGraphAsync(graphviz, graph, layout, bends, images, Some(turn))
          drawn.value match
            case Some(result) => Left(GraphvizRenderer.stateOf(result))
            case None =>
              // A result for an older render is dropped: it never replaces a newer drawing.
              val keep: scala.util.Try[SvgWithPositions] => Unit = result =>
                if turn.isCurrent then settled.set(Some(turn -> GraphvizRenderer.stateOf(result)))
              drawn.onComplete(keep)(using JSExecutionContext.queue)
              Right(turn)
    def next(last: Option[RenderState], request: Either[RenderState, LayoutTurn], done: Option[(LayoutTurn, RenderState)]) =
      request match
        case Left(state) => state
        case Right(turn) =>
          done match
            case Some((t, state)) if t eq turn => state
            case _                             => RenderState.Pending(last.flatMap(_.drawing))
    requests
      .combineWith(settled.signal)
      .scanLeft((request, done) => next(None, request, done)):
        case (last, (request, done)) => next(Some(last), request, done)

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
    drawWith(inlineDraw(graphviz), graph, layout, bends, images).value
      .getOrElse(Failure(IllegalStateException("The inline layout did not complete in the call")))

  /** [[drawGraph]] with the layouts of `graphviz` (the worker in the app). Each layout of the drawing has `turn` (see
    * [[LayoutConsumer]]). With the inline form, the future is complete when the call returns.
    */
  def drawGraphAsync(
      graphviz: Graphviz,
      graph:    ViewerGraph,
      layout:   DiagramLayout,
      bends:    Map[ArrowId, Vector[LayoutPoint]],
      images:   LocalImages = LocalImages.empty,
      turn:     Option[LayoutTurn] = None
  ): Future[SvgWithPositions] =
    val draw: DrawText =
      if graphviz.layouts.synchronous then inlineDraw(graphviz)
      else (dot, table) => graphviz.textToSvgAsync(dot, table, turn)
    drawWith(draw, graph, layout, bends, images)

  /** The state of the render for the result of a drawing. */
  private[graphviz] def stateOf(result: Try[SvgWithPositions]): RenderState =
    result match
      case Success(drawn) => RenderState.Drawn(drawn)
      case Failure(error) => RenderState.NoDrawing(Option(error.getMessage))

  /** One layout and its drawing: the DOT text and the size of each image that the text does not hold. */
  private[graphviz] type DrawText = (DotText, ImageDim.Table) => Future[SvgWithPositions]

  /** The layout on the page, in the call. */
  private def inlineDraw(graphviz: Graphviz): DrawText =
    (dot, table) => Future.fromTry(graphviz.textToSvg(dot, table))

  private def drawWith(
      draw:   DrawText,
      graph:  ViewerGraph,
      layout: DiagramLayout,
      bends:  Map[ArrowId, Vector[LayoutPoint]],
      images: LocalImages
  ): Future[SvgWithPositions] =
    given ExecutionContext = Graphviz.sameTask
    val complete = drawOnce(draw, graph, layout, bends, images).flatMap: first =>
      if !layout.isManual then Future.successful(first)
      else
        val places = FreePlaces.computed(graph, layout, first)
        val drawn =
          if places.isEmpty then Future.successful(first)
          else drawOnce(draw, graph, layout.placed(places), bends, images).map(_.copy(placed = places))
        drawn.map(withTouching)
    // The finish steps see the final paths, so they come last, and one time for each drawing.
    complete.map(FinishStep.applyAll(_, graph))

  /** One render: Graphviz, and in a free layout the bends, the nested group boxes and the room of the labels. */
  private def drawOnce(
      draw:   DrawText,
      graph:  ViewerGraph,
      layout: DiagramLayout,
      bends:  Map[ArrowId, Vector[LayoutPoint]],
      images: LocalImages
  ): Future[SvgWithPositions] =
    given ExecutionContext = Graphviz.sameTask
    val drawn = FreeLayout.renderGraph(images.graph(graph), layout)
    val dot   = DotText(DotPrinter.graphToText(drawn, omitInternal = false))
    draw(dot, images.table).flatMap: drawnSvg =>
      val svg      = drawnSvg.copy(layout = Some(layout))
      // An arrow with bends ends on the hull of the points of a rounded outline, a little outside the corner. It
      // moves to the drawn outline, as each arrow of the layout (see RoundedArrowEnds).
      val rerouted =
        if bends.isEmpty then svg else RoundedArrowEnds.applyTo(BendRender.applyTo(svg, graph, layout, bends))
      // neato draws only the top group boxes. In a free layout, more passes draw the nested boxes (see
      // NestedGroupBoxes), and then each box gets the room for its label.
      // neato ignores `lhead` and `ltail`. In a free layout, such an arrow ends at the border of the drawn group box,
      // as in dot (see BendRender.clipAtGroupBoxes).
      if layout.isManual then
        NestedGroupBoxes.addTo(draw, drawn, rerouted, images).map: boxes =>
          BendRender.clipAtGroupBoxes(ClusterLabelRoom.applyTo(boxes), graph)
      else Future.successful(rerouted)

  /** The drawing with the ids of two nodes that touch, when neato drew each arrow straight because nodes touch. */
  private def withTouching(drawn: SvgWithPositions): SvgWithPositions =
    if !drawn.warnings.contains(TouchWarning) then drawn
    else
      val boxes = drawn.nodePositions.map: (id, p) =>
        val (w, h) = drawn.nodeSizes.getOrElse(id, (54.0, 36.0))
        id -> FreePlacement.Box.around(LayoutPoint(p.x, p.y), w, h)
      drawn.copy(touching = Some(FreePlacement.touchingPair(boxes).fold(Seq.empty)((a, b) => Seq(a, b))))

