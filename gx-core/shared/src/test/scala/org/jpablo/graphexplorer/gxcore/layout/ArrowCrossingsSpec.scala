package org.jpablo.graphexplorer.gxcore.layout

import munit.ScalaCheckSuite
import org.jpablo.graphexplorer.gxcore.layout.ArrowCrossings.{Cut, DrawnArrow, GapRules}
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

  test("the gap is longer below a thicker arrow"):
    val gaps = lengths(Vector(crossing("long", 50, 400).copy(width = 5), level("short", 100)))
    assertGaps(gaps(1), (45, 55))

  test("no gap below the smallest angle, and a gap above it"):
    def gaps(angle: Double) = lengths(Vector(crossing("long", 50, 400, angle), level("short", 100)))(1)
    assertGaps(gaps(29))
    assertEquals(gaps(31).size, 1)
    assertEquals(gaps(149).size, 1)
    assertGaps(gaps(151))

  test("two arrows that share a node get no gap, for each pair of ends"):
    val a = crossing("long", 50, 400)
    val b = level("short", 100)
    Vector(
      b.copy(source = a.source),
      b.copy(source = a.target),
      b.copy(target = a.source),
      b.copy(target = a.target)
    ).foreach(other => assertEquals(lengths(Vector(a, other)), Vector(Vector.empty, Vector.empty)))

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

  property("each gap is at a crossing with an arrow above it, and the arrows share no node"):
    forAll(drawings): arrows =>
      val byLower = ArrowCrossings.crossings(arrows).filter(_.angle >= rules.minAngle).groupBy(c => (c.lower.arrow, c.lower.line))
      val cuts    = ArrowCrossings.gaps(arrows)
      Prop.all((for (lines, i) <- cuts.zipWithIndex; (line, j) <- lines.zipWithIndex; cut <- line yield
        val path  = arrows(i).lines(j)
        val below = byLower.getOrElse((i, j), Vector.empty)
        val (a, b) = (lengthOf(ArrowCrossings.part(path, 0, cut.from)), lengthOf(ArrowCrossings.part(path, 0, cut.to)))
        below.exists(c => a - 1 <= c.lower.at && c.lower.at <= b + 1) :| s"a crossing in the gap $cut" &&
        arrows(i).canCut :| "the drawing can cut the arrow" &&
        below.forall: c =>
          val (u, l) = (arrows(c.upper.arrow), arrows(i))
          Set(u.source, u.target).intersect(Set(l.source, l.target)).isEmpty
      )*)

  property("the grid finds the same crossings as a test of each pair of chords"):
    forAll(drawingsOf(4)): arrows =>
      val found = ArrowCrossings.crossings(arrows).map(c => Set(c.upper.arrow, c.lower.arrow)).groupMapReduce(identity)(_ => 1)(_ + _)
      found == crossingsOfAllPairs(arrows)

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
    def share(i: Int, j: Int) =
      Set(arrows(i).source, arrows(i).target).intersect(Set(arrows(j).source, arrows(j).target)).nonEmpty
    val pairs = for
      (i, a, b) <- chords
      (j, c, d) <- chords
      if i > j && !share(i, j) && left(c, d, a) != left(c, d, b) && left(a, b, c) != left(a, b, d)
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
