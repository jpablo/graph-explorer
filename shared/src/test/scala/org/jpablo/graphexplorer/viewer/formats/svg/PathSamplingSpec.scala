package org.jpablo.graphexplorer.viewer.formats.svg

import munit.FunSuite

class PathSamplingSpec extends FunSuite:

  private val Tol = 1e-9

  private def near(a: (Double, Double), b: (Double, Double), tol: Double): Boolean =
    math.abs(a._1 - b._1) <= tol && math.abs(a._2 - b._2) <= tol

  private def assertPoints(got: Vector[(Double, Double)], want: Seq[(Double, Double)], tol: Double): Unit =
    assertEquals(got.length, want.length)
    got.zip(want).zipWithIndex.foreach: (pair, i) =>
      assert(near(pair._1, pair._2, tol), s"point $i: got ${pair._1}, want ${pair._2}")

  test("a straight line gives points at equal steps from the start to the end"):
    val got = PathSampling.sample("M0,0 L10,0", 4).get
    assertPoints(got, Seq((0.0, 0.0), (2.5, 0.0), (5.0, 0.0), (7.5, 0.0), (10.0, 0.0)), Tol)

  test("the samples of a polyline are equally spaced by arc length, also across a corner"):
    // Length 10 + 10. The middle sample is the corner.
    val got = PathSampling.sample("M0,0 L10,0 L10,10", 4).get
    assertPoints(got, Seq((0.0, 0.0), (5.0, 0.0), (10.0, 0.0), (10.0, 5.0), (10.0, 10.0)), Tol)

  test("H, V and Z make lines, and Z goes back to the start of the subpath"):
    val got = PathSampling.sample("M0,0 H10 V10 Z", 2).get
    // Length 10 + 10 + sqrt(200). The middle is at 17.07: on the V segment.
    val half = (20 + math.sqrt(200)) / 2
    assertPoints(got, Seq((0.0, 0.0), (10.0, half - 10), (0.0, 0.0)), Tol)

  test("relative commands go from the current point"):
    val abs = PathSampling.sample("M5,5 L15,5 L15,25", 6).get
    val rel = PathSampling.sample("m5,5 l10,0 l0,20", 6).get
    assertPoints(rel, abs, Tol)

  test("a cubic with its control points on the chord is a straight line"):
    val got = PathSampling.sample("M0,0 C10,0 20,0 30,0", 3).get
    // The parameter is not the arc length here (the controls are not at thirds of a uniform speed), but the points
    // are equally spaced by length.
    assertPoints(got, Seq((0.0, 0.0), (10.0, 0.0), (20.0, 0.0), (30.0, 0.0)), 1e-6)

  test("a known cubic: a quarter circle of radius 100 gives points on the circle, at equal angles"):
    // The standard cubic for a quarter circle, with k = 0.5523: its radius error is below 0.03%.
    val k   = 0.5522847498 * 100
    val got = PathSampling.sample(s"M100,0 C100,$k $k,100 0,100", 6).get
    assertEquals(got.length, 7)
    got.zipWithIndex.foreach: (p, i) =>
      val r     = math.hypot(p._1, p._2)
      val angle = math.atan2(p._2, p._1)
      assert(math.abs(r - 100) < 0.05, s"point $i: radius $r")
      // Equal arc length on a circle is an equal angle. The cubic does not have a uniform speed, so this tests the
      // resampling by length.
      assert(math.abs(angle - math.Pi / 2 * i / 6) < 1e-3, s"point $i: angle $angle")

  test("the length of a cubic is the length of its curve"):
    val k = 0.5522847498 * 100
    val l = PathSampling.length(s"M100,0 C100,$k $k,100 0,100").get
    assert(math.abs(l - math.Pi * 50) < 0.05, s"length $l")

  test("each sample of a curve is on the curve"):
    // A Graphviz edge: M then one C with three segments.
    val d   = "M27.21,-71.7C35.08,-62.73 44.87,-51.58 53.54,-41.71C54.9,-40.16 56.3,-38.57 57.69,-36.97 60.0,-34.0 62.0,-30.0 64.0,-26.0"
    val got = PathSampling.sample(d, 24).get
    assertEquals(got.length, 25)
    assert(near(got.head, (27.21, -71.7), Tol))
    assert(near(got.last, (64.0, -26.0), Tol))
    // Equal spacing: each chord is close to the total length / 24 (the curve is almost straight).
    val chords = got.sliding(2).map(w => math.hypot(w(1)._1 - w(0)._1, w(1)._2 - w(0)._2)).toVector
    val mean   = chords.sum / chords.length
    chords.foreach(c => assert(math.abs(c - mean) / mean < 0.01, s"chord $c, mean $mean"))

  test("S reflects the second control point of the cubic before it"):
    val s = PathSampling.sample("M0,0 C0,10 10,10 10,0 S20,-10 20,0", 8).get
    val c = PathSampling.sample("M0,0 C0,10 10,10 10,0 C10,-10 20,-10 20,0", 8).get
    assertPoints(s, c, Tol)

  test("Q and T make quadratic curves, and T reflects the control point"):
    val t = PathSampling.sample("M0,0 Q5,10 10,0 T20,0", 8).get
    val q = PathSampling.sample("M0,0 Q5,10 10,0 Q15,-10 20,0", 8).get
    assertPoints(t, q, Tol)

  test("Mermaid paths with commas between all values parse and sample"):
    val d =
      "M659.852,204.194L669.018,206.934C678.184,209.674,696.516,215.153,714.848,217.893" +
        "C733.18,220.633,751.512,220.633,774.025,234.896L849.929,306.212"
    val got = PathSampling.sample(d, 24).get
    assert(near(got.head, (659.852, 204.194), Tol))
    assert(near(got.last, (849.929, 306.212), Tol))

  test("a second subpath does not count the jump of the move"):
    val got = PathSampling.sample("M0,0 L10,0 M100,0 L110,0", 2).get
    // Length 20. The middle is at the end of the first subpath.
    assertPoints(got, Seq((0.0, 0.0), (10.0, 0.0), (110.0, 0.0)), Tol)

  test("a path with no length, an arc, and a bad text give None"):
    assertEquals(PathSampling.sample("M5,5", 24), None)
    assertEquals(PathSampling.sample("M5,5 L5,5", 24), None)
    assertEquals(PathSampling.sample("M0,0 A5,5 0 0 1 10,0", 24), None)
    assertEquals(PathSampling.sample("not a path", 24), None)
    assertEquals(PathSampling.sample("", 24), None)

  test("the result tells a path with no length from a path that this object cannot read"):
    assertEquals(PathSampling.samples("M5,5 L5,5", 24), PathSampling.Result.NoLength)
    assertEquals(PathSampling.samples("M0,0 A5,5 0 0 1 10,0", 24), PathSampling.Result.Unknown)
    assertEquals(PathSampling.samples("not a path", 24), PathSampling.Result.Unknown)
    assert(PathSampling.samples("M0,0 L1,0", 24).isInstanceOf[PathSampling.Result.Points])
