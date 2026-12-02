package org.jpablo.graphexplorer.viewer.components.svgCanvas

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.viewer.components.CanvasPattern
import org.scalajs.dom

import scala.scalajs.js
import scala.util.Try

/** The canvas pattern as a sheet of paper under the drawing.
  *
  * The paper is a `div` with the class [[PaperClass]]. It is the first child of `#canvas-container`, before the svg.
  * The stylesheet gives the paper the image of the pattern, `--gx-canvas-img` (see style.scss, "Canvas patterns").
  * This object reads the base sizes and the base positions of the pattern from `--gx-canvas-size` and
  * `--gx-canvas-pos`, and writes them on the paper with no change. Thus the browser draws each tile at its base size.
  *
  * An inline CSS transform gives the paper the scale and the offset of the drawing:
  * `transform-origin: 0 0; transform: matrix(z, 0, 0, z, tx, ty)`, where z is the scale of the drawing on the screen.
  * Thus the browser scales the pattern as it scales the drawing, in the same frame and at the same scale. The lines
  * and the dots of the pattern get thicker and thinner with the zoom, as on paper.
  *
  * The paper has its box in the units of the drawing. The box covers the visible area of the container, with a
  * margin. Its top-left corner is at a point of the drawing that is a multiple of the largest tile. The position of
  * each layer is its base position minus that corner, modulo its size. Thus each layer stays on the origin of the
  * drawing.
  *
  * Before, this object wrote a scaled `background-size` on the container. WebKit (the desktop app) rounds the size of
  * a tile to the pixel grid. At each zoom step, the lines moved by different distances, the cells had different sizes,
  * and the major and the minor lines of graph paper did not stay together.
  *
  * A layer whose cells are smaller than [[MinTilePx]] screen pixels gets the size `0 0`, and CSS draws no image for
  * it. Thus a far zoom out shows no gray noise of very small cells. The other layers stay.
  *
  * With no drawing (the 3D view), with no pattern (`none`), or with a value that this object cannot read (a keyword, a
  * percentage), the paper is hidden (attribute [[OffAttr]]). The container then paints the pattern of the stylesheet
  * on the window.
  *
  * The paper is outside the svg. Thus an export or a copy of the svg does not include it.
  */
object CanvasPaper:

  /** The class of the paper element. */
  val PaperClass: String = "gx-canvas-paper"

  /** The attribute of a hidden paper. The stylesheet paints the pattern on the container while the paper has it. */
  val OffAttr: String = "data-gx-off"

  /** The smallest size of a tile on the screen, in px. A layer with a smaller tile is not drawn (see [[sheet]]). */
  val MinTilePx: Double = 4.0

  /** One layer of the pattern: the size of its tile and its position, in px. */
  private[svgCanvas] final case class Layer(w: Double, h: Double, x: Double, y: Double)

  /** The box of the paper in the units of the drawing, and the layers on the paper. The point (x, y) of the drawing is
    * the top-left corner of the paper.
    */
  private[svgCanvas] final case class Sheet(x: Double, y: Double, width: Double, height: Double, layers: Vector[Layer])

  /** The base layers of the pattern, from the computed values of the custom properties: `img` is `--gx-canvas-img`,
    * `sizes` is `--gx-canvas-size` and `positions` is `--gx-canvas-pos`.
    *
    * There is one layer for each image. As in CSS, a short list of sizes or of positions repeats. An empty list of
    * positions gives `0 0`. An empty image gives one layer for each size or position.
    *
    * The result is None when the canvas must use the values of the stylesheet: the image is `none`, there is no size,
    * or a value is not two lengths in px (or 0).
    */
  private[svgCanvas] def baseLayers(img: String, sizes: String, positions: String): Option[Vector[Layer]] =
    val image = img.trim
    if image == "none" then None
    else
      val sizeList = splitTopLevel(sizes).map(pair)
      val posList  = splitTopLevel(positions).map(pair)
      val sizesOk  = sizeList.nonEmpty && sizeList.forall(_.exists((w, h) => w > 0 && h > 0))
      if !sizesOk || posList.exists(_.isEmpty) then None
      else
        val ss    = sizeList.flatten
        val ps    = if posList.isEmpty then Vector((0.0, 0.0)) else posList.flatten
        val count = if image.isEmpty then math.max(ss.size, ps.size) else splitTopLevel(image).size
        Option.when(count > 0):
          Vector.tabulate(count): i =>
            val (w, h) = ss(i % ss.size)
            val (x, y) = ps(i % ps.size)
            Layer(w, h, x, y)

  /** The paper for the zoom `zoom` and the visible area from (x0, y0) to (x1, y1), in the units of the drawing.
    *
    * The period P of an axis is the largest tile size on that axis. The corner of the paper is at a multiple of P, one
    * period or more before the visible area. The paper is three periods larger than the visible area, rounded up to a
    * multiple of P and to an integer. Thus a pan changes the box only when the corner goes to the next multiple of P,
    * and the size of the box changes only with the zoom.
    *
    * Each layer keeps its base size. Its position is its base position minus the corner, in [0, size). A layer with a
    * tile smaller than [[MinTilePx]] on the screen gets the size 0 and the position 0.
    */
  private[svgCanvas] def sheet(base: Vector[Layer], zoom: Double, x0: Double, y0: Double, x1: Double, y1: Double): Sheet =
    val (px, py) = (base.map(_.w).max, base.map(_.h).max)
    val x        = (math.floor(x0 / px) - 1) * px
    val y        = (math.floor(y0 / py) - 1) * py
    val width    = math.ceil((math.ceil((x1 - x0) / px) + 3) * px)
    val height   = math.ceil((math.ceil((y1 - y0) / py) + 3) * py)
    val layers = base.map: layer =>
      if math.min(layer.w, layer.h) * zoom < MinTilePx then Layer(0, 0, 0, 0)
      else Layer(layer.w, layer.h, modulo(layer.x - x, layer.w), modulo(layer.y - y, layer.h))
    Sheet(x, y, width, height, layers)

  /** The paper element. Put it in `#canvas-container`, before the svg, so that it paints under the drawing. While it is
    * mounted, it follows the drawing of its parent (see [[Paper]]).
    */
  def apply(): HtmlElement =
    div(
      cls := PaperClass,
      aria.hidden := true,
      dataAttr(OffAttr.stripPrefix("data-")) := "",
      // The test pages have no stylesheet of the app. Thus the paper sets its own box and pointer behavior.
      styleAttr := "position: absolute; left: 0; top: 0; pointer-events: none; transform-origin: 0 0; visibility: hidden",
      onMountUnmountCallbackWithState[HtmlElement, Option[Paper]](
        mount = ctx =>
          Option(ctx.thisNode.ref.parentElement).collect { case c: dom.html.Element => c }.map: container =>
            val paper = Paper(container, ctx.thisNode.ref)
            paper.start()
            paper
        ,
        unmount = (_, paper) => paper.flatten.foreach(_.stop())
      )
    )

  /** The observers that keep the paper of `container` on its drawing.
    *
    * A measure reads the layout: the screen matrix of the drawing group (`CanvasRoot.mainGroup`), the box of the
    * container, the box of the paper, and the computed custom properties of the pattern. These changes start a
    * measure:
    *   - A change of the size of the container or of the svg (a panel opens, the window changes its size). The
    *     `ResizeObserver` gives the change after the layout, thus the reads cost nothing.
    *   - A new svg (a new render). The `ResizeObserver` gives the size of each new svg.
    *   - A change of the `viewBox` of the svg, a scroll of the container, or a change of the theme or of the setting
    *     `canvasPattern` on the document element. These changes are rare. The measure occurs in the next animation
    *     frame.
    *
    * A change of the `transform` or of the `style` of the drawing group does not start a measure. The pan, the zoom,
    * the pinch, Fit and the anchor of a new layout write the transform of this group in each frame of a gesture, and a
    * layout read after that write makes the browser lay out the whole svg at once (see `PanZoomLayoutSpec`). Thus the
    * paint reads only the `transform` attribute and the inline `transform-origin` of the group. It multiplies that
    * matrix by the matrix of the svg from the last measure. The paint occurs at once, in the callback of a
    * `MutationObserver`, so the paper and the drawing move in the same frame.
    *
    * With no svg (the 3D view), the paper is hidden.
    */
  private[svgCanvas] final class Paper(container: dom.html.Element, paper: dom.html.Element):
    private var frame: Option[Int]        = None
    private var svg: Option[dom.svg.SVG]  = None
    private var measured: Option[Measure] = None
    // The inline values on the paper, from the last write.
    private var written = Map.empty[String, String]
    // The translation of the last transform on the paper, in px. A measure subtracts it from the box of the paper.
    private var shiftX = 0.0
    private var shiftY = 0.0

    private val resize   = dom.ResizeObserver((_, _) => measure())
    private val group    = new dom.MutationObserver((_, _) => paint())
    private val viewBox  = new dom.MutationObserver((_, _) => schedule())
    private val children = new dom.MutationObserver((_, _) => rebind())
    private val page     = new dom.MutationObserver((_, _) => schedule())
    private val onScroll: js.Function1[dom.Event, Unit] = _ => schedule()

    def start(): Unit =
      children.observe(container, new dom.MutationObserverInit { childList = true })
      page.observe(
        dom.document.documentElement,
        new dom.MutationObserverInit:
          attributes = true
          attributeFilter = js.Array("data-theme", CanvasPattern.attr, "class", "style")
      )
      container.addEventListener("scroll", onScroll)
      resize.observe(container)
      rebind()

    def stop(): Unit =
      frame.foreach(dom.window.cancelAnimationFrame)
      frame = None
      children.disconnect()
      page.disconnect()
      group.disconnect()
      viewBox.disconnect()
      resize.disconnect()
      container.removeEventListener("scroll", onScroll)
      svg = None
      measured = None

    /** Measure in the next animation frame. A frame has one measure at most. */
    private def schedule(): Unit =
      if frame.isEmpty then
        val id = dom.window.requestAnimationFrame: _ =>
          frame = None
          measure()
        frame = Some(id)

    /** Observe the svg child of the container and its drawing group. A new svg replaces the old one. */
    private def rebind(): Unit =
      val now = currentSvg
      if !sameElement(now, svg) then
        group.disconnect()
        viewBox.disconnect()
        svg.foreach(resize.unobserve)
        svg = now
        // The matrix of the old svg does not apply to the new svg. The paper stays until the next measure, so that
        // the pattern does not jump for one frame.
        measured = None
        now match
          case None => hide()
          case Some(s) =>
            viewBox.observe(
              s,
              new dom.MutationObserverInit:
                attributes = true
                attributeFilter = js.Array("viewBox", "preserveAspectRatio")
            )
            groupOf(s).foreach: g =>
              group.observe(
                g,
                new dom.MutationObserverInit:
                  attributes = true
                  attributeFilter = js.Array("transform", "style")
              )
            // The observer gives the first size of the svg after the layout, and that starts a measure.
            resize.observe(s)
            schedule()

    private def currentSvg: Option[dom.svg.SVG] =
      Option(container.querySelector(":scope > svg")).collect { case s: dom.svg.SVG => s }

    /** Read the layout and paint the paper. All the reads come before the writes. */
    private def measure(): Unit =
      val drawing = currentSvg.flatMap(groupOf)
      val ctm     = drawing.flatMap(g => Option(g.getScreenCTM())).map(Affine.of).filter(_.valid)
      val style   = dom.window.getComputedStyle(container)
      val base = baseLayers(
        style.getPropertyValue("--gx-canvas-img"),
        style.getPropertyValue("--gx-canvas-size"),
        style.getPropertyValue("--gx-canvas-pos")
      )
      val box = container.getBoundingClientRect()
      // The corner of the paper on the screen with no transform. The paper is hidden with `visibility`, so it always
      // has a box. The transform-origin is the corner, so the transform only adds its translation to the corner.
      val own = paper.getBoundingClientRect()
      measured =
        for
          c <- ctm
          b <- base
        yield
          // The matrix of the svg is the screen matrix of the group with no matrix of the group.
          val svgMatrix = drawing.flatMap(groupMatrix).flatMap(_.inverse).map(c * _)
          Measure(b, own.left - shiftX, own.top - shiftY, box.left, box.top, box.right, box.bottom, svgMatrix)
      (ctm, measured) match
        case (Some(c), Some(m)) => draw(c, m)
        case _                  => hide()

    /** Paint the paper after a change of the transform of the drawing group, with no layout read. */
    private def paint(): Unit =
      measured.foreach: m =>
        val ctm =
          for
            svgMatrix <- m.svgMatrix
            g         <- svg.flatMap(groupOf)
            a         <- groupMatrix(g)
          yield svgMatrix * a
        ctm.filter(_.valid) match
          case Some(c) => draw(c, m)
          // The canvas cannot compute the matrix of the group. A measure then reads it.
          case None => schedule()

    private def draw(ctm: Affine, m: Measure): Unit =
      val z = ctm.a
      val s = sheet(m.base, z, (m.left - ctm.e) / z, (m.top - ctm.f) / z, (m.right - ctm.e) / z, (m.bottom - ctm.f) / z)
      // The point (s.x, s.y) of the drawing is at (e + z s.x, f + z s.y) on the screen. The corner of the paper goes
      // there.
      val tx = ctm.e + z * s.x - m.originX
      val ty = ctm.f + z * s.y - m.originY
      write("width", px(s.width))
      write("height", px(s.height))
      write("background-size", s.layers.map(l => s"${px(l.w)} ${px(l.h)}").mkString(", "))
      write("background-position", s.layers.map(l => s"${px(l.x)} ${px(l.y)}").mkString(", "))
      write("transform", s"matrix(${num(z)}, 0, 0, ${num(z)}, ${num(tx)}, ${num(ty)})")
      shiftX = tx
      shiftY = ty
      write("visibility", "visible")
      if paper.hasAttribute(OffAttr) then paper.removeAttribute(OffAttr)

    /** Hide the paper. The container then paints the pattern of the stylesheet. */
    private def hide(): Unit =
      write("visibility", "hidden")
      if !paper.hasAttribute(OffAttr) then paper.setAttribute(OffAttr, "")

    /** Write an inline value of the paper, if it is not the value of the last write. */
    private def write(property: String, value: String): Unit =
      if !written.get(property).contains(value) then
        written = written.updated(property, value)
        paper.style.setProperty(property, value)
  end Paper

  /** The values of the last measure: the base layers of the pattern, the client point of the corner of the paper with no
    * transform, the client box of the container, and the matrix from the user space of the svg to the client (None
    * when the canvas cannot compute it).
    */
  private final case class Measure(
      base: Vector[Layer],
      originX: Double,
      originY: Double,
      left: Double,
      top: Double,
      right: Double,
      bottom: Double,
      svgMatrix: Option[Affine]
  )

  /** A 2D affine matrix, as in `DOMMatrix`: the point (x, y) goes to (a x + c y + e, b x + d y + f). */
  private[svgCanvas] final case class Affine(a: Double, b: Double, c: Double, d: Double, e: Double, f: Double):

    /** This matrix after `that`: first `that`, then this matrix. */
    def *(that: Affine): Affine =
      Affine(
        a * that.a + c * that.b,
        b * that.a + d * that.b,
        a * that.c + c * that.d,
        b * that.c + d * that.d,
        a * that.e + c * that.f + e,
        b * that.e + d * that.f + f
      )

    def inverse: Option[Affine] =
      val det = a * d - b * c
      Option.when(det != 0.0 && !det.isNaN && !det.isInfinite):
        Affine(d / det, -b / det, -c / det, a / det, (c * f - d * e) / det, (b * e - a * f) / det)

    /** True when the matrix has a positive finite scale and a finite translation. */
    def valid: Boolean =
      a > 0 && !a.isInfinite && !e.isNaN && !e.isInfinite && !f.isNaN && !f.isInfinite

  private[svgCanvas] object Affine:
    val identity: Affine = Affine(1, 0, 0, 1, 0, 0)

    def translate(x: Double, y: Double): Affine = Affine(1, 0, 0, 1, x, y)

    def of(m: dom.SVGMatrix): Affine = Affine(m.a, m.b, m.c, m.d, m.e, m.f)

  /** The matrix of the drawing group in the user space of the svg, from its `transform` attribute and its inline
    * `transform-origin`. The read needs no layout. None when the group has an inline `transform-box` other than
    * `view-box`, or an origin that is not in px.
    *
    * The canvas puts the origin in px in the user space of the svg (see `CanvasRoot.centerScaleOrigin`). With the
    * origin o, the matrix is translate(o) × transform × translate(-o). The function does not call `consolidate`,
    * because `consolidate` changes the attribute.
    */
  private def groupMatrix(g: dom.svg.G): Option[Affine] =
    val box = g.style.getPropertyValue("transform-box").trim
    if box.nonEmpty && box != "view-box" then None
    else
      val origin = g.style.getPropertyValue("transform-origin").trim
      val o =
        if origin.isEmpty then Some((0.0, 0.0))
        else
          origin.split("\\s+").toVector.map(length) match
            case Vector(Some(x), Some(y))                      => Some((x, y))
            case Vector(Some(x), Some(y), Some(z)) if z == 0.0 => Some((x, y))
            case _                                             => None
      o.map: (ox, oy) =>
        val list = g.transform.baseVal
        val m    = (0 until list.numberOfItems).foldLeft(Affine.identity)((acc, i) => acc * Affine.of(list.getItem(i).matrix))
        Affine.translate(ox, oy) * m * Affine.translate(-ox, -oy)

  /** The drawing group of `svg`, or None when the svg has no drawing. */
  private def groupOf(svg: dom.svg.SVG): Option[dom.svg.G] = Try(CanvasRoot.mainGroup(svg)).toOption

  private def sameElement(a: Option[dom.Element], b: Option[dom.Element]): Boolean =
    (a, b) match
      case (Some(x), Some(y)) => x eq y
      case (None, None)       => true
      case _                  => false

  /** The parts of a CSS list, split at each comma that is not in parentheses. */
  private def splitTopLevel(list: String): Vector[String] =
    val parts = Vector.newBuilder[String]
    val part  = StringBuilder()
    var depth = 0
    list.foreach:
      case '(' =>
        depth += 1
        part += '('
      case ')' =>
        depth = math.max(0, depth - 1)
        part += ')'
      case ',' if depth == 0 =>
        parts += part.result()
        part.clear()
      case c => part += c
    parts += part.result()
    parts.result().map(_.trim).filter(_.nonEmpty)

  /** Two lengths in px (or 0), or None. */
  private def pair(value: String): Option[(Double, Double)] =
    value.trim.split("\\s+").toVector.map(length) match
      case Vector(Some(a), Some(b)) => Some((a, b))
      case _                        => None

  /** A length in px, or 0 with no unit. */
  private def length(token: String): Option[Double] =
    if token.endsWith("px") then token.stripSuffix("px").toDoubleOption.filter(v => !v.isNaN && !v.isInfinite)
    else token.toDoubleOption.filter(_ == 0.0)

  /** `v` modulo `period`, in [0, period). */
  private def modulo(v: Double, period: Double): Double =
    val r = v % period
    if r < 0 then r + period else r

  /** A CSS length in px, rounded to 1/1000000 px. The sizes and the positions are in the units of the drawing, and the
    * transform scales them. Thus the rounding stays very small on the screen.
    */
  private def px(v: Double): String =
    val r = math.round(v * 1e6).toDouble / 1e6
    if r == 0.0 then "0" else s"${r}px"

  /** A CSS number for the transform, with all its digits. */
  private def num(v: Double): String =
    if v == 0.0 then "0" else v.toString
