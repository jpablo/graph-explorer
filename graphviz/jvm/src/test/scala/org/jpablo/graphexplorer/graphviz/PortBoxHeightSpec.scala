package org.jpablo.graphexplorer.graphviz

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.dotlang.DotParser
import org.jpablo.graphexplorer.graphviz.model.AttrResolver
import org.jpablo.graphexplorer.graphviz.output.Output

/** The height of the box that takes a route round its node.
  *
  * A port on the far side of a node sends the arrow round the node. `beginpath`
  * and `endpath` (splines.c) put a box above or below the node for this. The
  * height of the box is `GD_ranksep / 2`, an integer division. When the graph has
  * edge labels, `edgelabel_ranks` (rank.c) makes `GD_ranksep` smaller first, so
  * the box is less high.
  *
  * The expected numbers come from viz-js 3.14.0 (Graphviz 13.0.1).
  */
class PortBoxHeightSpec extends FunSuite:

  /** The `pos` of the first arrow in the json0 output. */
  private def route(body: String): String =
    val g = AttrResolver.resolve(DotParser.parse(s"digraph G { $body }").fold(fail(_), identity))
    ujson.read(Output.json0(g))("edges")(0)("pos").str

  test("an arrow that starts at the top of a box"):
    assertEquals(
      route("b [shape=box width=1.07 height=1.05]; b:n -> d [label=x]"),
      "e,50.199,34.65 38.52,165.4 38.52,173.96 71.064,170.53 77.04,164.4 100.49,140.33 " +
        "85.422,121.34 77.04,88.8 72.953,72.936 64.411,56.821 56.408,44.078"
    )

  test("an arrow that ends at the bottom of a box"):
    assertEquals(
      route("b [shape=box width=1.07 height=1.05]; a -> b:s [label=x]"),
      "e,38.52,5.3606 50.199,136.11 59.526,122.57 71.861,102.07 77.04,81.961 " +
        "85.422,49.423 100.49,30.426 77.04,6.3606 73.258,2.4796 58.838,-0.31899 " +
        "48.757,0.31899"
    )

  test("an arrow that starts at the top of a record cell"):
    assertEquals(
      route("""b [shape=record width=2 height=1 label="<f0> A|<f1> B|<f2> C"]; b:f1:n -> d [label=x]"""),
      "e,66.63,30.949 85.603,162.3 85.603,170.28 19.425,166.98 13.824,161.3 " +
        "-8.8013,138.36 1.2626,118.47 13.824,88.8 22.731,67.759 41.429,49.947 " +
        "57.538,37.583"
    )

  test("an arrow with no label, when another arrow has one"):
    assertEquals(
      route("b [shape=box width=1.07 height=1.05]; b:n -> d; b -> e [label=x]"),
      "e,39.964,33.72 63,165.4 63,173.96 95.544,170.53 101.52,164.4 124.97,140.33 " +
        "116.7,118.78 101.52,88.8 95.412,76.739 87.18,79.695 77,70.8 66.872,61.95 " +
        "56.424,51.387 47.714,42.116"
    )

  test("rankdir=LR"):
    assertEquals(
      route("rankdir=LR; b [shape=box width=1.07 height=1.05]; b:w -> d [label=x]"),
      "e,134.26,50.939 5.1825,37.8 -3.2205,37.8 0.16265,69.737 6.1825,75.6 " +
        "30.712,99.489 50.052,84.091 83.222,75.6 97.799,71.869 112.61,64.35 124.75,56.994"
    )

  test("ranksep=0.7"):
    assertEquals(
      route("""ranksep=0.7; b [shape=record width=2 height=1 label="<f0> A|<f1> B|<f2> C"]; b:f1:n -> d [label=x]"""),
      "e,69.586,32.948 85.174,176.3 85.174,192.25 24.596,186.66 13.395,175.3 " +
        "-24.896,136.47 28.021,73.553 61.547,40.637"
    )
