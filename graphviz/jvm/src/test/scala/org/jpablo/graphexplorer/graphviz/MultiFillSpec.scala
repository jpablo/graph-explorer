package org.jpablo.graphexplorer.graphviz

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.output.MultiFill
import org.jpablo.graphexplorer.graphviz.output.MultiFill.ColorSeg

/** The colour lists of the multi-colour fills (emit.c parseSegs,
  * findStopColor; utils.c late_int). The corpus probes 324, 327, 335-338
  * and 391 check the drawn output byte-exact. */
class MultiFillSpec extends FunSuite:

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
