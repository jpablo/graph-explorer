package org.jpablo.graphexplorer.viewer.state

import com.raquo.airstream.core.Transaction
import org.jpablo.graphexplorer.viewer.components.selection.{SelectableElement, SelectableElementStrategy}
import org.jpablo.graphexplorer.viewer.components.svgCanvas.{CanvasFit, CanvasRoot, LayoutTransition, MountMeasure}
import org.jpablo.graphexplorer.viewer.models.{ElementIds, NodeId}
import org.jpablo.graphexplorer.viewer.utils.{BBox, ClientPoint}
import org.scalajs.dom

import scala.scalajs.js

/** Viewport anchoring across re-layouts.
  *
  * dot is a global optimizer: a small graph edit can produce a very different
  * layout, and with the pan/zoom transform unchanged the whole drawing appears
  * to teleport. Anchoring compensates: pick a FOCAL node (the selection, else
  * whatever sits nearest the viewport center), remember where it was on
  * SCREEN just before the swap, and after the new SVG mounts pan so that node
  * lands back on the same screen point. The layout still rearranges around it,
  * but the user's point of attention holds still.
  *
  * Both halves run synchronously around the same render (capture in the
  * signal's map while the old SVG is still mounted; apply in the new SVG's
  * mount callback, before paint), so there is no visible double-jump.
  */
trait LayoutStabilityOps:
  this: ViewerState =>

  /** User toggle for the layout-change animation (anchoring is always on —
    * it's a correction, not an effect). */
  val animateLayoutChanges: com.raquo.airstream.state.Var[Boolean] =
    com.raquo.airstream.state.Var(true)

  private var lastRenderedSvg:   Option[dom.svg.SVG]              = None
  /** The bounds of the drawing of `lastRenderedSvg` at its mount (see `CanvasFit.drawingBounds`). */
  private var lastDrawing:       Option[BBox]                     = None
  /** The focal node, its client center, and its client px for one user unit, before the swap. */
  private var pendingAnchor:     Option[(NodeId, Double, Double, Double)] = None
  private var pendingTransition: Option[LayoutTransition.Snapshot] = None
  private var cancelTransition:  Option[() => Unit]               = None

  /** The offset of the layout of the drawing on the canvas, when that drawing is a free layout (see
    * `ManualLayoutOps.layoutOffsetNow`). It gives the map from a place of the layout to the screen.
    */
  private var drawnFreeOffset: Option[(Double, Double)] = None

  /** The map from the layout to the screen of the OLD drawing: the screen matrix of its drawing group, and the offset
    * of its layout. Only a free layout has it.
    */
  private var pendingFreeMap: Option[(dom.SVGMatrix, (Double, Double))] = None

  /** True when the OLD drawing shows no node. Its map from the layout to the screen then has no use for the new
    * drawing (see `keepFreeLayoutMap`).
    */
  private var pendingEmptyDrawing: Boolean = false

  /** None when the element has no rendered geometry (a hidden tab/pane makes
    * getBoundingClientRect return zeros) — anchoring on a degenerate
    * measurement computes a garbage delta and throws the viewport off-screen.
    */
  private def clientCenter(e: dom.Element): Option[(Double, Double)] =
    val r = e.getBoundingClientRect()
    if r.width == 0 && r.height == 0 then None
    else Some((r.left + r.width / 2, r.top + r.height / 2))

  /** The measures of an OLD drawing for a swap: the screen matrix of its drawing group (a free layout only), the
    * snapshot of the transition, the client center of each node, the screen scale of each node that can be the
    * focal, and true when the drawing has no node.
    */
  private final case class OldMeasure(
      svg:          dom.svg.SVG,
      strategy:     SelectableElementStrategy,
      groupCtm:     Option[dom.SVGMatrix],
      transition:   Option[LayoutTransition.Snapshot],
      nodes:        Seq[(NodeId, (Double, Double))],
      scales:       Map[NodeId, Double],
      emptyDrawing: Boolean
  )

  /** The measures that [[measureBeforeDraw]] took in this task. */
  private var early: Option[OldMeasure] = None

  /** Just before a renderer builds a new drawing: measure the OLD drawing, for the swap that comes in this task.
    *
    * At this point no change of the DOM comes before the reads in the task, so the browser has the layout of the page
    * already. At the swap, the new drawing is built and the selection marks of the old drawing changed: there the
    * reads made the browser compute the layout of the page again. The measures are valid in this task only.
    */
  def measureBeforeDraw(strategy: SelectableElementStrategy): Unit =
    lastRenderedSvg.filter(_.isConnected).foreach: old =>
      val measured = measureOld(old, strategy, wantsTransitionNow)
      early = Some(measured)
      // A microtask runs after the task, before the next event or frame. A renderer that draws later (Mermaid draws
      // in a promise) does not call this method, and its swap measures at the swap.
      js.Dynamic.global.queueMicrotask((() => if early.exists(_ eq measured) then early = None): js.Function0[Unit])

  /** True when a swap can get a transition now: the setting is on, the system does not reduce motion, and the
    * document shows. A hidden document gets no animation frames, so it gets no transition (see
    * LayoutTransition.animate).
    */
  private def transitionsOnNow: Boolean =
    animateLayoutChanges.now() && !LayoutTransition.reducedMotion && !LayoutTransition.documentHidden

  /** True when the swap of now gets a transition: [[transitionsOnNow]], and the swap is not from a free layout to a
    * free layout. In the manual mode the person puts each node, and the new drawing shows at once.
    */
  private def wantsTransitionNow: Boolean =
    // The old drawing was a free layout, and the state now gives a free layout for the new drawing.
    val freeToFree = drawnFreeOffset.isDefined && drawsFreeLayoutNow
    transitionsOnNow && !freeToFree

  /** Measure the OLD drawing `old`. It only reads the DOM. */
  private def measureOld(old: dom.svg.SVG, strategy: SelectableElementStrategy, wantsTransition: Boolean): OldMeasure =
    // Snapshot for the transition FIRST, mid-flight if one is running — the
    // measurements are visual (client space), so an interrupted animation
    // continues from wherever it was instead of snapping.
    val transition = Option.when(wantsTransition)(LayoutTransition.capture(old, strategy))
    val all        = SelectableElement.findAll(old, strategy)
    val nodes      = all.flatMap(se => se.nodeId.flatMap(id => clientCenter(se.ref).map(c => (id, c))))
    // The focal is the first selected node, else the node nearest to the center of the window (see
    // [[beforeLayoutSwap]]). Only these two can be the focal, thus only they get a scale. A scale for each selected
    // node made a "select all" cost one search of the drawing for each node.
    val selected = selection.now().nodeIds
    val focal    = nodes.find((id, _) => selected.contains(id)).map(_._1).toSeq ++ nearestToCenter(nodes).map(_._1)
    // The element of each focal comes from `all`: a query by id searches the whole drawing in Mermaid.
    val refOf = all.iterator.flatMap(se => se.nodeId.filter(focal.contains).map(_ -> se.ref)).toMap
    OldMeasure(
      svg = old,
      strategy = strategy,
      groupCtm = if drawnFreeOffset.isDefined then Option(CanvasRoot.mainGroup(old).getScreenCTM()) else None,
      transition = transition,
      nodes = nodes,
      scales = focal.distinct.map(id => id -> refOf.get(id).fold(screenScaleOf(old, id, strategy))(ctmScale)).toMap,
      emptyDrawing = all.forall(_.nodeId.isEmpty)
    )

  /** The node whose client center is nearest to the center of the window. */
  private def nearestToCenter(nodes: Seq[(NodeId, (Double, Double))]): Option[(NodeId, (Double, Double))] =
    val cx = dom.window.innerWidth / 2.0
    val cy = dom.window.innerHeight / 2.0
    nodes.minByOption { (_, c) =>
      val dx = c._1 - cx
      val dy = c._2 - cy
      dx * dx + dy * dy
    }

  /** While the OLD svg is still mounted: choose the focal node and remember its
    * screen position.
    *
    * The measures come from [[measureBeforeDraw]] when it measured this svg in this task. Else this method measures
    * the old svg now.
    */
  def beforeLayoutSwap(strategy: SelectableElementStrategy): Unit =
    val wantsTransition = wantsTransitionNow
    pendingAnchor = None
    pendingTransition = None
    val measured =
      lastRenderedSvg.filter(_.isConnected).map: old =>
        early
          .filter(m => (m.svg eq old) && (m.strategy eq strategy) && (m.transition.isDefined || !wantsTransition))
          .getOrElse(measureOld(old, strategy, wantsTransition))
    early = None
    pendingFreeMap =
      for
        m      <- measured
        offset <- drawnFreeOffset
        ctm    <- m.groupCtm.filter(_.a > 0)
      yield (ctm, offset)
    pendingEmptyDrawing = measured.exists(_.emptyDrawing)
    measured.foreach { m =>
      if wantsTransition then pendingTransition = m.transition
      if m.nodes.nonEmpty then
        val selected = selection.now().nodeIds
        val focal    = m.nodes.find((id, _) => selected.contains(id)).orElse(nearestToCenter(m.nodes))
        pendingAnchor = focal.map((id, c) => (id, c._1, c._2, m.scales.getOrElse(id, screenScaleOf(m.svg, id, strategy))))
    }
    // All measurements are done — a still-running previous animation can stop.
    cancelTransition.foreach(_())
    cancelTransition = None

  /** End a running layout transition at once: each element goes to the place of the new layout. A drag of a node or
    * of a bend measures the drawing when it starts, and it writes the transforms and the paths of the drawing. A frame
    * of the transition must not write over them, and the drag must not measure a frame of the transition (ADR 0004).
    */
  def finishLayoutTransition(): Unit =
    cancelTransition.foreach(_())
    cancelTransition = None

  /** The client px for one user unit of the element `e`: the `a` of its screen matrix, or 0 with no matrix. */
  private def ctmScale(e: dom.Element): Double =
    val ctm = e.asInstanceOf[js.Dynamic].getScreenCTM()
    if ctm == null || js.isUndefined(ctm) then 0.0 else ctm.a.asInstanceOf[Double]

  /** The screen scale of the node `id` in the drawing `svg`, or 0 when the drawing does not show it. */
  private def screenScaleOf(svg: dom.svg.SVG, id: NodeId, strategy: SelectableElementStrategy): Double =
    SelectableElement.query(svg, ElementIds.from(id), strategy).headOption.fold(0.0)(se => ctmScale(se.ref))

  /** True when the swap keeps the screen scale and the screen place of the focal node `id` exactly: the new drawing
    * is a free layout, and `id` has a stored position. Its place in the layout then did not change in the new layout,
    * or the person moved it there on the screen (a drag holds the node at its drop place until the swap).
    */
  private def keepsScreenScale(id: NodeId, oldScale: Double, newScale: Double): Boolean =
    oldScale > 0 && newScale > 0 && hasFreeLayoutNow && layout.now().point(id.value).isDefined

  /** From a free layout to a free layout: the new drawing keeps the map from the layout to the screen. Then each node
    * that did not move in the layout stays on the screen, and a moved node moves on the screen by its move. The
    * anchor is not a node: a nudge moves the selected node, and an anchor on it kept it still on the screen, so the
    * rest of the drawing moved. A drag holds the node at the drop place until the swap, and the map puts it there too.
    *
    * An old drawing with no node is an exception. It is a small sheet, and the svg stretches it to the size of the
    * canvas, so its screen matrix has a very large scale. The map of an empty drawing has the natural scale from the
    * origin of its drawing group (see `ManualLayoutOps.layoutPointAt`). The new drawing gets that map (see
    * [[showAtNaturalScale]]).
    *
    * @return false when the old drawing or the new drawing is not a free layout
    */
  private def keepFreeLayoutMap(newSvg: dom.svg.SVG): Boolean =
    val kept =
      for
        (oldCtm, oldOffset) <- pendingFreeMap
        if drawsFreeLayoutNow
        group   = CanvasRoot.mainGroup(newSvg)
        newCtm <- Option(group.getScreenCTM()).filter(_.a > 0)
      yield
        val newOffset = layoutOffsetNow()
        // A place of the layout. Any place works. A pinned node is near the drawing, so the numbers stay small.
        val pinned = layout.now().nodes.headOption.map((_, place) => (place.x, place.y))
        val p      = pinned.getOrElse((0.0, 0.0))
        def client(ctm: dom.SVGMatrix, offset: (Double, Double)): ClientPoint =
          val (x, y) = (p._1 - offset._1, -(p._2 - offset._2))
          ClientPoint(ctm.a * x + ctm.c * y + ctm.e, ctm.b * x + ctm.d * y + ctm.f)
        val now = client(newCtm, newOffset)
        if pendingEmptyDrawing then
          val n = ManualLayoutOps.NaturalPxPerPoint
          val (x, y) = (p._1 - oldOffset._1, -(p._2 - oldOffset._2))
          showAtNaturalScale(newSvg, newCtm.a, pinned.map(_ => (now, ClientPoint(oldCtm.e + n * x, oldCtm.f + n * y))))
        else keepScaleAndPlace(group, now, client(oldCtm, oldOffset), newCtm.a, oldCtm.a)
    kept.isDefined

  /** Show the new drawing `svg` at the natural scale of Graphviz: one layout point is 4/3 CSS px on the screen. A
    * drawing that is larger than the canvas at that scale gets the fit of the Fit button.
    *
    * @param scaleNow the client px for one user unit of the drawing group of `svg` now
    * @param pinned   the client point of a pinned node now, and its client point in the map of the empty drawing (near
    *                 the point of the double-click, of the pointer, or of the drop). The node goes to the second point.
    *                 With no pinned node, the drawing goes to the center of the space inside the margins of a fit (see
    *                 [[naturalFit]]).
    */
  private def showAtNaturalScale(svg: dom.svg.SVG, scaleNow: Double, pinned: Option[(ClientPoint, ClientPoint)]): Unit =
    val natural = naturalZoom(scaleNow)
    pinned match
      case Some((now, before)) if CanvasFit.transform(svg, FitMode.Page).forall(_.zoom >= natural) =>
        keepScaleAndPlace(CanvasRoot.mainGroup(svg), now, before, scaleNow, ManualLayoutOps.NaturalPxPerPoint)
      case _ => naturalFit(svg, natural).foreach(f => resetView(Some(f)))

  /** The zoom that gives the natural scale of the renderer of now (`Renderer.naturalPxPerUnit`), when the drawing
    * group shows `scaleNow` client px for one user unit at the zoom of now. The client px for one user unit change in
    * proportion to the zoom. A free layout always draws with Graphviz, so its natural scale is
    * [[ManualLayoutOps.NaturalPxPerPoint]].
    */
  private def naturalZoom(scaleNow: Double): Double =
    naturalZoomAt(zoomNow, scaleNow)

  /** The same as [[naturalZoom]], for a drawing group that shows `scale` client px for one user unit at the zoom
    * `zoom`.
    */
  private def naturalZoomAt(zoom: Double, scale: Double): Double =
    zoom * rendererNow.naturalPxPerUnit / scale

  /** The fit of the Fit button for the drawing `svg`, with a zoom of `natural` or less (see `CanvasTransform.fit`).
    * A drawing that fits goes to the center of the space inside the margins. A drawing that is larger than the canvas
    * at the natural scale keeps the full fit.
    */
  private def naturalFit(svg: dom.svg.SVG, natural: Double, known: Option[BBox] = None): Option[CanvasTransform] =
    CanvasFit.transform(svg, FitMode.Page, maxZoom = natural, known = known)

  /** The fit of Auto for the new drawing `svg`: the fit of the Fit button, with no zoom past the natural scale of the
    * renderer (see [[naturalZoom]]). Else one small node fills the canvas. This limit applies to each diagram,
    * automatic or manual. The Fit buttons have no limit.
    *
    * @param known the bounds of the drawing, when the caller has them (see `CanvasFit.transform`)
    */
  private def autoFitOf(svg: dom.svg.SVG, known: Option[BBox] = None): Option[CanvasTransform] =
    // A new svg measured its drawing group with no canvas transform, at zoom 1, when it mounted (see `MountMeasure`).
    // A read here, after the writes of the mount, made the browser compute the layout of the new drawing again.
    val measured = MountMeasure.of(svg).map(_.plainGroupCtm.filter(_.a > 0).map(m => naturalZoomAt(1.0, m.a)))
    val natural  = measured.getOrElse(Option(CanvasRoot.mainGroup(svg).getScreenCTM()).filter(_.a > 0).map(m => naturalZoom(m.a)))
    natural match
      case Some(zoom) => naturalFit(svg, zoom, known)
      case None       => CanvasFit.transform(svg, FitMode.Page, known = known)

  /** The space for the drawing changed with no new layout: the legend card opened, closed or changed its size, the
    * canvas changed its size under an open card, or the bars of the canvas got more or fewer lines. With Auto on, fit
    * the drawing again. With Auto off, the view of the person stays.
    *
    * The bounds of the drawing come from its mount. A layout transition moves the marks for a moment after the mount,
    * and a measure in that time gives the bounds of a frame of the transition.
    */
  def fitSpaceChanged(): Unit =
    if autoFit.now() then
      lastRenderedSvg.filter(_.isConnected).foreach(svg => resetView(autoFitOf(svg, lastDrawing)))

  /** When the NEW svg has just mounted: pan so the focal node keeps its screen
    * position. A focal that vanished in the new layout (hidden, collapsed
    * away) simply means no anchoring this round.
    */
  def afterLayoutSwap(newSvg: dom.svg.SVG, strategy: SelectableElementStrategy): Unit =
    lastRenderedSvg = Some(newSvg)
    lastDrawing = MountMeasure.of(newSvg).flatMap(_.drawing)
    // Under auto-fit, FIT is the framing policy: re-frame the new drawing now
    // (synchronously, pre-paint) and let the transition glide elements from
    // their old screen positions into the refit frame. Anchoring stands aside.
    // The fit measures `newSvg` itself. The transition has not started yet,
    // so each element is at its new place. The fit stops at the natural scale
    // of the renderer, in each diagram (see `autoFitOf`).
    if autoFit.now() then resetView(autoFitOf(newSvg))
    else if keepFreeLayoutMap(newSvg) then ()
    else
      pendingAnchor.foreach { (id, oldX, oldY, oldScale) =>
        SelectableElement
          .query(newSvg, ElementIds.from(id), strategy)
          .headOption
          .foreach { se =>
            clientCenter(se.ref).foreach { (newX, newY) =>
              val newScale = ctmScale(se.ref)
              if keepsScreenScale(id, oldScale, newScale) then
                // A free layout with a pinned focal: the drawing keeps its screen scale, and the focal keeps its
                // screen place. A pinned node does not move in the layout, so there is no limit to the correction.
                keepScaleAndPlace(CanvasRoot.mainGroup(newSvg), ClientPoint(newX, newY), ClientPoint(oldX, oldY), newScale, oldScale)
              else
                val dx = newX - oldX
                val dy = newY - oldY
                // Anchoring exists to damp SMALL jumps. When the focal moved a
                // large fraction of the viewport, the layout reorganized
                // globally (e.g. expanding a corner-dwelling box back into a
                // big drawing) — chasing the focal would drag the rest of the
                // diagram off-canvas. Let the default framing stand and leave
                // continuity to the animated transition.
                val limit = (dom.window.innerWidth min dom.window.innerHeight) * 0.4
                if (dx.abs max dy.abs) <= limit && (dx.abs > 0.5 || dy.abs > 0.5) then
                  // The node's <g> carries no transform of its own, so its screen
                  // CTM is exactly (viewBox mapping ∘ zoom): client px per layout
                  // unit, the precise factor the compensation needs.
                  val ctm = se.ref.asInstanceOf[js.Dynamic].getScreenCTM()
                  if ctm != null then
                    panCompensateClient(dx, dy, ctm.a.asInstanceOf[Double], ctm.d.asInstanceOf[Double])
            }
          }
      }
    pendingAnchor = None
    pendingFreeMap = None
    pendingEmptyDrawing = false
    drawnFreeOffset = Option.when(drawsFreeLayoutNow)(layoutOffsetNow())
    // The new view first, the transition second. The transition measures the new drawing in client space. If it
    // measures before the drawing group has the new zoom and pan, frame 0 starts from a wrong frame, and each element
    // jumps. The view writes above are `Var.set` calls. Inside a transaction, a `Var.set` runs in a later
    // transaction, and the drawing group gets the new transform there (the `transform` binder of `SvgCanvas`). Thus
    // the transition starts in a transaction after those writes. Airstream runs it in the same task, before the
    // browser paints. Outside a transaction, the writes and the transition run at once, in this order.
    val snapshot = pendingTransition
    pendingTransition = None
    snapshot.foreach: snap =>
      Transaction: _ =>
        // A newer render can come before this transaction. Then this svg is not the drawing any more, and the newer
        // swap has its own transition.
        if lastRenderedSvg.exists(_ eq newSvg) && newSvg.isConnected then
          cancelTransition = LayoutTransition.animate(newSvg, strategy, snap)
