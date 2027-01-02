package org.jpablo.graphexplorer.gxcore.layout

import org.jpablo.graphexplorer.gxcore.layout.ArrowCrossings.DrawnArrow
import org.jpablo.graphexplorer.gxcore.layout.BendPath.{Cubic, Vec}
import org.jpablo.graphexplorer.viewer.models.NodeId

/** New paths for the arrows of a node that cross each other, in a drawing with ranks (the `dot` engine).
  *
  * The arrows of a node have a common end, so they have no reason to cross near it. But the router of `dot` fits each
  * arrow alone into its free space, and the arrows of a busy node then cross many times at small angles.
  *
  * A '''fan''' is the arrows that go from one node to later ranks, or that come to one node from earlier ranks. In the
  * space between the rank of the node and the next rank, each arrow of a fan gets the same kind of curve:
  * `y = y0 + (y1 - y0) f(x)`, with the same rising `f`. Two such curves with a common start never cross. After this
  * space, an arrow to the next rank goes straight to its end, and a longer arrow continues on its old path.
  *
  * '''Laws''' (`ArrowFansSpec`):
  *   - The number of crossings (`ArrowCrossings.crossings`) never grows, for the full drawing.
  *   - A node with no crossing between its own arrows keeps each path.
  *   - A new path has the same two ends as the old path. At an end with a decoration (an arrowhead), the tip stays, and
  *     the decoration can turn: the path then ends at the same distance from the tip, and it points to the tip.
  *   - A new path goes through no node and no [[Obstacle]] that the old path did not go through.
  *   - A new path stays in the box of the old drawing, because the size of the drawing does not change.
  *   - An arrow that is not [[FanArrow.free]] keeps its path. So do two arrows with the same tail and the same head:
  *     their curves would lie on each other.
  *
  * The functions have no effects. The y axis of the input can point up or down.
  */
object ArrowFans:

  /** The direction of the ranks: from the first rank to the last one, in the frame of the SVG (the y axis down). */
  enum Flow derives CanEqual:
    case Right, Left, Down, Up

  /** A rectangle, with `x0 <= x1` and `y0 <= y1`. */
  final case class Box(x0: Double, y0: Double, x1: Double, y1: Double) derives CanEqual

  object Box:
    /** The box with the corners `a` and `b`. */
    def of(a: Vec, b: Vec): Box = Box(a.x min b.x, a.y min b.y, a.x max b.x, a.y max b.y)

  final case class FanNode(id: NodeId, box: Box)

  /** A box that an arrow must not go through: a text, or a group.
    *
    * @param members the nodes in the box. An arrow from or to one of them can go through the box.
    */
  final case class Obstacle(box: Box, members: Set[NodeId] = Set.empty)

  /** An arrow as the drawing shows it.
    *
    * @param lines its curves, without the decorations at its ends
    * @param free  true when the path can change: the arrow has one curve, and no text that is at a place of it
    * @param tail  the tip of the decoration at the start of the path. None for a start with no decoration.
    * @param head  the tip of the decoration at the end of the path. None for an end with no decoration.
    */
  final case class FanArrow(
      source: NodeId,
      target: NodeId,
      lines:  Vector[Vector[Cubic]],
      free:   Boolean = true,
      tail:   Option[Vec] = None,
      head:   Option[Vec] = None
  )

  /** The smallest space for a curve between two ranks, in points. With less space, the arrows keep their paths. */
  private val MinSpace = 6.0

  /** The space between a curve and the next rank, in points. */
  private val Clearance = 2.0

  /** An end of an arrow is at the side of its node that faces the other ranks when it is between the corners of that side.
    * This is the space that a corner takes, as a part of the side.
    */
  private val Corner = 0.1

  /** The steepest old direction that a fan follows: the part along the ranks of a direction with the
    * length 1. A steeper arrow keeps its path.
    */
  private val MinAlong = 0.3

  /** The distance of each control point of a curve from its end, as a part of the space between the two ranks.
    *
    * A long distance gives a wide turn, and a short distance gives a tight one. The curve never goes back along the
    * ranks when `start + end - 1 <= sqrt(start * end)`.
    */
  private final case class Handles(start: Double, end: Double)

  private val Even = Handles(0.5, 0.5)

  /** The shapes of a fan, the best one first. With a wide turn at the far end, the curves go apart near the common node.
    * With a wide turn at the common node, the curves go around a wider node that is next to it.
    */
  private val Shapes = Vector(Handles(0.5, 1), Even, Handles(1, 0.5))

  /** The new path of each arrow that changes, in the order of the input. None for an arrow that keeps its path. */
  def spread(nodes: Vector[FanNode], arrows: Vector[FanArrow], obstacles: Vector[Obstacle], flow: Flow): Vector[Option[Vector[Cubic]]] =
    val work = Work(arrows)
    // First the arrows that leave a node, then the arrows that come to a node.
    for view <- Vector(View(flow, reversed = false), View(flow, reversed = true)) do
      val space = Space(nodes, obstacles, arrows, view)
      for node <- nodes do fan(node.id, space, work)
    work.changed

  /** A frame where the ranks go to the right and where each arrow of a fan starts at the common node. */
  private final case class View(flow: Flow, reversed: Boolean):
    /** A point in this frame. Each of these functions is its own inverse, or it has its inverse in [[back]]. */
    def into(p: Vec): Vec =
      val q = flow match
        case Flow.Right => p
        case Flow.Left  => Vec(-p.x, p.y)
        case Flow.Down  => Vec(p.y, p.x)
        case Flow.Up    => Vec(-p.y, p.x)
      if reversed then Vec(-q.x, q.y) else q

    /** The point of the input for the point `p` of this frame. */
    def back(p: Vec): Vec =
      val q = if reversed then Vec(-p.x, p.y) else p
      flow match
        case Flow.Right => q
        case Flow.Left  => Vec(-q.x, q.y)
        case Flow.Down  => Vec(q.y, q.x)
        case Flow.Up    => Vec(q.y, -q.x)

    def into(path: Vector[Cubic]): Vector[Cubic] = oriented(path, into)
    def back(path: Vector[Cubic]): Vector[Cubic] = oriented(path, back)
    def into(b: Box): Box                        = Box.of(into(Vec(b.x0, b.y0)), into(Vec(b.x1, b.y1)))

    private def oriented(path: Vector[Cubic], move: Vec => Vec): Vector[Cubic] =
      val moved = path.map(c => Cubic(move(c.p0), move(c.c1), move(c.c2), move(c.p1)))
      if reversed then moved.reverseIterator.map(c => Cubic(c.p1, c.c2, c.c1, c.p0)).toVector else moved

  /** A rank: the nodes with the same center along the ranks. `from` and `to` are its limits along the ranks. */
  private final case class Rank(center: Double, from: Double, to: Double)

  /** The nodes and the obstacles in the frame `view`. `arrows` are the arrows of the old drawing. */
  private final class Space(nodes: Vector[FanNode], obstacles: Vector[Obstacle], arrows: Vector[FanArrow], val view: View):
    private val boxes = nodes.map(n => n.id -> view.into(n.box))
    private val byId  = boxes.toMap

    /** True when a line along the ranks can come to the point `p` of the border of `node` from the outside.
      *
      * @param after true when the line is after the node, and false when it is before the node
      */
    def faces(node: NodeId, p: Vec, after: Boolean): Boolean =
      byId.get(node).exists: b =>
        val corner = (b.y1 - b.y0) * Corner
        val middle = (b.x0 + b.x1) / 2
        b.y0 + corner <= p.y && p.y <= b.y1 - corner && (if after then p.x >= middle else p.x <= middle)

    /** Each node is an obstacle for the arrows of the other nodes. */
    private val all =
      boxes.map((id, b) => Obstacle(b, Set(id))) ++ obstacles.map(o => o.copy(box = view.into(o.box)))

    private val (ranks, rankIndex) =
      def center(b: Box) = (b.x0 + b.x1) / 2
      val sorted = boxes.sortBy((_, b) => center(b))
      // `dot` puts the centers of a rank on one line. The drawing has rounded numbers.
      val rows = sorted.foldLeft(Vector.empty[Vector[(NodeId, Box)]]): (done, next) =>
        done.lastOption match
          case Some(row) if center(next._2) - center(row.head._2) <= 1 => done.init :+ (row :+ next)
          case _                                                       => done :+ Vector(next)
      val made = rows.map(row => Rank(center(row.head._2), row.map(_._2.x0).min, row.map(_._2.x1).max))
      (made, rows.zipWithIndex.flatMap((row, i) => row.map((id, _) => id -> i)).toMap)

    /** The box of the old drawing. */
    private val drawing: Option[Box] =
      val lines = boxOfAll(arrows.flatMap(_.lines).map(path => MeasuredLine(view.into(path))))
      (all.map(_.box) ++ lines).reduceOption(union)

    /** True when `line` stays in the box of the old drawing. */
    def holds(line: MeasuredLine): Boolean =
      val b = boxOf(line)
      val e = 0.01
      drawing.exists(d => b.x0 >= d.x0 - e && b.y0 >= d.y0 - e && b.x1 <= d.x1 + e && b.y1 <= d.y1 + e)

    /** The index of the rank of a node. None for a node that is not in the drawing. */
    def rankOf(id: NodeId): Option[Int] = rankIndex.get(id)

    def rank(i: Int): Option[Rank] = ranks.lift(i)

    /** The indices of the obstacles that the line of an arrow between `source` and `target` goes through. */
    def hits(line: MeasuredLine, source: NodeId, target: NodeId): Set[Int] =
      val b = boxOf(line)
      all.indices.iterator
        .filter: i =>
          val o = all(i)
          overlap(b, o.box) && !o.members(source) && !o.members(target) && meets(line, o.box)
        .toSet

  /** The crossings of the arrows of a fan: between them, and all of them. */
  private final case class Count(inside: Int, all: Int)

  /** The paths of the arrows during [[spread]]. Only [[spread]] changes them. */
  private final class Work(arrows: Vector[FanArrow]):
    private val fresh    = Array.fill(arrows.size)(Option.empty[Vector[Cubic]])
    private val drawn    = arrows.iterator.map(a => DrawnArrow(a.source, a.target, a.lines)).toArray
    private val measured = arrows.iterator.map(_.lines.map(MeasuredLine(_))).toArray
    private val boxes    = measured.map(boxOfAll)

    /** The arrows that leave each node, and the arrows that come to each node. */
    private val leaving = arrows.indices.toVector.groupBy(i => arrows(i).source)
    private val coming  = arrows.indices.toVector.groupBy(i => arrows(i).target)

    private val single = arrows.groupMapReduce(a => (a.source, a.target))(_ => 1)(_ + _)

    /** True when the path of the arrow can change. */
    def isFree(i: Int): Boolean =
      val a = arrows(i)
      a.free && a.lines.size == 1 && a.lines.head.nonEmpty && single((a.source, a.target)) == 1

    def arrow(i: Int): FanArrow = arrows(i)

    def at(node: NodeId, reversed: Boolean): Vector[Int] =
      (if reversed then coming else leaving).getOrElse(node, Vector.empty)

    /** The path now of an arrow with one line. */
    def path(i: Int): Vector[Cubic] = fresh(i).getOrElse(arrows(i).lines.head)

    def change(i: Int, path: Vector[Cubic]): Unit =
      fresh(i) = Some(path)
      drawn(i) = drawn(i).copy(lines = Vector(path))
      measured(i) = Vector(MeasuredLine(path))
      boxes(i) = boxOfAll(measured(i))

    def changed: Vector[Option[Vector[Cubic]]] = fresh.toVector

    /** True when two of the arrows `members` cross each other now. */
    def cross(members: Vector[Int]): Boolean =
      ArrowCrossings.crossingsOfFirst(members.size, members.map(drawn(_)), members.map(measured(_))).nonEmpty

    /** The crossings of the arrows `members` with the paths `paths`. The crossings between two other arrows do not
      * change, so they do not count.
      */
    def count(members: Vector[Int], paths: Vector[Vector[Cubic]]): Count =
      val own    = members.toSet
      val lines  = paths.map(p => Vector(MeasuredLine(p)))
      val area   = boxOfAll(lines.flatten)
      val others = boxes.indices.toVector.filter(i => !own(i) && boxes(i).zip(area).exists(overlap))
      val found = ArrowCrossings.crossingsOfFirst(
        members.size,
        members.zip(paths).map((i, p) => drawn(i).copy(lines = Vector(p))) ++ others.map(drawn(_)),
        lines ++ others.map(measured(_))
      )
      Count(found.count(c => c.upper.arrow < members.size && c.lower.arrow < members.size), found.size)

  /** Draw the fan of `node` in the frame of `space`, when this gives fewer crossings. */
  private def fan(node: NodeId, space: Space, work: Work): Unit =
    val view = space.view
    def farEnd(a: FanArrow) = if view.reversed then a.source else a.target
    for
      here <- space.rankOf(node)
      own  <- space.rank(here)
      next <- space.rank(here + 1)
      members = work.at(node, view.reversed).filter(i => work.isFree(i) && space.rankOf(farEnd(work.arrow(i))).exists(_ > here))
      if members.size > 1 && work.cross(members)
    do
      val old = members.map(work.path)
      val ends = members.zip(old).map: (i, path) =>
        val a = work.arrow(i)
        val in = view.into(path)
        val (nearTip, farTip) = if view.reversed then (a.head, a.tail) else (a.tail, a.head)
        End(
          path = in,
          start = footOf(in.head.p0, tangent(in, 0), nearTip.map(view.into), node, after = true, space),
          end = footOf(in.last.p1, tangent(in, in.size.toDouble), farTip.map(view.into), farEnd(a), after = false, space),
          adjacent = space.rankOf(farEnd(a)).contains(here + 1)
        )
      def hits(i: Int, line: MeasuredLine) = space.hits(line, work.arrow(i).source, work.arrow(i).target)
      val already = members.zip(ends).map((i, end) => hits(i, MeasuredLine(end.path)))
      def isFree(k: Int, path: Vector[Cubic]) =
        val line = MeasuredLine(path)
        space.holds(line) && hits(members(k), line).subsetOf(already(k))
      // The curves end before the next rank, and before each decoration in front of it.
      val limit = (ends.filter(_.adjacent).map(_.end.at.x) :+ (next.from - Clearance)).min
      // The best fan has wide curves from the node. But a wider node of the same rank can be in the way, and then each
      // curve starts after the rank. And the direction of a decoration can push a wide curve over the next one.
      val styles =
        for
          from    <- Vector(Double.NegativeInfinity, own.to + Clearance)
          handles <- Shapes
          calm    <- Vector(false, true)
        yield (from, handles, calm)
      val before = work.count(members, old)
      // A lazy list: most fans need only the first style.
      val better = styles.to(LazyList)
        .map: (from, handles, calm) =>
          members.indices.toVector.map: k =>
            curves(ends(k), from, limit, next, handles, calm)
              .find(isFree(k, _))
              .fold(old(k))(view.back)
        .distinct
        .map(paths => paths -> work.count(members, paths))
        .filter(_._2.all < before.all)
      better.find(_._2.inside == 0).orElse(better.minByOption(_._2.all)).foreach: (paths, _) =>
        for ((i, path), was) <- members.zip(paths).zip(old) if path != was do work.change(i, path)

  /** An end of a path, in the frame of a view: its place, and its direction along the ranks. None for a direction that is
    * too steep for a fan.
    */
  private final case class Foot(at: Vec, direction: Option[Vec])

  /** An arrow of a fan, in the frame of its view: the path starts at the common node.
    *
    * @param start    the start of a new path
    * @param end      the end of a new path that goes to the next rank
    * @param adjacent the other end is in the next rank
    */
  private final case class End(path: Vector[Cubic], start: Foot, end: Foot, adjacent: Boolean)

  /** The end of a new path at the node `node`. The old path ends at `at`, with the direction `old`.
    *
    * The new path is level at its end, so that the curves of a fan do not cross near it. The decoration with the tip
    * `tip` turns for this. At a corner of the node, or at an other side, the end stays as it is.
    */
  private def footOf(at: Vec, old: Option[Vec], tip: Option[Vec], node: NodeId, after: Boolean, space: Space): Foot =
    val point = tip.getOrElse(at)
    if !space.faces(node, point, after) then Foot(at, old)
    else
      val length = (point - at).length
      Foot(Vec(if after then point.x + length else point.x - length, point.y), Some(Vec(1, 0)))

  /** The new paths for the arrow `end`, the best one first. The curve goes from `from` (or from the start of the arrow,
    * when that is later) to `limit`. Empty when the arrow has no such path.
    *
    * @param calm see [[curve]]
    */
  private def curves(
      end:     End,
      from:    Double,
      limit:   Double,
      next:    Rank,
      handles: Handles,
      calm:    Boolean
  ): Vector[Vector[Cubic]] =
    val start = end.start.at
    val first = from max start.x
    // The arrows lie on each other before the curves start, so this part must be the shorter one.
    if limit - first < MinSpace || first - start.x > limit - first then Vector.empty
    else
      end.start.direction.toVector.flatMap: out =>
        val begin = Vec(first, start.y + out.y / out.x * (first - start.x))
        val lead  = if first - start.x > 0.01 then Vector(straight(start, begin)) else Vector.empty
        rests(end, limit, next).map((p, direction, rest) => (lead :+ curve(begin, out, p, direction, handles, calm)) ++ rest)

  /** What comes after the curve: its end at `limit`, the direction there, and the other part of the path. */
  private def rests(end: End, limit: Double, next: Rank): Vector[(Vec, Vec, Vector[Cubic])] =
    if end.adjacent then
      val last = end.end.at
      end.end.direction.toVector.map: d =>
        val p = Vec(limit, last.y - d.y / d.x * (last.x - limit))
        if last.x - limit > 0.01 then (p, d, Vector(straight(p, last))) else (last, d, Vector.empty)
    else
      // The arrow goes through the next rank between two nodes. Each node of the rank is at the center of the rank, so
      // a level line at the height of the arrow at the center is free for the full rank.
      joins(end.path, next).flatMap: at =>
        val i    = at.toInt.min(end.path.size - 1)
        val p    = end.path(i).at(at - i)
        val rest = ArrowCrossings.part(end.path, at, end.path.size.toDouble)
        tangent(end.path, at).toVector.flatMap: d =>
          // The height at `limit` from where a line with the direction `d` comes to `p`.
          val line                 = p.y - d.y / d.x * (p.x - limit)
          def levelFrom(y: Double) = (Vec(limit, y), Vec(1, 0), curve(Vec(limit, y), Vec(1, 0), p, d, Even, calm = false) +: rest)
          Vector(
            // At half of this height, the curve has no wave.
            levelFrom((p.y + line) / 2),
            levelFrom(p.y),
            (Vec(limit, line), d, straight(Vec(limit, line), p) +: rest)
          )

  /** The places where an arrow can come back to its old path `path` after the rank `next`, the best one first, as path
    * parameters (see `ArrowCrossings.Cut`):
    *   - the first place in the rank or after it where the path is level: the new path then has no wave;
    *   - the same, after the center of the rank;
    *   - the most level place in the second half of the rank.
    */
  private def joins(path: Vector[Cubic], next: Rank): Vector[Double] =
    val steps = 24
    val places =
      path.indices.toVector.flatMap(i => (0 until steps).map(k => i + k.toDouble / steps))
        .map(at => (at, path(at.toInt).at(at - at.toInt).x))
        .dropWhile((_, x) => x < next.from)
        .flatMap((at, x) => tangent(path, at).map(d => (at, x, d.y / d.x)))
    val second = places.dropWhile(_._2 < next.center)
    def level(ps: Vector[(Double, Double, Double)]) =
      ps.zip(ps.drop(1)).collectFirst { case (a, b) if a._3 * b._3 <= 0 => if a._3.abs <= b._3.abs then a._1 else b._1 }
    // A small difference does not count: the earlier place keeps more of the old path.
    val inRank = second.takeWhile(_._2 <= next.to).minByOption((at, _, slope) => ((slope.abs * 20).toInt, at)).map(_._1)
    (level(places).toVector ++ level(second) ++ inRank).distinct

  /** The direction of `path` at the path parameter `at`, with the length 1. None when it is too steep (see
    * [[MinAlong]]) or when it goes back.
    */
  private def tangent(path: Vector[Cubic], at: Double): Option[Vec] =
    val i = at.toInt.min(path.size - 1)
    val c = path(i)
    val t = at - i
    // A control point on the end of its segment gives no derivative there.
    val d = c.derivative(t)
    val used = if d.length > 1e-6 then d else if t < 0.5 then c.at(0.01) - c.p0 else c.p1 - c.at(0.99)
    used.unit.filter(_.x >= MinAlong)

  private def straight(a: Vec, b: Vec): Cubic =
    Cubic(a, a + (b - a) * (1.0 / 3), a + (b - a) * (2.0 / 3), b)

  /** The curve from `a` with the direction `out` to `b` with the direction `in`. Two curves between the same ranks with
    * the same `handles` have the same `x` at the same parameter.
    *
    * @param calm true for a curve that stays between the heights of `a` and `b`, as far as the directions let it. Its
    *             control points are then nearer to its ends.
    */
  private def curve(a: Vec, out: Vec, b: Vec, in: Vec, handles: Handles, calm: Boolean): Cubic =
    // The distance of a control point along the ranks, for the direction `d`.
    def reach(d: Vec, part: Double): Double =
      val full = (b.x - a.x) * part
      val rise = d.y / d.x
      if !calm || rise == 0 then full else ((b.y - a.y) / rise).max(full / 4).min(full)
    Cubic(a, a + out * (reach(out, handles.start) / out.x), b - in * (reach(in, handles.end) / in.x), b)

  private def boxOf(line: MeasuredLine): Box =
    if line.size == 0 then Box(0, 0, 0, 0) else Box(line.x.min, line.y.min, line.x.max, line.y.max)

  /** The box of all `lines`. None when no line has a chord. */
  private def boxOfAll(lines: Vector[MeasuredLine]): Option[Box] =
    lines.filter(_.size > 1).map(boxOf).reduceOption(union)

  private def union(a: Box, b: Box): Box = Box(a.x0 min b.x0, a.y0 min b.y0, a.x1 max b.x1, a.y1 max b.y1)

  private def overlap(a: Box, b: Box): Boolean = a.x0 <= b.x1 && b.x0 <= a.x1 && a.y0 <= b.y1 && b.y0 <= a.y1

  /** True when a chord of `line` goes into the box `b`. */
  private def meets(line: MeasuredLine, b: Box): Boolean =
    (0 until line.size - 1).exists: k =>
      // The part of the chord inside the box, as limits of its parameter (Liang and Barsky).
      val (x, y, dx, dy) = (line.x(k), line.y(k), line.x(k + 1) - line.x(k), line.y(k + 1) - line.y(k))
      var (t0, t1)       = (0.0, 1.0)
      def side(p: Double, q: Double): Unit =
        if p == 0 then { if q <= 0 then t1 = -1 }
        else
          val r = q / p
          if p < 0 then t0 = t0 max r else t1 = t1 min r
      side(-dx, x - b.x0)
      side(dx, b.x1 - x)
      side(-dy, y - b.y0)
      side(dy, b.y1 - y)
      t0 < t1

end ArrowFans
