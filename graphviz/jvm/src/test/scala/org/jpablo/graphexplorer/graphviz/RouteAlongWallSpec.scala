package org.jpablo.graphexplorer.graphviz

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.dotlang.DotParser
import org.jpablo.graphexplorer.graphviz.model.AttrResolver
import org.jpablo.graphexplorer.graphviz.output.Output

/** A route that goes straight along a side of its channel of boxes.
  *
  * The end point of the arrow has the same x as the side of the next box. Thus
  * the last corners of the channel and the end point are on one straight line.
  * `Pshortestpath` (shortest.c) does not keep the corner in the middle of this
  * line. An additional point changes the fit of the spline, and it gives an
  * additional segment with `splines=polyline`.
  *
  * The expected numbers come from viz-js 3.14.0 (Graphviz 13.0.1).
  */
class RouteAlongWallSpec extends FunSuite:

  /** The `pos` of each arrow, in the order of the json0 output. */
  private def routes(body: String): Vector[String] =
    val g = AttrResolver.resolve(DotParser.parse(s"digraph G { $body }").fold(fail(_), identity))
    ujson.read(Output.json0(g))("edges").arr.map(_("pos").str).toVector

  // The two ends are corner ports, and the head is on the far side of the node.
  test("a corner port against the direction of the arrow, with splines"):
    assertEquals(
      routes("b [shape=box]; a:se -> b:se"),
      Vector("e,54,3.851 53.017,78.834 72.165,59.686 76.404,6.5951 64.68,0")
    )

  test("a corner port against the direction of the arrow, with splines=polyline"):
    assertEquals(
      routes("splines=polyline; b [shape=box]; a -> b:se"),
      Vector("e,54,-1 54,71.647 54,53.565 54,25.759 54,10.319")
    )

  // The arrow `r -> c` has no port. The center of `c` has the same x as the left
  // side of the box of the virtual node.
  test("the last part of a long arrow that is almost vertical"):
    val pos = routes(
      """r [shape=box width=0.93 height=0.7]; subgraph s { r:w -> a; r -> b:sw } r -> c
        |a -> r; a -> b; a -> c; r -> b [tailport=w]""".stripMargin
    )
    assert(
      pos.contains(
        "e,128.93,41.503 127.18,148.71 127.77,137.81 128.38,124.82 128.67,113.11 129.18,92.996 129.17,70.324 129.04,52.895"
      ),
      pos.mkString("\n")
    )

  // This route goes through the same function. gv calls routepolylines for it
  // (make_flat_labeled_edge, dotsplines.c), and not Proutespline.
  test("a flat arrow with a label is a polyline with splines=polyline"):
    assertEquals(
      routes("splines=polyline; {rank=same a b c}; a -> b; b -> c; a -> c [label=x]").last,
      "e,185.62,29.222 48.382,29.222 73.997,42.667 113.5,63.4 113.5,63.4 113.5,63.4 " +
        "120.5,63.4 120.5,63.4 120.5,63.4 150.74,47.526 175.47,34.551"
    )
