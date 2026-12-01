package org.jpablo.graphexplorer.viewer.formats.svg

import org.jpablo.graphexplorer.viewer.formats.svg.PathCommand.*

/** A box in the svg frame: y goes down. */
final case class PreviewBox(left: Double, top: Double, right: Double, bottom: Double) derives CanEqual:
  def centre: Coordinate = ((left + right) / 2, (top + bottom) / 2)

/** The drop target under the pointer while the user drags an arrow end.
  *
  * @param box         the box of the cell under the pointer, or of the node when the drop has no cell
  * @param compass     the compass point of the drop (`n`, `se`, ...), or `None` for a drop in the middle
  * @param onFixedNode true when the target is the node of the fixed end: the new arrow is a loop
  */
final case class SnapTarget(box: PreviewBox, compass: Option[String], onFixedNode: Boolean) derives CanEqual

/** The preview line while the user drags one end of an arrow.
  *
  * The preview is one cubic curve from the fixed end to the moved end. It does not copy the route of the arrow,
  * because the layout makes a new route after the drop. The curve leaves the fixed end in the direction of the arrow
  * now. In free space, the moved end is the pointer. On a drop target, the moved end snaps to the attach point, and
  * the curve comes into the box from outside.
  */
object EndDragPreview:

  private val Eps = 1e-9

  /** The length of a control arm, as a part of the distance between the two ends. */
  private val ArmPart = 0.4

  /** The position of the last control point in free space: this part of the way from the pointer to `c1`. */
  private val FreePart = 0.3

  /** The path of the preview, from the source end to the target end.
    *
    * @param route         the drawn route of the arrow (absolute commands only)
    * @param movedIsSource true when the user drags the source end
    * @param pointer       the pointer, in the frame of the route
    * @param snap          the drop target under the pointer, if any
    * @param minReach      the minimum length of a control arm, in the frame of the route
    * @return `None` when the route has a command that this module does not read
    */
  def path(
      route:         List[PathCommand],
      movedIsSource: Boolean,
      pointer:       Coordinate,
      snap:          Option[SnapTarget],
      minReach:      Double
  ): Option[List[PathCommand]] =
    fixedEnd(route, movedIsSource).map: (fixed, dir) =>
      val (end, endOut) = snap match
        case Some(t) => attachPoint(t, fixed) match { case (p, out) => (p, Some(out)) }
        case None    => (pointer, None)
      val arm = math.max(dist(fixed, end) * ArmPart, minReach)
      val c1  = plus(fixed, dir, arm)
      val c2  = endOut.fold(lerp(end, c1, FreePart))(out => plus(end, out, arm))
      if movedIsSource then List(MoveTo(true, List(end)), CurveTo(true, List((c2, c1, fixed))))
      else List(MoveTo(true, List(fixed)), CurveTo(true, List((c1, c2, end))))

  /** The fixed end of the route, and the unit direction in which the arrow leaves it.
    *
    * For a target drag, the fixed end is the start of the route. For a source drag, it is the end of the route, and
    * the direction goes back along the route. The direction comes from the first point that is not on the end point.
    */
  def fixedEnd(route: List[PathCommand], movedIsSource: Boolean): Option[(Coordinate, Coordinate)] =
    points(route).flatMap: pts =>
      val ordered = if movedIsSource then pts.reverse else pts
      for
        fixed <- ordered.headOption
        next  <- ordered.tail.find(p => dist(fixed, p) > Eps)
      yield (fixed, unit(next.x - fixed.x, next.y - fixed.y))

  /** The point where the moved end attaches on the target, and the unit direction out of the box at that point.
    *
    * A compass point gives its side or corner. With no compass point, the point is on the border, on the line from
    * the centre of the box to `toward` (the fixed end). On the node of the fixed end, no compass point gives the `e`
    * side, so the preview is a loop.
    */
  def attachPoint(target: SnapTarget, toward: Coordinate): (Coordinate, Coordinate) =
    val b = target.box
    val (cx, cy) = (b.centre.x, b.centre.y)
    val diag     = 1 / math.sqrt(2)
    val compass  = target.compass.filterNot(c => c == "c" || c == "_")
    compass.orElse(Option.when(target.onFixedNode)("e")) match
      case Some("n")  => ((cx, b.top), (0.0, -1.0))
      case Some("s")  => ((cx, b.bottom), (0.0, 1.0))
      case Some("e")  => ((b.right, cy), (1.0, 0.0))
      case Some("w")  => ((b.left, cy), (-1.0, 0.0))
      case Some("ne") => ((b.right, b.top), (diag, -diag))
      case Some("nw") => ((b.left, b.top), (-diag, -diag))
      case Some("se") => ((b.right, b.bottom), (diag, diag))
      case Some("sw") => ((b.left, b.bottom), (-diag, diag))
      case _ =>
        val (dx, dy) = (toward.x - cx, toward.y - cy)
        if math.hypot(dx, dy) < Eps then ((b.right, cy), (1.0, 0.0))
        else
          val u  = unit(dx, dy)
          val hw = (b.right - b.left) / 2
          val hh = (b.bottom - b.top) / 2
          val tx = if math.abs(u.x) < Eps then Double.PositiveInfinity else hw / math.abs(u.x)
          val ty = if math.abs(u.y) < Eps then Double.PositiveInfinity else hh / math.abs(u.y)
          (plus((cx, cy), u, math.min(tx, ty)), u)

  /** The points of an absolute route, in order. `None` when the route has another kind of command. */
  private def points(route: List[PathCommand]): Option[List[Coordinate]] =
    route
      .foldLeft(Option(List.empty[Coordinate])):
        case (Some(acc), MoveTo(true, ps))  => Some(acc ++ ps)
        case (Some(acc), LineTo(true, ps))  => Some(acc ++ ps)
        case (Some(acc), CurveTo(true, ts)) => Some(acc ++ ts.flatMap((a, b, c) => List(a, b, c)))
        case _                              => None
      .filter(_.nonEmpty)

  private def dist(a: Coordinate, b: Coordinate): Double = math.hypot(b.x - a.x, b.y - a.y)

  private def unit(x: Double, y: Double): Coordinate =
    val l = math.hypot(x, y)
    (x / l, y / l)

  private def plus(p: Coordinate, dir: Coordinate, k: Double): Coordinate = (p.x + dir.x * k, p.y + dir.y * k)

  private def lerp(from: Coordinate, to: Coordinate, t: Double): Coordinate =
    (from.x + (to.x - from.x) * t, from.y + (to.y - from.y) * t)
