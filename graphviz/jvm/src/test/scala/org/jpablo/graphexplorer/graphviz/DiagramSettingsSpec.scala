package org.jpablo.graphexplorer.graphviz

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.dotlang.DotParser
import org.jpablo.graphexplorer.graphviz.layout.{EdgeType, ShapeName}
import org.jpablo.graphexplorer.graphviz.model.{AttrResolver, RGraph}
import org.jpablo.graphexplorer.graphviz.output.{Output, Svg}

/** The diagram-level settings `splines=curved`, `splines=none`, the root
  * `labeljust` and the node `group`. The expected lines come from viz-js 3.14
  * (Graphviz 13.0.1). The corpus probes 314, 315, 317 and 332 gate the full
  * outputs. These cases add cycles, parallel edges, back edges, flat edges,
  * rankdir and clusters. */
class DiagramSettingsSpec extends FunSuite:

  private def graph(dot: String): RGraph = AttrResolver.resolve(DotParser.parse(dot).toOption.get)

  private def check(name: String, dot: String, lines: Seq[String]): Unit =
    test(s"$name: json0 has the Graphviz 13.0.1 lines"):
      val js = Output.json0(graph(dot))
      lines.foreach(l => assert(js.contains(l), s"$name: no line $l in\n$js"))

  test("setEdgeType: each value, without case and with its spaces"):
    def of(v: String) = EdgeType.of(graph(s"digraph { splines=\"$v\"; a -> b }"))
    assertEquals(EdgeType.of(graph("digraph { a -> b }")), EdgeType.Spline)
    for (v, et) <- Seq(
        "" -> EdgeType.None, "NONE" -> EdgeType.None,
        "no" -> EdgeType.Line, "False" -> EdgeType.Line, "LINE" -> EdgeType.Line, "0x" -> EdgeType.Line,
        "Curved" -> EdgeType.Curved, "ORTHO" -> EdgeType.Ortho,
        "PolyLine" -> EdgeType.Polyline, "Compound" -> EdgeType.Compound,
        "true" -> EdgeType.Spline, "7" -> EdgeType.Spline, "other" -> EdgeType.Spline,
        " line" -> EdgeType.Spline, "polyline " -> EdgeType.Spline
      )
    do assertEquals(of(v), et, s"splines=\"$v\"")

  test("bind_shape: the name is exact, and an unknown name is a box"):
    for (v, name) <- Seq(
        "" -> "ellipse", "Mrecord" -> "Mrecord", "star" -> "star",
        "mrecord" -> "box", "Star" -> "box", "POINT" -> "box", "other" -> "box", "star " -> "box"
      )
    do assertEquals(ShapeName(v): String, name, s"shape=\"$v\"")

  test("splines=none: no pos, and a labelled edge keeps an empty group"):
    val g   = graph("digraph G { splines=none; a -> b; b -> c [label=x]; c -> d [label=y style=invis] }")
    val js  = Output.json0(g)
    assert(!js.contains("\"pos\": \"e,"), js)
    assert(!js.contains("\"lp\""), js)
    val svg = Svg.svg(g)
    assert(!svg.contains("<!-- a&#45;&gt;b -->"), svg)
    assert(svg.contains("<g id=\"edge2\" class=\"edge\">\n<title>b&#45;&gt;c</title>\n</g>\n"), svg)
    assert(svg.contains("<!-- c&#45;&gt;d -->\n") && !svg.contains("id=\"edge3\""), svg)
    assert(!svg.contains("<path"), svg)

  check("c1-cycle",
    """digraph G {
  splines=curved
  a -> b -> c -> a; c -> d; d -> b; a -> d
}""",
    Seq(
      """"bb": "0,0,110.16,252"""",
      """"pos": "e,35.043,179.63 62.244,221.4 53.262,214.49 48.157,207.04 39.767,189.67"""",
      """"pos": "e,54.868,103.69 33.211,144.2 38.938,128.07 42.686,118.93 47.454,112.07"""",
      """"pos": "e,81.028,107.41 88.029,216.05 103.13,170.35 103.67,158.71 85.707,117.84"""",
      """"pos": "e,76.812,36.259 75.046,71.945 76.258,60.94 76.966,53.43 77.17,47.492"""",
      """"pos": "e,60.949,34.345 25.203,143.62 20.97,97.462 23.598,86.173 54.215,43.609"""",
      """"pos": "e,80.816,35.721 88.409,216.08 117.36,134.68 118.12,121.71 85.222,45.814""""
    ))
  check("c2-parallel",
    """digraph G {
  splines=curved
  a -> b; a -> b; a -> b; b -> c; c -> a
}""",
    Seq(
      """"bb": "0,0,81,180"""",
      """"pos": "e,38.582,106.61 38.602,145.3 40.386,137.12 40.912,127.06 40.181,117.76"""",
      """"pos": "e,27,108.41 27,143.83 27,136.55 27,127.98 27,119.83"""",
      """"pos": "e,15.418,106.61 15.398,145.3 13.614,137.12 13.088,127.06 13.819,117.76"""",
      """"pos": "e,44.884,35.345 32.387,72.12 36.087,59.91 38.622,51.805 40.828,45.581"""",
      """"pos": "e,57.931,36.119 37.019,145.09 64.056,99.064 67.873,87.289 60.191,47.257""""
    ))
  check("c4-undirected-label",
    """graph G {
  splines=curved
  a -- b; b -- c; c -- a; a -- d [label=lab]; d -- e; b -- e
}""",
    Seq(
      """"bb": "0,0,177,197.8"""",
      """"pos": "82.141,161.69 84.206,149.58 83.529,139.23 80.109,109.21"""",
      """"pos": "68.633,73.644 55.973,50.309 50.388,40.928 43.106,32.944"""",
      """"pos": "64.962,163.79 23.663,112.7 20.853,102.9 25.629,36.352"""",
      """"lp": "138.55,135.4"""",
      """"pos": "99.329,168.39 124.22,154.29 129.82,145.65 143.54,108.68"""",
      """"pos": "145.19,73.106 138.43,48.952 134.37,41.23 120.1,30.739"""",
      """"pos": "82.146,72.93 86.896,52.412 89.253,43.354 92.483,35.391""""
    ))
  check("c5-flat",
    """digraph G {
  splines=curved
  {rank=same; a -> b [label=fl]}; a -> c; b -> c; c -> d -> e; e -> c
}""",
    Seq(
      """"bb": "0,0,144,255"""",
      """"lp": "74,0"""",
      """"pos": "e,93.349,246.1 50.665,246.11 63.689,250.59 71.816,251.64 82.547,249.26"""",
      """"pos": "e,62.045,181.39 39.963,220.69 44.701,213.97 49.012,206.39 56.933,191.24"""",
      """"pos": "e,80.163,181.34 103.46,221.21 98.345,214.46 93.849,206.87 85.534,191.41"""",
      """"pos": "e,48.056,109.06 59.667,147.14 56.2,140.66 53.893,133.55 50.63,120.07"""",
      """"pos": "e,59.763,34.675 48.07,72.879 51.002,60.017 53.083,51.649 55.248,45.243"""",
      """"pos": "e,78.023,35.655 77.979,146.45 96.384,99.594 97.762,87.868 82.114,46.27""""
    ))
  check("l1-right-lr",
    """digraph G {
  label="Right title here"; labeljust=r; labelloc=t
  rankdir=LR
  a -> b; a -> c
}""",
    Seq(
      """"bb": "0,0,144,114.8"""",
      """"lp": "94.01,102.4"""",
      """"pos": "e,91.983,64.631 52.046,52.378 60.971,55.116 71.285,58.281 80.99,61.258"""",
      """"pos": "e,91.983,25.369 52.046,37.622 60.971,34.884 71.285,31.719 80.99,28.742""""
    ))
  check("l3-html-bt",
    """digraph G {
  label=<<b>bold</b> title>; labeljust=right; rankdir=BT
  a -> b; a -> c; a -> d
}""",
    Seq(
      """"bb": "0,0,198,132.8"""",
      """"lp": "164.13,12.4"""",
      """"pos": "e,41.899,99.315 84.082,58.304 74.235,67.877 61.139,80.61 49.974,91.464"""",
      """"pos": "e,99,96.696 99,61.103 99,68.393 99,77.074 99,85.264"""",
      """"pos": "e,156.1,99.315 113.92,58.304 123.77,67.877 136.86,80.61 148.03,91.464""""
    ))
  check("g1-lr",
    """digraph G {
  rankdir=LR
  node [group=main]; s; t; u; v
  node [group=""]
  s -> a -> t; s -> b -> t; s -> t; t -> u -> v; t -> c -> v; b -> c; a -> u
}""",
    Seq(
      """"bb": "0,0,414,136"""",
      """"pos": "e,94.99,107.02 48.855,82.901 59.626,88.532 72.984,95.514 84.942,101.77"""",
      """"pos": "e,184.99,82.983 138.85,107.1 149.63,101.47 162.98,94.486 174.94,88.235"""",
      """"pos": "e,94.99,36.983 48.855,61.099 59.626,55.468 72.984,48.486 84.942,42.235"""",
      """"pos": "e,184.99,61.017 138.85,36.901 149.63,42.532 162.98,49.514 174.94,55.765"""",
      """"pos": "e,179.63,72 54.265,72 84.369,72 133.96,72 168.21,72"""",
      """"pos": "e,269.62,72 234.4,72 241.89,72 250.18,72 258.2,72"""",
      """"pos": "e,359.62,72 324.4,72 331.89,72 340.18,72 348.2,72"""",
      """"pos": "e,276.52,29.951 227.53,60.016 239.15,52.885 254.11,43.705 267.08,35.745"""",
      """"pos": "e,366.52,60.049 317.53,29.984 329.15,37.115 344.11,46.295 357.08,54.255"""",
      """"pos": "e,269.63,19.185 144.26,24.82 174.37,23.467 223.96,21.238 258.21,19.698"""",
      """"pos": "e,274.97,82.716 144.21,115.58 168,112.95 203.85,107.88 234,99 244.23,95.986 255,91.713 264.65,87.453""""
    ))
  check("g2-cluster-flat",
    """digraph G {
  subgraph cluster_x { a [group=k]; b [group=k]; a -> b; a -> z }
  b -> c [weight=3]; c [group=k]; z -> c; {rank=same; c -> w [label=f]} w [group=k]; c -> q; q [group=k] x -> q; x -> a
}""",
    Seq(
      """"bb": "0,0,188,328"""",
      """"pos": "e,43,182.03 43,218.81 43,211.23 43,202.1 43,193.54"""",
      """"pos": "e,100.2,179.59 57.57,221.63 67.459,211.88 80.74,198.78 92.039,187.64"""",
      """"pos": "e,43,109.03 43,145.81 43,138.23 43,129.1 43,120.54"""",
      """"pos": "e,57.796,106.59 100.43,148.63 90.541,138.88 77.26,125.78 65.961,114.64"""",
      """"lp": "88,102.4"""",
      """"pos": "e,105.68,91 70.492,91 77.994,91 86.265,91 94.267,91"""",
      """"pos": "e,43,36.029 43,72.813 43,65.226 43,56.101 43,47.539"""",
      """"pos": "e,69.934,20.358 136.9,299.11 158.41,287.72 188,266.82 188,238 188,238 188,238 188,90 188,42.372 124.12,26.69 81.157,21.529"""",
      """"pos": "e,57.796,252.59 100.43,294.63 90.541,284.88 77.26,271.78 65.961,260.64""""
    ))

  // poly_gencode and output.c read ND_lw + ND_rw. With splines=none (or
  // curved) in TB, ND_rw keeps the self-loop space: the json0 width grows,
  // and the drawn polygon or ellipse stretches in x. A record and a point
  // do not stretch.
  test("splines=none: a self-loop node keeps the self-loop space in its width"):
    val g = graph("""digraph G {
  splines=none
  r [shape=record label="{x|y}"]; r -> r; r -> p
  p [shape=point]; p -> p
  t [shape=triangle style=filled fillcolor="red:blue"]; p -> t; t -> t; t -> t [label=two]
  w [style=wedged fillcolor="red:green"]; t -> w; w -> w
  m [shape=box style=rounded]; w -> m; m -> m
}""")
    val widths = """"width": "[^"]*"""".r.findAllIn(Output.json0(g)).toVector
    assertEquals(widths, Vector(""""width": "1"""", """"width": "0.3"""", """"width": "1.5539"""", """"width": "1"""", """"width": "1""""))
    val svg = Svg.svg(g)
    assert(svg.contains("""<polygon fill="none" stroke="black" points="0.44,-273.7 0.44,-323.3 54.44,-323.3 54.44,-273.7 0.44,-273.7"/>"""), svg)
    assert(svg.contains("""<ellipse fill="black" stroke="black" cx="27.44" cy="-234.4" rx="1.8" ry="1.8"/>"""), svg)
    assert(svg.contains("""<polygon fill="url(#node3_l_0)" stroke="black" points="27.44,-195.6 -28.5,-158.4 83.38,-158.4 27.44,-195.6"/>"""), svg)
    assert(svg.contains("""<ellipse fill="none" stroke="black" cx="27.44" cy="-91" rx="36" ry="18"/>"""), svg)
    assert(svg.contains("""<path fill="none" stroke="black" d="M51.44,-36C51.44,-36 3.44,-36 3.44,-36 -2.56,-36 -8.56,-30 -8.56,-24 -8.56,-24 -8.56,-12 -8.56,-12 -8.56,-6 -2.56,0 3.44,0 3.44,0 51.44,0 51.44,0 57.44,0 63.44,-6 63.44,-12 63.44,-12 63.44,-24 63.44,-24 63.44,-30 57.44,-36 51.44,-36"/>"""), svg)

  test("splines=curved, rankdir=LR: translate_drawing resets the width"):
    val js = Output.json0(graph("digraph { splines=curved; rankdir=LR; a -> a; a -> b }"))
    assert(!js.contains(""""width": "1""""), js)

end DiagramSettingsSpec
