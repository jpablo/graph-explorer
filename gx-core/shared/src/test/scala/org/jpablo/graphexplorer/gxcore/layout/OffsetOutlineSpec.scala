package org.jpablo.graphexplorer.gxcore.layout

import munit.ScalaCheckSuite
import org.jpablo.graphexplorer.gxcore.layout.BendPath.{NodeShape, Vec}
import org.scalacheck.Gen
import org.scalacheck.Prop.forAll

class OffsetOutlineSpec extends ScalaCheckSuite:

  private val box = Vector(Vec(0, 0), Vec(40, 0), Vec(40, 20), Vec(0, 20))

  /** The distance from `p` to the line from `a` to `b`. */
  private def toSide(p: Vec, a: Vec, b: Vec): Double =
    val ab = b - a
    val t  = math.max(0, math.min(1, (p - a).dot(ab) / ab.dot(ab)))
    (p - (a + ab * t)).length

  private def toHull(p: Vec, points: Vector[Vec]): Double =
    NodeShape.hull(points) match
      case Some(NodeShape.Polygon(ps)) => ps.indices.map(i => toSide(p, ps(i), ps((i + 1) % ps.size))).min
      case _                           => Double.NaN

  /** True when `p` is inside the hull of `points`: the hull does not change with one more point in it. */
  private def isInside(p: Vec, points: Vector[Vec]): Boolean =
    NodeShape.hull(points :+ p) == NodeShape.hull(points)

  private val point  = for x <- Gen.choose(-100.0, 100.0); y <- Gen.choose(-100.0, 100.0) yield Vec(x, y)
  private val points = Gen.chooseNum(3, 12).flatMap(Gen.containerOfN[Vector, Vec](_, point)).suchThat(NodeShape.hull(_).isDefined)

  property("each corner is outside of the shape, at the distance"):
    forAll(points, Gen.choose(0.5, 10.0)): (ps, d) =>
      OffsetOutline.corners(ps, d).forall: c =>
        Seq(c.from, c.to).forall: p =>
          // A smooth vertex is a little farther: at most 1 / cos(10 degrees).
          val dist = toHull(p, ps)
          !isInside(p, ps) && dist >= d * 0.999 && dist <= d * 1.016

  property("each straight line between two corners is at the distance"):
    forAll(points, Gen.choose(0.5, 10.0)): (ps, d) =>
      val cs = OffsetOutline.corners(ps, d)
      cs.indices.forall: i =>
        val middle = (cs(i).to + cs((i + 1) % cs.size).from) * 0.5
        math.abs(toHull(middle, ps) - d) <= d * 0.001

  test("a box gives a box with round corners"):
    assertEquals(
      OffsetOutline.path(NodeShape.Polygon(box), 5),
      "M-5,0A5,5 0 0 1 0,-5L40,-5A5,5 0 0 1 45,0L45,20A5,5 0 0 1 40,25L0,25A5,5 0 0 1 -5,20Z"
    )

  test("the order of the points of a polygon does not change the curve"):
    assertEquals(
      OffsetOutline.path(NodeShape.Polygon(box.reverse), 5),
      OffsetOutline.path(NodeShape.Polygon(box), 5)
    )

  test("an ellipse gives an ellipse with longer radii"):
    assertEquals(
      OffsetOutline.path(NodeShape.Ellipse(Vec(10, 20), 30, 15), 4),
      "M-24,20A34,19 0 1 1 44,20A34,19 0 1 1 -24,20Z"
    )

  test("a circle that came as short lines gives no arcs"):
    val circle = Vector.tabulate(48)(i => Vec(50 * math.cos(i * math.Pi / 24), 50 * math.sin(i * math.Pi / 24)))
    assert(!OffsetOutline.path(NodeShape.Polygon(circle), 5).contains("A"))

  test("a shape with no area gives no curve"):
    assertEquals(OffsetOutline.path(NodeShape.Polygon(Vector(Vec(0, 0), Vec(1, 1))), 5), "")

  test("a folder gives its box, and a star gives its hull"):
    val folder = Vector(Vec(0, 4), Vec(20, 4), Vec(23, 0), Vec(37, 0), Vec(40, 4), Vec(40, 36), Vec(0, 36))
    assertEquals(OffsetOutline.ofPolygon(folder), NodeShape.hull(Vector(Vec(0, 0), Vec(40, 0), Vec(40, 36), Vec(0, 36))))
    val star = Vector.tabulate(10): i =>
      val (r, a) = (if i % 2 == 0 then 50 else 20, math.Pi * i / 5)
      Vec(r * math.cos(a), r * math.sin(a))
    assertEquals(OffsetOutline.ofPolygon(star), NodeShape.hull(star))

  test("a box with one cut corner keeps the cut: it is convex"):
    val note = Vector(Vec(0, 0), Vec(34, 0), Vec(40, 6), Vec(40, 36), Vec(0, 36))
    assertEquals(OffsetOutline.ofPolygon(note), NodeShape.hull(note))

  test("the hull of a path with lines and curves has its corners"):
    // A flag of Mermaid: each side is a curve with its control points on the side.
    val flag = "M0 0 C5 10, 5 10, 10 20 C5 30, 5 30, 0 40 C20 40, 20 40, 60 40 L60 0 Z"
    assertEquals(
      OffsetOutline.hullOfPath(flag).map(OffsetOutline.boxOf),
      Some((x = 0.0, y = 0.0, width = 60.0, height = 40.0))
    )
    OffsetOutline.hullOfPath(flag) match
      case Some(NodeShape.Polygon(ps)) =>
        assert(Seq(Vec(0, 0), Vec(60, 0), Vec(60, 40), Vec(0, 40)).forall(c => ps.exists(p => (p - c).length < 1e-9)), ps.toString)
      case other => fail(other.toString)

  test("a path with an arc or with a relative command has no hull here"):
    assertEquals(OffsetOutline.hullOfPath("M0,9 a40,9 0,0,0 80,0 l0,48"), None)
    assertEquals(OffsetOutline.hullOfPath("M0,0 h40 v20 h-40 z"), None)
