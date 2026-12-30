package org.jpablo.graphexplorer.viewer.graph

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.html.{HtmlAlign, HtmlLabel, HtmlTable}
import org.jpablo.graphexplorer.viewer.attributes.styleSubAttributes.StyleSubAttributes
import org.jpablo.graphexplorer.viewer.formats.dot.HtmlLabelOps
import org.jpablo.graphexplorer.viewer.formats.dot.ast.{AttrEq, AttrValue}
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Label
import org.jpablo.graphexplorer.viewer.models.*

import scala.collection.immutable.VectorMap

class TableStackSpec extends FunSuite:

  private val eufy   = NodeId("int_eufy")
  private val dyson  = NodeId("int_dyson")
  private val bridge = NodeId("bridge")
  private val cloud  = NodeId("cloud")

  private def node(id: NodeId, attrs: (String, String)*) = id -> ViewerNode.nodeNoDefaults(id, Attributes.of(attrs*))

  private val eufyAttrs = Seq(
    "label"     -> "eufy_sdk\\n+ eufy-sdk bridge add-on",
    "shape"     -> "box",
    "style"     -> "filled,rounded",
    "fillcolor" -> "#ffffff",
    "color"     -> "#7a7a7a",
    "fontname"  -> "Helvetica",
    "fontsize"  -> "11"
  )
  private val dysonAttrs = Seq("label" -> "ha-dyson & <fan>", "shape" -> "box", "style" -> "dashed", "penwidth" -> "2")

  private val graph = ViewerGraph(
    ViewerGraphElements(
      nodes = VectorMap(node(bridge), node(eufy, eufyAttrs*), node(dyson, dysonAttrs*), node(cloud)),
      arrows = VectorMap(
        Arrow.arrow(bridge, eufy),
        Arrow.arrow(bridge, dyson),
        { val a = Arrow(eufy, cloud, sourcePort = Some("e")); a.id -> a }
      ),
      memberships = VectorMap(eufy -> GroupId("ha"), dyson -> GroupId("ha"))
    ),
    nodeCounter = 4
  )

  private def tableOf(g: ViewerGraph, id: NodeId): HtmlTable =
    g.getNode(id).get.label.value match
      case eq: AttrEq if eq.html => HtmlLabelOps.parseTable(eq.value).getOrElse(fail(s"not a table: ${eq.value}"))
      case other                 => fail(s"not an HTML label: $other")

  private def newNodeOf(before: ViewerGraph, after: ViewerGraph): NodeId =
    (after.nodeIds -- before.nodeIds).toList match
      case List(id) => id
      case ids      => fail(s"expected one new node, got $ids")

  test("each node becomes a cell with its own style, its id as the port, in the given order"):
    val combined = graph.combineIntoTable(Seq(eufy, dyson), vertical = true)
    val table    = tableOf(combined, newNodeOf(graph, combined))
    assertEquals(table.border, 0)
    assertEquals(table.cellspacing, TableStack.Gap)
    assertEquals(table.rows.map(_.size), List(1, 1), "vertical: one row for each node")
    assertEquals(table.rows.flatten.map(_.attrs.get("port")), List(Some("int_eufy"), Some("int_dyson")))

    def inner(row: Int): HtmlTable = table.rows(row).head.content match
      case HtmlLabel.Table(t) => t
      case other              => fail(s"not a table: $other")

    val e = inner(0)
    assertEquals(e.attrs.get("bgcolor"), Some("#ffffff"))
    assertEquals(e.attrs.get("color"), Some("#7a7a7a"))
    assertEquals(e.attrs.get("style"), Some("rounded"))
    assertEquals(e.border, 1)
    e.rows.head.head.content match
      case HtmlLabel.Text(text) =>
        assertEquals(text.spans.map(_.items.map(_.str).mkString), List("eufy_sdk", "+ eufy-sdk bridge add-on"))
        assertEquals(text.spans.flatMap(_.items).map(_.font.name).distinct, List(Some("Helvetica")))
        assertEquals(text.spans.flatMap(_.items).map(_.font.size).distinct, List(Some(11.0)))
      case other => fail(s"not a text: $other")

    val d = inner(1)
    assertEquals(d.attrs.get("bgcolor"), None, "not filled: no background")
    assertEquals(d.attrs.get("style"), Some("dashed"))
    assertEquals(d.border, 2, "penwidth 2")
    assertEquals(HtmlLabelOps.cellTexts(d), Vector("ha-dyson & <fan>"))

  test("the combined node draws only its table, and keeps the group of its nodes"):
    val combined = graph.combineIntoTable(Seq(eufy, dyson), vertical = true)
    val id       = newNodeOf(graph, combined)
    val node     = combined.getNode(id).get
    assertEquals(node.attributes.get(AttributeId("shape")).map(_.toString), Some("plain"))
    // Explicit, with no token: the printer writes style="solid", so a filled default paints no box behind the table.
    val style = StyleSubAttributes.fromExpandedAttributes(node.attributes)
    assertNotEquals(style, StyleSubAttributes.missing)
    assertEquals(style.toStyleStrings, None)
    assertEquals(combined.memberships.get(id), Some(GroupId("ha")))

  test("the viewer's form: the style as sub-attributes, and the colors and the font in the node defaults"):
    val styled = Attributes.of("label" -> "wiz (built in)") ++ StyleSubAttributes.fromStyleString(Some("filled,rounded")).toAttributes
    val g = ViewerGraph(
      ViewerGraphElements(
        nodes = VectorMap(eufy -> ViewerNode.nodeNoDefaults(eufy, styled), node(dyson, "label" -> "ha-dyson")),
        defaultNodeAttributes =
          Attributes.of("shape" -> "box", "fillcolor" -> "#fafafa", "color" -> "#7a7a7a", "fontname" -> "Helvetica")
      )
    )
    val combined = g.combineIntoTable(Seq(eufy, dyson), vertical = true)
    val inners = tableOf(combined, newNodeOf(g, combined)).rows.flatten.map(_.content).collect { case HtmlLabel.Table(t) => t }
    assertEquals(inners.map(_.attrs.get("style")), List(Some("rounded"), None))
    assertEquals(inners.map(_.attrs.get("bgcolor")), List(Some("#fafafa"), None), "only the filled node has a background")
    assertEquals(inners.map(_.attrs.get("color")), List(Some("#7a7a7a"), Some("#7a7a7a")), "the default color")

  test("not vertical: all cells are in one row"):
    val combined = graph.combineIntoTable(Seq(dyson, eufy), vertical = false)
    val table    = tableOf(combined, newNodeOf(graph, combined))
    assertEquals(table.rows.map(_.size), List(2))
    assertEquals(table.rows.flatten.map(_.attrs.get("port")), List(Some("int_dyson"), Some("int_eufy")))

  test("an arrow ends at the port of its cell, and keeps its compass point"):
    val combined = graph.combineIntoTable(Seq(eufy, dyson), vertical = true)
    val id       = newNodeOf(graph, combined)
    val arrows   = combined.arrows.values.toSeq
    assert(arrows.exists(a => a.source == bridge && a.target == id && a.targetPort.contains("int_eufy")), arrows)
    assert(arrows.exists(a => a.source == bridge && a.target == id && a.targetPort.contains("int_dyson")), arrows)
    assert(arrows.exists(a => a.source == id && a.sourcePort.contains("int_eufy:e") && a.target == cloud), arrows)

  test("an id that is a compass point or not a simple name gets a port f<index>"):
    assertEquals(
      TableStack.portNames(Seq(NodeId("c"), NodeId("my node"), NodeId("ok_1"))),
      Map(NodeId("c") -> "f0", NodeId("my node") -> "f1", NodeId("ok_1") -> "ok_1")
    )

  test("a node with no label shows its id, and an ellipse becomes a box"):
    val g        = ViewerGraph(ViewerGraphElements(nodes = VectorMap(node(bridge), node(cloud, "label" -> "\\N!"))))
    val combined = g.combineIntoTable(Seq(bridge, cloud), vertical = true)
    val table    = tableOf(combined, newNodeOf(g, combined))
    val texts = table.rows.flatten.map(_.content).collect { case HtmlLabel.Table(t) => HtmlLabelOps.cellTexts(t).mkString }
    assertEquals(texts, List("bridge", "cloud!"))

  test("a split gives back the ids, the labels, the styles, the group and the arrows"):
    val combined = graph.combineIntoTable(Seq(eufy, dyson), vertical = true)
    val id       = newNodeOf(graph, combined)
    assert(combined.canSplitTable(id))
    val split = combined.splitTableNode(id)
    assertEquals(split.nodeIds, graph.nodeIds)

    def attrsOf(n: NodeId) = split.getNode(n).get.attributes.values.map((k, v) => k.value -> v.toString)
    // The viewer keeps `style` as sub-attributes, and a split writes them.
    def styleOf(n: NodeId) = StyleSubAttributes.fromExpandedAttributes(split.getNode(n).get.attributes).toStyleStrings
    val e = attrsOf(eufy)
    assertEquals(e.get("label"), Some("eufy_sdk\\n+ eufy-sdk bridge add-on"))
    assertEquals(e.get("fillcolor"), Some("#ffffff"))
    assertEquals(e.get("color"), Some("#7a7a7a"))
    assertEquals(styleOf(eufy), Some("filled,rounded"))
    assertEquals(e.get("style"), None, "no plain style value next to the sub-attributes")
    assertEquals(e.get("fontname"), Some("Helvetica"))
    assertEquals(e.get("fontsize"), Some("11"))
    val d = attrsOf(dyson)
    assertEquals(d.get("label"), Some("ha-dyson & <fan>"))
    assertEquals(styleOf(dyson), Some("dashed"))
    assertEquals(d.get("penwidth"), Some("2"))

    assertEquals(split.memberships.get(eufy), Some(GroupId("ha")))
    assertEquals(split.memberships.get(dyson), Some(GroupId("ha")))
    val ends = split.arrows.values.map(a => (a.source, a.target)).toSet
    assertEquals(ends, Set((bridge, eufy), (bridge, dyson), (eufy, cloud)))

  test("a text with a tag name is a string before a combine, a text in the cell, and a string after a split"):
    val label    = AttrValue(AttrEq("Map<b> k", html = false))
    val named    = ViewerNode.nodeNoDefaults(eufy, Attributes(Map(Label.attrId -> label)))
    val source   = graph.modifyElements.using(e => e.copy(nodes = e.nodes + (eufy -> named)))
    val combined = source.combineIntoTable(Seq(eufy, dyson), vertical = true)
    val split    = combined.splitTableNode(newNodeOf(source, combined))
    assertEquals(split.nodes(eufy).label, label)

  test("a table with a cell that has no port, or with two rows of two cells, does not split"):
    def withLabel(markup: String) =
      ViewerGraph(
        ViewerGraphElements(nodes =
          VectorMap(bridge -> ViewerNode.nodeNoDefaults(bridge, TableStack.nodeAttributes(markup)))
        )
      )
    assert(!withLabel("<table><tr><td>a</td></tr></table>").canSplitTable(bridge))
    assert(
      !withLabel("""<table><tr><td port="a">a</td><td port="b">b</td></tr><tr><td port="c">c</td><td port="d">d</td></tr></table>""")
        .canSplitTable(bridge)
    )
    assert(withLabel("""<table><tr><td port="a">a</td><td port="b">b</td></tr></table>""").canSplitTable(bridge))
    assert(!graph.canSplitTable(eufy), "a plain node is not a table")

  test("a left-aligned line keeps its alignment through a combine and a split"):
    val g     = ViewerGraph(ViewerGraphElements(nodes = VectorMap(node(bridge, "label" -> "a\\lb\\l"), node(cloud))))
    val split = g.combineIntoTable(Seq(bridge, cloud), vertical = true)
    val table = tableOf(split, newNodeOf(g, split))
    table.rows.head.head.content match
      case HtmlLabel.Table(t) =>
        t.rows.head.head.content match
          case HtmlLabel.Text(text) => assertEquals(text.spans.map(_.align), List(Some(HtmlAlign.Left), Some(HtmlAlign.Left)))
          case other                => fail(s"not a text: $other")
      case other => fail(s"not a table: $other")
    val back = split.splitTableNode(newNodeOf(g, split))
    assertEquals(back.getNode(bridge).get.label.toString, "a\\lb\\l")

  test("the order follows the drawing: up and down becomes rows from the top, across becomes one row"):
    val ids = Seq(eufy, dyson, cloud)
    // y axis up: cloud is at the top.
    val column = Map("int_eufy" -> (100.0, 50.0), "int_dyson" -> (102.0, 10.0), "cloud" -> (98.0, 90.0))
    assertEquals(TableStack.order(ids, column, leftToRight = false), (Vector(cloud, eufy, dyson), true))
    val row = Map("int_eufy" -> (200.0, 50.0), "int_dyson" -> (10.0, 52.0), "cloud" -> (90.0, 49.0))
    assertEquals(TableStack.order(ids, row, leftToRight = true), (Vector(dyson, cloud, eufy), false))

  test("with no drawn place, the order stays, and the rank direction gives the direction"):
    assertEquals(TableStack.order(Seq(eufy, dyson), Map.empty, leftToRight = true), (Vector(eufy, dyson), true))
    assertEquals(TableStack.order(Seq(eufy, dyson), Map.empty, leftToRight = false), (Vector(eufy, dyson), false))

  test("the DOT text of a combine and of a split prints: style=\"solid\" on the table node, and each fill with its fillcolor"):
    // The viewer's form, with a filled default: the printer refuses a fillcolor with no fill.
    def styled(style: String, more: (String, String)*) =
      Attributes.of(more*) ++ StyleSubAttributes.fromStyleString(Some(style)).toAttributes
    val g = ViewerGraph(
      ViewerGraphElements(
        nodes = VectorMap(
          eufy -> ViewerNode.nodeNoDefaults(eufy, styled("filled,rounded", "label" -> "eufy", "fillcolor" -> "#ffffff")),
          dyson -> ViewerNode.nodeNoDefaults(dyson, styled("dashed", "label" -> "dyson"))
        ),
        defaultNodeAttributes = Attributes.of("shape" -> "box") ++ StyleSubAttributes.fromStyleString(Some("filled")).toAttributes
      )
    )
    val combined = g.combineIntoTable(Seq(eufy, dyson), vertical = true)
    val id       = newNodeOf(g, combined)
    val text     = ViewerGraph.viewerGraphToText(combined, omitInternal = true)
    val lines     = text.linesIterator.toVector.dropWhile(!_.contains(s"\"${id.value}\" ["))
    val tableLine = lines.take(lines.indexWhere(_.trim.endsWith("];")) + 1).mkString("\n")
    assert(tableLine.contains("style=\"solid\""), tableLine)
    assert(tableLine.contains("shape=\"plain\""), tableLine)
    val back = ViewerGraph.viewerGraphToText(combined.splitTableNode(id), omitInternal = true)
    assert(back.contains("fillcolor=\"#ffffff\""), back)
    assert(back.contains("dashed"), back)

  test("match width: the widest drawn width in inches, rounded up to 0.01"):
    assertEquals(MatchWidth.inches(Seq(100.0, 165.6)), Some("2.3"))
    assertEquals(MatchWidth.inches(Seq(166.0)), Some("2.31"))
    assertEquals(MatchWidth.inches(Seq(72.0)), Some("1"))
    assertEquals(MatchWidth.inches(Nil), None)
