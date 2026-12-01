package org.jpablo.graphexplorer.viewer.graph

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.viewer.attributes.styleSubAttributes.StyleSubAttributes
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{SimpleGraph, toViewerGraph as dotJsonToViewerGraph}
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{Color, Style}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph.viewerGraphToText
import org.jpablo.graphexplorer.viewer.models.*
import upickle.default.read

/** The app keeps a style as style parts: fill, bold, invisible, border and corner. Some DOT style tokens have no part,
  * for example `tapered` on an arrow, and `radial`, `striped` and `wedged` on a node. A load must keep these tokens, and
  * a save must write them together with the parts.
  *
  * Before the fix, a load removed the `style` attribute and kept only the parts. So `a -> b [style=tapered]` loaded
  * with no style, the canvas drew a plain arrow, and a save lost the token.
  */
class StyleTokenWithoutPartSpec extends FunSuite:

  /** DOT text → ViewerGraph, the same path that the app uses on load. */
  private def load(text: String): ViewerGraph =
    val result = ScalaGraphviz.renderFormats(text, Seq("dot_json"))
    val json   = result.output.getOrElse("dot_json", fail(s"parse failed: ${result.errors.mkString("; ")}"))
    dotJsonToViewerGraph(read[SimpleGraph](json))

  private def save(g: ViewerGraph): String = viewerGraphToText(g, omitInternal = true)

  private def reload(g: ViewerGraph): ViewerGraph = load(save(g))

  /** The style tokens of `attrs`: the tokens of the style parts and the tokens of the `style` attribute. */
  private def styleOf(attrs: Attributes): Set[String] =
    StyleSubAttributes.fromExpandedAttributes(attrs).toStyleStrings.fold(Set.empty)(_.split(",").toSet) ++
      attrs.get(Style.attrId).fold(Set.empty)(_.toString.split(",").map(_.trim).filter(_.nonEmpty).toSet)

  private def arrowStyle(g: ViewerGraph): Set[String] = styleOf(g.arrows.values.head.attributes)

  private def nodeStyle(g: ViewerGraph, id: String): Set[String] = styleOf(g.nodes(NodeId(id)).attributes)

  /** A write as the panel makes it: read all the values of the selection, set one value, write all of them back. */
  private def panelWrite(g: ViewerGraph, attrId: AttributeId, value: String): ViewerGraph =
    val lens = AttributesOps.elementAttributesUpdates(ElementIds(Set(g.arrows.keys.head)))
    lens.update(g, AttributeUpdates(lens.get(g).statuses + (attrId -> AttrStatus.Single(AttrValue(value)))))

  test("an arrow keeps tapered after a load, a save and a load"):
    val g = load("""digraph G { a -> b [style=tapered] }""")
    assertEquals(arrowStyle(g), Set("tapered"), save(g))
    assert(save(g).contains("tapered"), save(g))
    assertEquals(arrowStyle(reload(g)), Set("tapered"), save(g))

  test("an arrow keeps tapered together with the parts of its style"):
    val g = load("""digraph G { a -> b [style="tapered,dotted"] }""")
    assertEquals(arrowStyle(g), Set("tapered", "dotted"), save(g))
    assertEquals(arrowStyle(reload(g)), Set("tapered", "dotted"), save(g))

  test("a node keeps radial together with filled"):
    val g = load("""digraph G { a [style="filled,radial" fillcolor="red:blue"] }""")
    assertEquals(nodeStyle(g, "a"), Set("filled", "radial"), save(g))
    assertEquals(nodeStyle(reload(g), "a"), Set("filled", "radial"), save(g))

  test("a change of an other attribute in the panel keeps tapered and the parts"):
    val g    = load("""digraph G { a -> b [style="tapered,dotted"] }""")
    val blue = panelWrite(g, Color.attrId, "blue")
    assertEquals(arrowStyle(reload(blue)), Set("tapered", "dotted"), save(blue))

  test("a style from the Style row replaces tapered and the parts"):
    val g    = load("""digraph G { a -> b [style="tapered,dotted"] }""")
    val bold = panelWrite(g, Style.attrId, "bold")
    assertEquals(arrowStyle(reload(bold)), Set("bold"), save(bold))
