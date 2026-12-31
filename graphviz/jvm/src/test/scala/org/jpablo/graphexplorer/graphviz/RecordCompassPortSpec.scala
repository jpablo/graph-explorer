package org.jpablo.graphexplorer.graphviz

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.dotlang.DotParser
import org.jpablo.graphexplorer.graphviz.model.AttrResolver
import org.jpablo.graphexplorer.graphviz.output.Output

/** A port with only a compass point, for example `r:w`.
  *
  * cgraph keeps the port of an arrow end as one string. `chkPort` (utils.c)
  * cuts it at the first `:` and gives the first part to `record_port` or
  * `poly_port` (shapes.c). These functions look for a cell with that name.
  * Only when no cell has the name do they read it as a compass point of the
  * node. The result has one point `p`, and each step of the layout reads it:
  * the order of the nodes, the x coordinates, and the route.
  *
  * The expected numbers come from viz-js 3.14.0 (Graphviz 13.0.1).
  */
class RecordCompassPortSpec extends FunSuite:

  private val record = """r [shape=record label="<f0> A|<f1> B|<f2> C"]"""

  private def json0(body: String): ujson.Value =
    ujson.read(Output.json0(AttrResolver.resolve(DotParser.parse(s"digraph G { $body }").fold(fail(_), identity))))

  private def bb(j: ujson.Value): String = j("bb").str

  private def nodePos(j: ujson.Value): Map[String, String] =
    j("objects").arr.filter(_.obj.contains("pos")).map(o => o("name").str -> o("pos").str).toMap

  private def edgePos(j: ujson.Value): Vector[String] = j("edges").arr.map(_("pos").str).toVector

  for (form, arrow) <- Seq("r:w -> e" -> "r:w -> e", "tailport=w" -> "r -> e [tailport=w]") do
    test(s"$form on a record moves the head of the arrow to the west side"):
      val j = json0(s"$record; $arrow; subgraph s { g:e -> j:w }")
      assertEquals(bb(j), "0,0,229,109")
      assertEquals(nodePos(j), Map("r" -> "65,90.5", "e" -> "27,18", "g" -> "148,90.5", "j" -> "202,18"))

  for
    compass <- Seq("n", "ne", "e", "se", "s", "sw", "w", "nw", "c", "_")
    rankdir <- Seq("TB", "LR", "BT", "RL")
  do
    test(s"r:$compass and the attributes with $compass give the same layout, rankdir=$rankdir"):
      val head = s"rankdir=$rankdir; $record; r -> f"
      assertEquals(
        json0(s"$head; r:$compass -> e; g -> r:$compass"),
        json0(s"$head; r -> e [tailport=$compass]; g -> r [headport=$compass]")
      )

  test("a record cell with the name of a compass point wins over the compass point"):
    val j = json0("""r [shape=record label="<w> A|<f1> B|<n> C"]; r:w -> e; r:n -> f; e -> r:n""")
    assertEquals(bb(j), "0,0,126,109")
    assertEquals(nodePos(j), Map("r" -> "52,90.5", "e" -> "27,18", "f" -> "99,18"))

  test("a table cell with the name of a compass point wins over the compass point"):
    val table = """<<table><tr><td port="w">AAAA</td><td port="x">B</td><td port="n">C</td></tr></table>>"""
    val j     = json0(s"r [shape=plaintext label=$table]; r:w -> e; r:n -> f; e -> r:n")
    assertEquals(bb(j), "0,0,133.56,108.8")
    assertEquals(nodePos(j), Map("r" -> "51.559,90.4", "e" -> "34.559,18", "f" -> "106.56,18"))

  // `poly_port` reads the first part of the port, and it ignores the second part.
  test("a node with no cells reads only the first part of the port"):
    def pos(tail: String) = edgePos(json0(s"$tail -> b; a -> c"))
    assertEquals(pos("a:foo:w"), pos("a"))
    assertEquals(pos("a:w:s"), pos("a:w"))

  // `resolvePort` (shapes.c) finds no side for these two ports, because the
  // node has no cell. The port is then the center of the node, and the node
  // clips the arrow.
  for compass <- Seq("_", "c") do
    test(s"a:$compass on a node with no cells is the center of the node"):
      assertEquals(edgePos(json0(s"a:$compass -> b; a -> c")), edgePos(json0("a -> b; a -> c")))
      assertEquals(edgePos(json0(s"b -> a:$compass; c -> a")), edgePos(json0("b -> a; c -> a")))
