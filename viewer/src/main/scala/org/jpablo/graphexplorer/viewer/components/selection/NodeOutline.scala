package org.jpablo.graphexplorer.viewer.components.selection

import org.jpablo.graphexplorer.gxcore.layout.{BendPath, OffsetOutline}
import org.jpablo.graphexplorer.gxcore.layout.BendPath.{NodeShape, Vec}
import org.jpablo.graphexplorer.viewer.domUtils.querySelectorAllT
import org.scalajs.dom

import scala.scalajs.js
import scala.scalajs.js.annotation.JSGlobal

/** The outline of a node or a group in the drawing: the shape that the ring of the selection follows.
  *
  * The outline is the largest shape of the element, in the frame of the element. A node with two borders has more than
  * one shape, and the outer one is the largest. The shape must cover all the other shapes of the element. If it does
  * not, no shape is the outline: an HTML table with no outer border draws only its cells. The ring then follows the
  * box of the element.
  *
  * The external label of a node is not a part of its outline.
  *
  * The shapes of an element do not change after the render, so this object keeps each outline. The first call for an
  * element can read the layout (a Mermaid path), and a later call does not. `MountMeasure` makes the first call before
  * the writes of the canvas.
  */
object NodeOutline:

  /** The marks of the selection and the controls in an element are not its shapes. */
  private def isOwn(shape: dom.Element): Boolean =
    !SelectableElement.isMark(shape) &&
      !shape.classList.contains(SelectableElement.hitAreaClass) &&
      !shape.classList.contains(SelectableElement.gapPartClass) &&
      shape.closest(s".${SelectableElement.decorationClass}, defs, marker, clipPath, mask") == null

  /** The part of the other shapes that the outline can miss, in user units: the half of a thick line of a cell. */
  private val Slack = 3.0

  /** The number of points of a path that the browser samples. */
  private val Samples = 120

  /** The number of points on one corner of a rect with round corners. */
  private val CurveSteps = 8

  @js.native
  @JSGlobal("WeakMap")
  private class Outlines extends js.Object:
    def get(key: dom.Element): js.UndefOr[Option[NodeShape]]       = js.native
    def set(key: dom.Element, value: Option[NodeShape]): Outlines = js.native

  private val outlines = new Outlines

  /** The outline of `element`, or None when no shape is the outline. */
  def of(element: dom.Element): Option[NodeShape] =
    outlines.get(element).toOption.getOrElse:
      val outline = read(element)
      outlines.set(element, outline)
      outline

  private def read(element: dom.Element): Option[NodeShape] =
    val shapes =
      element
        .querySelectorAllT[dom.Element]("polygon, ellipse, circle, rect, path, image")
        .filter(isOwn)
        .flatMap(shapeOf(_, element))
        .map(s => (shape = s, box = OffsetOutline.boxOf(s)))
        .filter(s => s.box.width > 0 && s.box.height > 0)
    shapes
      .maxByOption(s => s.box.width * s.box.height)
      .filter: outer =>
        shapes.forall: s =>
          s.box.x >= outer.box.x - Slack && s.box.y >= outer.box.y - Slack &&
            s.box.x + s.box.width <= outer.box.x + outer.box.width + Slack &&
            s.box.y + s.box.height <= outer.box.y + outer.box.height + Slack
      .map(_.shape)

  /** The shape of the svg element `e`, in the frame of `element`. None for an element with no usable geometry. */
  private def shapeOf(e: dom.Element, element: dom.Element): Option[NodeShape] =
    def num(name: String): Double = Option(e.getAttribute(name)).flatMap(_.stripSuffix("px").toDoubleOption).getOrElse(0)
    def box = NodeShape.box(Vec(num("x") + num("width") / 2, num("y") + num("height") / 2), num("width"), num("height"))
    val own: Option[NodeShape] =
      e.tagName.toLowerCase match
        case "ellipse" => Some(NodeShape.Ellipse(Vec(num("cx"), num("cy")), num("rx"), num("ry")))
        case "circle"  => Some(NodeShape.Ellipse(Vec(num("cx"), num("cy")), num("r"), num("r")))
        case "rect"    => Some(roundedBox(num("x"), num("y"), num("width"), num("height"), num("rx"), num("ry")))
        case "image"   => Some(box)
        case "polygon" => OffsetOutline.ofPolygon(BendPath.pathPoints(e.getAttribute("points")))
        case "path"    => Option(e.getAttribute("d")).flatMap(OffsetOutline.hullOfPath).orElse(NodeShape.hull(samples(e)))
        case _         => None
    own.map(moved(_, translationTo(e, element)))

  /** A rect with the corner radii `rx` and `ry`. As in svg, a radius of 0 takes the value of the other one. */
  private def roundedBox(x: Double, y: Double, w: Double, h: Double, rx: Double, ry: Double): NodeShape =
    val (a, b) = (math.min(if rx > 0 then rx else ry, w / 2), math.min(if ry > 0 then ry else rx, h / 2))
    if a <= 0 || b <= 0 then NodeShape.box(Vec(x + w / 2, y + h / 2), w, h)
    else
      // The center of each corner, and the angle where its quarter starts.
      val quarters = Seq((x + w - a, y + b, -90), (x + w - a, y + h - b, 0), (x + a, y + h - b, 90), (x + a, y + b, 180))
      val points =
        for
          (cx, cy, start) <- quarters
          i               <- 0 to CurveSteps
          t                = math.toRadians(start + 90.0 * i / CurveSteps)
        yield Vec(cx + a * math.cos(t), cy + b * math.sin(t))
      NodeShape.Polygon(points.toVector)

  /** Points on the path `e` from the browser. This reads the layout. Only a path with arcs or with relative commands
    * needs it (a Mermaid cylinder, a cloud).
    */
  private def samples(e: dom.Element): Vector[Vec] =
    val path   = e.asInstanceOf[js.Dynamic]
    val length = path.getTotalLength().asInstanceOf[Double]
    if !(length > 0) then Vector.empty
    else
      Vector.tabulate(Samples): i =>
        val p = path.getPointAtLength(length * i / Samples)
        Vec(p.x.asInstanceOf[Double], p.y.asInstanceOf[Double])

  /** The move from the frame of `e` to the frame of its ancestor `element`. Mermaid moves a shape with a `translate`,
    * and no renderer turns or scales one.
    */
  private def translationTo(e: dom.Element, element: dom.Element): Vec =
    Iterator
      .iterate[dom.Node](e)(_.parentNode)
      .takeWhile(n => n != null && !(n eq element))
      .collect { case el: dom.Element => el }
      .foldLeft(Vec(0, 0)): (sum, el) =>
        val list = el.asInstanceOf[js.Dynamic].transform
        val own  = if js.isUndefined(list) then null else list.baseVal.consolidate()
        if own == null then sum
        else sum + Vec(own.matrix.e.asInstanceOf[Double], own.matrix.f.asInstanceOf[Double])

  private def moved(shape: NodeShape, by: Vec): NodeShape =
    if by == Vec(0, 0) then shape
    else
      shape match
        case NodeShape.Ellipse(c, rx, ry) => NodeShape.Ellipse(c + by, rx, ry)
        case NodeShape.Polygon(ps)        => NodeShape.Polygon(ps.map(_ + by))
