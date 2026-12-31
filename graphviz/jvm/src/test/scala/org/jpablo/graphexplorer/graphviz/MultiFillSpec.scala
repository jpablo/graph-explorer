package org.jpablo.graphexplorer.graphviz

import munit.ScalaCheckSuite
import org.jpablo.graphexplorer.graphviz.layout.Spline.XY
import org.jpablo.graphexplorer.graphviz.output.MultiFill
import org.jpablo.graphexplorer.graphviz.output.MultiFill.ColorSeg
import org.scalacheck.{Gen, Prop}

/** The colour lists of the multi-colour fills (emit.c parseSegs,
  * findStopColor, multicolor; utils.c late_int). The corpus probes 324, 327,
  * 335-338, 391, 477 and 480 check the drawn output byte-exact. */
class MultiFillSpec extends ScalaCheckSuite:

  private def segs(s: String) = MultiFill.parseSegs(s).map(_._1)

  test("parseSegs: colours without a fraction share the whole equally"):
    assertEquals(segs("red:green"),
      Some(Vector(ColorSeg(Some("red"), 0.5, false), ColorSeg(Some("green"), 0.5, false))))

  test("parseSegs: the remainder goes to the colours without a fraction"):
    val r = segs("red;0.2:green;0.5:blue").get
    assertEquals(r.map(_.color.get), Vector("red", "green", "blue"))
    assertEqualsDouble(r(2).t, 0.3, 1e-12)
    assertEquals(r.map(_.hasFraction), Vector(true, true, false))

  test("parseSegs: a total above 1 clamps, warns (3), and drops the rest"):
    val Some((r, rv)) = MultiFill.parseSegs("red;0.6:green;0.6:blue"): @unchecked
    assertEquals(rv, 3)
    assertEquals(r.map(_.color.get), Vector("red", "green"))
    assertEqualsDouble(r(1).t, 0.4, 1e-12)

  test("parseSegs: a bad length is an error"):
    assertEquals(MultiFill.parseSegs("red;x:blue"), None)
    assertEquals(MultiFill.parseSegs("red;-1:blue"), None)

  test("parseSegs: all fractions below 1 add the remainder to the last colour"):
    val r = segs("red;0.2:blue;0.3").get
    assertEqualsDouble(r(1).t, 0.8, 1e-12)

  test("findStopColor: the fraction comes from the first or the second colour"):
    assertEquals(MultiFill.findStopColor("red:blue"), Some(("red", Some("blue"), 0.0)))
    assertEquals(MultiFill.findStopColor("orange;0.3:purple"), Some(("orange", Some("purple"), 0.3)))
    val Some((_, _, f)) = MultiFill.findStopColor("red:blue;0.3"): @unchecked
    assertEqualsDouble(f, 0.7, 1e-12)
    assertEquals(MultiFill.findStopColor("red"), None)
    // a warning (a total above 1) gives no gradient
    assertEquals(MultiFill.findStopColor("red;0.7:blue;0.7"), None)

  test("tok: a trailing ':' gives an empty last token, a run of ':' is one"):
    assertEquals(MultiFill.parseSegs("red::blue").map(_._1.map(_.color)),
      Some(Vector(Some("red"), Some("blue"))))
    assertEquals(MultiFill.findStopColor("red:"), Some(("red", None, 0.0)))

  test("lateInt: strtol, the default, and the floor"):
    assertEquals(MultiFill.lateInt(None, 0, 0), 0)
    assertEquals(MultiFill.lateInt(Some(""), 1, 0), 1)
    assertEquals(MultiFill.lateInt(Some("90"), 0, 0), 90)
    assertEquals(MultiFill.lateInt(Some(" 45.7"), 0, 0), 45)
    assertEquals(MultiFill.lateInt(Some("-30"), 0, 0), 0)
    assertEquals(MultiFill.lateInt(Some("abc"), 1, 0), 1)

  test("stripes: the last stripe ends at the box edge"):
    val af = Vector((54.0, 10.0), (0.0, 10.0), (0.0, 0.0), (54.0, 0.0)) // TR, TL, BL, BR
    val st = MultiFill.stripes(af, "red;0.2:green;0.5:blue", rotate = true).get
    assertEquals(st.map(_._1), Vector("red", "green", "blue"))
    assertEquals(st.last._2(1)._1, 54.0)
    assertEqualsDouble(st(1)._2(1)._1, 54 * 0.2 + 54 * 0.5, 1e-9)

  test("ellipticWedge: a closed path from the centre, in cubic segments"):
    val p = MultiFill.ellipticWedge((0.0, 0.0), 27, 18, 0, 2 * math.Pi / 3)
    assertEquals(p.head, (0.0, 0.0))
    assertEquals(p.last, (0.0, 0.0))
    assertEquals((p.length - 1) % 3, 0)

  private def split(line: Vector[XY], colors: String) =
    MultiFill.splitLine(line, segs(colors).get)

  /** A straight line from (0, 0) to (90, 0) with `n` cubic segments. */
  private def straight(n: Int): Vector[XY] =
    Vector.tabulate(3 * n + 1)(k => XY(90.0 * k / (3 * n), 0))

  private def genLine: Gen[Vector[XY]] =
    for
      n   <- Gen.oneOf(1, 3)
      pts <- Gen.listOfN(3 * n + 1, Gen.zip(Gen.choose(-500.0, 500.0), Gen.choose(-500.0, 500.0)))
    yield pts.map((x, y) => XY(x, y)).toVector

  private def genColors: Gen[String] =
    Gen.oneOf("blue;0.5:green", "red;0.2:orange;0.3:blue", "red:orange;0.1:blue:green", "red;0.2:blue;0.3",
      "red;0:blue;1", "red;0.7:blue;0.7:green", "blue;1:green")

  property("splitLine: the pieces join, from the first point to the last point"):
    // A smaller line can have an illegal number of points, so there is no shrink.
    Prop.forAllNoShrink(genLine, genColors) { (line, colors) =>
      val pieces = split(line, colors).map(_._2)
      assert(pieces.forall(p => p.length >= 4 && p.length % 3 == 1))
      assertEquals(pieces.head.head, line.head)
      // As in C, a color that takes a full line of 3 beziers ends at a
      // computed parameter, which can be different from 1 in its last bit.
      assertEqualsDouble(pieces.last.last.x, line.last.x, 1e-9)
      assertEqualsDouble(pieces.last.last.y, line.last.y, 1e-9)
      pieces.zip(pieces.tail).foreach((a, b) => assertEquals(a.last, b.head))
    }

  test("splitLine: the split 0.5 of a straight line is in its middle"):
    for n <- List(1, 2, 3) do
      val pieces = split(straight(n), "blue;0.5:green")
      assertEquals(pieces.map(_._1), Vector("blue", "green"))
      assertEqualsDouble(pieces.head._2.last.x, 45, 1e-9)

  test("splitLine: the second fraction is a part of the full line"):
    val pieces = split(straight(3), "red;0.2:orange;0.3:blue")
    assertEquals(pieces.map(_._1), Vector("red", "orange", "blue"))
    assertEqualsDouble(pieces(0)._2.last.x, 90 * 0.2, 1e-9)
    assertEqualsDouble(pieces(1)._2.last.x, 90 * 0.5, 1e-9)

  test("splitLine: an empty color stops the line"):
    assertEquals(split(straight(1), "blue;0.5:").map(_._1), Vector("blue"))
    assertEquals(split(straight(1), ":blue;0.5"), Vector.empty)

  test("splitLine: a color with the weight 0 gives no piece"):
    assertEquals(segs("red;0:blue;1").get.map(_.color.get), Vector("red", "blue"))
    assertEquals(split(straight(1), "red;0:blue;1"), Vector("blue" -> straight(1)))

  test("splitLine: a line with the length 0 gives no NaN"):
    for n <- List(1, 3) do
      val p = XY(7, 9)
      val pieces = split(Vector.fill(3 * n + 1)(p), "red;0.2:orange;0.3:blue")
      assertEquals(pieces.map(_._1), Vector("red", "orange", "blue"))
      pieces.flatMap(_._2).foreach { q =>
        assertEqualsDouble(q.x, p.x, 1e-9)
        assertEqualsDouble(q.y, p.y, 1e-9)
      }

  test("splitLine: a line with no bezier gives no piece"):
    assertEquals(split(Vector.empty, "blue;0.5:green"), Vector.empty)
    assertEquals(split(Vector(XY(0, 0)), "blue;0.5:green"), Vector.empty)
