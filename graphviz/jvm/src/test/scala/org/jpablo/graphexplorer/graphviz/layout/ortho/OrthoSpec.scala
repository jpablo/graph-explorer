package org.jpablo.graphexplorer.graphviz.layout.ortho

import org.jpablo.graphexplorer.graphviz.SmallStackSpec

/** Unit checks of the lib/ortho kernels. The byte-exact gate of the whole
  * router is the 313* corpus probes. */
class OrthoSpec extends munit.FunSuite:

  test("Rand48 gives the libc drand48 sequence after srand48(173)"):
    // values from a C program: srand48(173); drand48() three times
    val r = Partition.Rand48(173)
    assertEquals(r.next(), 0.81962743525309989)
    assertEquals(r.next(), 0.64405229463906721)
    assertEquals(r.next(), 0.8474539756226811)

  test("log2 is exact at powers of two"):
    assertEquals(Trapezoid.log2(1.0), 0.0)
    assertEquals(Trapezoid.log2(8.0), 3.0)
    assertEquals(Trapezoid.log2(1024.0), 10.0)
    assertEqualsDouble(Trapezoid.log2(20.0), 4.321928094887363, 1e-15)

  // A channel has one node for each segment, and its segments can be one long path (see SmallStackSpec).
  test("top_sort orders a long path in a small stack"):
    val n = 20000
    val g = RawGraph(n)
    (0 until n - 1).foreach(i => g.insertEdge(i, i + 1))
    SmallStackSpec.onSmallStack(g.topSort())
    assertEquals(g.topsortOrder.toVector, Vector.range(0, n))

  test("the partition of one node box covers the free space with 4 rectangles"):
    val bb    = BoxF(-46, -46, 46, 46)
    val rects = Partition.partition(Array(BoxF(-10, -10, 10, 10)), bb)
    val area  = rects.map(r => (r.urx - r.llx) * (r.ury - r.lly)).sum
    assertEquals(area, 92.0 * 92.0 - 20.0 * 20.0)
    assert(rects.forall(r => r.urx <= -10 || r.llx >= 10 || r.ury <= -10 || r.lly >= 10))

  test("an edge between two stacked nodes is one vertical segment"):
    val nodes = Vector(Ortho.Node(27, 90, 54, 36), Ortho.Node(27, 18, 54, 36))
    val edges = Vector(Ortho.Edge(0, 1, PointF(0, 0), PointF(0, 0)))
    val Vector(Some(pts)) = Ortho.orthoEdges(nodes, edges): @unchecked
    assertEquals(pts, Vector(PointF(27, 90), PointF(27, 90), PointF(27, 18), PointF(27, 18)))

  test("concentrate routes one edge for each node pair"):
    val nodes = Vector(Ortho.Node(27, 90, 54, 36), Ortho.Node(27, 18, 54, 36))
    val edges = Vector(Ortho.Edge(0, 1, PointF(0, 0), PointF(0, 0)), Ortho.Edge(1, 0, PointF(0, 0), PointF(0, 0)))
    val res = Ortho.orthoEdges(nodes, edges, concentrate = true)
    assert(res(0).isDefined)
    assert(res(1).isEmpty)
