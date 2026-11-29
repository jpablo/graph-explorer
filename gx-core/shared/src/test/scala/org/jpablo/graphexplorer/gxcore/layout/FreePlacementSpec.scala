package org.jpablo.graphexplorer.gxcore.layout

import munit.FunSuite
import org.jpablo.graphexplorer.gxcore.layout.FreePlacement.{Box, Groups, Label, Pending}
import org.jpablo.graphexplorer.gxcore.model.LayoutPoint

/** The places that the app computes in a free layout (ADR 0004): the place of a node with no stored place (C1), and a
  * move that does not make two nodes touch (C2).
  */
class FreePlacementSpec extends FunSuite:

  private val grid = 9.0

  /** A default node of Graphviz: 54 by 36 points. */
  private def node(x: Double, y: Double): Box = Box.around(LayoutPoint(x, y), 54, 36)

  /** The group `cluster_a` with `a`, `b` and `c`, and a label of 48 by 17 points at the top. */
  private val clusterA = Groups(
    groupOf = Map("a" -> "cluster_a", "b" -> "cluster_a", "c" -> "cluster_a"),
    parent = Map.empty,
    labels = Map("cluster_a" -> Label(48, 17, top = true))
  )
  private val abc = Map("a" -> node(0, 0), "b" -> node(0, -90), "c" -> node(120, -45))

  // ------------------------------------------------------------ touch (C2)

  test("C2: two default nodes 54 points apart touch, and 63 points apart do not"):
    assert(FreePlacement.touch(node(0, 0), node(54, 0)), "54 points apart")
    assert(FreePlacement.touch(node(0, 0), node(60, 0)), "60 points apart")
    assert(!FreePlacement.touch(node(0, 0), node(63, 0)), "63 points apart")
    assertEquals(FreePlacement.touchingPair(Map("b" -> node(54, 0), "a" -> node(0, 0), "c" -> node(300, 0))), Some(("a", "b")))
    assertEquals(FreePlacement.touchingPair(Map("a" -> node(0, 0), "c" -> node(300, 0))), None)

  test("C2: a move that makes a node touch a still node goes to the nearest free place on the grid"):
    val (dx, dy) = FreePlacement.freeShift(Seq(node(54, 0)), Seq(node(0, 0)), grid)
    assert(dx % grid == 0 && dy % grid == 0, s"the shift is not on the grid: $dx, $dy")
    assert(!FreePlacement.touch(node(54 + dx, dy), node(0, 0)), s"the node still touches after the shift $dx, $dy")
    assert(math.hypot(dx, dy) <= 2 * grid, s"the shift is not the nearest free place: $dx, $dy")
    assertEquals(FreePlacement.freeShift(Seq(node(90, 0)), Seq(node(0, 0)), grid), (0.0, 0.0))

  test("C2: a block of nodes moves as one, and a node of the block can touch an other node of the block"):
    val block    = Seq(node(54, 0), node(108, 0))
    val (dx, dy) = FreePlacement.freeShift(block, Seq(node(0, 0), node(54, -45)), grid)
    block.foreach: b =>
      assert(!FreePlacement.touch(b.moved(dx, dy), node(0, 0)) && !FreePlacement.touch(b.moved(dx, dy), node(54, -45)), s"$b touches after $dx, $dy")

  // ------------------------------------------------------------ the place of a new node (C1)

  test("C1: the box of a group has the margin and the label band of the canvas"):
    val (full, content) = FreePlacement.groupBoxes(abc, clusterA)("cluster_a")
    assertEquals(content, Box(-27 - 8.0, -108 - 8.0, 147 + 8.0, 18 + 8.0))
    assertEquals(full, content.copy(y1 = content.y1 + 17 + 8))

  test("C1: a node outside the group, with a start inside the box of the group, goes outside of the box"):
    val places = FreePlacement.placeNew(abc, clusterA, Seq(Pending("end", LayoutPoint(40, -48), 54, 36)), grid)
    val box    = FreePlacement.groupBoxes(abc, clusterA)("cluster_a")._1
    val at     = places("end")
    assert(!Box.around(at, 54, 36).intersects(box), s"the node at $at is in the box $box")
    assert(at.x % grid == 0 && at.y % grid == 0, s"the place is not on the grid: $at")
    // The nearest free place: below the box, near the start.
    assert(math.abs(at.x - 40) <= 2 * grid, s"the place is not near the start: $at")

  test("C1: a node of the group, with a start outside the box, goes inside the box of its group"):
    val groups = clusterA.copy(groupOf = clusterA.groupOf + ("d" -> "cluster_a"))
    val at     = FreePlacement.placeNew(abc, groups, Seq(Pending("d", LayoutPoint(400, 300), 54, 36)), grid)("d")
    val inner  = FreePlacement.groupBoxes(abc, clusterA)("cluster_a")._2
    assert(inner.holds(Box.around(at, 54, 36)), s"the node at $at is not in the box $inner")
    abc.values.foreach(m => assert(!FreePlacement.touch(Box.around(at, 54, 36), m), s"the node at $at touches $m"))

  test("C1: a node of a new group goes where the box of its group covers no other node"):
    val groups = Groups(Map("x" -> "cluster_x"), Map.empty, Map("cluster_x" -> Label(80, 17, top = true)))
    val nodes  = Map("a" -> node(0, 0))
    val at     = FreePlacement.placeNew(nodes, groups, Seq(Pending("x", LayoutPoint(0, -54), 54, 36)), grid)("x")
    val box    = FreePlacement.groupBoxes(nodes + ("x" -> Box.around(at, 54, 36)), groups)("cluster_x")._1
    assert(!box.intersects(node(0, 0)), s"the new box $box covers the node a, with x at $at")

  test("C1: two new nodes do not touch each other"):
    val places = FreePlacement.placeNew(Map.empty, Groups.empty, Seq(Pending("p", LayoutPoint(0, 0), 54, 36), Pending("q", LayoutPoint(10, 0), 54, 36)), grid)
    assert(!FreePlacement.touch(Box.around(places("p"), 54, 36), Box.around(places("q"), 54, 36)), s"$places")

end FreePlacementSpec
