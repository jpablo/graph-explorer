package org.jpablo.graphexplorer.viewer.models

import munit.FunSuite

/** The compass point of a drop in a box (a record cell, a table cell, or a
  * plain node).
  *
  * The box is in Graphviz coordinates: `y` goes up, so the top side is `ury`.
  * Along each side there is a band. Its depth is 25% of the box size on that
  * axis, but at most 12 points. A drop in the band of one side gives that
  * side (`n`, `e`, `s`, `w`). A drop in the bands of two sides gives the
  * corner (`ne`, `se`, `sw`, `nw`). A drop in the middle gives no compass
  * point: Graphviz then picks the side. A drop just out of the box gives the
  * nearest side or corner.
  */
class CompassZoneSpec extends FunSuite:

  // A box of 200 x 100 points: the bands are 12 points deep on each axis.
  private val (llx, lly, urx, ury) = (0.0, 0.0, 200.0, 100.0)

  private def at(x: Double, y: Double): Option[String] = CompassZone.at(llx, lly, urx, ury, x, y)

  test("a drop in the middle gives no compass point"):
    assertEquals(at(100, 50), None)

  test("a drop near one side gives that side"):
    assertEquals(at(100, 95), Some("n"))
    assertEquals(at(100, 5), Some("s"))
    assertEquals(at(195, 50), Some("e"))
    assertEquals(at(5, 50), Some("w"))

  test("a drop near two sides gives the corner"):
    assertEquals(at(195, 95), Some("ne"))
    assertEquals(at(195, 5), Some("se"))
    assertEquals(at(5, 5), Some("sw"))
    assertEquals(at(5, 95), Some("nw"))

  test("the band of a large box is at most 12 points deep"):
    assertEquals(at(100, 100 - 11), Some("n"))
    assertEquals(at(100, 100 - 13), None)
    assertEquals(at(200 - 11, 50), Some("e"))
    assertEquals(at(200 - 13, 50), None)

  test("the band of a small box is 25% of its size"):
    // 40 x 20 points: the bands are 10 points deep across and 5 points deep up and down.
    def small(x: Double, y: Double) = CompassZone.at(0, 0, 40, 20, x, y)
    assertEquals(small(20, 16), Some("n"))
    assertEquals(small(20, 14), None)
    assertEquals(small(31, 10), Some("e"))
    assertEquals(small(29, 10), None)

  test("a drop just out of the box gives the nearest side or corner"):
    assertEquals(at(100, 103), Some("n"))
    assertEquals(at(-2, 50), Some("w"))
    assertEquals(at(203, -3), Some("se"))

  test("the box can have any origin"):
    assertEquals(CompassZone.at(-50, 300, 50, 340, 0, 338), Some("n"))
    assertEquals(CompassZone.at(-50, 300, 50, 340, 0, 320), None)
