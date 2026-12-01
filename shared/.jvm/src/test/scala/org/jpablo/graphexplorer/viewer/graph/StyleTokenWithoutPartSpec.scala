package org.jpablo.graphexplorer.viewer.graph

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.viewer.attributes.styleSubAttributes.StyleSubAttributes
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{SimpleGraph, toViewerGraph as dotJsonToViewerGraph}
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{Color, FillColor, Style}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph.viewerGraphToText
import org.jpablo.graphexplorer.viewer.models.*
import upickle.default.read

import scala.collection.immutable.VectorMap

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

  // In Graphviz, `radial` fills a node, `wedged` fills an ellipse, and `striped` fills a cluster or a box, each with
  // the colors of `fillcolor` and with no `filled` token. Before the fix, a load removed the `fillcolor` of such an
  // element, because only `filled` gave a fill. The canvas then drew the element with the default colors.

  private def fillColorOf(attrs: Attributes): Option[String] = attrs.get(FillColor).map(_.toString)

  private def groupAttrs(g: ViewerGraph): Attributes = g.groups.values.head.attributes

  /** The style tokens and the fill color of the node `id` stay the same after a load, a save and a load. */
  private def assertNodeKeepsFill(text: String, style: Set[String], fillColor: String): Unit =
    val g = load(text)
    assertEquals(fillColorOf(g.nodes(NodeId("a")).attributes), Some(fillColor), save(g))
    assertEquals(nodeStyle(g, "a"), style, save(g))
    val again = reload(g)
    assertEquals(fillColorOf(again.nodes(NodeId("a")).attributes), Some(fillColor), save(g))
    assertEquals(nodeStyle(again, "a"), style, save(g))

  test("a node with radial and no filled keeps its fillcolor"):
    assertNodeKeepsFill("""digraph G { a [style=radial fillcolor="red:blue"] }""", Set("radial"), "red:blue")

  test("a node with wedged and no filled keeps its fillcolor"):
    assertNodeKeepsFill("""digraph G { a [style=wedged fillcolor="red:green:blue"] }""", Set("wedged"), "red:green:blue")

  test("a cluster with striped and no filled keeps its fillcolor"):
    val g = load("""digraph G { subgraph cluster_x { style=striped fillcolor="red:green:blue" a } }""")
    assertEquals(fillColorOf(groupAttrs(g)), Some("red:green:blue"), save(g))
    assertEquals(styleOf(groupAttrs(g)), Set("striped"), save(g))
    val again = reload(g)
    assertEquals(fillColorOf(groupAttrs(again)), Some("red:green:blue"), save(g))
    assertEquals(styleOf(groupAttrs(again)), Set("striped"), save(g))

  // A panel write carries over all the values of the selection, also `fillcolor`. Before the fix, the write then set
  // the fill part to true, so each panel edit of a radial node added `filled` to its style.

  /** A write as the panel makes it on the node `id` (see [[panelWrite]]). */
  private def panelWriteNode(g: ViewerGraph, id: String, attrId: AttributeId, value: String): ViewerGraph =
    val lens = AttributesOps.elementAttributesUpdates(ElementIds(Set(NodeId(id))))
    lens.update(g, AttributeUpdates(lens.get(g).statuses + (attrId -> AttrStatus.Single(AttrValue(value)))))

  private def nodeFillColor(g: ViewerGraph, id: String): Option[String] = fillColorOf(g.nodes(NodeId(id)).attributes)

  test("a change of an other attribute in the panel keeps radial and adds no filled"):
    val g    = load("""digraph G { a [style=radial fillcolor="red:blue"] }""")
    val blue = panelWriteNode(g, "a", Color.attrId, "blue")
    assertEquals(nodeStyle(blue, "a"), Set("radial"), save(blue))
    assertEquals(nodeStyle(reload(blue), "a"), Set("radial"), save(blue))
    assertEquals(nodeFillColor(reload(blue), "a"), Some("red:blue"), save(blue))

  test("a new fillcolor from the panel keeps radial and adds no filled"):
    val g     = load("""digraph G { a [style=radial fillcolor="red:blue"] }""")
    val green = panelWriteNode(g, "a", FillColor.attrId, "green:yellow")
    assertEquals(nodeStyle(reload(green), "a"), Set("radial"), save(green))
    assertEquals(nodeFillColor(reload(green), "a"), Some("green:yellow"), save(green))

  test("fillcolor none from the panel stays on a radial node"):
    // With fillcolor=none, Graphviz draws no fill. With no fillcolor, it fills a radial node with a default color.
    val g    = load("""digraph G { a [style=radial fillcolor="red:blue"] }""")
    val none = panelWriteNode(g, "a", FillColor.attrId, FillColor.none)
    assertEquals(nodeStyle(reload(none), "a"), Set("radial"), save(none))
    assertEquals(nodeFillColor(reload(none), "a"), Some(FillColor.none), save(none))

  test("fillcolor none from the panel still removes the fill of a filled node"):
    val g    = load("""digraph G { a [style=filled fillcolor="red"] }""")
    val none = panelWriteNode(g, "a", FillColor.attrId, FillColor.none)
    assertEquals(nodeStyle(reload(none), "a"), Set.empty[String], save(none))
    assertEquals(nodeFillColor(reload(none), "a"), None, save(none))

  test("a node with a fillcolor under node defaults with radial prints with no error"):
    val a = NodeId("a")
    val g = ViewerGraph(
      ViewerGraphElements(
        nodes = VectorMap(a -> ViewerNode.nodeNoDefaults(a, Attributes.of("fillcolor" -> "red:blue"))),
        defaultNodeAttributes = Attributes.of("style" -> "radial")
      )
    )
    val text = save(g) // the printer must not assert
    assertEquals(nodeFillColor(load(text), "a"), Some("red:blue"), text)
    assertEquals(nodeStyle(load(text), "a"), Set("radial"), text)
