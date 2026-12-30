package org.jpablo.graphexplorer.gxcore.layout

import org.jpablo.graphexplorer.gxcore.layout.BendPath.{Cubic, Vec}

/** The rounded outline of a node with `style=rounded`, and the move of an arrow end to that outline.
  *
  * Graphviz clips an arrow at the plain polygon of a node, also when the node draws rounded corners. Thus an arrow
  * near a corner stops in the empty space outside the round corner. The viewer moves such an end to the drawn
  * outline. The layout does not change.
  *
  * Graphviz draws the outline in `rounded_draw` (lib/common/shapes.c). For each side of the polygon, the outline has a
  * straight cubic and then a corner cubic:
  *   - `t` is the corner offset divided by the length of the side. The offset is `RBCONST` (12 points), but not more
  *     than one third of the shortest side.
  *   - The straight cubic goes from `t` to `1 - t` along the side. Its control points are its end points.
  *   - The corner cubic goes from `1 - t` along the side to `t` along the next side. Its control points are at
  *     `1 - t / 2` along the side and at `t / 2` along the next side.
  *
  * The functions do not know the axis direction.
  */
object RoundedBorder:

  /** The largest corner offset of Graphviz, in points (`RBCONST` in lib/common/shapes.c). */
  val CornerOffset: Double = 12.0

  /** The number of line segments for one cubic, in [[polyline]]. */
  private val Steps = 32

  /** The outline that Graphviz draws for the polygon `corners` with `style=rounded`. It is a closed path: the first
    * cubic starts where the last cubic ends.
    */
  def roundedPolygon(corners: Vector[Vec], offset: Double = CornerOffset): Vector[Cubic] =
    val n = corners.size
    if n < 3 then Vector.empty
    else
      def side(i: Int): (Vec, Vec) = (corners(i), corners((i + 1) % n))
      val r = (0 until n).map(i => side(i)).map((a, b) => (b - a).length / 3).foldLeft(offset)(_ min _)
      // The four points of side `i`: at t / 2, t, 1 - t and 1 - t / 2 (`alloc_interpolation_points`).
      def points(i: Int): (Vec, Vec, Vec, Vec) =
        val (a, b) = side(i)
        val d      = (b - a).length
        val t      = if d > 0 then r / d else 0.0
        def at(k: Double) = a + (b - a) * k
        (at(t / 2), at(t), at(1 - t), at(1 - t / 2))
      (0 until n).toVector.flatMap: i =>
        val (_, s1, s2, s3) = points(i)
        val (n0, n1, _, _)  = points((i + 1) % n)
        Vector(Cubic(s1, s1, s2, s2), Cubic(s2, s3, n0, n1))

  /** The rounded outline of the box at `(x, y)` with the width `w` and the height `h`, and the corner offset `r`. */
  def roundedRect(x: Double, y: Double, w: Double, h: Double, r: Double = CornerOffset): Vector[Cubic] =
    roundedPolygon(Vector(Vec(x + w, y), Vec(x, y), Vec(x, y + h), Vec(x + w, y + h)), r)

  /** The rounded outline in the path data `d`, when `d` has the form of [[roundedPolygon]]: one closed path of cubics,
    * with a straight cubic at each even place and a curve at each odd place. None for other path data, for example
    * the outline of a cylinder.
    */
  def parseRounded(d: String): Option[Vector[Cubic]] =
    val cubics = BendPath.parsePath(Option(d).getOrElse(""))
    def same(a: Vec, b: Vec): Boolean = (a - b).length <= 0.02
    def straight(c: Cubic): Boolean   = same(c.c1, c.p0) && same(c.c2, c.p1)
    Option.when(
      cubics.size >= 6 && cubics.size % 2 == 0 && same(cubics.last.p1, cubics.head.p0) &&
        cubics.indices.forall(i => i % 2 == 1 || straight(cubics(i))) &&
        cubics.indices.exists(i => i % 2 == 1 && !straight(cubics(i)))
    )(cubics)

  /** The outline as a closed line: `Steps` segments for each cubic. */
  def polyline(outline: Vector[Cubic]): Vector[Vec] =
    outline.headOption.map(_.p0).toVector ++ outline.flatMap(c => (1 to Steps).map(i => c.at(i.toDouble / Steps)))

  /** The segments of the closed line `line`. */
  private def segments(line: Vector[Vec]): Iterator[(Vec, Vec)] =
    line.indices.iterator.map(i => (line(i), line((i + 1) % line.size)))

  /** True when the point `p` is inside the closed line `line` (the even-odd rule). */
  def contains(line: Vector[Vec], p: Vec): Boolean =
    val crossings = segments(line).count: (a, b) =>
      (a.y > p.y) != (b.y > p.y) && p.x < a.x + (p.y - a.y) * (b.x - a.x) / (b.y - a.y)
    crossings % 2 == 1

  /** The shortest distance from the point `p` to the closed line `line`. */
  def distance(line: Vector[Vec], p: Vec): Double =
    segments(line).map: (a, b) =>
      val e  = b - a
      val l2 = e.dot(e)
      val k  = if l2 <= 1e-18 then 0.0 else ((p - a).dot(e) / l2).max(0).min(1)
      (a + e * k - p).length
    .minOption.getOrElse(Double.PositiveInfinity)

  /** The smallest `s > 0` where the point `from + dir * s` is on the closed line `line`. `dir` has the length 1. */
  def hit(line: Vector[Vec], from: Vec, dir: Vec): Option[Double] =
    segments(line).flatMap: (a, b) =>
      val e     = b - a
      val cross = dir.x * e.y - dir.y * e.x
      if math.abs(cross) <= 1e-12 then None
      else
        val af = a - from
        val s  = (af.x * e.y - af.y * e.x) / cross
        val k  = (af.x * dir.y - af.y * dir.x) / cross
        Option.when(s > 1e-9 && k >= -1e-9 && k <= 1 + 1e-9)(s)
    .minOption

  /** An end at most this far from the outline, in points, is on the outline. The SVG has two decimals. */
  private val OnOutline = 0.02

  /** The move of the arrow end `tip` toward the outline `line`, along the direction `toward` (into the node), so that
    * the end stops `gap` before the outline. The tail of an arrow has no gap. An arrowhead has the gap of Graphviz:
    * the reach of its stroke past the drawn tip (see [[miterReach]]).
    *
    * None when the end does not need a move: the end is inside the outline or on it, or it is at most `tolerance`
    * farther than `gap` from it. None also when the ray does not meet the outline within `maxMove`. Thus an end never
    * moves into the node, and an end at an other node does not move.
    */
  def endMove(
      line:      Vector[Vec],
      tip:       Vec,
      toward:    Vec,
      gap:       Double = 0.0,
      tolerance: Double = 0.25,
      maxMove:   Double = 3 * CornerOffset
  ): Option[Vec] =
    toward.unit.flatMap: u =>
      // The ray from an end on the outline meets the opposite side, or it goes along the side of the end.
      if line.size < 3 || contains(line, tip) || distance(line, tip) <= OnOutline then None
      else hit(line, tip, u).filter(_ <= maxMove).map(_ - gap).filter(_ > tolerance).map(s => u * s)

  /** The miter limit of SVG and of Graphviz (`stroke_miterlimit` in lib/common/arrows.c). */
  private val MiterLimit = 4.0

  /** How far the stroke of an arrowhead goes past its drawn tip, along the arrow direction `direction`.
    *
    * Graphviz moves the drawn tip of an arrowhead back from the node, so that the outer point of the stroke touches the
    * node (`miter_shape` in lib/common/arrows.c). The tip has the sides to `left` and to `right`, with the angle
    * `theta` between them. The stroke has the width `penwidth`:
    *   - a miter goes `penwidth / 2 / sin(theta / 2)` past the tip, along the bisector of the angle;
    *   - past the miter limit (4), a bevel goes `penwidth / 2 * sin(theta / 2)` past the tip.
    *
    * The result is that length along `direction`. A tip with no angle (a side of zero length) gives `penwidth / 2`.
    */
  def miterReach(left: Vec, tip: Vec, right: Vec, direction: Vec, penwidth: Double): Double =
    val half = penwidth / 2
    (for
      a <- (left - tip).unit
      b <- (right - tip).unit
      u <- direction.unit
    yield
      val theta = math.acos(a.dot(b).max(-1).min(1))
      val sin   = math.sin(theta / 2)
      if sin <= 1e-9 then half
      else
        val reach = if 1 / sin > MiterLimit then half * sin else half / sin
        // The stroke goes out along the bisector: away from both sides.
        (a + b).unit.map(bis => reach * (bis * -1).dot(u)).getOrElse(half)
    ).getOrElse(half)

  /** The direction into the node at the start of the curve `curve`: from its first control point to its start. */
  def startDirection(curve: Vector[Cubic]): Option[Vec] =
    curve.headOption.flatMap(c => (c.p0 - c.c1).unit.orElse((c.p0 - c.c2).unit).orElse((c.p0 - c.p1).unit))

  /** The direction into the node at the end of the curve `curve`: from its last control point to its end. */
  def endDirection(curve: Vector[Cubic]): Option[Vec] =
    curve.lastOption.flatMap(c => (c.p1 - c.c2).unit.orElse((c.p1 - c.c1).unit).orElse((c.p1 - c.p0).unit))

  /** The curve with its start and its first control point moved by `v`. The tangent at the start stays the same. */
  def moveStart(curve: Vector[Cubic], v: Vec): Vector[Cubic] =
    curve.headOption.fold(curve)(c => curve.updated(0, c.copy(p0 = c.p0 + v, c1 = c.c1 + v)))

  /** The curve with its end and its last control point moved by `v`. The tangent at the end stays the same. */
  def moveEnd(curve: Vector[Cubic], v: Vec): Vector[Cubic] =
    curve.lastOption.fold(curve)(c => curve.updated(curve.size - 1, c.copy(c2 = c.c2 + v, p1 = c.p1 + v)))

end RoundedBorder
