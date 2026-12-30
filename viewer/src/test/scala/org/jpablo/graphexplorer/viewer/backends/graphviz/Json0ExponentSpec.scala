package org.jpablo.graphexplorer.viewer.backends.graphviz

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{getNodePos, Point, SimpleGraph}
import org.jpablo.graphexplorer.viewer.domUtils.parseSVG
import upickle.default.read

/** The `json0` of a drawing wider than 100000 points has values with an exponent (C `%.5g`): `1.0007e+05`. The
  * readers of the viewer accept it. The text comes from the Scala engine, in JavaScript: the corpus tests of the
  * engine run only on the JVM. The expected text is the one of viz-js, from graphviz/golden/471-wide-exponent.
  */
class Json0ExponentSpec extends FunSuite:

  private val wide =
    """digraph G {
      |  rankdir=LR
      |  label="root"
      |  a [width=1388.88]
      |  a -> r [id=ar, label=x, taillabel=t, headlabel=h]
      |  subgraph cluster_x {
      |    label=y
      |    r [shape=record, label="p|q"]
      |    c [xlabel=e]
      |  }
      |}""".stripMargin

  private lazy val rendered = ScalaGraphviz.renderFormats(wide, Seq("json0", "svg"))
  private lazy val json0    = rendered.output("json0")
  private lazy val graph    = read[SimpleGraph](json0)

  test("the engine writes an exponent in JavaScript too"):
    assert(json0.contains(""""bb": "0,0,1.0011e+05,185.8""""), json0)
    assert(json0.contains(""""tail_lp": "1e+05,57.4""""), json0)

  test("ClusterLabelRoom.labels reads the box and the label of a group"):
    val label = ClusterLabelRoom.labels(graph)("cluster_x")
    assertEquals(label.bounds, Some((100030.0, 32.8, 100100.0, 177.8)))
    assertEquals(label.center, Some(Point(100070, 165.4)))

  test("markLabelCenters puts the center of each label on the arrow"):
    val svg = parseSVG(rendered.output("svg")).ref
    Graphviz.markLabelCenters(svg, graph)
    val arrow = svg.querySelector("g.edge")
    def center(name: String) = arrow.getAttribute(s"data-gx-$name").split(',').toVector.map(_.toDouble)
    assertEquals(center("lp"), Vector(100020.0, -74.2))
    assertEquals(center("head-lp"), Vector(100040.0, -57.4))
    assertEquals(center("tail-lp"), Vector(100000.0, -57.4))

  test("preciseNodePositions replaces a position of five digits with the center of the shape"):
    val svg     = parseSVG(rendered.output("svg")).ref
    val rounded = getNodePos(graph)
    assertEquals(rounded("c"), Point(100070, 126.8))
    assertEquals(Graphviz.preciseNodePositions(svg, rounded)("c"), Point(100069.36, 126.8))
