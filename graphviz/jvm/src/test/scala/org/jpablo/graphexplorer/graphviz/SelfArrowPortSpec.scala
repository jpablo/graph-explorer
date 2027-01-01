package org.jpablo.graphexplorer.graphviz

import munit.{FunSuite, Location}
import org.jpablo.graphexplorer.graphviz.dotlang.DotParser
import org.jpablo.graphexplorer.graphviz.model.AttrResolver
import org.jpablo.graphexplorer.graphviz.output.Output

/** Self arrows with ports: `makeSelfEdge` and `selfRightSpace` (splines.c).
  *
  * The sides of the two ports select the side of the loop. Only a loop on the
  * right side reserves space, so the node box does not grow for the others.
  *
  * The expected numbers come from viz-js 3.14.0 (Graphviz 13.0.1).
  */
class SelfArrowPortSpec extends FunSuite:

  private val record = """r [shape=record label="<f0> A|<f1> B"]"""

  private val table =
    """t [shape=none label=<<table><tr><td port="f0">AA</td></tr><tr><td port="f1">BBB</td></tr>""" +
      """<tr><td port="f2">C</td></tr></table>>]"""

  /** The parts of the json0 output that a self arrow changes. */
  private case class Drawing(bb: String, nodes: Vector[String], arrows: Vector[String], labels: Vector[String])

  private def draw(body: String)(using Location): Drawing =
    val graph = AttrResolver.resolve(DotParser.parse(s"digraph G { $body }").fold(fail(_), identity))
    val json  = ujson.read(Output.json0(graph))
    val edges = json("edges").arr.toVector
    Drawing(
      json("bb").str,
      json("objects").arr.flatMap(_.obj.get("pos")).map(_.str).toVector,
      // An arrow with no route has no `pos`.
      edges.map(_.obj.get("pos").fold("")(_.str)),
      edges.flatMap(_.obj.get("lp")).map(_.str)
    )

  private def check(name: String, body: String)(bb: String, nodes: String*)(arrows: String*)(labels: String*)(using Location): Unit =
    test(s"$name: $body"):
      assertEquals(draw(body), Drawing(bb, nodes.toVector, arrows.toVector, labels.toVector))

  private val recordWest = "e,18,18.5 18,18.5 12,27.75 0,27.75 0,18.5 0,13.008 4.2305,10.777 8.9236,11.806"

  check("left, record", s"$record; r:w -> r:w")("0,0,72,37", "45,18.5")(recordWest)()

  check("left, attributes", s"$record; r -> r [tailport=w headport=w]")("0,0,72,37", "45,18.5")(recordWest)()

  check("left, no space on the right", "a:w -> a:w; {rank=same a b}")("0,0,144,36", "45,18", "117,18")(
    "e,17.747,18 17.747,18 12,27 0,27 0,18 0,12.797 4.0107,10.602 8.5053,11.415"
  )()

  check("left, label", """a:w -> a:w [label="left"]""")("0,0,90.655,36", "63.655,18")(
    "e,36.402,18 36.402,18 30.655,27 18.655,27 18.655,18 18.655,12.797 22.666,10.602 27.161,11.415"
  )("9.3276,18")

  check("bottom", "a:s -> a:s")("0,0,54,54", "27,36")(
    "e,27,17.679 27,17.679 36,12 36,0 27,0 21.797,0 19.602,4.0107 20.415,8.4922"
  )()

  check("bottom, label", """a:s -> a:s [label="low"]""")("0,0,54,70.8", "27,52.8")(
    "e,27,34.479 27,34.479 36,28.8 36,16.8 27,16.8 21.797,16.8 19.602,20.811 20.415,25.292"
  )("27,8.4")

  check("top", "a:n -> a:n")("0,0,54,54", "27,18")(
    "e,27,36.321 27,36.321 36,42 36,54 27,54 21.797,54 19.602,49.989 20.415,45.508"
  )()

  check("top, from left to right", "a:w -> a:e")("0,0,77.218,54", "38.86,18")(
    "e,66.113,18 11.607,18 -6.1401,30 -6.1401,54 38.86,54 75.422,54 82.278,38.156 74.044,25.778"
  )()

  check("right, from the ports", "a:e -> a:e; {rank=same a b}")("0,0,144,36", "27,18", "117,18")(
    "e,54.253,18 54.253,18 60,27 72,27 72,18 72,12.797 67.989,10.602 63.495,11.415"
  )()

  check("right, from top to bottom", "a:n -> a:s")("0,0,72,47.796", "27,23.861")(
    "e,27,5.5399 27,42.181 42,51.181 72,51.181 72,23.861 72,2.0894 52.95,-2.3329 37.62,1.3231"
  )()

  check("LR", "rankdir=LR; a:w -> a:w")("0,0,81,36", "54,18")(
    "e,26.747,18 26.747,18 18,27 0,27 0,18 0,11.742 8.7023,9.8355 16.946,12.28"
  )()

  // dot_splines_ makes one group of the loops of a node that have equal ports.
  // A loop with no port compares the ports of the first loop of the node. So
  // it can share the group of that loop, and the group then goes to the right,
  // from the center of the node.
  check("a loop with no port takes the first loop to its group", "a:w -> a:w; a -> a")("0,0,90,36", "27,18")(
    "e,27,18 27,18 48,27 90,27 90,18 90,10.371 59.822,9.2089 37.837,14.513",
    "e,53.795,14.632 53.795,21.368 63.78,21.478 72,20.355 72,18 72,16.638 69.253,15.689 65.005,15.151"
  )()

  check("each group has its own side", "a:e -> a:e; a:w -> a:w; a:s -> a:s; a:w -> a:w")("0,0,108,54", "63,36")(
    "e,90.253,36 90.253,36 96,45 108,45 108,36 108,30.797 103.99,28.602 99.495,29.415",
    "e,35.747,36 35.747,36 30,40.5 18,40.5 18,36 18,33.68 21.19,32.556 25.069,32.628",
    "e,63,17.679 63,17.679 72,12 72,0 63,0 57.797,0 55.602,4.0107 56.415,8.4922",
    "e,35.747,36 35.747,36 24,45 0,45 0,36 0,29.18 13.783,27.528 25.571,31.045"
  )()

  // selfRightSpace reserves 18 points and the label. With `nodesep=1`, the
  // loop is 72 points wide, so only the label box (updateBB) gives this bb.
  check("the label makes the graph box larger", "nodesep=1; a:e -> a:e [label=wide]")("0,0,153.21,36", "27,18")(
    "e,54.253,18 54.253,18 78,27 126,27 126,18 126,10.23 90.228,9.1682 65.168,14.813"
  )("139.61,18")

  // edgecmp puts the loops with no port of all the nodes first. The loop of
  // `d` is then between the two loops of `b`, and `b` has two groups.
  check("a loop of another node separates a group", "b -> b [headport=n]; b -> b; d -> d")(
    "0,0,180,42.271", "27,18", "135,18"
  )(
    "e,27,36.321 52.896,12.188 63.282,12.858 72,17.371 72,27.16 72,41.632 52.95,44.571 37.62,40.614",
    "e,52.443,11.309 52.443,24.691 63.028,25.152 72,22.922 72,18 72,15.001 68.668,13.001 63.67,12.001",
    "e,160.44,11.309 160.44,24.691 171.03,25.152 180,22.922 180,18 180,15.001 176.67,13.001 171.67,12.001"
  )()

  // A port with no compass point has all the sides of its cell. The cells of
  // a record with one row have a top side and a bottom side.
  check("top, cells of a record", s"$record; r:f0 -> r:f1")("0,0,54,55.5", "27,18.5")(
    "e,45.906,36.776 7.9289,36.776 8.1052,46.574 13.465,55.5 26.917,55.5 34.904,55.5 40.039,52.353 42.929,47.745"
  )()

  // `_` on a node with no cells has all the sides, also with `defined = false`.
  check("top, all the sides", "a:_ -> a:w")("0,0,60.029,54", "33.029,18")(
    "e,5.7758,18 38.638,35.782 38.437,45.315 33.014,54 19.402,54 2.2557,54 -1.897,40.217 1.014,28.319"
  )()

  // set_ycoords (position.c) reads the height of the labels of the loops.
  check("a label that is higher than the node", """a -> a [label="1\n2\n3\n4"]; a -> b""")(
    "0,0,79,140.2", "27,106.6", "27,18"
  )(
    "e,50.153,97.12 50.153,116.08 61.7,117.39 72,114.23 72,106.6 72,101.59 67.564,98.509 61.251,97.352",
    "e,27,36.37 27,88.491 27,76.824 27,61.095 27,47.552"
  )("75.5,106.6")

  // The label of `a -> d` adds the rank -1. The height of the loop does not
  // read the distance to that rank.
  check("the rank of a flat label", """a -> d [label="x"]; a -> m; d -> d; {rank=same a m d}""")(
    "0,0,234,80.4", "27,18", "189,18", "117,18"
  )(
    "e,174.9,33.573 44.547,31.975 59.501,42.934 82.076,57.316 104.5,63.4 127.01,69.508 150.18,55.343 166.56,41.259",
    "e,89.622,18 54.422,18 62.397,18 70.372,18 78.347,18",
    "e,214.44,11.309 214.44,24.691 225.03,25.152 234,22.922 234,18 234,15.001 230.67,13.001 225.67,12.001"
  )("108,62.4")

  // The constraints of a flat label read ND_rw before the space of the loops.
  check("the x of a flat label", """a -> c [label="x"]; a -> b; a -> a; a -> a; {rank=same a b c}""")(
    "0,0,252,80.4", "27,18", "225,18", "153,18"
  )(
    "e,208.65,32.674 46.904,30.7 65.588,41.816 94.743,57.138 122.5,63.4 150.07,69.621 179.35,54.171 199.52,39.637",
    "e,125.56,18 54.07,18 74.084,18 94.098,18 114.11,18",
    "e,53.795,14.632 53.795,21.368 63.78,21.478 72,20.355 72,18 72,16.638 69.253,15.689 65.005,15.151",
    "e,52.885,11.977 52.885,24.023 71.479,25.984 90,23.977 90,18 90,13.237 78.239,10.995 64.052,11.273"
  )("126,62.4")

  check("the label of an arrow after a loop", """a -> a; a -> b [label="a wide label"]""")(
    "0,0,94.635,124.8", "27,106.8", "27,18"
  )(
    "e,51.532,98.605 51.532,114.99 62.508,115.78 72,113.04 72,106.8 72,102.9 68.292,100.37 62.832,99.209",
    "e,27,36.41 27,88.651 27,76.958 27,61.192 27,47.618"
  )("60.817,62.4")

  // The point of `t:ne` changes with the last bit of the height of the table.
  check("the height of a table", s"$table; t -> t:ne")("0,0,74.014,86.4", "28.007,43.2")(
    "e,55.77,70.963 55.857,28.593 65.859,29.925 74.014,38.786 74.014,57.082 74.014,85.356 66.394,91.099 60.139,81.336"
  )()

  // Each group puts the main arrow in the place of its first arrow. So the
  // first loop gets two beziers, and the second loop gets none.
  check("curved, two groups", "splines=curved; b -> b:nw; b -> b")("0,0,72,36", "27,18")(
    "e,11.983,33.017 11.7,32.712 11.745,32.764 11.791,32.815 11.838,32.866;" +
      "e,11.983,33.017 12.288,33.3 12.236,33.255 12.185,33.209 12.134,33.162",
    ""
  )()

  // The route of `a` makes the graph box larger, and `b` bends away from the
  // center of that box.
  check("curved, the box grows", "splines=curved; a -> a [headport=s]; b -> b [headport=se]")(
    "0,0,162,36.122", "27,18.122", "117,18.122"
  )(
    "e,27,-0.19878 26.833,0.1957 26.861,0.13097 26.888,0.065743 26.916,0",
    "e,132.02,3.105 131.86,3.4185 131.89,3.367 131.91,3.3152 131.94,3.263"
  )()
