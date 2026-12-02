package org.jpablo.graphexplorer.viewer.components.svgCanvas

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.render
import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.router.Router
import org.jpablo.graphexplorer.viewer.components.{Commands, RouterCommands}
import org.jpablo.graphexplorer.viewer.state.{ViewerState, ViewTarget}
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js

/** The canvas pattern is a sheet of paper under the drawing (`CanvasPaper`).
  *
  * The pattern is fixed to the drawing, and not to the window. A pan moves the pattern with the drawing, and a zoom
  * scales it with the drawing, in the same frame and at exactly the same scale.
  *
  * The pattern is on its own element, the paper ([[CanvasPaper.PaperClass]], a child of `#canvas-container`). The
  * tiles of the paper keep their base sizes in px, and a CSS transform gives the paper the scale and the offset of the
  * drawing. Thus the browser scales the pattern as it scales the drawing. The lines of the pattern get thicker and
  * thinner with the zoom, as on paper.
  *
  * Two earlier versions wrote the scaled tile size in `background-size` on the container. WebKit (the desktop app)
  * rounds a tile size to the pixel grid. At each zoom step the lines then moved by different distances, the cells had
  * different sizes, and the major and the minor lines of graph paper did not stay together (found on 2026-12-01 in
  * two screen recordings). Before that, a scale of the zoom times a power of 2 made the cells half as large in one frame
  * at each power of 2.
  *
  * A layer whose cells are smaller than [[CanvasPaper.MinTilePx]] screen pixels is not drawn: its size is `0 0`. Thus
  * a far zoom out shows the large cells of graph paper with no gray noise of small cells.
  *
  * The paper reads the pattern from the custom properties `--gx-canvas-size` (one size for each layer of the image)
  * and `--gx-canvas-pos` (one position for each layer). The test page has no stylesheet of the app, so the test sets
  * the custom properties itself.
  */
class PaperPatternSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "PaperPatternSpec"

  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  override def munitFixtures = List(mockStorageFixture())

  /** A wide drawing. The test page has no stylesheet of the app, so the svg is as wide as the box (800 px), and its
    * height follows the viewBox. Thus the screen scale at the zoom 1 is 800 px / (width of the viewBox). The zoom in
    * adds 40 / (window height) to the zoom at each step, so twelve steps go above 3 times the first zoom only when that
    * scale is more than about 4. The zoom is not less than 0.05 (`SvgTransformOps.minZoom`), so the small layer gets
    * cells less than [[CanvasPaper.MinTilePx]] only when that scale is less than 8. The viewBox of this drawing is 134
    * user units wide: the scale is about 6. A tall drawing (`a -> b -> c`, 62 units wide) gave a scale of 12.9, and the
    * zoom out stopped at the zoom 0.645.
    */
  private val dot =
    """digraph G {
      |  a -> b
      |  a -> c
      |}""".stripMargin

  // ------------------------------------------------------------ the canvas

  /** One layer of the background: its size and its position, in px. */
  private final case class Layer(w: Double, h: Double, x: Double, y: Double)

  private def pxList(css: String): Vector[(Double, Double)] =
    css.split(",").toVector.map(_.trim).filter(_.nonEmpty).map: part =>
      val v = part.split("\\s+").map(_.stripSuffix("px").toDouble)
      (v(0), v(1))

  private def paperOf(container: dom.html.Element): dom.html.Element =
    val paper = container.querySelector(s":scope > .${CanvasPaper.PaperClass}")
    check(paper != null, s"the canvas has no paper element (.${CanvasPaper.PaperClass})")
    paper.asInstanceOf[dom.html.Element]

  private def layers(paper: dom.html.Element): Vector[Layer] =
    val sizes     = pxList(paper.style.backgroundSize)
    val positions = pxList(paper.style.backgroundPosition)
    check(sizes.nonEmpty, s"the paper has no inline background-size: '${paper.style.backgroundSize}'")
    check(sizes.size == positions.size, s"the sizes $sizes and the positions $positions do not have the same count")
    sizes.zip(positions).map { case ((w, h), (x, y)) => Layer(w, h, x, y) }

  /** True when `a` and `b` are the same, modulo `period`, within `tolerance`. */
  private def sameMod(a: Double, b: Double, period: Double, tolerance: Double): Boolean =
    val r = ((a - b) % period + period) % period
    r < tolerance || period - r < tolerance

  /** The base sizes and positions of the two layers that the test gives the pattern. */
  private val baseSizes     = Vector((50.0, 50.0), (10.0, 10.0))
  private val basePositions = Vector((0.0, 0.0), (3.0, 4.0))

  /** Check that the paper has the scale of the drawing, that it covers the canvas, and that each layer is on the origin
    * of the drawing with its base size. A layer with cells smaller than [[CanvasPaper.MinTilePx]] screen pixels must
    * have the size `0 0`.
    */
  private def checkFollows(container: dom.html.Element, group: dom.svg.G, when: String): Unit =
    val ctm   = group.getScreenCTM()
    val zoom  = ctm.a
    val paper = paperOf(container)
    check(dom.window.getComputedStyle(paper).pointerEvents == "none", s"$when: the paper takes pointer events")
    val r     = paper.getBoundingClientRect()
    val c     = container.getBoundingClientRect()
    check(paper.offsetWidth > 0 && paper.offsetHeight > 0, s"$when: the paper has no size")
    // The scale of the paper on the screen is the scale of the drawing.
    val scale = r.width / paper.offsetWidth
    check(math.abs(scale / zoom - 1) < 1e-4, f"$when: the paper has the scale $scale%.5f, the drawing $zoom%.5f")
    check(
      r.left <= c.left + 0.5 && r.top <= c.top + 0.5 && r.right >= c.right - 0.5 && r.bottom >= c.bottom - 0.5,
      f"$when: the paper (${r.left}%.1f, ${r.top}%.1f, ${r.right}%.1f, ${r.bottom}%.1f) does not cover the canvas (${c.left}%.1f, ${c.top}%.1f, ${c.right}%.1f, ${c.bottom}%.1f)"
    )
    // The corner of the paper in the units of the drawing.
    val (wx, wy) = ((r.left - ctm.e) / zoom, (r.top - ctm.f) / zoom)
    val drawn    = layers(paper)
    check(drawn.size == baseSizes.size, s"$when: the paper has ${drawn.size} layers, expected ${baseSizes.size}")
    drawn.zip(baseSizes.zip(basePositions)).zipWithIndex.foreach:
      case ((layer, ((bw, bh), _)), i) if math.min(bw, bh) * zoom < CanvasPaper.MinTilePx =>
        check(
          layer.w == 0 && layer.h == 0,
          f"$when: layer $i has cells of ${bw * zoom}%.3f px, less than ${CanvasPaper.MinTilePx} px, but its size is ${layer.w}%.3f × ${layer.h}%.3f, not 0 0"
        )
      case ((layer, ((bw, bh), (bx, by))), i) =>
        check(
          layer.w == bw && layer.h == bh,
          f"$when: layer $i has the size ${layer.w}%.3f × ${layer.h}%.3f, expected its base size $bw%.0f × $bh%.0f"
        )
        // 0.05 screen px, in the units of the drawing.
        val tolerance = 0.05 / zoom
        check(
          sameMod(wx + layer.x, bx, bw, tolerance) && sameMod(wy + layer.y, by, bh, tolerance),
          f"$when: layer $i starts at (${wx + layer.x}%.3f, ${wy + layer.y}%.3f) in the drawing, not on ($bx%.0f, $by%.0f) modulo its size"
        )

  private def wheel(clientX: Double, clientY: Double, deltaX: Double, deltaY: Double, meta: Boolean): dom.WheelEvent =
    val init = js.Dynamic
      .literal(deltaX = deltaX, deltaY = deltaY, metaKey = meta, clientX = clientX, clientY = clientY, bubbles = true, cancelable = true)
      .asInstanceOf[dom.WheelEventInit]
    new dom.WheelEvent("wheel", init)

  test("the pattern follows the drawing when the canvas pans and zooms"):
    val startHref = dom.window.location.href
    val owner     = ManualOwner()
    withGraphvizAsync: graphviz =>
      val state    = ViewerState(ViewTarget.diagram("paper-pattern"), graphviz, _ => (), initialSource = Some(dot))(using owner)
      val commands = Commands(state, RouterCommands(Router()))
      val box      = dom.document.createElement("div").asInstanceOf[dom.html.Element]
      box.style.width = "800px"
      box.style.height = "600px"
      val rules = dom.document.createElement("style")
      rules.textContent =
        "#canvas-container { " +
          "--gx-canvas-img: linear-gradient(#ccc 1px, transparent 1px), radial-gradient(circle, #ccc 1px, transparent 1.5px); " +
          "--gx-canvas-size: 50px 50px, 10px 10px; --gx-canvas-pos: 0 0, 3px 4px; }"
      box.appendChild(rules)
      dom.document.body.appendChild(box)
      val root = render(box, CanvasContainer(state, commands))
      def drawn = Option(box.querySelector("svg")).exists(s => s.querySelector("g.node") != null)
      Waits
        .settle(drawn, timeoutMs = 10000)
        .flatMap(_ => Waits.after(50))
        .flatMap: _ =>
          check(drawn, "precondition: the canvas shows no drawing")
          val container = box.querySelector("#canvas-container").asInstanceOf[dom.html.Element]
          val svg       = box.querySelector("svg").asInstanceOf[dom.svg.SVG]
          val group     = CanvasRoot.mainGroup(svg)
          checkFollows(container, group, "after the first render")
          val rect   = container.getBoundingClientRect()
          val (x, y) = (rect.left + rect.width * 0.4, rect.top + rect.height * 0.6)
          // A pan.
          val before = group.getScreenCTM()
          container.dispatchEvent(wheel(x, y, 37, 23, meta = false))
          Waits.after(50).flatMap: _ =>
            val after = group.getScreenCTM()
            check(math.abs(after.e - before.e) + math.abs(after.f - before.f) > 1, "precondition: the wheel did not pan the canvas")
            checkFollows(container, group, "after a pan")
            // Small zoom steps in, past 1.5 and 3 times the first zoom: each step scales the cells with the drawing.
            def zoomIn(n: Int): Future[Unit] =
              if n == 0 then Future.unit
              else
                val before = group.getScreenCTM().a
                container.dispatchEvent(wheel(x, y, 0, -40, meta = true))
                Waits.after(30).flatMap: _ =>
                  check(group.getScreenCTM().a > before + 1e-3, "precondition: the wheel did not zoom the canvas in")
                  checkFollows(container, group, f"after a zoom in to ${group.getScreenCTM().a}%.4f")
                  zoomIn(n - 1)
            // Zoom steps out, until the cells of the small layer are less than MinTilePx.
            def zoomOut(n: Int): Future[Unit] =
              if group.getScreenCTM().a * 10 < CanvasPaper.MinTilePx then Future.unit
              else if n == 0 then Future.failed(AssertionError(s"[$checkPrefix] precondition: 40 zooms out gave the zoom ${group.getScreenCTM().a}"))
              else
                container.dispatchEvent(wheel(x, y, 0, 90, meta = true))
                Waits.after(30).flatMap: _ =>
                  checkFollows(container, group, f"after a zoom out to ${group.getScreenCTM().a}%.4f")
                  zoomOut(n - 1)
            zoomIn(12)
              .map: _ =>
                val zoom = group.getScreenCTM().a
                check(zoom > after.a * 3, f"precondition: twelve zooms in gave the zoom $zoom%.4f, not above 3 × ${after.a}%.4f")
              .flatMap(_ => zoomOut(40))
              .map: _ =>
                val drawn = layers(paperOf(container))
                check(drawn(0).w > 0, s"after the zoom out, the large layer is not drawn: $drawn")
                check(drawn(1).w == 0, s"after the zoom out, the small layer is drawn: $drawn")
        .transform: outcome =>
          root.unmount()
          box.parentNode.removeChild(box)
          owner.killSubscriptions()
          dom.window.history.replaceState(null, "", startHref)
          outcome
