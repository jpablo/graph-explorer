package org.jpablo.graphexplorer.viewer.formats.svg

import munit.FunSuite
import org.jpablo.graphexplorer.viewer.formats.svg.PathCommand.*

/** The preview line while the user drags one end of an arrow.
  *
  * The preview is one cubic curve from the fixed end to the moved end. It does not copy the route of the arrow: after
  * the drop, the layout makes a new route. The curve leaves the fixed end in the same direction as the arrow does now.
  *
  *   - In free space, the moved end is the pointer.
  *   - On a drop target, the moved end snaps to the attach point: the compass point of the side, or the border point
  *     on the line from the centre of the box to the fixed end. The curve then comes into the box from outside.
  */
class EndDragPreviewSpec extends FunSuite:

  private val eps = 1e-6

  private def parse(d: String): List[PathCommand] = SVGPathParser.parse(d).toOption.get

  private def assertNear(a: Coordinate, b: Coordinate, clue: String = "")(using munit.Location): Unit =
    assert(math.abs(a.x - b.x) < eps && math.abs(a.y - b.y) < eps, s"$a is not $b $clue")

  private def unit(x: Double, y: Double): Coordinate =
    val l = math.hypot(x, y)
    (x / l, y / l)

  /** The start, the two control points and the end of a preview: it must be one MoveTo and one CurveTo. */
  private def parts(cmds: List[PathCommand]): (Coordinate, Coordinate, Coordinate, Coordinate) =
    cmds match
      case List(MoveTo(true, List(s)), CurveTo(true, List((c1, c2, e)))) => (s, c1, c2, e)
      case other => fail(s"the preview is not one absolute MoveTo and one absolute CurveTo: $other")

  private def cross(a: Coordinate, b: Coordinate): Double = a.x * b.y - a.y * b.x

  private def dirOf(from: Coordinate, to: Coordinate): Coordinate = unit(to.x - from.x, to.y - from.y)

  // A Graphviz route with two curve segments: it starts at (0,0) and ends at (60,30).
  private val graphviz = parse("M0,0C10,5 20,10 30,15 40,20 50,25 60,30")

  // A Mermaid route: it opens and closes with a straight stub.
  private val mermaid = parse("M0,0L10,5C20,10,30,15,40,20C50,25,60,30,70,35L80,40")

  private val box = PreviewBox(left = 100, top = 200, right = 160, bottom = 240)

  test("the fixed end of a target drag is the start of the route, with the direction of the first segment"):
    val Some((p, dir)) = EndDragPreview.fixedEnd(graphviz, movedIsSource = false): @unchecked
    assertNear(p, (0.0, 0.0))
    assertNear(dir, unit(10, 5))

  test("the fixed end of a source drag is the end of the route, with the direction back along the last segment"):
    val Some((p, dir)) = EndDragPreview.fixedEnd(graphviz, movedIsSource = true): @unchecked
    assertNear(p, (60.0, 30.0))
    assertNear(dir, unit(-10, -5))

  test("the fixed end direction skips a control point on the end point"):
    val Some((_, dir)) = EndDragPreview.fixedEnd(parse("M0,0C0,0 0,10 10,10"), movedIsSource = false): @unchecked
    assertNear(dir, (0.0, 1.0))

  test("a route with a relative command gives no fixed end"):
    assertEquals(EndDragPreview.fixedEnd(parse("m0,0c10,5 20,10 30,15"), movedIsSource = false), None)

  test("in free space, a target drag gives one curve from the fixed end to the pointer"):
    val pointer: Coordinate = (200.0, 300.0)
    val (s, c1, _, e) = parts(EndDragPreview.path(graphviz, movedIsSource = false, pointer, None, minReach = 5).get)
    assertNear(s, (0.0, 0.0))
    assertNear(e, pointer)
    assertNear(dirOf(s, c1), unit(10, 5), "the curve leaves the fixed end in the direction of the arrow")

  test("in free space, a source drag gives one curve from the pointer to the fixed end"):
    val pointer: Coordinate = (-50.0, -60.0)
    val (s, _, c2, e) = parts(EndDragPreview.path(graphviz, movedIsSource = true, pointer, None, minReach = 5).get)
    assertNear(s, pointer)
    assertNear(e, (60.0, 30.0))
    assertNear(dirOf(e, c2), unit(-10, -5), "the curve comes into the fixed end in the direction of the arrow")

  test("the preview does not depend on the middle of the route"):
    val other   = parse("M0,0C10,5 900,-400 -300,700 40,20 50,25 60,30 70,35 80,40 90,45")
    val pointer = (200.0, 300.0)
    assertEquals(
      EndDragPreview.path(graphviz, movedIsSource = false, pointer, None, minReach = 5),
      EndDragPreview.path(other, movedIsSource = false, pointer, None, minReach = 5)
    )

  test("a Mermaid route gives the same kind of preview"):
    val (s, c1, _, e) =
      parts(EndDragPreview.path(mermaid, movedIsSource = false, (200.0, 300.0), None, minReach = 5).get)
    assertNear(s, (0.0, 0.0))
    assertNear(e, (200.0, 300.0))
    assertNear(dirOf(s, c1), unit(10, 5))

  test("in free space, the curve comes to the pointer from the side of the fixed end"):
    val pointer: Coordinate = (200.0, 300.0)
    val (s, _, c2, e) = parts(EndDragPreview.path(graphviz, movedIsSource = false, pointer, None, minReach = 5).get)
    val dist      = math.hypot(e.x - s.x, e.y - s.y)
    val c2ToStart = math.hypot(c2.x - s.x, c2.y - s.y)
    assert(c2ToStart < dist, s"the last control point $c2 is not between the pointer and the fixed end")

  test("near the fixed end, the first control point is still minReach from the fixed end"):
    val pointer: Coordinate = (1.0, 1.0)
    val (s, c1, _, _) = parts(EndDragPreview.path(graphviz, movedIsSource = false, pointer, None, minReach = 20).get)
    assertNear(c1, (s.x + 20 * unit(10, 5).x, s.y + 20 * unit(10, 5).y))

  test("on a target, the last control point is minReach outside the attach point when the target is near"):
    val snap          = SnapTarget(box, compass = Some("n"), onFixedNode = false)
    val (_, _, c2, e) = parts(EndDragPreview.path(parse("M130,190C130,180 130,170 130,160"), false, (0.0, 0.0), Some(snap), 20).get)
    assertNear(e, (130.0, 200.0))
    assertNear(c2, (130.0, 180.0))

  test("on a target with a compass point, the curve ends on that compass point and comes in from outside"):
    val snap          = SnapTarget(box, compass = Some("s"), onFixedNode = false)
    val (_, _, c2, e) = parts(EndDragPreview.path(graphviz, movedIsSource = false, (0.0, 0.0), Some(snap), 5).get)
    assertNear(e, (130.0, 240.0))
    assert(c2.y > 240 && math.abs(c2.x - 130) < eps, s"the last control point $c2 is not below the s side")

  test("each compass point is on its side or corner of the box"):
    val expected = Map(
      "n"  -> (130.0, 200.0),
      "s"  -> (130.0, 240.0),
      "e"  -> (160.0, 220.0),
      "w"  -> (100.0, 220.0),
      "ne" -> (160.0, 200.0),
      "nw" -> (100.0, 200.0),
      "se" -> (160.0, 240.0),
      "sw" -> (100.0, 240.0)
    )
    expected.foreach: (compass, point) =>
      val (p, out) = EndDragPreview.attachPoint(SnapTarget(box, Some(compass), onFixedNode = false), (0.0, 0.0))
      assertNear(p, point, compass)
      // The outward direction points away from the centre of the box.
      assert((p.x - 130) * out.x + (p.y - 220) * out.y > 0, s"$compass: $out")

  test("on a target with no compass point, the curve ends on the border, on the line from the centre to the fixed end"):
    val fixed: Coordinate = (0.0, 0.0)
    val (p, out)          = EndDragPreview.attachPoint(SnapTarget(box, None, onFixedNode = false), fixed)
    val onBorder =
      (math.abs(p.x - 100) < eps || math.abs(p.x - 160) < eps) && p.y >= 200 - eps && p.y <= 240 + eps ||
        (math.abs(p.y - 200) < eps || math.abs(p.y - 240) < eps) && p.x >= 100 - eps && p.x <= 160 + eps
    assert(onBorder, s"$p is not on the border of $box")
    assert(math.abs(cross((p.x - 130, p.y - 220), (fixed.x - 130, fixed.y - 220))) < 1e-3, s"$p is not on the line")
    assertNear(out, dirOf((130.0, 220.0), fixed))

  test("a snap to the node of the fixed end with no compass point uses the e side, so the curve is a loop"):
    val (p, out) = EndDragPreview.attachPoint(SnapTarget(box, None, onFixedNode = true), (130.0, 240.0))
    assertNear(p, (160.0, 220.0))
    assertNear(out, (1.0, 0.0))

  test("the compass point c means no compass point"):
    val (p, _) = EndDragPreview.attachPoint(SnapTarget(box, Some("c"), onFixedNode = false), (130.0, 0.0))
    assertNear(p, (130.0, 200.0))

  test("a source drag on a target ends the curve at the fixed end and starts it at the attach point"):
    val snap      = SnapTarget(box, Some("e"), onFixedNode = false)
    val (s, c1, _, e) = parts(EndDragPreview.path(graphviz, movedIsSource = true, (0.0, 0.0), Some(snap), 5).get)
    assertNear(s, (160.0, 220.0))
    assertNear(e, (60.0, 30.0))
    assert(c1.x > 160, s"the first control point $c1 is not right of the e side")
