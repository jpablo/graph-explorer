package org.jpablo.graphexplorer.graphviz.layout

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.SmallStackSpec
import org.jpablo.graphexplorer.graphviz.layout.Spline.XY

/** `Pshortestpath` of `lib/pathplan`: the shortest route in a polygon. */
class ShortestPathSpec extends FunSuite:

  // The polygon is a hill below one high point. Each side of the hill makes a triangle with that point, and the
  // route over the hill goes through all of them (see SmallStackSpec).
  test("the route over a hill touches each point of the hill, in a small stack"):
    val half   = 2000
    val hill   = Vector.tabulate(2 * half + 1)(i => XY(i - half, -(i - half).toDouble * (i - half)))
    val summit = XY(0, 4.0 * half * half)
    // A point just above the middle of the first side, and of the last side
    def above(a: XY, b: XY) = XY((a.x + b.x) / 2, (a.y + b.y) / 2 + 0.1)
    val from   = above(hill(0), hill(1))
    val to     = above(hill(2 * half - 1), hill(2 * half))
    val route  = SmallStackSpec.onSmallStack(Spline.pshortestpath((summit +: hill).toArray, from, to))
    assertEquals(route, Some(from +: hill.slice(1, 2 * half) :+ to))
