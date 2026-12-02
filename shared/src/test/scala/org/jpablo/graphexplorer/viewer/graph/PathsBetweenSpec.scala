package org.jpablo.graphexplorer.viewer.graph

import munit.FunSuite
import org.jpablo.graphexplorer.viewer.models.*
import org.jpablo.graphexplorer.viewer.models.ViewerNode.nodeWithId

import scala.collection.immutable.VectorMap

/** `pathsBetweenGraph` keeps each node and each arrow on a directed path from one given node to another given node. */
class PathsBetweenSpec extends FunSuite:

  private def graph(arrows: (String, String)*): ViewerGraph =
    val ids = arrows.flatMap((s, t) => Seq(s, t)).distinct.map(NodeId(_))
    ViewerGraph(
      ViewerGraphElements(
        nodes = VectorMap(ids.map(id => nodeWithId(id))*),
        arrows = arrows.map((s, t) => Arrow(NodeId(s), NodeId(t))).map(a => a.id -> a).toMap
      )
    )

  private def ids(s: String*): Set[NodeId] = s.map(NodeId(_)).toSet

  private def pairs(g: ViewerGraph): Set[(String, String)] =
    g.arrowsSet.map(a => (a.source.toString, a.target.toString))

  // a -> b -> d, a -> c -> d, d -> e, x -> b, b -> y
  private val g = graph("a" -> "b", "b" -> "d", "a" -> "c", "c" -> "d", "d" -> "e", "x" -> "b", "b" -> "y")

  test("the paths from a to d keep each node and arrow on a path, and nothing else"):
    val p = g.pathsBetweenGraph(ids("a", "d"))
    assertEquals(p.nodeIds, ids("a", "b", "c", "d"))
    assertEquals(pairs(p), Set("a" -> "b", "b" -> "d", "a" -> "c", "c" -> "d"))

  test("the order of the two nodes does not matter"):
    assertEquals(g.pathsBetweenGraph(ids("d", "a")), g.pathsBetweenGraph(ids("a", "d")))

  test("two nodes with no path give only the two nodes"):
    val p = g.pathsBetweenGraph(ids("x", "c"))
    assertEquals(p.nodeIds, ids("x", "c"))
    assertEquals(pairs(p), Set.empty[(String, String)])

  test("a cycle on a path is kept"):
    val h = graph("a" -> "b", "b" -> "c", "c" -> "b", "c" -> "d")
    assertEquals(pairs(h.pathsBetweenGraph(ids("a", "d"))), Set("a" -> "b", "b" -> "c", "c" -> "b", "c" -> "d"))

  test("three nodes keep the paths between each pair"):
    val p = g.pathsBetweenGraph(ids("a", "d", "e"))
    assertEquals(p.nodeIds, ids("a", "b", "c", "d", "e"))
