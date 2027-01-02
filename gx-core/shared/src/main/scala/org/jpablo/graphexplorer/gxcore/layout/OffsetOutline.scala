package org.jpablo.graphexplorer.gxcore.layout

import org.jpablo.graphexplorer.gxcore.layout.BendPath.{NodeShape, Vec}

/** The curve at a constant distance outside of a node shape, as svg path data. The ring of a selected node is this
  * curve, so the ring has the form of the node: a circle around a circle, and a diamond around a diamond.
  *
  * Invariant: for a polygon, each point of the curve is at the distance `d` from the convex hull of the polygon. The
  * corners are round, and thus the curve has no long spike at a sharp corner. For an ellipse, the curve is the ellipse
  * with each radius longer by `d`. It is at the distance `d` at the four ends of the axes, and a little nearer between
  * them.
  *
  * A polygon that is not convex (a star) gives the curve around its convex hull.
  */
object OffsetOutline:

  /** A turn with a cosine above this value is a part of a curve that came as short lines, and not a corner. Such a
    * vertex gives one point, and a corner gives an arc. 20 degrees.
    */
  private val SmoothTurn = math.cos(math.toRadians(20))

  /** The part of the curve at one vertex: an arc from `from` to `to` with the radius `d`. The two points are equal at a
    * smooth vertex.
    */
  final case class Corner(from: Vec, to: Vec) derives CanEqual:
    def isSmooth: Boolean = from == to

  /** The corners of the curve at the distance `d` outside of the hull of `points`, in the order of the hull. Straight
    * lines join them. Empty when the points have no hull (fewer than three points that are not on one line).
    */
  def corners(points: Vector[Vec], d: Double): Vector[Corner] =
    NodeShape.hull(points) match
      case Some(NodeShape.Polygon(ps)) =>
        // `hull` gives the vertices with the inside at the left of each side, so the outside is at the right.
        val n = ps.size
        val normals = Vector.tabulate(n): i =>
          val side = ps((i + 1) % n) - ps(i)
          side.unit.fold(Vec(0, 0))(u => Vec(u.y, -u.x))
        Vector.tabulate(n): i =>
          val before = normals((i + n - 1) % n)
          val after  = normals(i)
          val cos    = before.dot(after)
          if cos > SmoothTurn then
            val p = ps(i) + (before + after) * (d / (1 + cos))
            Corner(p, p)
          else Corner(ps(i) + before * d, ps(i) + after * d)
      case _ => Vector.empty

  /** A hull that fills this part of its box is almost the box. */
  private val AlmostBox = 0.9

  /** The shape to follow for the polygon `points`: its convex hull. None when the points have no hull.
    *
    * A folder, a tab and a component are boxes with a small notch. Their hull has a sloped side across the notch, and
    * no side of the node has that slope. Thus such a polygon gives its box: it is not convex, and its hull is almost the
    * box.
    */
  def ofPolygon(points: Vector[Vec]): Option[NodeShape] =
    NodeShape.hull(points).map: hull =>
      hull match
        case NodeShape.Polygon(ps) =>
          val box     = boxOf(hull)
          val convex  = areaOf(points) >= 0.995 * areaOf(ps)
          val fillsIt = areaOf(ps) >= AlmostBox * box.width * box.height
          if convex || !fillsIt then hull
          else NodeShape.box(Vec(box.x + box.width / 2, box.y + box.height / 2), box.width, box.height)
        case other => other

  /** The commands of a path, each with its numbers. */
  private val Command = "([a-zA-Z])([^a-zA-Z]*)".r

  /** The number of points on one curve of a path. */
  private val CurveSteps = 8

  /** The convex hull of the path data `d`, for a path with only the absolute commands M, L, C and Z. Graphviz writes
    * such paths, and Mermaid does for most of its shapes. None for any other path: an arc, or a relative command.
    */
  def hullOfPath(d: String): Option[NodeShape] =
    val commands = Command.findAllMatchIn(d).map(m => (name = m.group(1), points = BendPath.pathPoints(m.group(2)))).toVector
    if !commands.forall(c => "MLCZz".contains(c.name)) then None
    else
      val points = commands.foldLeft(Vector.empty[Vec]): (done, c) =>
        if c.name == "C" && done.nonEmpty then
          c.points.grouped(3).filter(_.size == 3).foldLeft(done): (before, triple) =>
            val curve = BendPath.Cubic(before.last, triple(0), triple(1), triple(2))
            before ++ (1 to CurveSteps).map(i => curve.at(i.toDouble / CurveSteps))
        else done ++ c.points
      NodeShape.hull(points)

  /** The area of a polygon with no side that crosses another side. */
  private def areaOf(ps: Vector[Vec]): Double =
    math.abs(ps.indices.map(i => { val (a, b) = (ps(i), ps((i + 1) % ps.size)); a.x * b.y - b.x * a.y }).sum) / 2

  /** The svg path data of the curve at the distance `d` outside of `shape`. Empty when the shape has no area. */
  def path(shape: NodeShape, d: Double): String =
    shape match
      case NodeShape.Ellipse(c, rx, ry) =>
        val (a, b) = (rx + d, ry + d)
        if a <= 0 || b <= 0 then ""
        else
          s"M${num(c.x - a)},${num(c.y)}A${num(a)},${num(b)} 0 1 1 ${num(c.x + a)},${num(c.y)}" +
            s"A${num(a)},${num(b)} 0 1 1 ${num(c.x - a)},${num(c.y)}Z"
      case NodeShape.Polygon(points) =>
        val r = num(d)
        corners(points, d).zipWithIndex
          .map: (corner, i) =>
            val line = s"${if i == 0 then "M" else "L"}${pair(corner.from)}"
            // The outside is at the right of each side in a y axis that points down, so the arc turns with the sweep 1.
            if corner.isSmooth then line else s"${line}A$r,$r 0 0 1 ${pair(corner.to)}"
          .mkString("", "", "Z") match
          case "Z" => ""
          case d   => d

  /** The box of `shape`: its left, its top, its width and its height. */
  def boxOf(shape: NodeShape): (x: Double, y: Double, width: Double, height: Double) =
    shape match
      case NodeShape.Ellipse(c, rx, ry) => (c.x - rx, c.y - ry, 2 * rx, 2 * ry)
      case NodeShape.Polygon(ps) =>
        if ps.isEmpty then (0, 0, 0, 0)
        else
          val (x0, y0) = (ps.map(_.x).min, ps.map(_.y).min)
          (x0, y0, ps.map(_.x).max - x0, ps.map(_.y).max - y0)

  private def pair(p: Vec): String = s"${num(p.x)},${num(p.y)}"

  /** Four decimals: at the largest zoom, an error of less than 0.01 screen px. */
  private def num(v: Double): String =
    val r = math.round(v * 10000) / 10000.0
    if r == r.toLong.toDouble then r.toLong.toString else r.toString
