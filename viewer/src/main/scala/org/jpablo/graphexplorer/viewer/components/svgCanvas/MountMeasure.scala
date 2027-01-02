package org.jpablo.graphexplorer.viewer.components.svgCanvas

import org.jpablo.graphexplorer.viewer.components.selection.{NodeElement, SelectableElement}
import org.jpablo.graphexplorer.viewer.domUtils.querySelectorAllT
import org.jpablo.graphexplorer.viewer.state.FitMargins
import org.jpablo.graphexplorer.viewer.utils.BBox
import org.scalajs.dom

import scala.scalajs.js

/** The geometry that the canvas needs, read in ONE batch before its first write: for a new drawing when its svg
  * mounts, and for the selected elements at each change of the selection.
  *
  * A read of the geometry or of the computed style after a change of the DOM makes the browser compute the style and
  * the layout of the page. When a new svg mounts, many parts of the canvas measure it: the count badges, the link
  * icons, the fit of Auto, the new-arrow controls, the selection marks and their casings. Each part wrote to the DOM
  * after its reads, so the next part made the browser compute the style of the whole new drawing again. On a diagram
  * of 238 nodes, each time cost 25 to 30 ms.
  *
  * A change of the selection has the same problem with fewer parts: the marks, their casings and the controls of the
  * selected element. Each click made the browser compute the layout of the whole drawing two to four times.
  *
  * [[MountMeasure.take]] (a mount) and [[MountMeasure.takeSelected]] (a change of the selection) read these values
  * before any of these parts writes. The parts then use the values of the batch. The values are valid until the end of
  * the task: the batch forgets them in a microtask. A layout transition also forgets them when it starts and when it
  * ends, because it moves the elements.
  *
  * This class holds the values of a mount, which only the fit of the view needs. The companion has the values of the
  * selected elements.
  *
  * The batch of a mount measures with NO canvas transform on the drawing group (zoom 1, no pan), as
  * `CanvasFit.drawingBounds` does: at a very small zoom, the box of a text has an error of about 1 px. The batch of a
  * change of the selection keeps the transform, because its removal is a write. The places that the batch keeps are in
  * the frame of the drawing group or of the element, so the zoom and the pan do not change them. The screen scale at
  * the zoom of now comes from the [[ScreenConstant.CanvasScale]] of the canvas, which the batch primes.
  */
final class MountMeasure private (
    /** The client rect of the svg. */
    val svgBox: dom.DOMRect,
    /** The screen matrix of the drawing group with no canvas transform. None when the svg has no usable matrix. */
    val plainGroupCtm: Option[dom.SVGMatrix],
    /** The bounds of the drawing, in the user space inside the drawing group (see `CanvasFit.drawingBounds`). */
    val drawing: Option[BBox],
    /** The box of the open legend card over the canvas (see `CanvasFit.legendCardOver`). */
    val legendCard: Option[BBox],
    /** The margins of a fit, with the space of the bars over the canvas (see `CanvasFit.marginsOver`). */
    val fitMargins: FitMargins
)

object MountMeasure:

  /** The values of the selected elements of one svg, and the values of its mount when the mount is in this task. */
  private final class Batch(
      val svg:   dom.svg.SVG,
      val group: dom.Element,
      val scale: ScreenConstant.CanvasScale,
      val mount: Option[MountMeasure]
  ):
    /** The own box of an element: with no decorations, and thus with no selection rects. */
    val boxes = new ElementWeakMap[dom.SVGRect]()

    /** The matrix from the frame of an element to the frame of the drawing group. `withMarks` is true when the
      * controls of the element stand outside its selection rects, and not outside its own box (see [[boxInGroup]]). */
    val frames = new ElementWeakMap[(toGroup: dom.SVGMatrix, withMarks: Boolean)]()

    /** The computed stroke of the shape of a selected element (see `SelectionCasing`). */
    val strokes = new ElementWeakMap[(Double, Boolean)]()

    def readStroke(selected: dom.Element): Unit =
      SelectionCasing.strokeShapeOf(selected).foreach: shape =>
        if strokes.get(shape).isEmpty then strokes.set(shape, SelectionCasing.readStroke(shape))

  end Batch

  private var current: Option[Batch] = None

  /** What the svg `svg` measured at its mount, when the mount is in this task. */
  def of(svg: dom.svg.SVG): Option[MountMeasure] = current.filter(_.svg eq svg).flatMap(_.mount)

  /** The batch of the svg that holds `el`, when it is the batch of this task. */
  private def holding(el: dom.Element): Option[Batch] = current.filter(_.svg.contains(el))

  /** The own box of the element `el` (`getBBox`, with its decorations hidden), from the batch. */
  def ownBoxOf(el: dom.Element): Option[dom.SVGRect] =
    holding(el).flatMap(_.boxes.get(el).toOption)

  /** The box of the element `el` in the frame of `parent`, and the user units per client pixel of `parent` at the
    * zoom of now, from the batch. Only the drawing group can be the parent.
    *
    * After a change of the selection, the box includes the selection rects that `el` has now, as its `getBBox` does. At
    * a mount, the canvas builds the controls before the rects, and the box is the own box.
    */
  def boxInGroup(el: dom.Element, parent: dom.Element): Option[(BBox, Double)] =
    for
      b     <- holding(el).filter(_.group eq parent)
      frame <- b.frames.get(el).toOption
      own    = b.boxes.get(el).toOption.map(r => BBox(r.x, r.y, r.width, r.height))
      bb    <- if frame.withMarks then SelectableElement.markedBoxOf(el).orElse(own) else own
      upp   <- b.scale.userPerPx(parent)
    yield
      val mat = frame.toGroup
      val xs  = Seq(bb.x, bb.x + bb.width)
      val ys  = Seq(bb.y, bb.y + bb.height)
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

  /** Keep `batch` for the rest of the task. A microtask runs after the task, before the next event or frame. */
  private def keep(batch: Batch): Batch =
    current = Some(batch)
    js.Dynamic.global.queueMicrotask((() => if current.exists(_ eq batch) then current = None): js.Function0[Unit])
    batch

  /** Read the geometry of the new svg `svg` in one batch, and keep it for the rest of the task.
    *
    * The batch creates the overlay layer of the badges, so that it can measure the scale of the layer too. It removes
    * the canvas transform of `group` and hides the decorations of the selected elements during the reads, and it puts
    * them back after. The browser paints none of these changes.
    *
    * @param selected the elements that the canvas selects at the mount
    * @param extra    more reads with no write: the badges and the link icons. They run with no canvas transform.
    */
  def take[A](svg: dom.svg.SVG, group: dom.svg.G, scale: ScreenConstant.CanvasScale, selected: Seq[SelectableElement])(
      extra: => A
  ): A =
    val layer       = CountBadges.layerOf(group)
    val transform   = Option(group.getAttribute("transform"))
    val marked      = selected.flatMap(_.marked)
    val decorations = marked.flatMap(_.querySelectorAllT[dom.Element](s".${SelectableElement.decorationClass}"))
    if transform.isDefined then group.removeAttribute("transform")
    decorations.foreach(_.setAttribute("display", "none"))
    try
      val svgBox   = svg.getBoundingClientRect()
      val groupCtm = usableCtm(group)
      val drawing  = CanvasFit.drawingBoundsNow(svg, group)
      val card     = CanvasFit.legendCardOver(svg, svgBox)
      val margins  = CanvasFit.marginsOver(svg, svgBox)
      val batch    = Batch(svg, group, scale, Some(MountMeasure(svgBox, groupCtm, drawing, card, margins)))
      groupCtm.foreach: g =>
        val inv = g.inverse()
        val upps = (layer +: marked).flatMap: el =>
          screenCtm(el).map: m =>
            batch.frames.set(el, (toGroup = inv.multiply(m), withMarks = false))
            el -> 1.0 / math.abs(m.a)
        scale.measuredWithoutTransform(1.0 / math.abs(g.a), upps)
      selected.foreach(e => batch.boxes.set(e.ref, e.ref.asInstanceOf[js.Dynamic].getBBox().asInstanceOf[dom.SVGRect]))
      marked.foreach(batch.readStroke)
      val result = extra
      keep(batch)
      result
    finally
      decorations.foreach(_.removeAttribute("display"))
      transform.foreach(group.setAttribute("transform", _))

  /** Read what the canvas needs to show the new selection `selected`, and keep it for the rest of the task. Call it at a
    * change of the selection, BEFORE the first write of the canvas for this change.
    *
    * The batch of a mount in this task keeps its values, and this function adds only what the batch does not have. A
    * canvas that is hidden has no usable matrix. Then this function reads nothing, and each part of the canvas does its
    * own reads.
    *
    * @param selected all the elements of the new selection, and not only the new ones: a change of the selection sizes
    *                 the marks of each selected element again
    */
  def takeSelected(svg: dom.svg.SVG, group: dom.svg.G, scale: ScreenConstant.CanvasScale, selected: Seq[SelectableElement]): Unit =
    if selected.nonEmpty && scale.userPerPx(group).isDefined then
      val batch  = current.filter(_.svg eq svg).getOrElse(keep(Batch(svg, group, scale, mount = None)))
      val marked = selected.flatMap(_.marked)
      scale.prime(marked)
      marked.foreach(batch.readStroke)
      // The new-arrow controls stand around the selected node when it is the only one.
      selected.headOption match
        case Some(node: NodeElement) if batch.frames.get(node.ref).isEmpty =>
          for g <- usableCtm(group); m <- screenCtm(node.ref) do
            batch.frames.set(node.ref, (toGroup = g.inverse().multiply(m), withMarks = true))
        case _ => ()
      // The boxes come last: this step writes when an element has decorations, and a read after it costs a layout.
      val unmeasured = selected.filter(e => e.needsBox && batch.boxes.get(e.ref).isEmpty).map(_.ref)
      SelectableElement.readOwnBoxes(unmeasured).foreach((el, box) => batch.boxes.set(el, box))

  private def screenCtm(el: dom.Element): Option[dom.SVGMatrix] =
    Option(el.asInstanceOf[js.Dynamic].getScreenCTM().asInstanceOf[dom.SVGMatrix])

  /** The screen matrix of `el`, when it has an inverse. */
  private def usableCtm(el: dom.Element): Option[dom.SVGMatrix] =
    screenCtm(el).filter(m => m.a != 0 && m.d != 0)
