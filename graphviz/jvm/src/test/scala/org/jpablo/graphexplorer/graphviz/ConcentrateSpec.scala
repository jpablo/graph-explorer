package org.jpablo.graphexplorer.graphviz

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.layout.{Arrow, Concentrate, LayoutNode, Order}

/** concentrate=true (conc.c dot_concentrate, class2.c IGNORED edges). The
  * corpus probes 316, 397–399c, 536–549 and 560–567 gate the output byte for byte.
  * These tests check the merged fast graph itself. */
class ConcentrateSpec extends FunSuite:

  private def graph(n: String) = OracleHarness.corpusGraph(n)

  test("concentrate off: the result is Order.order and there is no fast graph"):
    val g = graph("01-minimal")
    assert(Concentrate.fast(g).isEmpty)
    assertEquals(Concentrate.result(g), Order.order(g))

  test("316: mergevirtual deletes the merged vnodes and keeps one chain"):
    val g = graph("316-concentrate")
    val f = Concentrate.fast(g).get
    assert(f.deleted.nonEmpty)
    f.order.valuesIterator.flatten.foreach(n => assert(!f.deleted(n), n.name))
    // p's out-edges: one to q and one to the merged chain of p->r, p->s, p->t
    val p: LayoutNode = LayoutNode.Real("p")
    assertEquals(f.out(p).length, 2)
    // a merged fast edge carries the weights of several segments
    assert(f.out.valuesIterator.flatten.exists(_.merged.length > 1))

  test("397: IGNORED multi-edge and back edge, conc_opp_flag arrows"):
    val g   = graph("397-concentrate-back")
    val res = Order.order(g)
    val ix  = (t: String, h: String) => g.edges.indexWhere(e => e.tail == t && e.head == h)
    def dedge(i: Int) = g.edges.iterator.take(i).count(e => e.tail != e.head)
    val acSecond = g.edges.lastIndexWhere(e => e.tail == "a" && e.head == "c")
    assert(res.ignored(dedge(ix("b", "a"))))
    assert(res.ignored(dedge(acSecond)))
    assert(res.ignored(dedge(ix("d", "a"))))
    assert(res.concOpp(dedge(ix("a", "b"))))
    assertEquals(Concentrate.arrowFlags(g, ix("a", "b")), (Arrow.TypeNorm, Arrow.TypeNorm))
    assertEquals(Concentrate.arrowFlags(g, ix("c", "d")), (Arrow.TypeNone, Arrow.TypeNorm))
