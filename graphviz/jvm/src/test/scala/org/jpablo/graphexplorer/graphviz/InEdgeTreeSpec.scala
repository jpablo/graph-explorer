package org.jpablo.graphexplorer.graphviz.layout

import munit.ScalaCheckSuite
import org.scalacheck.Gen
import org.scalacheck.Prop.forAll

class InEdgeTreeSpec extends ScalaCheckSuite:

  private def treeOf(tails: Vector[Int]): InEdgeTree =
    val tree = InEdgeTree(tails(_))
    tails.indices.foreach { k => tree.touch(k); tree.insert(k) }
    tree

  property("find gives an edge with the given tail node, and None when there is no such edge"):
    forAll(Gen.listOf(Gen.choose(0, 6)), Gen.listOf(Gen.choose(0, 7))) { (ts, searches) =>
      val tails = ts.toVector
      val tree  = treeOf(tails)
      searches.foreach { t =>
        tree.find(t) match
          case Some(k) => assertEquals(tails(k), t)
          case None    => assert(!tails.contains(t))
      }
    }

  test("the last edge of a multi-edge is the nearest to the root"):
    assertEquals(treeOf(Vector(1, 1)).find(1), Some(1))

  test("an edge from another node changes which edge of a multi-edge is the nearest (549)"):
    // The edges 0 and 1 come from the node 1. The edge 2 comes from the node 0.
    assertEquals(treeOf(Vector(1, 1, 0)).find(1), Some(0))
