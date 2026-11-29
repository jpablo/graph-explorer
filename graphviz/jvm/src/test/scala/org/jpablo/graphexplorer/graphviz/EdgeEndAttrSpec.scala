package org.jpablo.graphexplorer.graphviz

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.dotlang.DotParser
import org.jpablo.graphexplorer.graphviz.layout.{Cluster, Coord, Spline, Taper}
import org.jpablo.graphexplorer.graphviz.model.{AttrResolver, RGraph}

/** Edge attributes that change the ends of an edge: headclip/tailclip,
  * labelfloat, samehead/sametail, lhead/ltail, and style=tapered. The corpus
  * probes 328–334 gate the byte output. These tests state the rules. */
class EdgeEndAttrSpec extends FunSuite:

  private def graph(src: String): RGraph =
    AttrResolver.resolve(DotParser.parse(src).toOption.get)

  test("headclip=false: the spline ends at the head port point, not on the outline"):
    val g  = graph("digraph { a -> b [headclip=false] }")
    val ep = Spline.splinesEx(g)(0).ep.get
    val clipped = Spline.splinesEx(graph("digraph { a -> b }"))(0).ep.get
    // endpath (REGULAREDGE) moves the end 1pt into the node: the end is
    // ry - 1 = 17pt past the ellipse outline.
    assertEqualsDouble(ep.y - clipped.y, -17.0, 0.5)

  test("labelfloat=true: the label vnode keeps ND_rw = 1 (label_vnode)"):
    val g = graph("""digraph { a -> b [label="a long label" labelfloat=true] }""")
    assertEquals(Coord.labelVnodeRw(g).values.toList, List(1.0))
    assert(Coord.labelVnodeWidths(g).values.forall(_ > 1.0))

  test("samehead: the edges of one group end at the same point"):
    val g  = graph("digraph { a -> d [samehead=h]; b -> d [samehead=h]; c -> d [samehead=h] }")
    val ss = Spline.splinesEx(g)
    val eps = (0 to 2).map(i => ss(i).ep.get)
    assert(eps.forall(p => p.x == eps.head.x && p.y == eps.head.y), s"ends differ: $eps")

  test("lhead: the head arrow attaches on the border of the head cluster"):
    val g = graph("""digraph { compound=true
      subgraph cluster_b { b1 -> b2 }
      a -> b1 [lhead=cluster_b] }""")
    val ix = g.edges.indexWhere(e => e.tail == "a")
    val ep = Spline.splinesEx(g)(ix).ep.get
    val i  = Cluster.clusters(g).indexWhere(_.name == "cluster_b")
    val bb = Cluster.bbs(g)(i)
    assertEqualsDouble(ep.y, bb.ury, 1e-9)

  test("taper: the polygon starts at width w/2 and comes to a point at the end"):
    val line = Vector((0.0, 0.0), (0.0, 10.0), (0.0, 20.0), (0.0, 30.0))
    val poly = Taper.taper(line, Taper.radFunc(None, directed = true), 6.0)
    // 21 samples on side 1, one end point, 20 samples on side 2
    assertEquals(poly.length, 42)
    assertEqualsDouble(math.abs(poly.head._1), 3.0, 1e-9)
    assertEqualsDouble(poly(20)._2, 30.0, 1e-9)
    assertEqualsDouble(poly(20)._1, 0.0, 1e-9)

end EdgeEndAttrSpec
