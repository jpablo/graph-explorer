package org.jpablo.graphexplorer.viewer.notation

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.viewer.attributes.styleSubAttributes.StyleSubAttributes
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{SimpleGraph, toViewerGraph as dotJsonToViewerGraph}
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{BorderStyle, CornerStyle, FillColor, Style}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph.viewerGraphToText
import org.jpablo.graphexplorer.viewer.models.*
import upickle.default.read

/** How the source overrides the look of a notation (ADR 0006), and how an override survives a save and a load.
  *
  * The rule: an attribute in the source wins over the same attribute of the look. A `style` in the source replaces
  * the whole style of the look. When the panel changes one part of the style of an element with no source style, the
  * element keeps the other parts of the drawn style.
  */
class SourceOverrideSpec extends FunSuite:

  /** DOT text → ViewerGraph, the same path that the app uses on load. */
  private def load(text: String): ViewerGraph =
    val result = ScalaGraphviz.renderFormats(text, Seq("dot_json"))
    val json   = result.output.getOrElse("dot_json", fail(s"parse failed: ${result.errors.mkString("; ")}"))
    dotJsonToViewerGraph(read[SimpleGraph](json))

  private def typeGraph(body: String): ViewerGraph = load(s"""digraph G { notation="type-hierarchy"; $body }""")

  /** The source text of a graph, as a save writes it. */
  private def save(g: ViewerGraph): String = viewerGraphToText(g, omitInternal = true)

  private def reload(g: ViewerGraph): ViewerGraph = load(save(g))

  private def attr(attrs: Attributes, name: String): Option[String] = attrs.get(AttributeId(name)).map(_.toString)

  private def drawnNode(g: ViewerGraph, id: String): Attributes = Notation.drawn(g).nodes(NodeId(id)).attributes

  private def drawnArrow(g: ViewerGraph): Attributes = Notation.drawn(g).arrows.values.head.attributes

  private def styleTokens(attrs: Attributes): Set[String] =
    StyleSubAttributes.fromExpandedAttributes(attrs).toStyleStrings.fold(Set.empty)(_.split(",").toSet)

  private def set(g: ViewerGraph, id: ElementId, values: (AttributeId, String)*): ViewerGraph =
    g.updateAttributes(ElementIds(Set(id)), AttributeUpdates(values.map((k, v) => k -> AttrStatus.Single(AttrValue(v))).toMap))

  private val A = NodeId("A")

  // ------------------------------------------------------------ no fill

  test("a node with color none under a notation draws, and its drawing prints with no error"):
    val g     = typeGraph("""A [kind="class" color="none"];""")
    val drawn = Notation.drawn(g)
    save(drawn) // the printer must not assert
    assertEquals(attr(drawn.nodes(A).attributes, "fillcolor"), None)
    assert(!styleTokens(drawn.nodes(A).attributes).contains("filled"), styleTokens(drawn.nodes(A).attributes))

  test("Fill none from the panel draws no fill, and the choice survives a save and a load"):
    val g = set(typeGraph("""A [kind="class"];"""), A, FillColor.attrId -> FillColor.none)
    save(Notation.drawn(g)) // the printer must not assert
    assert(!styleTokens(drawnNode(g, "A")).contains("filled"), styleTokens(drawnNode(g, "A")))
    assertEquals(attr(drawnNode(g, "A"), "fillcolor"), None)
    val again = reload(g)
    assert(!styleTokens(drawnNode(again, "A")).contains("filled"), s"${styleTokens(drawnNode(again, "A"))}\n${save(g)}")

  // ------------------------------------------------------------ fill color

  test("a fill color in the source wins over the look, also with no style in the source"):
    val g = typeGraph("""C [kind="class" fillcolor="pink"]; T [kind="trait" fillcolor="pink"];""")
    assertEquals(attr(drawnNode(g, "C"), "fillcolor"), Some("pink"))
    assertEquals(styleTokens(drawnNode(g, "C")), Set("filled"))
    assertEquals(attr(drawnNode(g, "T"), "fillcolor"), Some("pink"))
    assertEquals(styleTokens(drawnNode(g, "T")), Set("filled", "rounded"))
    val again = reload(g)
    assertEquals(attr(drawnNode(again, "C"), "fillcolor"), Some("pink"), save(g))
    assertEquals(attr(drawnNode(again, "T"), "fillcolor"), Some("pink"), save(g))
    assertEquals(styleTokens(drawnNode(again, "T")), Set("filled", "rounded"))

  test("a radial style in the source keeps the fill color of the source, with no filled"):
    // Graphviz fills a radial node with the fill color, also with no `filled` token. Before the fix, the drawn node
    // lost its fill color, because only the fill part gave a fill.
    val g = typeGraph("""A [kind="class" style=radial fillcolor="red:blue"];""")
    save(Notation.drawn(g)) // the printer must not assert
    assertEquals(attr(drawnNode(g, "A"), "fillcolor"), Some("red:blue"))
    assertEquals(attr(drawnNode(g, "A"), "style"), Some("radial"))
    assert(!styleTokens(drawnNode(g, "A")).contains("filled"), styleTokens(drawnNode(g, "A")))
    val again = reload(g)
    assertEquals(attr(drawnNode(again, "A"), "fillcolor"), Some("red:blue"), save(g))
    assertEquals(attr(drawnNode(again, "A"), "style"), Some("radial"), save(g))

  // ------------------------------------------------------------ the style rule

  test("a style in the source replaces the whole style of the look"):
    assertEquals(styleTokens(drawnNode(typeGraph("""A [kind="trait" style="dashed"];"""), "A")), Set("dashed"))

  test("a style part from the panel keeps the other parts of the drawn style, and survives a save and a load"):
    val corner = set(typeGraph("""A [kind="trait"];"""), A, CornerStyle.attrId -> CornerStyle.normal.toString)
    assertEquals(styleTokens(drawnNode(corner, "A")), Set("filled"))
    assertEquals(styleTokens(drawnNode(reload(corner), "A")), Set("filled"), save(corner))

    val border = set(typeGraph("""A [kind="trait" external="true"];"""), A, BorderStyle.attrId -> BorderStyle.solid.toString)
    assertEquals(styleTokens(drawnNode(border, "A")), Set("filled", "rounded"))
    assertEquals(styleTokens(drawnNode(reload(border), "A")), Set("filled", "rounded"), save(border))

  test("an arrow style from the panel replaces the look style, in memory and after a load"):
    val g     = typeGraph("""B -> A [kind="implements"];""")
    val arrow = g.arrows.keys.head
    val bold  = set(g, arrow, Style.attrId -> "bold")
    assertEquals(styleTokens(drawnArrow(bold)), Set("bold"))
    assertEquals(styleTokens(drawnArrow(reload(bold))), Set("bold"), save(bold))

  test("a solid arrow style survives two saves and loads"):
    val g      = typeGraph("""B -> A [kind="implements"];""")
    val solid  = set(g, g.arrows.keys.head, Style.attrId -> "solid")
    val once   = reload(solid)
    val twice  = reload(once)
    for (name, graph) <- Seq("in memory" -> solid, "after one load" -> once, "after two loads" -> twice) do
      assert(!styleTokens(drawnArrow(graph)).contains("dashed"), s"$name: ${styleTokens(drawnArrow(graph))}\n${save(graph)}")

  test("the panel sees the style of an arrow look"):
    val g = typeGraph("""B -> A [kind="implements"];""")
    assertEquals(Notation.lookValues(g, ElementIds(Set(g.arrows.keys.head))).single(Style.attrId), Some("dashed"))

  // ------------------------------------------------------------ labels

  test("an empty label from the reader does not hide the label of the look"):
    val g = typeGraph(
      """A [kind="trait"]; B [kind="trait"]; C [kind="class"]; A -> B [kind="self-type"]; C -> A [kind="instance" label="given"];"""
    )
    val selfType = Notation.drawn(g).arrows.values.find(a => a.source == NodeId("A")).getOrElse(fail("no arrow A -> B"))
    assertEquals(attr(selfType.attributes, "label"), Some("«self»"))

  // ------------------------------------------------------------ reset

  test("Reset all keeps the kind and the modifiers of an element"):
    val g     = typeGraph("""A [kind="trait" sealed="true" color="red"];""").resetAttributes(ElementIds(Set(A)))
    val attrs = g.nodes(A).attributes
    assertEquals(attr(attrs, "kind"), Some("trait"))
    assertEquals(attr(attrs, "sealed"), Some("true"))
    assertEquals(attr(attrs, "color"), None)

  // ------------------------------------------------------------ the panel values of a selection

  test("a look value that only some selected elements get is Multiple"):
    val g    = typeGraph("""A [kind="trait"]; B;""")
    val look = Notation.lookValues(g, ElementIds(Set(A, NodeId("B"))))
    assertEquals(look.values.statuses.get(FillColor.attrId), Some(AttrStatus.Multiple))
    assertEquals(look.single(FillColor.attrId), None)
    val sealedOne = typeGraph("""S [kind="class" sealed="true"]; P [kind="class"];""")
    val both      = Notation.lookValues(sealedOne, ElementIds(Set(NodeId("S"), NodeId("P"))))
    assertEquals(both.values.statuses.get(AttributeId("peripheries")), Some(AttrStatus.Multiple))
