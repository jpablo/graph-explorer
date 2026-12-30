package org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph

import munit.FunSuite
import upickle.default.read

/** Graphviz prints the values of `json0` with C `%.5g`. A value less than 0.0001 or of 100000 or more then has an
  * exponent. The readers accept it.
  */
class Json0ExponentSpec extends FunSuite:

  // A part of the json0 of graphviz/corpus/471-wide-exponent.dot, from viz-js. The edge end has the small value of
  // 470-small-value-exponent.dot.
  private val graph = read[SimpleGraph](
    """{
      |  "name": "G", "directed": true, "strict": false, "bb": "0,0,1.0011e+05,185.8",
      |  "_subgraph_cnt": 0,
      |  "objects": [
      |    {"_gvid": 0, "name": "a", "label": "\\N", "pos": "50000,65.8", "width": "1388.9", "height": "0.5"},
      |    {"_gvid": 1, "name": "r", "label": "\\N", "pos": "1.0007e+05,65.8", "width": "0.75", "height": "0.5"}
      |  ],
      |  "edges": [
      |    {"_gvid": 0, "tail": 0, "head": 1,
      |     "pos": "e,1.0004e+05,9.9509e-05 1e+05,65.8 1.0001e+05,65.8 1.0002e+05,65.8 1.0003e+05,-9.9509e-05"}
      |  ]
      |}""".stripMargin
  )

  test("getNodePos reads a position with an exponent"):
    assertEquals(getNodePos(graph), Map("a" -> Point(50000, 65.8), "r" -> Point(100070, 65.8)))

  test("getEdgePos reads each point with an exponent"):
    assertEquals(
      getEdgePos(graph),
      Map(
        "a->r" -> ArrowPosition(
          startPoint = Point(100000, 65.8),
          endPoint = Point(100040, 0.000099509),
          controlPoints = List(Point(100010, 65.8), Point(100020, 65.8), Point(100030, -0.000099509))
        )
      )
    )

  test("splines reads each point with an exponent"):
    val pos = graph.edges.get.head.pos.get
    assertEquals(
      ArrowPositionParser.splines(pos),
      Vector(Vector(Point(100000, 65.8), Point(100010, 65.8), Point(100020, 65.8), Point(100030, -0.000099509)))
    )
