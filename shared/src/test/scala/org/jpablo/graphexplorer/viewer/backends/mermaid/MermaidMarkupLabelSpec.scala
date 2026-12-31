package org.jpablo.graphexplorer.viewer.backends.mermaid

import munit.{Location, ScalaCheckSuite}
import org.jpablo.graphexplorer.viewer.formats.dot.{HtmlLabels, LabelSummary}
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Label
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.scalacheck.Gen
import org.scalacheck.Prop.forAllNoShrink

/** The label of a Mermaid element with markup is an HTML-like label in the graph, as Graphviz reads it.
  *
  * Graphviz draws `\n` in an HTML-like label as text: only `<br/>` ends a line there. In a string, `\n` ends a line.
  * Found on 2026-12-30: the reader wrote `\n` for each `<br/>`, also in a label with markup. Thus the Elements list, the
  * headings and the Graphviz drawing of a Mermaid source showed `\n`.
  */
class MermaidMarkupLabelSpec extends ScalaCheckSuite:

  /** A flowchart and a state diagram in which each element that can have a label has the label `label`: a node, an arrow
    * and a group.
    */
  private def graphsWith(label: String): List[ViewerGraph] =
    val flowchart =
      s"""flowchart TD
         |  a["$label"]
         |  a -->|"$label"| b
         |  subgraph g ["$label"]
         |    c
         |  end
         |""".stripMargin
    val states = MermaidStateGraph.fromLayout(
      nodes = Seq(
        MermaidStateGraph.LayoutNode("g", label, isGroup = true),
        MermaidStateGraph.LayoutNode("c", "c", parentId = Some("g")),
        MermaidStateGraph.LayoutNode("a", label),
        MermaidStateGraph.LayoutNode("b", "b")
      ),
      edges = Seq(MermaidStateGraph.LayoutEdge("edge0", "a", "b", label = label))
    )
    val parsed = MermaidFlowchartParser.parse(flowchart).fold(e => fail(s"could not parse:\n$flowchart\n$e"), identity)
    List(toViewerGraph(parsed), stateDiagramToViewerGraph(states))

  /** The labels of the node `a`, the arrow and the group of `graph`. */
  private def labels(graph: ViewerGraph)(using Location): List[AttrValue] =
    val all =
      graph.nodes.values.filter(_.id.value == "a").flatMap(_.attributes.get(Label.attrId)) ++
        graph.arrows.values.flatMap(_.attributes.get(Label.attrId)) ++
        graph.groups.values.flatMap(_.attributes.get(Label.attrId))
    assertEquals(all.size, 3, s"not each element has a label: $all")
    all.toList

  private def count(text: String, part: String): Int = text.sliding(part.length).count(_ == part)

  for breakTag <- List("<br/>", "<br>", "<BR />") do
    test(s"a `$breakTag` in a label with markup is a line break of an HTML-like label"):
      for graph <- graphsWith(s"<b>C:\\logs</b>${breakTag}x"); label <- labels(graph) do
        assert(HtmlLabels.isHtml(label), s"not an HTML-like label: $label")
        assertEquals(label.toString, """<b>C:\\logs</b><br/>x""")

  test("the lists show the text of a label with markup as Mermaid draws it"):
    for graph <- graphsWith("<b>C:\\logs</b><br/>x"); label <- labels(graph) do
      assertEquals(LabelSummary.short(label), "C:\\logs x")
      assertEquals(LabelSummary.full(label), "C:\\logs x")
      assertEquals(LabelSummary.lines(label), Vector("C:\\logs", "x"))

  test("a DOT source gets the line break of a label with markup"):
    for graph <- graphsWith("<b>C:\\logs</b><br/>x") do
      val dot = ViewerGraph.viewerGraphToText(graph, omitInternal = true)
      assertEquals(count(dot, """label=<<b>C:\\logs</b><br/>x>"""), 3, dot)

  test("the Mermaid printer writes the label with markup as it was"):
    // No `:` in this label: the printer writes the code `#58;` for it in a transition.
    for graph <- graphsWith("<b>a\\logs</b><br/>x") do
      val printed = viewerGraphToMermaidText(graph)
      assertEquals(count(printed, "<b>a\\logs</b><br/>x"), 3, printed)

  // `<br/>` alone is not markup: the label then stays a string, and it keeps its DOT form with `\n`.
  test("a label with no tag except `<br/>` stays a string"):
    for graph <- graphsWith("C:\\logs<br/>x"); label <- labels(graph) do
      assert(!HtmlLabels.isHtml(label), s"an HTML-like label: $label")
      assertEquals(label.toString, """C:\\logs\nx""")

  property("the reader and the printer keep each label, with and without markup"):
    val piece = Gen.frequency(3 -> Gen.const("\\"), 4 -> Gen.oneOf("n", "l", "N", "a", " "), 3 -> Gen.oneOf("<br/>", "<b>", "</b>", "<", ">"))
    forAllNoShrink(Gen.listOf(piece).map(_.mkString)): text =>
      assertEquals(MermaidLabelText.fromStored(MermaidLabelText.toStored(text)), text)

end MermaidMarkupLabelSpec
