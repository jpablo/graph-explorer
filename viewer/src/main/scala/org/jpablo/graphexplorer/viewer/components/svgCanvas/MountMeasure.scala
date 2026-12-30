package org.jpablo.graphexplorer.viewer.components.svgCanvas

import org.jpablo.graphexplorer.viewer.components.selection.SelectableElement
import org.jpablo.graphexplorer.viewer.domUtils.querySelectorAllT
import org.jpablo.graphexplorer.viewer.state.FitMargins
import org.jpablo.graphexplorer.viewer.utils.BBox
import org.scalajs.dom

import scala.scalajs.js

/** The geometry of a new drawing, read in ONE batch when its svg mounts.
  *
  * A read of the geometry or of the computed style after a change of the DOM makes the browser compute the style and
  * the layout of the page. When a new svg mounts, many parts of the canvas measure it: the count badges, the link
  * icons, the fit of Auto, the new-arrow controls, the selection marks and their casings. Each part wrote to the DOM
  * after its reads, so the next part made the browser compute the style of the whole new drawing again. On a diagram
  * of 238 nodes, each time cost 25 to 30 ms.
  *
  * [[take]] reads all of these values before any of these parts writes. The parts then use the values of the batch.
  * The values are valid until the end of the task: the batch forgets them in a microtask. A layout transition also
  * forgets them when it starts, because it moves the elements.
  *
  * The batch measures with NO canvas transform on the drawing group (zoom 1, no pan), as `CanvasFit.drawingBounds`
  * does: at a very small zoom, the box of a text has an error of about 1 px. The places that the batch keeps are in the
  * frame of the drawing group or of the element, so the zoom and the pan do not change them. The screen scale at the
  * zoom of now comes from the [[ScreenConstant.CanvasScale]] of the canvas, which the batch primes.
  */
final class MountMeasure private (
    val svg:   dom.svg.SVG,
    val group: dom.Element,
    /** The client rect of the svg. */
    val svgBox: dom.DOMRect,
    /** The screen matrix of the drawing group with no canvas transform. None when the svg has no usable matrix. */
    val plainGroupCtm: Option[dom.SVGMatrix],
    /** The bounds of the drawing, in the user space inside the drawing group (see `CanvasFit.drawingBounds`). */
    val drawing: Option[BBox],
    /** The box of the open legend card over the canvas (see `CanvasFit.legendCardOver`). */
    val legendCard: Option[BBox],
    /** The margins of a fit, with the space of the bars over the canvas (see `CanvasFit.marginsOver`). */
    val fitMargins: FitMargins,
    private val scale:   ScreenConstant.CanvasScale,
    private val boxes:   ElementWeakMap[dom.SVGRect],
    private val toGroup: ElementWeakMap[dom.SVGMatrix],
    private val strokes: ElementWeakMap[(Double, Boolean)]
)

object MountMeasure:

  private var current: Option[MountMeasure] = None

  /** The batch of the svg `svg`, when it is the batch of this task. */
  def of(svg: dom.svg.SVG): Option[MountMeasure] = current.filter(_.svg eq svg)

  /** The batch of the svg that holds `el`, when it is the batch of this task. */
  private def holding(el: dom.Element): Option[MountMeasure] = current.filter(_.svg.contains(el))

  /** The own box of the element `el` (`getBBox`, with its decorations hidden), from the batch. */
  def ownBoxOf(el: dom.Element): Option[dom.SVGRect] =
    holding(el).flatMap(_.boxes.get(el).toOption)

  /** The box of the element `el` in the frame of `parent`, and the user units per client pixel of `parent` at the
    * zoom of now, from the batch. Only the drawing group can be the parent.
    */
  def boxInGroup(el: dom.Element, parent: dom.Element): Option[(BBox, Double)] =
    for
      m   <- holding(el).filter(_.group eq parent)
      bb  <- m.boxes.get(el).toOption
      mat <- m.toGroup.get(el).toOption
      upp <- m.scale.userPerPx(parent)
    yield
      val xs = Seq(bb.x, bb.x + bb.width)
      val ys = Seq(bb.y, bb.y + bb.height)
      val corners =
        for x <- xs; y <- ys yield (mat.a * x + mat.c * y + mat.e, mat.b * x + mat.d * y + mat.f)
      val minX = corners.map(_._1).min
      val minY = corners.map(_._2).min
      (BBox(minX, minY, corners.map(_._1).max - minX, corners.map(_._2).max - minY), upp)

  /** The computed stroke of a shape of a selected element (see `SelectionCasing`), from the batch. */
  def strokeOf(shape: dom.Element): Option[(Double, Boolean)] =
    holding(shape).flatMap(_.strokes.get(shape).toOption)

  /** Forget the batch. */
  def clear(): Unit = current = None

  /** Read the geometry of the new svg `svg` in one batch, and keep it for the rest of the task.
    *
    * The batch creates the overlay layer of the badges, so that it can measure the scale of the layer too. It removes
    * the canvas transform of `group` and hides the decorations of the selected elements during the reads, and it puts
    * them back after. The browser paints none of these changes.
    *
    * @param selected the elements that the canvas selects at the mount
    * @param extra    more reads with no write: the badges and the link icons. They run with no canvas transform.
    */
  def take[A](svg: dom.svg.SVG, group: dom.svg.G, scale: ScreenConstant.CanvasScale, selected: Seq[dom.Element])(
      extra: => A
  ): A =
    val layer       = CountBadges.layerOf(group)
    val transform   = Option(group.getAttribute("transform"))
    val decorations = selected.flatMap(_.querySelectorAllT[dom.Element](s".${SelectableElement.decorationClass}"))
    if transform.isDefined then group.removeAttribute("transform")
    decorations.foreach(_.setAttribute("display", "none"))
    try
      val svgBox   = svg.getBoundingClientRect()
      val groupCtm = screenCtm(group).filter(m => m.a != 0 && m.d != 0)
      val drawing  = CanvasFit.drawingBoundsNow(svg, group)
      val card     = CanvasFit.legendCardOver(svg, svgBox)
      val margins  = CanvasFit.marginsOver(svg, svgBox)
      val boxes    = new ElementWeakMap[dom.SVGRect]()
      val toGroup  = new ElementWeakMap[dom.SVGMatrix]()
      val strokes  = new ElementWeakMap[(Double, Boolean)]()
      groupCtm.foreach: g =>
        val inv = g.inverse()
        val upps = (layer +: selected).flatMap: el =>
          screenCtm(el).map: m =>
            toGroup.set(el, inv.multiply(m))
            el -> 1.0 / math.abs(m.a)
        scale.measuredWithoutTransform(1.0 / math.abs(g.a), upps)
      selected.foreach: el =>
        boxes.set(el, el.asInstanceOf[js.Dynamic].getBBox().asInstanceOf[dom.SVGRect])
        SelectionCasing.strokeShapeOf(el).foreach(s => strokes.set(s, SelectionCasing.readStroke(s)))
      val result  = extra
      val measure = MountMeasure(svg, group, svgBox, groupCtm, drawing, card, margins, scale, boxes, toGroup, strokes)
      current = Some(measure)
      // The values are valid in this task only. A microtask runs after the task, before the next event or frame.
      js.Dynamic.global.queueMicrotask((() => if current.exists(_ eq measure) then current = None): js.Function0[Unit])
      result
    finally
      decorations.foreach(_.removeAttribute("display"))
      transform.foreach(group.setAttribute("transform", _))

  private def screenCtm(el: dom.Element): Option[dom.SVGMatrix] =
    Option(el.asInstanceOf[js.Dynamic].getScreenCTM().asInstanceOf[dom.SVGMatrix])
