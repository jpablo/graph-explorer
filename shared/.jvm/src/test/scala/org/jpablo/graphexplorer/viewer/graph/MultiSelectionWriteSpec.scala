package org.jpablo.graphexplorer.viewer.graph

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.viewer.attributes.styleSubAttributes.StyleSubAttributes
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{SimpleGraph, toViewerGraph as dotJsonToViewerGraph}
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{Color, FontSize, Style}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph.viewerGraphToText
import org.jpablo.graphexplorer.viewer.models.*
import upickle.default.read

/** A panel row reads the attributes of the selection through the lens [[AttributesOps.elementAttributesUpdates]],
  * sets one value, and writes all the values back. A value that only some elements of the selection have must not go
  * to the other elements.
  *
  * Before the fix, `getAttributesUpdatesById` gave `Single` for a key that only some elements had. So each panel write
  * copied that value to all the selected elements.
  */
class MultiSelectionWriteSpec extends FunSuite:

  /** DOT text → ViewerGraph, the same path that the app uses on load. */
  private def load(text: String): ViewerGraph =
    val result = ScalaGraphviz.renderFormats(text, Seq("dot_json"))
    val json   = result.output.getOrElse("dot_json", fail(s"parse failed: ${result.errors.mkString("; ")}"))
    dotJsonToViewerGraph(read[SimpleGraph](json))

  private def save(g: ViewerGraph): String = viewerGraphToText(g, omitInternal = true)

  private def reload(g: ViewerGraph): ViewerGraph = load(save(g))

  /** A write as the panel makes it: read all the values of the selection, set one value, write all of them back. */
  private def panelWrite(g: ViewerGraph, ids: ElementIds, attrId: AttributeId, value: String): ViewerGraph =
    val lens = AttributesOps.elementAttributesUpdates(ids)
    lens.update(g, AttributeUpdates(lens.get(g).statuses + (attrId -> AttrStatus.Single(AttrValue(value)))))

  private def arrowFrom(g: ViewerGraph, source: String): Arrow =
    g.arrows.values.find(_.source == NodeId(source)).getOrElse(fail(s"no arrow from $source"))

  private def styleOf(attrs: Attributes): Set[String] =
    StyleSubAttributes.fromExpandedAttributes(attrs).toStyleStrings.fold(Set.empty)(_.split(",").toSet) ++
      attrs.get(Style.attrId).fold(Set.empty)(_.toString.split(",").map(_.trim).filter(_.nonEmpty).toSet)

  private val twoArrows = """digraph G { a -> b [style=dotted]; c -> d }"""

  test("the lens gives Multiple for a key that only some elements of the selection have, in each order"):
    for text <- Seq("""digraph G { a [color=red]; b }""", """digraph G { a; b [color=red] }""") do
      val g      = load(text)
      val status = g.getAttributesUpdatesById(ElementIds(Set(NodeId("a"), NodeId("b")))).statuses.get(Color.attrId)
      assertEquals(status, Some(AttrStatus.Multiple), text)

  test("Bold on a dotted arrow and a plain arrow makes both arrows bold, also after a load"):
    val g    = load(twoArrows)
    val ids  = ElementIds(g.arrows.keySet.map(identity))
    val bold = panelWrite(g, ids, Style.attrId, "bold")
    for source <- Seq("a", "c") do
      assertEquals(styleOf(arrowFrom(bold, source).attributes), Set("bold"), s"arrow from $source: ${save(bold)}")
      assertEquals(styleOf(arrowFrom(reload(bold), source).attributes), Set("bold"), s"arrow from $source: ${save(bold)}")

  test("a change of an other attribute on two nodes keeps a color that only one node has"):
    for (text, red, plain) <- Seq(("""digraph G { a [color=red]; b }""", "a", "b"), ("""digraph G { a; b [color=red] }""", "b", "a")) do
      val g       = load(text)
      val written = panelWrite(g, ElementIds(Set(NodeId("a"), NodeId("b"))), FontSize.attrId, "20")
      val after   = reload(written)
      assertEquals(after.nodes(NodeId(red)).attributes.get(Color.attrId).map(_.toString), Some("red"), save(written))
      assertEquals(after.nodes(NodeId(plain)).attributes.get(Color.attrId), None, save(written))
      assertEquals(after.nodes(NodeId(plain)).attributes.get(FontSize.attrId).map(_.toString), Some("20"), save(written))

  test("a change of an other attribute on two arrows keeps a style that only one arrow has"):
    val g       = load(twoArrows)
    val written = panelWrite(g, ElementIds(g.arrows.keySet.map(identity)), Color.attrId, "blue")
    val after   = reload(written)
    assertEquals(styleOf(arrowFrom(after, "a").attributes), Set("dotted"), save(written))
    assertEquals(styleOf(arrowFrom(after, "c").attributes), Set.empty[String], save(written))
