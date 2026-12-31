package org.jpablo.graphexplorer.gxcore.command

import munit.ScalaCheckSuite
import org.jpablo.graphexplorer.viewer.backends.DiagramFormat
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Style
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.{ElementId, NodeId}
import org.scalacheck.Gen
import org.scalacheck.Prop.forAllNoShrink

/** A new DOT `style` keeps the shape of a Mermaid node.
  *
  * The model has the round corners of the Mermaid node `a(x)` in the corner part of the style. In a Mermaid text, they
  * are the shape of the node and not a style. For the removal of the `style`, see [[StyleRemovalSpec]].
  *
  * The laws, for a Mermaid text with the node `a`, after a write of a DOT style with no corner:
  *   - Each line of the text stays, except the `style` line of the node.
  *   - The `style` line is the line that the same write gives to a square node.
  */
class MermaidNodeStyleSpec extends ScalaCheckSuite:
  import MermaidNodeStyleSpec.*

  private def parse(text: String): ViewerGraph =
    DiagramText.parse(text).fold(e => fail(s"$e\n$text"), identity)

  private def mermaidText(graph: ViewerGraph): String = DiagramText.render(graph, DiagramFormat.Mermaid)

  /** The graph after `gx set <file> a style=<style>`. */
  private def written(graph: ViewerGraph, style: String): ViewerGraph =
    val command = SourceCommand.SetAttribute(Set[ElementId](NodeId("a")), Style.attrId.value, style)
    SourceCommands.run(graph, command).fold(e => fail(e.message), _.updatedGraph.getOrElse(fail("expected a graph")))

  /** The lines of a Mermaid text: the `style` lines of the node `a`, and the other lines. */
  private def lines(text: String): (Vector[String], Vector[String]) =
    text.linesIterator.toVector.partition(_.trim.startsWith("style a "))

  test("a dashed style keeps the round corners of a Mermaid node"):
    val text = mermaidText(written(parse(flowchart("a(x)")), "dashed"))
    assert(text.contains("a(x)"), text)
    assert(text.contains("style a stroke-dasharray:"), text)

  for shape <- shapes do
    test(s"a new style keeps the shape of a Mermaid node: $shape"):
      val source = flowchart(shape)
      for style <- styles do
        val (styleLines, others) = lines(mermaidText(written(parse(source), style)))
        assertEquals(others, lines(mermaidText(parse(source)))._2, s"the write of '$style' changes the shape")
        assertEquals(styleLines, lines(mermaidText(written(parse(flowchart("a[x]")), style)))._1, s"the style line for '$style'")

  property("the last of two new styles gives the style of a Mermaid node, and the shape stays"):
    forAllNoShrink(Gen.oneOf(shapes), Gen.oneOf(styles), Gen.oneOf(styles), Gen.oneOf(true, false)): (shape, first, second, css) =>
      val source = parse(flowchart(shape) + (if css then "  style a fill:#f9f\n" else ""))
      assertEquals(mermaidText(written(written(source, first), second)), mermaidText(written(parse(flowchart(shape)), second)))

  test("a new style with a corner gives this corner to a Mermaid node"):
    assert(mermaidText(written(parse(flowchart("a[x]")), "rounded")).contains("a(x)"))
    assert(mermaidText(written(parse(flowchart("a(x)")), "rounded,dashed")).contains("a(x)"))

  test("a new style replaces the round corners of a node in a DOT text that comes from Mermaid"):
    val source = DiagramText.render(parse(flowchart("a(x)")))
    assert(source.contains("digraph \"mermaid\"") && source.contains("style=\"rounded\""), source)
    assertNoDiff(DiagramText.render(written(parse(source), "dashed")), source.replace("style=\"rounded\"", "style=\"dashed\""))
end MermaidNodeStyleSpec

private object MermaidNodeStyleSpec:

  /** A flowchart with the node text `node`. The reader of `gx` reads the shape data `@{ ... }` only on its own line. */
  def flowchart(node: String): String = s"flowchart LR\n  $node\n  a --> b\n"

  /** Nodes with the label `x`. The DOT form of the first one and of the last one is a box with round corners. */
  val shapes: Vector[String] =
    Vector("a(x)", "a[x]", "a([x])", "a{x}", "a{{x}}", "a((x))", "a[(x)]", "a@{ shape: doc, label: \"x\" }", "a@{ shape: delay, label: \"x\" }")

  /** DOT styles with no corner. */
  val styles: Vector[String] =
    Vector("", "solid", "dashed", "dotted", "bold", "invis", "filled", "filled,dashed", "setlinewidth(3)", "dashed,setlinewidth(3)")
end MermaidNodeStyleSpec
