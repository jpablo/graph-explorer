package org.jpablo.graphexplorer.gxcore.command

import munit.FunSuite
import org.jpablo.graphexplorer.viewer.formats.dot.RecordTree
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Shape
import org.jpablo.graphexplorer.viewer.models.NodeId

/** Combine into Record on a DOT text, through the same read as the app: the fields show the text that each node
  * showed.
  *
  * Found on 2026-11-30: `digraph { a; b; c }`, Combine into Record on b and c gave `label="{<f0> | <f1>}"`, a record
  * with two empty fields. The read of the text drops a label of `\N` (the default), so the nodes had no label.
  */
class CombineRecordLabelSpec extends FunSuite:

  private def fieldsAfterCombine(text: String, ids: String*): Vector[String] =
    val graph  = DiagramText.parse(text).fold(e => fail(e), identity)
    val result = graph.combineIntoRecord(ids.map(NodeId(_)).toSet)
    val record = result.nodes.values
      .find(_.attributes.values.get(Shape.attrId).exists(_.toString == "record"))
      .getOrElse(fail(s"no record node in ${result.nodes.keys}"))
    RecordTree.leaves(RecordTree.parse(record.label.toString)).map(l => RecordTree.displayText(l.text).trim)

  test("nodes with no label give their names to the fields"):
    assertEquals(fieldsAfterCombine("digraph G { a; b; c; a -> b; b -> c }", "b", "c").sorted, Vector("b", "c"))

  test("a node with a label keeps its label, and a node with no label shows its name"):
    assertEquals(
      fieldsAfterCombine("""digraph G { b [label="Bee"]; c; b -> c }""", "b", "c").sorted,
      Vector("Bee", "c")
    )

  test("a default label of the graph applies"):
    assertEquals(
      fieldsAfterCombine("""digraph G { node [label="m \N"]; b; c; b -> c }""", "b", "c").sorted,
      Vector("m b", "m c")
    )
