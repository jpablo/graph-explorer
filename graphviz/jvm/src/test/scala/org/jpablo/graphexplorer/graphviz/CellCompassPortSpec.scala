package org.jpablo.graphexplorer.graphviz

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.dotlang.DotParser
import org.jpablo.graphexplorer.graphviz.model.{AttrResolver, RGraph}
import org.jpablo.graphexplorer.graphviz.output.Output

/** A port with a cell and a compass point has two forms in DOT text:
  * `r:f1:n` and `r:"f1:n"`. The Graph Explorer writer writes the second form.
  *
  * Graphviz reads both forms in the same way: `chkPort` (dotsplines.c) cuts
  * the port string at the first `:`, and gives the cell name and the compass
  * point to `record_port` (shapes.c). Thus the two forms give the same layout.
  */
class CellCompassPortSpec extends FunSuite:

  private def graph(dot: String): RGraph = AttrResolver.resolve(DotParser.parse(dot).toOption.get)

  private def json0(dot: String): String = Output.json0(graph(dot))

  private val records =
    """r [shape=record label="<f0> A | <f1> B | <f2> C"];
      |t [shape=plaintext label=<<table><tr><td port="p0">X</td><td port="p1">Y</td></tr></table>>];""".stripMargin

  for (name, unquoted, quoted) <- Seq(
      ("a tail on a record cell", "r:f1:s -> x", "r:\"f1:s\" -> x"),
      ("a head on a record cell", "x -> r:f2:n", "x -> r:\"f2:n\""),
      ("a head on a table cell", "x -> t:p1:w", "x -> t:\"p1:w\""),
      ("a tail attribute", "r -> x [tailport=\"f0:e\"]", "r -> x [tailport=\"f0:e\"]")
    )
  do
    test(s"$name: a quoted cell-and-compass port gives the same layout as the unquoted one"):
      val a = json0(s"digraph { $records\n $unquoted }")
      val b = json0(s"digraph { $records\n $quoted }")
      assertEquals(b, a)

  test("a quoted cell-and-compass port does not attach at the centre of the record"):
    val centre = json0(s"digraph { $records\n r -> x }")
    val cell   = json0(s"digraph { $records\n r:\"f2:s\" -> x }")
    assertNotEquals(cell, centre)
