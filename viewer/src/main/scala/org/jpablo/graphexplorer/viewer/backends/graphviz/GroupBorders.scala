package org.jpablo.graphexplorer.viewer.backends.graphviz

import org.jpablo.graphexplorer.gxcore.layout.ArrowCrossings.{BorderGaps, Stretch}
import org.jpablo.graphexplorer.gxcore.layout.ArrowFans.Box
import org.jpablo.graphexplorer.gxcore.layout.BendPath.{Cubic, Vec}
import org.jpablo.graphexplorer.gxcore.layout.{ArrowCrossings, BendPath}
import org.scalajs.dom

/** The borders of the groups in the SVG, and the gaps in them (see [[CrossingStep]]).
  *
  * A border is a polygon, or a path for a group with round corners. The same element has the fill of the group, so a
  * gap is a space in the dashes of the stroke (`stroke-dasharray`), and the fill stays whole.
  */
private[graphviz] object GroupBorders:

  /** The border of a group: its element, and its closed line from the first point of the element. */
  final case class Border(element: dom.Element, path: Vector[Cubic])

  /** The greatest distance between two borders of one group (`peripheries`), in points. A smaller shape in the group is
    * a part of its label.
    */
  private val PeripheryDistance = 12.0

  /** The visible borders of the groups of `root`. */
  def of(root: dom.Element): Vector[Border] =
    root.querySelectorAll("g.cluster").toVector.flatMap: group =>
      val shapes = group.querySelectorAll("polygon, path").toVector.map(e => Border(e, lineOf(e))).filter(_.path.nonEmpty)
      shapes.maxByOption(b => area(boxOf(b))).map(boxOf).toVector.flatMap: outer =>
        shapes.filter: b =>
          val box = boxOf(b)
          ArrowLines.isVisible(b.element) &&
          Seq(box.x0 - outer.x0, box.y0 - outer.y0, outer.x1 - box.x1, outer.y1 - box.y1).forall(_ <= PeripheryDistance)

  /** Leave out the parts `gaps` of `border`. With an `opacity` of more than 0, these parts show in a pale look. */
  def hide(border: Border, gaps: BorderGaps, opacity: Double): Unit =
    val pattern = Option(border.element.getAttribute("stroke-dasharray")).toVector
      .flatMap(_.split("[\\s,]+").toVector)
      .flatMap(_.toDoubleOption)
    def dash(e: dom.Element, hidden: Vector[Stretch]): Unit =
      e.setAttribute("stroke-dasharray", ArrowCrossings.dashes(gaps.length, pattern, hidden).map(BendRender.fmt).mkString(","))
    if opacity > 0 then
      val pale = ArrowPath.paleCopy(border.element, opacity)
      // The pale part leaves out each part that is not in a gap.
      val edges = 0.0 +: gaps.hidden.flatMap(h => Vector(h.from, h.to)) :+ gaps.length
      dash(pale, edges.grouped(2).collect { case Vector(a, b) if b > a => Stretch(a, b) }.toVector)
      border.element.parentNode.insertBefore(pale, border.element.nextSibling)
    dash(border.element, gaps.hidden)

  /** The closed line of a polygon or of a path. Empty for an open path. */
  private def lineOf(e: dom.Element): Vector[Cubic] =
    if e.tagName.equalsIgnoreCase("path") then
      val path = BendPath.parsePath(e.getAttribute("d"))
      path.headOption.zip(path.lastOption).fold(Vector.empty)((first, last) => if near(first.p0, last.p1) then path else Vector.empty)
    else
      val points = BendRender.pointsOf(e.getAttribute("points"))
      if points.size < 3 then Vector.empty
      else
        // Graphviz writes the first point again at the end.
        val closed = if near(points.head, points.last) then points else points :+ points.head
        closed.zip(closed.tail).map((a, b) => Cubic(a, a + (b - a) * (1.0 / 3), a + (b - a) * (2.0 / 3), b))

  private def near(a: Vec, b: Vec): Boolean = (a - b).length < 0.01

  private def boxOf(b: Border): Box =
    val points = b.path.map(_.p0)
    Box(points.map(_.x).min, points.map(_.y).min, points.map(_.x).max, points.map(_.y).max)

  private def area(b: Box): Double = (b.x1 - b.x0) * (b.y1 - b.y0)

end GroupBorders
