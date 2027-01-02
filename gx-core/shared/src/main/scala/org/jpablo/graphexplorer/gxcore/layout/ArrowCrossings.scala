package org.jpablo.graphexplorer.gxcore.layout

import org.jpablo.graphexplorer.gxcore.layout.BendPath.{Cubic, Vec}
import org.jpablo.graphexplorer.viewer.models.NodeId

/** The crossings of the drawn arrows, and the cuts of the lower line at each crossing. The lower line is an arrow, or
  * the border of a group.
  *
  * The input is the drawing: the real curves of the arrows. The result is a value: the parts of each curve to leave
  * out. The functions have no effects, and they give the same result for the same input.
  *
  * '''Which arrow is above.''' The model does not hold a height. Each crossing of two arrows gets its own answer from
  * these two arrows only ([[isAbove]]), so there is no level for an arrow:
  *   - An arrow that the drawing cannot cut ([[DrawnArrow.canCut]]) is above an arrow that it can cut.
  *   - Else an arrow that is clearly longer is above ([[GapRules.clearlyLonger]]). A long arrow has the most crossings,
  *     so it stays whole, and a short arrow gets few gaps.
  *   - Else the arrow that comes later in the input is above.
  *   - Each arrow is above each border.
  *
  * A change of one arrow thus changes only the crossings of that arrow. A small move of the two arrows changes the
  * answer only near the limit of "clearly longer".
  *
  * '''Laws''' (`ArrowCrossingsSpec`), for the cuts of one line:
  *   - The cuts are in order, they do not touch, and each one is inside its line.
  *   - The kept pieces ([[keep]]) and the cuts together are the full line.
  *   - A crossing gives a cut to one arrow only: its lower arrow.
  *   - Two arrows that share a node give no cut near that node ([[GapRules.nodeSpace]]): there, they come together.
  *   - The cuts of an arrow do not depend on the borders.
  *
  * For the cuts of a border: they are in order, they do not touch, and each one is inside the length of the border.
  */
object ArrowCrossings:

  /** The numbers of the gap style, in points and in degrees.
    *
    * @param minAngle      no gap for two arrows that cross at a smaller angle: the gap is then very long, and the two
    *                      arrows look like one broken line
    * @param clearSpace    the clear space on each side of the upper arrow, from the middle of a line with a width of
    *                      1 pt. A thicker line adds the half of its other width.
    * @param leastSpace    near an end of a line, a larger clear space gets smaller, down to this one. Thus a larger gap
    *                      never removes a gap from a short arrow.
    * @param joinBelow     two gaps with a shorter piece between them become one gap
    * @param endSpace      no part of a gap nearer to an end of an arrow
    * @param clearlyLonger an arrow is above when it is longer than the other arrow by this factor
    * @param nodeSpace     two arrows that share a node: no gap nearer to their end at this node. Many arrows can come
    *                      together at one point of a node, and a gap there breaks the start of an arrow.
    */
  final case class GapRules(
      minAngle:      Double = 20,
      clearSpace:    Double = 3,
      leastSpace:    Double = 3,
      joinBelow:     Double = 4,
      endSpace:      Double = 2,
      clearlyLonger: Double = 1.25,
      nodeSpace:     Double = 10
  )

  /** An arrow as the drawing shows it.
    *
    * @param source the node at its tail
    * @param target the node at its head
    * @param lines  its curves, without the arrowheads. Most arrows have one. A color list (`color="red:blue"`) gives one
    *               for each color, and `concentrate=true` gives one for each part.
    * @param width  the width of each line
    * @param canCut false when the drawing cannot leave out a part of the arrow: a tapered arrow is a filled shape
    * @param heads  its arrowheads, at each end. Only the borders get a gap at an arrowhead.
    */
  final case class DrawnArrow(
      source: NodeId,
      target: NodeId,
      lines:  Vector[Vector[Cubic]],
      width:  Double = 1,
      canCut: Boolean = true,
      heads:  Vector[Head] = Vector.empty
  )

  /** An arrowhead: it goes from the end of the line at `from` to its point at `tip`. An arrow that goes into a group
    * often crosses the border with its arrowhead.
    */
  final case class Head(from: Vec, tip: Vec, width: Double)

  /** A place on a line of an arrow: the index of the arrow, the index of the line, and the length from its start. */
  final case class Place(arrow: Int, line: Int, at: Double) derives CanEqual

  /** One crossing of two arrows. `angle` is the angle between the two lines, from 0 to 90 degrees. */
  final case class Crossing(upper: Place, lower: Place, angle: Double) derives CanEqual

  /** A part of a line to leave out. An end is a path parameter: the index of a segment, plus the parameter `t` of the
    * place in that segment. Thus 2.5 is the middle of the third segment.
    */
  final case class Cut(from: Double, to: Double) derives CanEqual

  /** The cuts of each line of each arrow, in the order of the input. */
  def gaps(arrows: Vector[DrawnArrow], rules: GapRules = GapRules()): Vector[Vector[Vector[Cut]]] =
    gapsWithBorders(arrows, Vector.empty, rules).arrows

  /** A part of a border to leave out, as two lengths from the start of the border. */
  final case class Stretch(from: Double, to: Double) derives CanEqual

  /** The cuts of each line of each arrow, and the parts of each border to leave out, in the order of the input. */
  final case class Gaps(arrows: Vector[Vector[Vector[Cut]]], borders: Vector[BorderGaps]) derives CanEqual

  /** The length of a border, and its parts to leave out. */
  final case class BorderGaps(length: Double, hidden: Vector[Stretch]) derives CanEqual

  /** The cuts of the arrows ([[gaps]]), and the cuts of `borders`. Each border is a closed line, and each arrow is above
    * it.
    */
  def gapsWithBorders(arrows: Vector[DrawnArrow], borders: Vector[Vector[Cubic]], rules: GapRules = GapRules()): Gaps =
    val measured = arrows.map(_.lines.map(MeasuredLine(_)))
    val edges    = borders.map(MeasuredLine(_))
    // The half of the part of the lower line to leave out for an upper arrow of the width `width`.
    def half(clear: Double, angle: Double, width: Double): Double =
      (clear + ((width - 1) / 2).max(0)) / math.sin(math.toRadians(angle))
    // The gap of an arrow stays away from its two ends.
    def onArrow(c: Crossing): Option[(Double, Double)] =
      val at    = c.lower.at
      val width = arrows(c.upper.arrow).width
      val room  = at.min(measured(c.lower.arrow)(c.lower.line).length - at) - rules.endSpace
      Option.when(half(rules.clearSpace min rules.leastSpace, c.angle, width) <= room):
        val h = half(rules.clearSpace, c.angle, width) min room
        (at - h, at + h)
    // A border is a line with an index after the arrows, so it is the line `a` of each meeting with an arrow.
    val (ofBorders, ofArrows) =
      ChordGrid
        .meetings(measured ++ edges.map(Vector(_)), arrows.size)
        .partition(_.a.arrow >= arrows.size)
    val wanted = crossingsOf(arrows, measured, ofArrows, rules)
      .filter(c => c.angle >= rules.minAngle && arrows(c.lower.arrow).canCut)
      .groupMap(c => (c.lower.arrow, c.lower.line))(onArrow)
    val cuts = measured.zipWithIndex.map: (lines, i) =>
      lines.zipWithIndex.map: (line, j) =>
        joined(wanted.getOrElse((i, j), Vector.empty).flatten, rules).map((a, b) => Cut(line.paramAt(a), line.paramAt(b)))
    val heads = arrows.flatMap(_.heads)
    val ofHeads =
      ChordGrid.meetings((heads.map(h => MeasuredLine(Vector(line(h.from, h.tip)))) ++ edges).map(Vector(_)), heads.size)
        .filter(_.a.arrow >= heads.size)
    def hiddenOf(meetings: Vector[ChordGrid.Meeting], widths: Vector[Double]) =
      meetings.filter(_.angle >= rules.minAngle).map: m =>
        val h = half(rules.clearSpace, m.angle, widths(m.b.arrow))
        (m.a.arrow - widths.size) -> (m.a.at - h, m.a.at + h)
    val hidden = (hiddenOf(ofBorders, arrows.map(_.width)) ++ hiddenOf(ofHeads, heads.map(_.width))).groupMap(_._1)(_._2)
    val stretches = edges.zipWithIndex.map: (line, i) =>
      BorderGaps(line.length, joined(hidden.getOrElse(i, Vector.empty).flatMap(onClosed(_, line.length)), rules).map(Stretch(_, _)))
    Gaps(cuts, stretches)

  private def line(a: Vec, b: Vec): Cubic = Cubic(a, a + (b - a) * (1.0 / 3), a + (b - a) * (2.0 / 3), b)

  /** The part `p` of a closed line of the length `length`, inside the line. A part that goes over the start of the line
    * gives two parts. A part longer than the line gives the full line.
    */
  private def onClosed(p: (Double, Double), length: Double): Vector[(Double, Double)] =
    val (a, b) = p
    if b - a >= length then Vector((0.0, length))
    else if a < 0 then Vector((0.0, b), (a + length, length))
    else if b > length then Vector((0.0, b - length), (a, length))
    else Vector(p)

  /** The parts of a line to leave out, as lengths from its start, in order. Two parts that are too near to each other
    * become one.
    */
  private def joined(parts: Vector[(Double, Double)], rules: GapRules): Vector[(Double, Double)] =
    parts.sorted
      .foldLeft(Vector.empty[(Double, Double)]): (done, next) =>
        done.lastOption match
          case Some((a, b)) if next._1 - b < rules.joinBelow => done.init :+ (a, b max next._2)
          case _                                             => done :+ next

  /** The pieces of `path` that stay when the drawing leaves out `cuts`, in order. No cut gives the full path. */
  def keep(path: Vector[Cubic], cuts: Vector[Cut]): Vector[Vector[Cubic]] =
    val starts = 0.0 +: cuts.map(_.to)
    val ends   = cuts.map(_.from) :+ path.size.toDouble
    starts.zip(ends).map((a, b) => part(path, a, b)).filter(_.nonEmpty)

  /** The part of `path` between two path parameters (see [[Cut]]). It lies exactly on `path`. */
  def part(path: Vector[Cubic], from: Double, to: Double): Vector[Cubic] =
    path.indices.toVector.flatMap: i =>
      val a = (from - i).max(0.0)
      val b = (to - i).min(1.0)
      if a >= b then None
      else if a == 0.0 && b == 1.0 then Some(path(i))
      else Some(path(i).between(a, b))

  /** The dashes (`stroke-dasharray`) that draw a line with `pattern`, and that leave out `hidden`.
    *
    * @param length  the length of the line
    * @param pattern the dashes of the line now: the length of a dash, the length of a space, and so on. Empty for a
    *                solid line.
    * @param hidden  the parts to leave out, in order
    * @return an even number of lengths: a dash, a space, and so on. The first dash can have the length 0. Together they
    *         are longer than the line, so they do not repeat on it.
    */
  def dashes(length: Double, pattern: Vector[Double], hidden: Vector[Stretch]): Vector[Double] =
    // An odd number of lengths repeats one time, as in SVG.
    val lengths = (if pattern.size % 2 == 1 then pattern ++ pattern else pattern).map(_.max(0))
    val period  = lengths.sum
    val drawn =
      if period < MinDashPeriod then Vector((0.0, length))
      else
        val starts = lengths.scanLeft(0.0)(_ + _)
        for
          k <- (0 to (length / period).toInt).toVector
          i <- starts.indices.init by 2
          from = k * period + starts(i)
          if from < length
        yield (from, (k * period + starts(i + 1)) min length)
    val kept = hidden.foldLeft(drawn): (parts, h) =>
      parts.flatMap((a, b) => Vector((a, b min h.from), (a max h.to, b)).filter((x, y) => y > x))
    // Two parts that touch are one part: the last number of a dash can be the first number of the next one.
    val (end, row) = kept.foldLeft((0.0, Vector.empty[Double])):
      case ((at, Vector()), (a, b))                => (b, if a <= at then Vector(b) else Vector(0.0, a, b - a))
      case ((at, done), (a, b)) if a - at <= 1e-9 => (b, done.init :+ (done.last + b - a))
      case ((at, done), (a, b))                    => (b, done :+ (a - at) :+ (b - a))
    if row.isEmpty then Vector(0.0, length + 1) else row :+ (length - end + 1)

  /** The shortest repeat of a dash pattern, in points. A shorter pattern is a solid line for the eye. */
  private val MinDashPeriod = 0.1

  /** Each crossing of two arrows, in a fixed order. An arrow does not cross itself here. A place where two arrows that
    * share a node come together is not a crossing ([[GapRules.nodeSpace]]).
    */
  def crossings(arrows: Vector[DrawnArrow], rules: GapRules = GapRules()): Vector[Crossing] =
    val measured = arrows.map(_.lines.map(MeasuredLine(_)))
    crossingsOf(arrows, measured, ChordGrid.meetings(measured, arrows.size), rules)

  /** The crossings of the first `own` arrows: between them, and with each other arrow. `measured` has the lines of each
    * arrow, so a caller that asks many times measures each line one time.
    */
  private[layout] def crossingsOfFirst(
      own:      Int,
      arrows:   Vector[DrawnArrow],
      measured: Vector[Vector[MeasuredLine]]
  ): Vector[Crossing] =
    crossingsOf(arrows, measured, ChordGrid.meetings(measured, own), GapRules())

  private def crossingsOf(
      arrows:   Vector[DrawnArrow],
      measured: Vector[Vector[MeasuredLine]],
      meetings: Vector[ChordGrid.Meeting],
      rules:    GapRules
  ): Vector[Crossing] =
    // The length of an arrow: its longest line. Each color of a color list has about the same length.
    val lengths = measured.map(_.iterator.map(_.length).maxOption.getOrElse(0.0))
    def lineOf(p: Place) = measured(p.arrow)(p.line)
    // True when `p` is near the end of its arrow at a node of the arrow `other`.
    def nearNodeOf(p: Place, other: DrawnArrow) =
      val arrow                 = arrows(p.arrow)
      def isCommon(node: NodeId) = node == other.source || node == other.target
      (p.at < rules.nodeSpace && isCommon(arrow.source)) || (p.at > lineOf(p).length - rules.nodeSpace && isCommon(arrow.target))
    meetings
      .filter: m =>
        val (a, b) = (arrows(m.a.arrow), arrows(m.b.arrow))
        !shareNode(a, b) ||
        (!nearNodeOf(m.a, b) && !nearNodeOf(m.b, a) && goesThrough(lineOf(m.a), m.a.at, lineOf(m.b), m.b.at, m.angle))
      .map: m =>
        if isAbove(arrows, lengths, m.a.arrow, m.b.arrow, rules) then Crossing(m.a, m.b, m.angle)
        else Crossing(m.b, m.a, m.angle)

  private def shareNode(a: DrawnArrow, b: DrawnArrow): Boolean =
    a.source == b.source || a.source == b.target || a.target == b.source || a.target == b.target

  /** True when `a` leaves `b` on the two sides of their common place. Two arrows of one node can have a common part,
    * and then one of them turns away (`splines=ortho`). They meet at the turn, but they do not cross there.
    */
  private def goesThrough(a: MeasuredLine, atA: Double, b: MeasuredLine, atB: Double, angle: Double): Boolean =
    val step = 3.0
    // The smallest distance leaves out two arrows that lie on each other: rounded numbers then make them "cross".
    val apart = (step * math.sin(math.toRadians(angle)) / 2).max(0.01)
    Seq(atA - step, atA + step).forall: at =>
      at < 0 || at > a.length || b.distanceTo(a.pointAt(at), atB - 2 * step, atB + 2 * step) >= apart

  /** True when the arrow `i` is above the arrow `j`. For two different arrows, `isAbove(i, j)` is never
    * `isAbove(j, i)`.
    */
  private def isAbove(arrows: Vector[DrawnArrow], lengths: Vector[Double], i: Int, j: Int, rules: GapRules): Boolean =
    if arrows(i).canCut != arrows(j).canCut then !arrows(i).canCut
    else if lengths(i) > lengths(j) * rules.clearlyLonger then true
    else if lengths(j) > lengths(i) * rules.clearlyLonger then false
    else i > j

end ArrowCrossings

/** A line of an arrow as a row of short straight chords, with the length of the line at each point.
  *
  * A chord never goes over the end of a segment, and the curve is at most [[MeasuredLine.Tolerance]] away from the
  * chord at the same parameter. Thus a linear step on a chord gives the length and the parameter of a place.
  */
private[layout] final class MeasuredLine private (
    val path: Vector[Cubic],
    val x:    Array[Double],
    val y:    Array[Double],
    lengths:  Array[Double],
    params:   Array[Double]
):
  /** The number of points. There is one chord less. An empty path has no point. */
  def size: Int = x.length

  /** The length of the line. */
  val length: Double = if lengths.isEmpty then 0.0 else lengths(lengths.length - 1)

  /** The length from the start to the place at the fraction `t` of the chord `k`. */
  def lengthAt(k: Int, t: Double): Double = lengths(k) + (lengths(k + 1) - lengths(k)) * t

  /** The path parameter at the length `at` from the start (see `ArrowCrossings.Cut`). */
  def paramAt(at: Double): Double =
    if size < 2 || at <= 0 then 0.0
    else if at >= length then path.size.toDouble
    else
      val lo   = chordAt(at)
      val hi   = lo + 1
      val step = lengths(hi) - lengths(lo)
      params(lo) + (params(hi) - params(lo)) * (if step > 0 then (at - lengths(lo)) / step else 0.0)

  /** The index of the last point with a length of at most `at`, for a line with two points or more. It is never the last
    * point of the line.
    */
  private def chordAt(at: Double): Int =
    var lo = 0
    var hi = size - 1
    while hi - lo > 1 do
      val mid = (lo + hi) >>> 1
      if lengths(mid) <= at then lo = mid else hi = mid
    lo

  /** The place at the length `at` from the start, on a chord. */
  def pointAt(at: Double): Vec =
    if size < 2 then Vec(0, 0)
    else
      val k    = chordAt(at)
      val step = lengths(k + 1) - lengths(k)
      val t    = if step > 0 then ((at - lengths(k)) / step).max(0).min(1) else 0.0
      Vec(x(k) + (x(k + 1) - x(k)) * t, y(k) + (y(k + 1) - y(k)) * t)

  /** The distance from `p` to the part of the line between the lengths `from` and `to`. */
  def distanceTo(p: Vec, from: Double, to: Double): Double =
    if size < 2 then Double.PositiveInfinity
    else
      var best = Double.PositiveInfinity
      var k    = chordAt(from)
      while k < size - 1 && lengths(k) <= to do
        val (a, b) = (Vec(x(k), y(k)), Vec(x(k + 1), y(k + 1)))
        val d      = b - a
        val l      = d.dot(d)
        val t      = if l > 0 then ((p - a).dot(d) / l).max(0).min(1) else 0.0
        best = best min (p - (a + d * t)).length
        k += 1
      best

  /** The direction of the line at the fraction `t` of the chord `k`: the tangent of the curve, or the direction of the
    * chord where the curve has no tangent.
    */
  def directionAt(k: Int, t: Double): Vec =
    val u     = params(k) + (params(k + 1) - params(k)) * t
    val i     = u.toInt.min(params(k).toInt).min(path.size - 1)
    val chord = Vec(x(k + 1) - x(k), y(k + 1) - y(k))
    val d     = path(i).derivative(u - i)
    if d.length > 1e-9 then d else chord

private[layout] object MeasuredLine:

  /** The largest distance from the curve to its chords, in points. */
  private val Tolerance = 0.05

  /** The longest chord, in points. A chord is not longer than a cell of the grid, so it is in few cells. */
  val MaxChord = 30.0

  /** The largest number of chords of one segment: a limit for a path with very large numbers. */
  private val MaxSteps = 4096

  def apply(path: Vector[Cubic]): MeasuredLine =
    val steps = path.map(stepsOf)
    val count = if path.isEmpty then 0 else steps.sum + 1
    val x, y, lengths, params = new Array[Double](count)
    if count > 0 then
      x(0) = path(0).p0.x
      y(0) = path(0).p0.y
    var n = 0
    var i = 0
    while i < path.size do
      val s = path(i)
      val k = steps(i)
      var j = 1
      while j <= k do
        val t = j.toDouble / k
        val p = if j == k then s.p1 else s.at(t)
        n += 1
        x(n) = p.x
        y(n) = p.y
        lengths(n) = lengths(n - 1) + math.hypot(p.x - x(n - 1), p.y - y(n - 1))
        params(n) = if j == k then i + 1.0 else i + t
        j += 1
      i += 1
    new MeasuredLine(path, x, y, lengths, params)

  /** The number of chords for the segment `s`. The second derivative of a cubic is at most `6 m`, where `m` is the
    * largest second difference of its points. A chord over a step of `h` is then at most `h² 6 m / 8` away.
    */
  private def stepsOf(s: Cubic): Int =
    def second(a: Vec, b: Vec, c: Vec) = (a - b * 2 + c).length
    val m      = second(s.p0, s.c1, s.c2) max second(s.c1, s.c2, s.p1)
    val length = (s.c1 - s.p0).length + (s.c2 - s.c1).length + (s.p1 - s.c2).length
    math.ceil(math.sqrt(0.75 * m / Tolerance) max (length / MaxChord)).toInt.max(1).min(MaxSteps)

/** The places where two lines meet, from a grid of their chords. The grid keeps the number of tests small: a test
  * happens only for two chords in the same cell.
  */
private[layout] object ChordGrid:
  import ArrowCrossings.Place

  /** A place where the lines of `a` and `b` cross, and the angle between them, from 0 to 90 degrees. The arrow of `a`
    * comes after the arrow of `b` in the input.
    */
  final case class Meeting(a: Place, b: Place, angle: Double)

  /** The largest number of cells. A very large drawing gets larger cells. */
  private val MaxCells = 1000000.0

  /** Each place where one of the first `own` arrows of `measured` crosses another arrow, in a fixed order. `measured` has
    * the lines of each arrow.
    *
    * The chords go into the grid one by one. Each new chord meets only the chords that are already there, so the
    * arrow of the new chord comes later in the input. Only the chords of the first `own` arrows stay in the grid, and the
    * grid has the size of these arrows. Two chords can be in more than one common cell. The test happens only in the
    * first common cell, so one crossing gives one meeting.
    */
  def meetings(measured: Vector[Vector[MeasuredLine]], own: Int): Vector[Meeting] =
    val found = for (ls, i) <- measured.zipWithIndex; (l, j) <- ls.zipWithIndex if l.size > 1 yield (i, j, l)
    // The lines of the first `own` arrows come first.
    val (arrowOf, numberOf, lines) = (found.map(_._1).toArray, found.map(_._2).toArray, found.map(_._3).toArray)
    val ownLines                   = arrowOf.count(_ < own)
    if ownLines == 0 then Vector.empty
    else
      // The chord `c` goes from the point `from(c)` of the line `lineOf(c)` to the next point.
      val total  = lines.iterator.map(_.size - 1).sum
      val lineOf = new Array[Int](total)
      val from   = new Array[Int](total)

      var x0, y0 = Double.PositiveInfinity
      var x1, y1 = Double.NegativeInfinity
      var c      = 0
      var k      = 0
      while k < lines.length do
        val l = lines(k)
        var p = 0
        while p < l.size do
          if k < ownLines then
            x0 = x0 min l.x(p)
            x1 = x1 max l.x(p)
            y0 = y0 min l.y(p)
            y1 = y1 max l.y(p)
          if p < l.size - 1 then
            lineOf(c) = k
            from(c) = p
            c += 1
          p += 1
        k += 1

      val (w, h)              = (x1 - x0, y1 - y0)
      val cell                = MeasuredLine.MaxChord max math.sqrt(w * h / MaxCells) max ((w + h) / MaxCells)
      val cols                = (w / cell).toInt + 1
      val rows                = (h / cell).toInt + 1
      // A place outside the grid has an index outside it: the conversion to Int alone gives 0 for -0.5.
      def col(x: Double): Int = math.floor((x - x0) / cell).toInt
      def row(y: Double): Int = math.floor((y - y0) / cell).toInt

      // The chords of a cell are a linked list: `head` has the last entry of each cell. An entry has its chord in
      // `chordOf`, and the entry before it in `before`. The value -1 is the end of a list.
      val head     = Array.fill(cols * rows)(-1)
      var chordOf  = new Array[Int](total * 2)
      var before   = new Array[Int](total * 2)
      var entries  = 0
      val firstCol = new Array[Int](total)
      val firstRow = new Array[Int](total)

      val met = Vector.newBuilder[Meeting]
      c = 0
      while c < total do
        val k                = lineOf(c)
        val (i, l)           = (arrowOf(k), lines(k))
        val stays            = k < ownLines
        val p                = from(c)
        val (ax, ay, bx, by) = (l.x(p), l.y(p), l.x(p + 1), l.y(p + 1))
        val (c0, c1)         = (col(ax min bx) max 0, col(ax max bx) min (cols - 1))
        val (r0, r1)         = (row(ay min by) max 0, row(ay max by) min (rows - 1))
        firstCol(c) = c0
        firstRow(c) = r0
        var r = r0
        while r <= r1 do
          var q = c0
          while q <= c1 do
            val at = r * cols + q
            var e  = head(at)
            while e >= 0 do
              val o               = chordOf(e)
              val j               = arrowOf(lineOf(o))
              val firstCommonCell = (c0 max firstCol(o)) == q && (r0 max firstRow(o)) == r
              if firstCommonCell && i != j then
                val m                = lines(lineOf(o))
                val n                = from(o)
                val (cx, cy, dx, dy) = (m.x(n), m.y(n), m.x(n + 1), m.y(n + 1))
                // The side of each end relative to the other chord. A point on the chord counts as the left side, so a
                // crossing at the common point of two chords of one line counts for one of the two chords only.
                val a = side(cx, cy, dx, dy, ax, ay)
                val b = side(cx, cy, dx, dy, bx, by)
                if (a >= 0) != (b >= 0) then
                  val s = side(ax, ay, bx, by, cx, cy)
                  val t = side(ax, ay, bx, by, dx, dy)
                  if (s >= 0) != (t >= 0) then
                    val u = a / (a - b)
                    val v = s / (s - t)
                    met += Meeting(
                      Place(i, numberOf(k), l.lengthAt(p, u)),
                      Place(j, numberOf(lineOf(o)), m.lengthAt(n, v)),
                      angleBetween(l.directionAt(p, u), m.directionAt(n, v))
                    )
              e = before(e)
            if stays then
              if entries == chordOf.length then
                chordOf = java.util.Arrays.copyOf(chordOf, entries * 2)
                before = java.util.Arrays.copyOf(before, entries * 2)
              chordOf(entries) = c
              before(entries) = head(at)
              head(at) = entries
              entries += 1
            q += 1
          r += 1
        c += 1
      met.result()

  /** Positive when the point `p` is on the left of the line from `a` to `b`, and zero when it is on the line. */
  private def side(ax: Double, ay: Double, bx: Double, by: Double, px: Double, py: Double): Double =
    (bx - ax) * (py - ay) - (by - ay) * (px - ax)

  /** The angle between two lines with the directions `a` and `b`, from 0 to 90 degrees. */
  private def angleBetween(a: Vec, b: Vec): Double =
    math.toDegrees(math.atan2(math.abs(a.x * b.y - a.y * b.x), math.abs(a.dot(b))))

end ChordGrid
