package org.jpablo.graphexplorer.gxcore.layout

import munit.ScalaCheckSuite
import org.jpablo.graphexplorer.gxcore.layout.ArrowCrossings.{Cut, DrawnArrow, GapRules, Head, Stretch}
import org.jpablo.graphexplorer.gxcore.layout.BendPath.{Cubic, Vec}
import org.jpablo.graphexplorer.viewer.models.NodeId
import org.scalacheck.Prop.{forAll, propBoolean}
import org.scalacheck.{Gen, Prop}

/** The crossings of the drawn arrows, and the gaps of the lower arrows: the laws on generated drawings, and the rules
  * on small drawings.
  */
class ArrowCrossingsSpec extends ScalaCheckSuite:

  override def scalaCheckTestParameters =
    super.scalaCheckTestParameters.withMinSuccessfulTests(150).withWorkers(1)

  private val rules = GapRules()

  // ------------------------------------------------------------ small drawings

  private def line(x0: Double, y0: Double, x1: Double, y1: Double): Cubic =
    val (a, b) = (Vec(x0, y0), Vec(x1, y1))
    Cubic(a, a + (b - a) * (1.0 / 3), a + (b - a) * (2.0 / 3), b)

  private def arrow(name: String, path: Cubic*): DrawnArrow =
    DrawnArrow(NodeId(s"$name-from"), NodeId(s"$name-to"), Vector(path.toVector))

  /** A horizontal arrow with the length `length`, from the origin. */
  private def level(name: String, length: Double): DrawnArrow = arrow(name, line(0, 0, length, 0))

  /** An arrow of length `length` that crosses the horizontal arrow at `x`, with its middle there, at `angle` degrees. */
  private def crossing(name: String, x: Double, length: Double, angle: Double = 90): DrawnArrow =
    val (dx, dy) = (length / 2 * math.cos(math.toRadians(angle)), length / 2 * math.sin(math.toRadians(angle)))
    arrow(name, line(x - dx, -dy, x + dx, dy))

  /** The gaps of the first line of each arrow, as lengths from the start of a straight arrow. */
  private def lengths(arrows: Vector[DrawnArrow], rules: GapRules = rules): Vector[Vector[(Double, Double)]] =
    ArrowCrossings.gaps(arrows, rules).zip(arrows).map: (cuts, a) =>
      val path = a.lines.head
      cuts.head.map(c => (startOf(path, c.from), startOf(path, c.to)))

  private def startOf(path: Vector[Cubic], at: Double): Double = (pointAt(path, at) - path.head.p0).length

  private def assertGaps(obtained: Vector[(Double, Double)], expected: (Double, Double)*): Unit =
    assertEquals(obtained.size, expected.size, s"obtained $obtained")
    obtained.zip(expected).foreach: (o, e) =>
      assertEqualsDouble(o._1, e._1, 0.01, s"obtained $obtained")
      assertEqualsDouble(o._2, e._2, 0.01, s"obtained $obtained")

  test("the lower arrow of two gets a gap of 3 pt on each side of the upper arrow"):
    val gaps = lengths(Vector(crossing("long", 50, 400), level("short", 100)))
    assertGaps(gaps(0))
    assertGaps(gaps(1), (47, 53))

  test("the gap is longer when the angle is smaller, so the clear space stays 3 pt"):
    val gaps = lengths(Vector(crossing("long", 50, 400, 45), level("short", 100)))
    assertGaps(gaps(1), (50 - 3 * math.sqrt(2), 50 + 3 * math.sqrt(2)))

  test("near an end, a wider gap gets smaller, down to the normal one, and then there is no gap"):
    def gapAt(x: Double, clear: Double) =
      lengths(Vector(crossing("long", x, 400), level("short", 100)), rules.copy(clearSpace = clear))(1)
    assertGaps(gapAt(50, 8), (42, 58))
    assertGaps(gapAt(93, 8), (88, 98))
    assertGaps(gapAt(95, 8), (92, 98))
    assertGaps(gapAt(96, 8))
    assertGaps(gapAt(96, 2), (94, 98))

  test("the gap is longer below a thicker arrow"):
    val gaps = lengths(Vector(crossing("long", 50, 400).copy(width = 5), level("short", 100)))
    assertGaps(gaps(1), (45, 55))

  test("no gap below the smallest angle, and a gap above it"):
    def gaps(angle: Double) = lengths(Vector(crossing("long", 50, 400, angle), level("short", 100)))(1)
    assertGaps(gaps(19))
    assertEquals(gaps(21).size, 1)
    assertEquals(gaps(159).size, 1)
    assertGaps(gaps(161))

  /** The arrow `b` with one node of the arrow `a`, for each pair of ends. */
  private def sharing(a: DrawnArrow, b: DrawnArrow): Vector[DrawnArrow] =
    Vector(b.copy(source = a.source), b.copy(source = a.target), b.copy(target = a.source), b.copy(target = a.target))

  test("two arrows that share a node get the gap of two other arrows, for each pair of ends"):
    val (a, b) = (crossing("long", 50, 400), level("short", 100))
    sharing(a, b).foreach(other => assertEquals(lengths(Vector(a, other)), lengths(Vector(a, b))))

  test("two arrows that share a node get no gap less than 10 pt from that node"):
    def gaps(x: Double) = sharing(level("short", 100), crossing("long", x, 400)).map(a => lengths(Vector(a, level("short", 100)))(1).size)
    // The common node is at the start, at the end, at the start, and at the end of the short arrow.
    assertEquals(gaps(9.9), Vector(0, 1, 0, 1))
    assertEquals(gaps(10.1), Vector(1, 1, 1, 1))
    assertEquals(gaps(89.9), Vector(1, 1, 1, 1))
    assertEquals(gaps(90.1), Vector(1, 0, 1, 0))

  test("an arrow that leaves the common part of two arrows of one node does not cross the other arrow"):
    val trunk  = arrow("trunk", line(0, 0, 100, 0))
    val leaves = arrow("leaves", line(0, 0, 50, 0), line(50, 0, 50, 80)).copy(source = trunk.source)
    assertEquals(ArrowCrossings.crossings(Vector(trunk, leaves)), Vector.empty)

  test("two gaps with less than 4 pt between them become one, and two gaps with more stay two"):
    def gaps(distance: Double) =
      lengths(Vector(crossing("p", 50, 400), crossing("q", 50 + distance, 400), level("short", 100)))(2)
    assertGaps(gaps(9.9), (47, 62.9))
    assertGaps(gaps(10.1), (47, 53), (57.1, 63.1))

  test("no gap less than 2 pt from an end of the arrow"):
    def gaps(x: Double) = lengths(Vector(crossing("long", x, 400), level("short", 100)))(1)
    assertGaps(gaps(4.9))
    assertGaps(gaps(5.1), (2.1, 8.1))
    assertGaps(gaps(94.9), (91.9, 97.9))
    assertGaps(gaps(95.1))

  // ------------------------------------------------------------ the upper arrow

  test("the clearly longer arrow is above, in each order of the input"):
    val (long, short) = (crossing("long", 50, 126), level("short", 100))
    assertEquals(lengths(Vector(long, short)).map(_.size), Vector(0, 1))
    assertEquals(lengths(Vector(short, long)).map(_.size), Vector(1, 0))

  test("of two arrows with about the same length, the later arrow is above"):
    val (a, b) = (crossing("a", 50, 124), level("b", 100))
    assertEquals(lengths(Vector(a, b)).map(_.size), Vector(1, 0))
    assertEquals(lengths(Vector(b, a)).map(_.size), Vector(1, 0))

  test("an arrow that the drawing cannot cut is above, and two such arrows get no gap"):
    val (long, short) = (crossing("long", 50, 400), level("short", 100).copy(canCut = false))
    assertEquals(lengths(Vector(long, short)).map(_.size), Vector(1, 0))
    assertEquals(lengths(Vector(long.copy(canCut = false), short)).map(_.size), Vector(0, 0))

  test("each crossing has its own answer: an arrow can be above one arrow and below an other"):
    val gaps = lengths(Vector(crossing("longest", 30, 400), level("middle", 100), crossing("shortest", 70, 40)))
    assertEquals(gaps.map(_.size), Vector(0, 1, 1))

  // ------------------------------------------------------------ the lines of an arrow

  test("each line of a color list gets its own gap"):
    val long  = crossing("long", 50, 400)
    val lines = Vector(Vector(line(0, -1, 100, -1)), Vector(line(0, 1, 100, 1)))
    val gaps  = ArrowCrossings.gaps(Vector(long, level("short", 100).copy(lines = lines)))
    assertEquals(gaps(1).map(_.size), Vector(1, 1))

  test("the lines of one color list give one gap in the arrow below them"):
    val lines = Vector(Vector(line(49, -200, 49, 200)), Vector(line(51, -200, 51, 200)))
    val gaps  = lengths(Vector(crossing("long", 50, 400).copy(lines = lines), level("short", 100)))
    assertGaps(gaps(1), (46, 54))

  test("an arrow with no line and an arrow with an empty line have no crossing"):
    val empty = Vector(level("a", 100).copy(lines = Vector.empty), level("b", 100).copy(lines = Vector(Vector.empty)), crossing("c", 50, 90))
    assertEquals(ArrowCrossings.gaps(empty), Vector(Vector.empty, Vector(Vector.empty), Vector(Vector.empty)))
    assertEquals(ArrowCrossings.gaps(Vector.empty), Vector.empty)

  // ------------------------------------------------------------ the crossings

  test("a crossing at the common point of two segments counts one time"):
    val bent = arrow("bent", line(50, -40, 50, 0), line(50, 0, 50, 40))
    assertEquals(ArrowCrossings.crossings(Vector(bent, level("level", 100))).size, 1)

  test("an arrow that touches an other arrow and turns back does not cross it"):
    val touch = arrow("touch", line(20, -40, 50, 0), line(50, 0, 80, -40))
    assert(ArrowCrossings.crossings(Vector(touch, level("level", 100))).size % 2 == 0)

  test("a crossing in the middle of a real curve is at the right place, with the right angle"):
    // The curve is symmetric, and its middle is at (50, 75) with a horizontal direction.
    val arc   = arrow("arc", Cubic(Vec(0, 0), Vec(0, 100), Vec(100, 100), Vec(100, 0)))
    val found = ArrowCrossings.crossings(Vector(arc, arrow("down", line(50, 0, 50, 300))))
    assertEquals(found.size, 1)
    assertEqualsDouble(found.head.angle, 90, 0.01)
    assertEqualsDouble(found.head.upper.at, 75, 0.05)

  // ------------------------------------------------------------ the borders of the groups

  /** The border of a box, from its corner (`x0`, `y0`): first along the side `y0`. */
  private def border(x0: Double, y0: Double, x1: Double, y1: Double): Vector[Cubic] =
    Vector(line(x0, y0, x1, y0), line(x1, y0, x1, y1), line(x1, y1, x0, y1), line(x0, y1, x0, y0))

  private def assertStretches(obtained: Vector[Stretch], expected: (Double, Double)*): Unit =
    assertGaps(obtained.map(s => (s.from, s.to)), expected*)

  test("a border gets a gap where an arrow goes through it, and the arrow gets none"):
    val gaps = ArrowCrossings.gapsWithBorders(Vector(crossing("in", 50, 60)), Vector(border(0, 0, 100, 80)))
    assertEquals(gaps.arrows, Vector(Vector(Vector.empty)))
    assertEqualsDouble(gaps.borders.head.length, 360, 0.01)
    assertStretches(gaps.borders.head.hidden, (47, 53))

  test("a gap at the first corner of a border has a part at the start and a part at the end"):
    val gaps = ArrowCrossings.gapsWithBorders(Vector(crossing("in", 1, 60)), Vector(border(0, 0, 100, 80)))
    assertStretches(gaps.borders.head.hidden, (0, 4), (358, 360))

  test("a border gets a gap at an arrowhead, with the width of the arrowhead, and an arrow gets none there"):
    val in    = arrow("in", line(50, -60, 50, -5)).copy(heads = Vector(Head(Vec(50, -5), Vec(50, 5), width = 7)))
    val other = arrow("other", line(0, -2, 100, -2))
    val gaps  = ArrowCrossings.gapsWithBorders(Vector(in, other), Vector(border(0, 0, 100, 80)))
    assertStretches(gaps.borders.head.hidden, (44, 56))
    assertEquals(gaps.arrows.flatten.flatten, Vector.empty)

  test("an arrow along a border gives no gap"):
    val along = arrow("along", line(10, 1, 90, -1))
    assertEquals(ArrowCrossings.gapsWithBorders(Vector(along), Vector(border(0, 0, 100, 80))).borders.head.hidden, Vector.empty)

  test("two borders do not cut each other"):
    val two = Vector(border(0, 0, 100, 80), border(50, 40, 150, 120))
    assertEquals(ArrowCrossings.gapsWithBorders(Vector.empty, two).borders.map(_.hidden), Vector(Vector.empty, Vector.empty))

  // ------------------------------------------------------------ the dashes

  /** The drawn parts of a line of the length `length` with the dashes `row`. */
  private def drawnParts(length: Double, row: Vector[Double]): Vector[(Double, Double)] =
    row.scanLeft(0.0)(_ + _).sliding(2).map(p => (p(0), p(1))).grouped(2).map(_.head).toVector
      .map((a, b) => (a, b min length)).filter((a, b) => b - a > 1e-9)

  test("the dashes of a solid line leave out the hidden parts"):
    assertEquals(ArrowCrossings.dashes(100, Vector.empty, Vector(Stretch(40, 46))), Vector(40.0, 6.0, 54.0, 1.0))
    assertEquals(ArrowCrossings.dashes(100, Vector.empty, Vector(Stretch(0, 6))), Vector(0.0, 6.0, 94.0, 1.0))
    assertEquals(ArrowCrossings.dashes(100, Vector.empty, Vector(Stretch(0, 100))), Vector(0.0, 101.0))

  test("the dashes of a dashed line keep their places outside the hidden parts"):
    assertEquals(drawnParts(20, ArrowCrossings.dashes(20, Vector(5, 2), Vector(Stretch(8, 10)))), Vector((0.0, 5.0), (7.0, 8.0), (10.0, 12.0), (14.0, 19.0)))
    // One number is the length of a dash and of a space.
    assertEquals(drawnParts(10, ArrowCrossings.dashes(10, Vector(3), Vector.empty)), Vector((0.0, 3.0), (6.0, 9.0)))

  property("the dashes draw a place when the pattern draws it and no part hides it"):
    val patterns = Gen.oneOf(Gen.const(Vector.empty), Gen.choose(1, 4).flatMap(Gen.listOfN(_, Gen.choose(0.5, 9.0))).map(_.toVector))
    val stretch  = Gen.zip(Gen.choose(0.0, 100.0), Gen.choose(0.0, 100.0)).map((a, b) => Stretch(a min b, a max b))
    forAll(patterns, Gen.choose(0, 4).flatMap(Gen.listOfN(_, stretch)), Gen.choose(0.0, 100.0)): (pattern, hidden, at) =>
      val row     = ArrowCrossings.dashes(100, pattern, hidden.toVector.sortBy(_.from))
      val twice   = pattern ++ pattern
      val phase   = if pattern.isEmpty then 0.0 else at % twice.sum
      val index   = twice.scanLeft(0.0)(_ + _).tail.indexWhere(phase < _)
      val inDash  = pattern.isEmpty || index % 2 == 0
      val visible = inDash && !hidden.exists(h => h.from <= at && at <= h.to)
      (row.size % 2 == 0) :| "pairs of a dash and a space" && (row.sum > 100) :| "no second turn" &&
      (drawnParts(100, row).exists((a, b) => a <= at && at <= b) == visible) :| s"$row at $at"

  // ------------------------------------------------------------ the laws

  /** Drawings in a small area, so the arrows have many crossings. The arrows have few nodes, so some share a node. */
  private lazy val drawings: Gen[Vector[DrawnArrow]] = drawingsOf(14)

  private def drawingsOf(most: Int): Gen[Vector[DrawnArrow]] =
    val coordinate = Gen.choose(0.0, 300.0)
    val point      = Gen.zip(coordinate, coordinate).map(Vec(_, _))
    val node       = Gen.choose(1, 12).map(n => NodeId(s"n$n"))
    def path(from: Vec, count: Int): Gen[Vector[Cubic]] =
      Gen.listOfN(count, Gen.zip(point, point, point)).map: triples =>
        triples.toVector.scanLeft(from)((_, t) => t._3).zip(triples).map { case (p0, (c1, c2, p1)) => Cubic(p0, c1, c2, p1) }
    val line = for p <- point; n <- Gen.choose(1, 4); s <- path(p, n) yield s
    val arrow = for
      source <- node
      target <- node
      count  <- Gen.frequency(8 -> 1, 1 -> 2, 1 -> 0)
      lines  <- Gen.listOfN(count, line)
      width  <- Gen.choose(0.5, 6.0)
      canCut <- Gen.frequency(9 -> true, 1 -> false)
    yield DrawnArrow(source, target, lines.toVector, width, canCut)
    Gen.choose(0, most).flatMap(Gen.listOfN(_, arrow)).map(_.toVector)

  private def pointAt(path: Vector[Cubic], at: Double): Vec =
    val i = at.toInt.min(path.size - 1)
    path(i).at(at - i)

  private def lengthOf(path: Vector[Cubic]): Double =
    path.map(s => (0 to 64).map(k => s.at(k / 64.0)).sliding(2).map(p => (p(1) - p(0)).length).sum).sum

  /** Each line of each arrow of `arrows`, with its cuts. */
  private def linesOf(arrows: Vector[DrawnArrow]): Vector[(DrawnArrow, Vector[Cubic], Vector[Cut])] =
    arrows.zip(ArrowCrossings.gaps(arrows)).flatMap((a, cuts) => a.lines.zip(cuts).map((l, c) => (a, l, c)))

  property("the cuts of a line are in order, they do not touch, and each one is inside the line"):
    forAll(drawings): arrows =>
      Prop.all(linesOf(arrows).map: (_, path, cuts) =>
        val ends = 0.0 +: cuts.flatMap(c => Vector(c.from, c.to)) :+ path.size.toDouble
        (cuts.isEmpty || ends.zip(ends.tail).forall(_ < _)) :| s"$cuts of a path with ${path.size} segments"
      *)

  property("a larger clear space keeps each gap of the normal one, also near an end of a short arrow"):
    forAll(drawings, Gen.choose(rules.leastSpace, 12.0)): (arrows, space) =>
      val wide = ArrowCrossings.gaps(arrows, rules.copy(clearSpace = space)).flatten
      Prop.all(ArrowCrossings.gaps(arrows).flatten.zip(wide).map: (normal, wider) =>
        normal.forall(c => wider.exists(w => w.from <= c.from + 1e-9 && w.to >= c.to - 1e-9)) :| s"$normal is not inside $wider"
      *)

  property("the kept pieces and the cuts together are the full line"):
    forAll(drawings): arrows =>
      Prop.all(linesOf(arrows).map: (_, path, cuts) =>
        val pieces = ArrowCrossings.keep(path, cuts)
        val all = if cuts.isEmpty then pieces.flatten
        else pieces.head ++ cuts.zip(pieces.tail).flatMap((c, piece) => ArrowCrossings.part(path, c.from, c.to) ++ piece)
        val closed = all.zip(all.drop(1)).forall((a, b) => (a.p1 - b.p0).length < 1e-6)
        val ends   = all.isEmpty == path.isEmpty && (all.isEmpty || (all.head.p0 == path.head.p0 && (all.last.p1 - path.last.p1).length < 1e-6))
        val length = math.abs(lengthOf(all) - lengthOf(path)) < 0.5
        (pieces.size == cuts.size + 1 || path.isEmpty) :| "one piece more than the cuts" &&
        closed :| "each part starts at the end of the part before it" && ends :| "the same ends" && length :| "the same length"
      *)

  property("a line with no cut is the same value"):
    forAll(drawings): arrows =>
      Prop.all(linesOf(arrows).collect { case (_, path, cuts) if cuts.isEmpty && path.nonEmpty =>
        (ArrowCrossings.keep(path, cuts) == Vector(path)) :| "the full path"
      }*)

  property("only one arrow of a pair has a gap at a crossing, and it is the lower arrow"):
    forAll(drawings): arrows =>
      val pairs = ArrowCrossings.crossings(arrows).groupBy(c => Set(c.upper.arrow, c.lower.arrow)).values
      Prop.all(pairs.toVector.map: crossings =>
        val (upper, lower) = (crossings.head.upper.arrow, crossings.head.lower.arrow)
        // With only these two arrows in the drawing, each gap comes from a crossing of these two.
        val alone = ArrowCrossings.gaps(Vector(arrows(upper min lower), arrows(upper max lower)))
        (upper != lower) :| "two arrows" &&
        crossings.forall(_.upper.arrow == upper) :| "one answer for the two arrows" &&
        alone(if upper < lower then 0 else 1).forall(_.isEmpty) :| "no gap in the upper arrow"
      *)

  property("each gap is at a crossing with an arrow above it"):
    forAll(drawings): arrows =>
      val byLower = ArrowCrossings.crossings(arrows).filter(_.angle >= rules.minAngle).groupBy(c => (c.lower.arrow, c.lower.line))
      val cuts    = ArrowCrossings.gaps(arrows)
      Prop.all((for (lines, i) <- cuts.zipWithIndex; (line, j) <- lines.zipWithIndex; cut <- line yield
        val path  = arrows(i).lines(j)
        val below = byLower.getOrElse((i, j), Vector.empty)
        val (a, b) = (lengthOf(ArrowCrossings.part(path, 0, cut.from)), lengthOf(ArrowCrossings.part(path, 0, cut.to)))
        below.exists(c => a - 1 <= c.lower.at && c.lower.at <= b + 1) :| s"a crossing in the gap $cut" &&
        arrows(i).canCut :| "the drawing can cut the arrow"
      )*)

  property("the borders do not change the cuts of the arrows, and the parts of a border are in order and inside it"):
    val corner  = Gen.zip(Gen.choose(0.0, 140.0), Gen.choose(0.0, 140.0))
    val borders = Gen.choose(0, 3).flatMap(Gen.listOfN(_, corner)).map(_.map((x, y) => border(x, y, x + 130, y + 90)).toVector)
    forAll(drawings, borders): (arrows, boxes) =>
      val gaps = ArrowCrossings.gapsWithBorders(arrows, boxes)
      (gaps.arrows == ArrowCrossings.gaps(arrows)) :| "the same cuts" &&
      Prop.all(gaps.borders.map: b =>
        val ends = b.hidden.flatMap(h => Vector(h.from, h.to))
        (ends.forall(e => 0 <= e && e <= b.length) && ends.zip(ends.drop(1)).forall(_ < _)) :| s"$b"
      *)

  property("the grid finds the same crossings as a test of each pair of chords"):
    forAll(drawingsOf(4)): arrows =>
      // Two arrows that share a node have a rule of their own near their ends, so this test leaves them out.
      val found = ArrowCrossings.crossings(arrows).map(c => (c.upper.arrow, c.lower.arrow)).filterNot(share(arrows, _, _))
      found.map(Set(_, _)).groupMapReduce(identity)(_ => 1)(_ + _) == crossingsOfAllPairs(arrows)

  private def share(arrows: Vector[DrawnArrow], i: Int, j: Int): Boolean =
    Set(arrows(i).source, arrows(i).target).intersect(Set(arrows(j).source, arrows(j).target)).nonEmpty

  property("a change of one arrow changes no crossing of two other arrows"):
    forAll(drawings): arrows =>
      arrows.nonEmpty ==> {
        val last = arrows.size - 1
        ArrowCrossings.crossings(arrows).filter(c => c.upper.arrow != last && c.lower.arrow != last).toSet ==
          ArrowCrossings.crossings(arrows.init).toSet
      }

  /** The number of crossings of each two arrows that share no node. It is a slow test with no grid. */
  private def crossingsOfAllPairs(arrows: Vector[DrawnArrow]): Map[Set[Int], Int] =
    val chords = arrows.zipWithIndex.flatMap: (a, i) =>
      a.lines.map(MeasuredLine(_)).flatMap: l =>
        (0 until (l.size - 1)).map(k => (i, Vec(l.x(k), l.y(k)), Vec(l.x(k + 1), l.y(k + 1))))
    def left(a: Vec, b: Vec, p: Vec) = (b.x - a.x) * (p.y - a.y) - (b.y - a.y) * (p.x - a.x) >= 0
    val pairs = for
      (i, a, b) <- chords
      (j, c, d) <- chords
      if i > j && !share(arrows, i, j) && left(c, d, a) != left(c, d, b) && left(a, b, c) != left(a, b, d)
    yield Set(i, j)
    pairs.groupMapReduce(identity)(_ => 1)(_ + _)

  property("the chords of a line are near the curve, and they have about the same length"):
    forAll(drawings): arrows =>
      Prop.all(arrows.flatMap(_.lines).filter(_.nonEmpty).map: path =>
        val l = MeasuredLine(path)
        (math.abs(l.length - lengthOf(path)) <= 0.01 * l.length + 0.1) :| s"length ${l.length}" &&
        ((0 to 20).forall { k =>
          val at    = l.length * k / 20
          val piece = ArrowCrossings.part(path, 0, l.paramAt(at))
          math.abs(lengthOf(piece) - at) <= 0.01 * l.length + 0.5
        }) :| "the parameter at each length"
      *)

end ArrowCrossingsSpec
