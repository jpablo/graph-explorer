package org.jpablo.graphexplorer.viewer.components.svgCanvas

import com.raquo.laminar.api.L.*
import com.raquo.laminar.codecs.StringAsIsCodec
import org.jpablo.graphexplorer.SvgMods
import org.jpablo.graphexplorer.viewer.domUtils.querySelectorAllT
import org.scalajs.dom

import scala.scalajs.js
import scala.scalajs.js.annotation.JSGlobal

/** Canvas CONTROLS hold a constant size on SCREEN. They are chrome sitting on
  * the drawing, not part of it: zoom must not inflate them into dinner plates,
  * nor shrink them out of reach — and a control drawn beside a fixed-size one
  * must not drift away from it (the new-arrow circle grew past the count badge
  * it stands next to, because only the badge was ever re-fitted).
  *
  * A control's transform is three things: an ANCHOR in user units — a point on
  * the drawing it belongs to, which does NOT move with zoom — an OFFSET from
  * that anchor in screen px, and its box size in screen px. All three travel on
  * the element, so [[refit]] can recompute the transform whenever the canvas
  * transform changes underneath. Computing the geometry once was the bug: it is
  * right only at the zoom it was built at.
  */
object ScreenConstant:

  /** What a control's transform is computed from.
    *
    * @param designBox
    *   the control's size in its OWN drawing units — `sizePx / designBox` is
    *   the scale that maps the drawn shape onto its screen size.
    * @param maxUser
    *   the largest size of the control in user units, for a control on an object that can be smaller than the control.
    *   The control then shrinks with the object in a zoom out, down to [[MinSizePx]]. None: the size is constant.
    */
  case class Anchored(
      ax:        Double,
      ay:        Double,
      oxPx:      Double,
      oyPx:      Double,
      sizePx:    Double,
      designBox: Double,
      maxUser:   Option[Double] = None
  ):
    /** The size on the screen, when one client px is `upp` user units. */
    def shownPx(upp: Double): Double =
      maxUser.fold(sizePx)(m => math.min(sizePx, math.max(MinSizePx, m / upp)))

  /** A control with a limit ([[Anchored.maxUser]]) is never smaller than this: the user must see it. */
  private[svgCanvas] val MinSizePx = 6.0

  private val axAttr   = svg.svgAttr("data-ax", StringAsIsCodec, None)
  private val ayAttr   = svg.svgAttr("data-ay", StringAsIsCodec, None)
  private val oxAttr   = svg.svgAttr("data-ox", StringAsIsCodec, None)
  private val oyAttr   = svg.svgAttr("data-oy", StringAsIsCodec, None)
  private val sizeAttr = svg.svgAttr("data-size-px", StringAsIsCodec, None)
  private val boxAttr  = svg.svgAttr("data-design-box", StringAsIsCodec, None)
  private val maxAttr  = svg.svgAttr("data-max-user", StringAsIsCodec, None)

  /** User units per CLIENT pixel in `reference`'s frame. None when there is no
    * usable CTM (a hidden or pre-layout svg): writing a scale from a fallback
    * of 1 there blows the control up to diagram-units size until the next
    * pan/zoom, so callers skip and keep the last good geometry instead.
    */
  def userPerPx(reference: dom.Element): Option[Double] =
    Option(reference.asInstanceOf[js.Dynamic].getScreenCTM().asInstanceOf[dom.SVGMatrix])
      .map(m => math.abs(m.a))
      .filter(_ > 0)
      .map(1.0 / _)

  // ---- non-scaling-stroke correction -------------------------------------
  //
  // `vector-effect: non-scaling-stroke` is the primitive the whole
  // screen-constant story rests on: it holds a stroke at a fixed CLIENT width
  // however the canvas is zoomed, for free, without a per-frame DOM write.
  //
  // Chrome does not honour it in client px on a HiDPI display. It resolves the
  // width in DEVICE px, so at devicePixelRatio 2 a stroke asked to be 20px
  // renders 10 — measured, in an isolated svg with no viewBox, no transform and
  // no zoom, against a plain stroke of the same width that rendered 20. Every
  // decoration built on the primitive therefore came out at HALF its intended
  // size, and only on HiDPI: the selection casing rendered a 2.5px band as
  // 1.2px of fringe and read as absent, while every DOM probe reported the
  // width as correctly specified. A dPR-1 test surface cannot see any of it.
  //
  // The correction is MEASURED rather than assumed to be devicePixelRatio.
  // This is a browser bug, not the spec — the spec makes the effect
  // resolution-independent — so the day it is fixed the probe returns 1.0 and
  // every caller keeps working untouched. That is the whole reason not to
  // hard-code `* devicePixelRatio`: it would silently DOUBLE every decoration
  // the moment the bug went away, on a path nobody would be watching.

  /** Stroke width used by [[measuredFactor]]. Wide enough that a half-pixel of
    * hit-test granularity is noise against it. */
  private val ProbePx = 32.0

  /** (devicePixelRatio, factor) — re-measured when the ratio changes, which is
    * what moving the window to a different monitor does. */
  private var cachedFactor: Option[(Double, Double)] = None

  /** What to MULTIPLY an intended client-px stroke width by so that a
    * non-scaling-stroke element actually renders it. 1.0 on a correct browser.
    */
  def nonScalingStrokeFactor: Double =
    val dpr = dom.window.devicePixelRatio
    cachedFactor match
      case Some((d, f)) if d == dpr => f
      case _                        =>
        val f = measuredFactor()
        // Only cache a real measurement. Before <body> exists there is nothing
        // to hit-test against, and caching the 1.0 fallback would pin the app
        // to "no correction" for the rest of the session.
        if f > 0 then cachedFactor = Some((dpr, f))
        math.max(f, 1.0)

  /** Width to write on a non-scaling-stroke element to render `clientPx`. */
  def strokeWidthFor(clientPx: Double): Double = clientPx * nonScalingStrokeFactor

  /** Inverse: what a width already specified on such an element renders as. */
  def renderedStrokePx(specifiedPx: Double): Double = specifiedPx / nonScalingStrokeFactor

  /** Draw one non-scaling-stroke line of a known width in a throwaway svg and
    * binary-search outwards for the last offset its stroke still hit-tests at.
    * `pointer-events: stroke` makes the hit region the stroke itself, so this
    * reads the RENDERED width — the thing getComputedStyle cannot tell us.
    */
  private def measuredFactor(): Double =
    val ns   = "http://www.w3.org/2000/svg"
    val body = dom.document.body
    if body == null then 0.0
    else
      val host = dom.document.createElement("div")
      host.asInstanceOf[js.Dynamic].style.cssText =
        "position:fixed;left:0;top:0;width:200px;height:200px;opacity:0;pointer-events:auto;z-index:2147483647"
      val svgEl = dom.document.createElementNS(ns, "svg")
      svgEl.setAttribute("width", "200")
      svgEl.setAttribute("height", "200")
      val path = dom.document.createElementNS(ns, "path")
      path.setAttribute("d", "M10,100 L190,100")
      path.setAttribute("fill", "none")
      path.setAttribute("stroke", "black")
      path.setAttribute("stroke-width", ProbePx.toString)
      path.asInstanceOf[js.Dynamic].style.pointerEvents = "stroke"
      path.asInstanceOf[js.Dynamic].style.vectorEffect = "non-scaling-stroke"
      svgEl.appendChild(path)
      host.appendChild(svgEl)
      body.appendChild(host)
      try
        // The rendered half-width is somewhere in (0, ProbePx]; a correct
        // browser lands at ProbePx/2, Chrome-on-HiDPI at ProbePx/(2*dPR).
        var lo = 0.0
        var hi = ProbePx
        var i  = 0
        while i < 20 do
          val mid = (lo + hi) / 2
          val hit = dom.document.elementFromPoint(100, 100 + mid)
          if hit != null && (hit eq path) then lo = mid else hi = mid
          i += 1
        if lo > 0 then ProbePx / (lo * 2) else 0.0
      finally
        val parent = host.parentNode
        if parent != null then parent.removeChild(host)

  def transformOf(a: Anchored, upp: Double): String =
    val x = a.ax + a.oxPx * upp
    val y = a.ay + a.oyPx * upp
    s"translate($x, $y) scale(${a.shownPx(upp) / a.designBox * upp})"

  /** The transform, plus the record [[refit]] recomputes it from. */
  def mods(a: Anchored, upp: Double): Seq[SvgMods] =
    Seq(
      svg.transform := transformOf(a, upp),
      axAttr        := a.ax.toString,
      ayAttr        := a.ay.toString,
      oxAttr        := a.oxPx.toString,
      oyAttr        := a.oyPx.toString,
      sizeAttr      := a.sizePx.toString,
      boxAttr       := a.designBox.toString,
      a.maxUser.map(m => maxAttr := m.toString)
    )

  /** Imperative twin of [[mods]], for controls built with raw DOM calls. */
  def place(g: dom.Element, a: Anchored, upp: Double): Unit =
    g.setAttribute("data-ax", a.ax.toString)
    g.setAttribute("data-ay", a.ay.toString)
    g.setAttribute("data-ox", a.oxPx.toString)
    g.setAttribute("data-oy", a.oyPx.toString)
    g.setAttribute("data-size-px", a.sizePx.toString)
    g.setAttribute("data-design-box", a.designBox.toString)
    a.maxUser.foreach(m => g.setAttribute("data-max-user", m.toString))
    g.setAttribute("transform", transformOf(a, upp))

  /** The selectors of the screen-constant controls on the canvas. SvgCanvas
    * re-fits this set whenever the canvas transform changes; a control NOT
    * listed here quietly grows and shrinks with the zoom, which is how the
    * new-arrow circles came to dwarf the count badges they stand beside.
    */
  private val controlSelector =
    s"g.${CountBadges.badgeClass}, g.${ArrowControlHover.controlClass}, g.edge-endpoint-disk, g.${BendControls.HandleClass}, g.${BendControls.DragDotClass}"

  /** Every screen-constant control on the canvas. The query reads no layout. */
  def controls(svg: dom.svg.SVG): Seq[dom.Element] =
    svg.querySelectorAllT[dom.Element](controlSelector)

  /** The element that gives the frame of a control: its parent. */
  def frameOf(control: dom.Element): Option[dom.Element] =
    Option(control.parentNode).collect { case e: dom.Element => e }

  /** Re-fit every screen-constant control on the canvas. */
  def refitAll(svg: dom.svg.SVG, scale: CanvasScale): Unit =
    refit(controls(svg), scale)

  /** Re-fit each control from its own stored record. Position and size come
    * back exactly as if the control had been built at the current zoom — no
    * rebuild, so listeners and drag state survive.
    */
  def refit(controls: Seq[dom.Element], scale: CanvasScale): Unit =
    controls.foreach: g =>
      for
        parent <- frameOf(g)
        upp    <- scale.userPerPx(parent)
        a      <- anchoredOf(g)
      do g.setAttribute("transform", transformOf(a, upp))

  private def anchoredOf(g: dom.Element): Option[Anchored] =
    for
      ax   <- num(g, "data-ax")
      ay   <- num(g, "data-ay")
      ox   <- num(g, "data-ox")
      oy   <- num(g, "data-oy")
      size <- num(g, "data-size-px")
      box  <- num(g, "data-design-box").filter(_ > 0)
    yield Anchored(ax, ay, ox, oy, size, box, num(g, "data-max-user"))

  private def num(g: dom.Element, name: String): Option[Double] =
    Option(g.getAttribute(name)).map(_.toDoubleOption).flatten

  /** The screen scale of one canvas, with no layout read during a pan or a
    * zoom.
    *
    * A read of `getScreenCTM` after a write of the canvas transform makes the
    * browser lay out the whole SVG at once. In WebKit, on a diagram of 360
    * nodes, these reads took 20 to 36 ms in each frame of a pan or a zoom.
    * This class computes the scale from values that it measured before:
    *
    *   - The screen scale of the drawing group is the base scale of the svg
    *     viewport multiplied by the zoom. A pan does not change it. Thus
    *     `upp(zoom) = upp(z0) * z0 / zoom`, from one measure at the zoom `z0`.
    *   - An element below the drawing group has a constant ratio of its scale
    *     to the scale of the drawing group, because the canvas transform is
    *     above it. The class measures the ratio one time for each element.
    *     Graphviz nodes have no scale of their own, and Mermaid nodes have a
    *     translation, but the class does not assume a ratio of 1.
    *
    * The base scale changes on a resize of the svg box or of the window, on a
    * new viewBox, and on a change of devicePixelRatio. The canvas calls
    * [[invalidate]] for each of these events. During a layout transition, the
    * node groups have tweened scales. Then the class measures each value and
    * keeps nothing.
    *
    * @param svg
    *   the svg element of the canvas
    * @param main
    *   the drawing group, the group that the canvas transform is on
    */
  final class CanvasScale(svg: dom.svg.SVG, main: dom.Element):

    /** The zoom that the canvas wrote on `main`. NaN before the first write. */
    private var zoom = Double.NaN

    /** A measure of the drawing group: user units per client px at the zoom
      * `zoom`, with the devicePixelRatio at the time of the measure. */
    private var base: Option[(upp: Double, zoom: Double, dpr: Double)] = None

    /** For each element below `main`: its user units per client px divided by
      * the user units per client px of `main`. */
    private var ratios = new ElementWeakMap[Double]()

    /** Tell the zoom that the canvas wrote on the drawing group. */
    def zoomIs(z: Double): Unit = zoom = z

    /** Forget all measures. The next read measures again. */
    def invalidate(): Unit =
      base = None
      ratios = new ElementWeakMap[Double]()

    /** Keep measures that a caller took with NO canvas transform on `main`: then the zoom is 1. `mainUpp` is the
      * user units per client px of `main`, and `others` gives the same value for elements below `main`. The class
      * then reads no layout for these elements at any zoom (see `MountMeasure`).
      */
    def measuredWithoutTransform(mainUpp: Double, others: Iterable[(dom.Element, Double)]): Unit =
      if mainUpp > 0 && mainUpp.isFinite then
        base = Some((upp = mainUpp, zoom = 1.0, dpr = dom.window.devicePixelRatio))
        others.foreach: (el, upp) =>
          if upp > 0 && upp.isFinite then ratios.set(el, upp / mainUpp)

    /** True when the class must measure each value: while a layout
      * transition tweens the nodes of the svg, and before the first write of
      * the canvas transform. */
    private def live: Boolean =
      svg.classList.contains(LayoutTransition.transitioningClass) || zoom.isNaN

    /** User units per client px of `main`. */
    private def mainUserPerPx: Option[Double] =
      if live then ScreenConstant.userPerPx(main)
      else
        val dpr = dom.window.devicePixelRatio
        base match
          case Some(b) if b.dpr == dpr => Some(b.upp * b.zoom / zoom)
          case _ =>
            val measured = ScreenConstant.userPerPx(main)
            base = measured.map(upp => (upp = upp, zoom = zoom, dpr = dpr))
            measured

    /** User units per client px in the frame of `el`. Each value comes from a
      * measure that the class keeps. A missing measure reads the layout. */
    def userPerPx(el: dom.Element): Option[Double] =
      if live then ScreenConstant.userPerPx(el)
      else if el eq main then mainUserPerPx
      else
        mainUserPerPx.flatMap: m =>
          ratios.get(el).toOption match
            case Some(ratio) => Some(m * ratio)
            case None =>
              ScreenConstant.userPerPx(el).map: upp =>
                ratios.set(el, upp / m)
                upp

    /** Measure now each value that the elements `els` need and that the class
      * does not have. Call it BEFORE a write of the canvas transform: in that
      * place, a read of the layout is free, because the browser laid out the
      * page for the frame before.
      */
    def prime(els: Iterable[dom.Element]): Unit =
      if !live then els.foreach(userPerPx)

/** The JavaScript `WeakMap`, with DOM elements as keys. An entry goes away
  * with its element, so a cache of an old svg does not stay in memory. */
@js.native
@JSGlobal("WeakMap")
private[svgCanvas] class ElementWeakMap[V] extends js.Object:
  def get(key: dom.Element): js.UndefOr[V]                = js.native
  def set(key: dom.Element, value: V): ElementWeakMap[V] = js.native
