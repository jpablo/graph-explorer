package org.jpablo.graphexplorer.gxcore.layout

import munit.FunSuite
import org.jpablo.graphexplorer.gxcore.layout.BendPath.{Cubic, Vec}
import org.jpablo.graphexplorer.graphviz.Graphviz

/** The rounded outline of a node with `style=rounded`, and the move of an arrow end to it. */
class RoundedBorderSpec extends FunSuite:

  private val eps = 1e-9

  private def near(obtained: Vec, expected: Vec, what: String, tolerance: Double = eps): Unit =
    assert((obtained - expected).length <= tolerance, s"$what: obtained $obtained, expected $expected")

  /** A box from (0, 0) to (100, 40), with the corner offset 12. */
  private val outline = RoundedBorder.roundedRect(0, 0, 100, 40)
  private val line    = RoundedBorder.polyline(outline)

  // ------------------------------------------------------------ the outline

  test("the rounded box has a straight cubic and a corner cubic for each side, and it is closed"):
    assertEquals(outline.size, 8)
    near(outline.last.p1, outline.head.p0, "closed")
    outline.indices.foreach: i =>
      val c = outline(i)
      if i % 2 == 0 then
        near(c.c1, c.p0, s"straight cubic $i")
        near(c.c2, c.p1, s"straight cubic $i")
      if i > 0 then near(c.p0, outline(i - 1).p1, s"cubic $i starts where cubic ${i - 1} ends")

  test("a corner of the rounded box goes from 12 points on one side to 12 points on the other side"):
    // The corner at (0, 0): the cubic from (12, 0) to (0, 12), with the control points (6, 0) and (0, 6).
    val corner = outline.find(c => c.p0 == Vec(12, 0)).get
    assertEquals(corner, Cubic(Vec(12, 0), Vec(6, 0), Vec(0, 6), Vec(0, 12)))
    // Its middle is at (3.75, 3.75): 3.75 √2 ≈ 5.3 points from the corner of the plain box.
    near(corner.at(0.5), Vec(3.75, 3.75), "the middle of the corner")

  test("the corner offset is at most one third of the shortest side"):
    val small = RoundedBorder.roundedRect(0, 0, 100, 18)
    val corner = small.find(c => c.p0 == Vec(6, 0)).get
    assertEquals(corner.p1, Vec(0, 6))

  test("parseRounded reads a rounded outline, and it refuses a path of other form"):
    val d = "M" + s"${outline.head.p0.x},${outline.head.p0.y}" + "C" +
      outline.map(c => s"${c.c1.x},${c.c1.y} ${c.c2.x},${c.c2.y} ${c.p1.x},${c.p1.y}").mkString(" ")
    assertEquals(RoundedBorder.parseRounded(d), Some(outline))
    // A cylinder of Graphviz: curves only.
    val cylinder = "M54,-32.73C54,-34.53 41.9,-36 27,-36 12.1,-36 0,-34.53 0,-32.73 0,-32.73 0,-3.27 0,-3.27 0,-1.47 12.1,0 27,0 41.9,0 54,-1.47 54,-3.27 54,-3.27 54,-32.73 54,-32.73"
    assertEquals(RoundedBorder.parseRounded(cylinder), None)
    assertEquals(RoundedBorder.parseRounded("M0,0C1,1 2,2 3,3"), None)

  // ------------------------------------------------------------ the line, the inside, the distance, the ray

  test("contains, distance and hit agree with the rounded box"):
    assert(RoundedBorder.contains(line, Vec(50, 20)))
    assert(!RoundedBorder.contains(line, Vec(1, 1)), "the corner of the plain box is outside the rounded box")
    assert(!RoundedBorder.contains(line, Vec(150, 20)))
    assertEqualsDouble(RoundedBorder.distance(line, Vec(50, -5)), 5.0, 1e-9)
    assertEqualsDouble(RoundedBorder.hit(line, Vec(50, -5), Vec(0, 1)).get, 5.0, 1e-9)
    assertEquals(RoundedBorder.hit(line, Vec(50, -5), Vec(0, -1)), None)

  // ------------------------------------------------------------ the move of an arrow end

  test("an end in the gap of a corner moves along its direction to the rounded outline"):
    // An end on the plain box, 2 points from the corner, that goes down and to the right.
    val tip  = Vec(2, 0)
    val dir  = Vec(1, 1)
    val move = RoundedBorder.endMove(line, tip, dir).get
    val to   = tip + move
    assert(RoundedBorder.distance(line, to) < 1e-3, s"the end at $to is on the outline")
    assert(math.abs(move.x * dir.y - move.y * dir.x) < 1e-9 && move.dot(dir) > 0, s"the move $move goes along $dir")

  test("an end on the outline, or inside it, does not move"):
    assertEquals(RoundedBorder.endMove(line, Vec(50, 0), Vec(0, 1)), None, "on a straight side")
    assertEquals(RoundedBorder.endMove(line, Vec(50, 0.2), Vec(0, 1)), None, "inside")
    assertEquals(RoundedBorder.endMove(line, Vec(50, -0.2), Vec(0, 1)), None, "within the tolerance")

  // Found on 2026-12-28: a node of 36 points in a layout from top to bottom. An arrow from its port `s` started at the
  // top of the node. The ray from an end on the outline met the opposite side, and that side is within `maxMove`.
  test("an end on any side of a small box does not move to the opposite side"):
    val small = RoundedBorder.polyline(RoundedBorder.roundedRect(0, 0, 30, 36))
    val ends = Seq(
      "top"    -> (Vec(15, 0), Vec(0, 1)),
      "bottom" -> (Vec(15, 36), Vec(0, -1)),
      "left"   -> (Vec(0, 18), Vec(1, 0)),
      "right"  -> (Vec(30, 18), Vec(-1, 0))
    )
    ends.foreach: (side, end) =>
      val (tip, dir) = end
      // The SVG has two decimals, so an end can be a little inside or outside.
      Seq(-0.01, 0.0, 0.01).foreach: off =>
        assertEquals(RoundedBorder.endMove(small, tip + dir * off, dir), None, s"$side, $off points into the node")
        assertEquals(RoundedBorder.endMove(small, tip + dir * off, dir, gap = 1.5), None, s"$side, $off points into the node, with a gap")
    // An arrow that goes along the side: the ray does not cross that side, and it must not move the end to the corner.
    assertEquals(RoundedBorder.endMove(small, Vec(15, 36), Vec(-1, 0)), None, "bottom, along the side")
    assertEquals(RoundedBorder.endMove(small, Vec(30, 18), Vec(0, -1)), None, "right, along the side")

  test("an end does not move when its ray meets the outline too far away, or not at all"):
    assertEquals(RoundedBorder.endMove(line, Vec(50, -100), Vec(0, 1)), None, "too far")
    assertEquals(RoundedBorder.endMove(line, Vec(2, 0), Vec(-1, -1)), None, "away from the node")

  test("an end with a gap stops that far before the outline, and an end at that gap does not move"):
    // The ray from (50, -5) down meets the outline after 5 points.
    val move = RoundedBorder.endMove(line, Vec(50, -5), Vec(0, 1), gap = 1.5).get
    near(move, Vec(0, 3.5), "the end stops 1.5 points before the outline")
    assertEquals(RoundedBorder.endMove(line, Vec(50, -1.5), Vec(0, 1), gap = 1.5), None, "at the gap")
    assertEquals(RoundedBorder.endMove(line, Vec(50, -1.7), Vec(0, 1), gap = 1.5), None, "within the tolerance of the gap")
    assertEquals(RoundedBorder.endMove(line, Vec(50, -0.5), Vec(0, 1), gap = 1.5), None, "nearer than the gap")

  test("miterReach is the reach of the stroke of Graphviz past the drawn tip of an arrowhead"):
    // A normal arrowhead of Graphviz: 10 points long, 3.5 points to each side, the tip at (10, 0), toward +x.
    val (left, tip, right) = (Vec(0, -3.5), Vec(10, 0), Vec(0, 3.5))
    val sin = math.sin(math.atan(0.35))
    assertEqualsDouble(RoundedBorder.miterReach(left, tip, right, Vec(1, 0), 1.0), 0.5 / sin, 1e-9)
    assertEqualsDouble(RoundedBorder.miterReach(left, tip, right, Vec(1, 0), 2.0), 1.0 / sin, 1e-9)
    // A sharp tip, past the miter limit: a bevel.
    val sharp = math.sin(math.atan(0.1))
    assertEqualsDouble(RoundedBorder.miterReach(Vec(0, -1), tip, Vec(0, 1), Vec(1, 0), 1.0), 0.5 * sharp, 1e-9)
    // No angle: half of the pen.
    assertEqualsDouble(RoundedBorder.miterReach(tip, tip, right, Vec(1, 0), 1.0), 0.5, 1e-9)

  test("moveStart and moveEnd move an end with its control point, so the tangent stays the same"):
    val curve = Vector(Cubic(Vec(0, 0), Vec(10, 0), Vec(20, 10), Vec(30, 10)), Cubic(Vec(30, 10), Vec(40, 10), Vec(50, 0), Vec(60, 0)))
    val v     = Vec(1, 2)
    val start = RoundedBorder.moveStart(curve, v)
    assertEquals(start(0), Cubic(Vec(1, 2), Vec(11, 2), Vec(20, 10), Vec(30, 10)))
    assertEquals(start(1), curve(1))
    val end = RoundedBorder.moveEnd(curve, v)
    assertEquals(end(1), Cubic(Vec(30, 10), Vec(40, 10), Vec(51, 2), Vec(61, 2)))
    assertEquals(end(0), curve(0))
    assertEquals(RoundedBorder.startDirection(curve), Some(Vec(-1, 0)))
    assertEquals(RoundedBorder.endDirection(curve), Some(Vec(1, 0)))

  // ------------------------------------------------------------ the outline that Graphviz draws

  test("the outline that Graphviz draws for style=rounded is the rounded box of the node"):
    val dot = """digraph G { node [shape=box, style="rounded,filled", fillcolor=white]; a [width=1.5, height=0.6]; b [shape=hexagon]; a -> b }"""
    val svg = Graphviz.renderFormats(dot, Seq("svg")).output("svg")
    val node = """(?s)<g id="node1" class="node">(.*?)</g>""".r.findFirstMatchIn(svg).get.group(1)
    val d    = """<path [^>]*d="([^"]+)"""".r.findFirstMatchIn(node).get.group(1)
    val drawn = RoundedBorder.parseRounded(d).getOrElse(fail(s"not a rounded outline: $d"))
    val pts   = BendPath.pathPoints(d)
    val (x0, x1, y0, y1) = (pts.map(_.x).min, pts.map(_.x).max, pts.map(_.y).min, pts.map(_.y).max)
    val expected = RoundedBorder.roundedRect(x0, y0, x1 - x0, y1 - y0)
    // The same corners, with the two decimals of the SVG. The first cubic can start at an other corner.
    val ends = drawn.map(_.p1)
    expected.map(_.p1).foreach(p => assert(ends.exists(q => (p - q).length <= 0.02), s"$p is not an end of the drawn outline $d"))
    // A rounded hexagon is a rounded outline too.
    val hexagon = """(?s)<g id="node2" class="node">(.*?)</g>""".r.findFirstMatchIn(svg).get.group(1)
    val hd      = """<path [^>]*d="([^"]+)"""".r.findFirstMatchIn(hexagon).get.group(1)
    assertEquals(RoundedBorder.parseRounded(hd).map(_.size), Some(12))
