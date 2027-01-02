package org.jpablo.graphexplorer.graphviz

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.dotlang.DotParser
import org.jpablo.graphexplorer.graphviz.layout.{NodeSize, Polygon, ShapeName}
import org.jpablo.graphexplorer.graphviz.model.{AttrResolver, RGraph, RNode}
import org.jpablo.graphexplorer.graphviz.output.Svg

/** The node shape geometry of poly_init, poly_gencode, point_init and
  * point_gencode (lib/common/shapes.c) for the box family, the special-corner
  * shapes and the point shape. The corpus probes 318–326 gate the full
  * output; these tests show each rule alone. */
class PolyShapeGeometrySpec extends FunSuite:

  private def graph(dot: String): RGraph =
    AttrResolver.resolve(DotParser.parse(dot).toOption.get)

  private def node(g: RGraph, id: String): RNode =
    g.nodes.find(_.id == id).getOrElse(fail(s"no node $id"))

  test("an axis-aligned box keeps exact mirror symmetry (poly_init isBox)"):
    val g = graph("digraph { a [shape=box label=\"abc\"] }")
    val p = NodeSize.polygon(node(g, "a"), g).getOrElse(fail("box has no polygon"))
    val v = p.vertices
    assertEquals(v(1), (-v(0)._1, v(0)._2))
    assertEquals(v(2), (-v(0)._1, -v(0)._2))
    assertEquals(v(3), (v(0)._1, -v(0)._2))

  test("orientation on a box makes a rotated polygon that is not a box"):
    val g = graph("digraph { a [shape=box orientation=30] }")
    val d = NodeSize.polyDescOf(node(g, "a")).getOrElse(fail("no descriptor"))
    assert(!d.isBox)
    val p = NodeSize.polygon(node(g, "a"), g).get
    // the rotated corners are not mirror images in x
    assertNotEquals(p.vertices(1)._1, -p.vertices(0)._1)

  test("the box family has the C descriptors"):
    assertEquals(Polygon.boxDescOf(ShapeName("plaintext")).map(_.peripheries), Some(0))
    assertEquals(Polygon.boxDescOf(ShapeName("note")).map(_.shape), Some(1))
    assertEquals(Polygon.boxDescOf(ShapeName("Msquare")).map(d => (d.regular, d.diagonals)), Some((true, true)))
    assertEquals(Polygon.boxDescOf(ShapeName("underline")).map(_.underline), Some(true))
    assertEquals(Polygon.boxDescOf(ShapeName("triangle")), None)

  test("point_init adds GAP to the radius of each extra periphery"):
    val g = graph("digraph { p [shape=point peripheries=3] }")
    val r = NodeSize.pointRadii(node(g, "p"))
    assertEquals(r.size, 3)
    assertEqualsDouble(r(0), 1.8, 1e-9)
    assertEqualsDouble(r(2), 9.8, 1e-9)
    val sz = NodeSize.nodeSize(node(g, "p"), g).get
    assertEqualsDouble(sz.widthPt.value, 19.6, 1e-9)

  test("point_gencode fills the innermost periphery only, with fillcolor"):
    val svg = Svg.svg(graph("digraph { p [shape=point fillcolor=red peripheries=2] }"))
    assert(svg.contains("""<ellipse fill="red" stroke="black""""), svg)
    assert(svg.contains("""<ellipse fill="none" stroke="black""""), svg)

  test("a peripheries=2 note draws round_corners on each periphery"):
    val svg = Svg.svg(graph("digraph { n [shape=note peripheries=2] }"))
    // DOGEAR: one polygon and two polylines for each periphery
    assertEquals("<polygon fill=\"none\" stroke=\"black\"".r.findAllIn(svg).size, 2)
    assertEquals("<polyline".r.findAllIn(svg).size, 4)

  test("style=rounded rounds a non-box polygon"):
    val svg = Svg.svg(graph("digraph { t [shape=triangle style=rounded] }"))
    assert(svg.contains("<path fill=\"none\" stroke=\"black\" d=\"M"), svg)

  test("labelloc=t on a polygon uses the spare height of the shape"):
    val g  = graph("digraph { t [shape=triangle labelloc=t height=1.2] }")
    val t  = node(g, "t")
    val p  = NodeSize.polygon(t, g).get
    // space.y = dimen.y + (bb.y - min_bb.y) > the padded label height
    assert(NodeSize.labelSpaceY(t, g) > 14 * 1.2 + 8, p.toString)

end PolyShapeGeometrySpec
