package org.jpablo.graphexplorer.graphviz

import munit.FunSuite

/** The label nodes of flat edges keep the order of the edges (`checkLabelOrder`, mincross.c:342).
  *
  * Without that step, the constraints of the x-coordinates can make a cycle. Then some nodes overlap, and the router of
  * `splines=ortho` stops ("-1 is out of bounds"). Corpus cases 531 and 532 compare the order with gv. gv cannot draw the
  * graphs below (it reports "trouble in init_rank", or an assertion stops it), so there is no golden for them. Here the
  * test is that the drawing is complete: no two nodes overlap, and each arrow has a path.
  */
class FlatLabelOrderSpec extends FunSuite:

  private final case class Box(name: String, left: Double, right: Double, y: Double)

  private def checkDrawing(dot: String): Unit =
    val result = Graphviz.renderFormats(dot, Seq("json0"))
    assertEquals(result.errors, Vector.empty)
    val json = ujson.read(result.output("json0"))
    val boxes = json("objects").arr.toVector.filter(_.obj.contains("pos")).map { o =>
      val Array(x, y) = o("pos").str.split(",").map(_.toDouble)
      val half        = o("width").str.toDouble * 72 / 2
      Box(o("name").str, x - half, x + half, y)
    }
    val overlaps =
      for
        (a, i) <- boxes.zipWithIndex
        b      <- boxes.drop(i + 1)
        if a.y == b.y && a.left < b.right && b.left < a.right
      yield (a.name, b.name)
    assertEquals(overlaps, Vector.empty)
    val arrows = json("edges").arr.toVector
    assert(arrows.nonEmpty)
    assert(arrows.forall(_.obj.contains("pos")), "an arrow has no path")

  // The two labels are in the wrong order, and they are the only two labels of
  // the group. gv skips such a group, because `isBackedge` has the wrong sign.
  // The order of the statements is important: it gives the node order.
  private val onlyWrongPairs = """
    n27->n33; n33->n37; n5->n33 [minlen=4,dir=both]; n28->n32; n31->n34; n36->n40; n27->n37; n7
    { rank=same
      n36->n37 [label="e82",dir=both]; n37->n38; n38->n39; n40->n38; n35->n32; n34->n40 }
    { rank=same
      n18->n19; n19->n20; n24->n25; n25->n26; n29->n28 [label="e15"]; n32->n31; n14->n19; n18->n27; n29->n14 }"""

  private val oneRank = """
    { rank=same
      n0->n3 [label="e1"]; n2->n6; n3->n4; n2->n3; n6->n7; n5->n6; n7->n5 [label="e4"]; n4->n5 }
    n2->n11; n10->n7"""

  for
    (name, body) <- List("two rank sets" -> onlyWrongPairs, "one rank set" -> oneRank)
    splines      <- List("ortho", "spline")
  do
    test(s"two labels in the wrong order, $name, splines=$splines: no overlap, and each arrow has a path"):
      checkDrawing(s"digraph G { splines=$splines\n$body }")

end FlatLabelOrderSpec
