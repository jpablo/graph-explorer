package org.jpablo.graphexplorer.viewer.components.svgCanvas

import org.jpablo.graphexplorer.viewer.backends.graphviz.Graphviz
import org.jpablo.graphexplorer.viewer.backends.mermaid.MermaidBackend
import org.jpablo.graphexplorer.viewer.components.{CanvasBarsPlacement, LegendPlacement}
import org.jpablo.graphexplorer.viewer.components.selection.SelectableElement
import org.jpablo.graphexplorer.viewer.domUtils.querySelectorAllT
import org.jpablo.graphexplorer.viewer.state.{CanvasTransform, FitMargins, FitMode}
import org.jpablo.graphexplorer.viewer.utils.BBox
import org.scalajs.dom

/** The measures of the 2D canvas for Fit, Fit width and Fit height (see [[CanvasTransform.fitClearOf]]). */
object CanvasFit:

  /** The elements that put marks on the screen. A label is a `text` (Graphviz, Mermaid) or a `foreignObject`
    * (Mermaid).
    */
  private val MarkSelector =
    "path, rect, circle, ellipse, line, polyline, polygon, text, image, use, foreignObject"

  /** The containers whose marks are not a part of the drawing.
    *
    *   - Definitions: markers, symbols, clip paths, masks and patterns show only through a reference.
    *   - The overlays of the app: the count badges and the link icons, the detours of the selected functions, the
    *     marks of the selection, the controls of a new arrow and of the ends of an arrow, the arrow that a drag
    *     draws, the overlays of a record cell, the exit ghosts of a layout transition. Thus a fit does not change
    *     with the selection.
    *   - The hit area of an arrow. It is a copy of the path, so it adds nothing.
    */
  private val NotDrawingSelector =
    Seq(
      "defs",
      "marker",
      "symbol",
      "clipPath",
      "mask",
      "pattern",
      s".${CountBadges.layerClass}",
      s".${DetourArrows.layerClass}",
      s".${SelectableElement.decorationClass}",
      s".${SelectableElement.selectionRectClass}",
      s".${SelectableElement.selectionCasingClass}",
      "g.new-arrow-control",
      "g.edge-endpoint-disk",
      "#dragging-arrow-group",
      s"#${RecordCellOverlay.overlayId}",
      s"#${RecordCellOverlay.dropId}",
      s".${SelectableElement.exitGhostClass}",
      s".${SelectableElement.hitAreaClass}"
    ).mkString(", ")

  /** The background of the drawing. It is not a part of the drawing for a fit.
    *
    *   - Mermaid: the sheet that the app adds (`MermaidBackend.addSheet`). It covers the viewBox, with the padding of
    *     Mermaid.
    *   - Graphviz: the first polygon of the root graph group, also in the link of the graph (see
    *     `Graphviz.sheetOf`). It covers the graph and its `pad`.
    */
  private def backgroundsOf(group: dom.svg.G): Set[dom.Element] =
    val sheets = group.querySelectorAllT[dom.Element](s"rect.${MermaidBackend.sheetClass}").toSet
    val polygon =
      if group.classList.contains("graph") then Graphviz.sheetOf(group) else None
    sheets ++ polygon

  /** The bounds of the drawing of `svg`, in the user space inside the drawing group (`CanvasRoot.mainGroup`).
    *
    * The function measures the screen box of each mark, and converts the union to user units with the inverse of the
    * screen transform of the group. That transform has a scale and a translation only, so a box stays a box.
    *
    * It is empty when the drawing has no mark with a size, or when the svg has no screen transform (it is not in
    * the document, or it does not show).
    *
    * The function measures at a zoom of 1, with no pan: the viewBox then fills the SVG box. It removes the transform
    * of the canvas for the measure, and it puts the transform back before it returns. The browser paints neither
    * change. The measure must not use the zoom of now. At a very small zoom, a text is less than 1 px high, and
    * Chromium on Linux gives it a box of approximately 1 px. The inverse of the screen transform then makes that
    * error approximately 100 times larger. Two cases had this zoom: the drawing after the empty drawing (Auto shows
    * the empty drawing at the natural scale, approximately 0.02), and a fit after the smallest zoom.
    */
  def drawingBounds(svg: dom.svg.SVG): Option[BBox] =
    val group     = CanvasRoot.mainGroup(svg)
    val transform = Option(group.getAttribute("transform"))
    group.removeAttribute("transform")
    try drawingBoundsNow(svg, group)
    finally transform.foreach(group.setAttribute("transform", _))

  /** The bounds of the drawing of `svg` with the transform of now of `group` (see [[drawingBounds]]). */
  private[svgCanvas] def drawingBoundsNow(svg: dom.svg.SVG, group: dom.svg.G): Option[BBox] =
    val backgrounds = backgroundsOf(group)
    var left        = Double.PositiveInfinity
    var top         = Double.PositiveInfinity
    var right       = Double.NegativeInfinity
    var bottom      = Double.NegativeInfinity
    group
      .querySelectorAllT[dom.Element](MarkSelector)
      .foreach: el =>
        if !backgrounds.contains(el) && el.closest(NotDrawingSelector) == null then
          val r = el.getBoundingClientRect()
          // An element with `display: none`, an empty text and an empty label have no box.
          if r.width > 0 || r.height > 0 then
            left = left min r.left
            top = top min r.top
            right = right max r.right
            bottom = bottom max r.bottom
    Option(group.getScreenCTM())
      .filter(_ => left <= right && top <= bottom)
      .map: ctm =>
        val inverse = ctm.inverse()
        def toUser(x: Double, y: Double) =
          val p = svg.createSVGPoint()
          p.x = x
          p.y = y
          p.matrixTransform(inverse)
        val a = toUser(left, top)
        val b = toUser(right, bottom)
        BBox(a.x min b.x, a.y min b.y, (b.x - a.x).abs, (b.y - a.y).abs)

  /** The box of the open legend card (`NotationLegend`) over the canvas of `svg`, in px from the top-left corner of the
    * box `svgBox` of the svg. The function only reads the DOM.
    *
    * It is empty when the card is closed, and when the page has no legend. The legend is next to the canvas container
    * of the svg. Thus an svg with no canvas container (an item of a board) has no card.
    */
  private[viewer] def legendCardOver(svg: dom.svg.SVG, svgBox: dom.DOMRect): Option[BBox] =
    for
      container <- Option(svg.closest("#canvas-container").asInstanceOf[dom.html.Element])
      area      <- Option(container.parentElement)
      card      <- Option(area.querySelector(s".${LegendPlacement.cardClass}"))
      r = card.getBoundingClientRect()
      if r.width > 0 && r.height > 0
    yield BBox(r.left - svgBox.left, r.top - svgBox.top, r.width, r.height)

  /** The space between the drawing and the bars, in px. */
  private val BarsGapPx = 8.0

  /** The margins of a fit of the drawing of `svg`: [[CanvasTransform.FitMarginsPx]], with a larger bottom margin when
    * the bars over the canvas (`CanvasBars`) have more than one line. `svgBox` is the box of the svg. The function only
    * reads the DOM.
    *
    * The bars are in the same box of the page as the canvas area. Thus an svg with no such box (an item of a board, a
    * print) has the plain margins.
    */
  private[viewer] def marginsOver(svg: dom.svg.SVG, svgBox: dom.DOMRect): FitMargins =
    val plain = CanvasTransform.FitMarginsPx
    val barsSpace =
      for
        stage <- Option(svg.closest(s".${CanvasBarsPlacement.stageClass}"))
        bars  <- Option(stage.querySelector(s".${CanvasBarsPlacement.barsClass}"))
        r = bars.getBoundingClientRect()
        if r.height > 0
      yield svgBox.bottom - r.top + BarsGapPx
    barsSpace.fold(plain)(space => plain.copy(bottom = plain.bottom max space))

  /** The transform of the fit `mode` of the drawing of `svg`, with a zoom of `maxZoom` or less. The fit keeps the
    * drawing above the bars (see [[marginsOver]]) and clear of the open legend card (see
    * [[CanvasTransform.fitClearOf]]).
    *
    * It is empty when the svg has no size on the screen: it is not in the document, or the canvas is hidden.
    *
    * @param known the bounds of the drawing (see [[drawingBounds]]), when the caller has them. Else the function
    *              measures them.
    */
  def transform(
      svg:     dom.svg.SVG,
      mode:    FitMode,
      maxZoom: Double = Double.PositiveInfinity,
      known:   Option[BBox] = None
  ): Option[CanvasTransform] =
    // A new svg has its box and its bounds in the batch of its mount (see `MountMeasure`). A read here, after the
    // writes of the mount, made the browser compute the layout of the new drawing again.
    val measured = MountMeasure.of(svg)
    val box      = measured.fold(svg.getBoundingClientRect())(_.svgBox)
    val vb       = svg.viewBox.baseVal
    Option
      .when(box.width > 0 && box.height > 0 && vb != null && vb.width > 0 && vb.height > 0):
        BBox(vb.x, vb.y, vb.width, vb.height)
      .map: viewBox =>
        val card    = measured.fold(legendCardOver(svg, box))(_.legendCard)
        val drawing = known.orElse(measured.fold(drawingBounds(svg))(_.drawing)).getOrElse(viewBox)
        val margins = measured.fold(marginsOver(svg, box))(_.fitMargins)
        CanvasTransform.fitClearOf(card, mode, box.width, box.height, viewBox, drawing, maxZoom, margins)
