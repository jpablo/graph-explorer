package org.jpablo.graphexplorer.viewer.notation

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.viewer.attributes.styleSubAttributes.StyleSubAttributes
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{SimpleGraph, toViewerGraph as dotJsonToViewerGraph}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph.viewerGraphToText
import org.jpablo.graphexplorer.viewer.models.*
import upickle.default.read

/** The look of a notation (ADR 0006): the source holds the kinds, and the app adds the look when it draws. */
class NotationSpec extends FunSuite:

  /** DOT text → ViewerGraph, the same path that the app uses on load. */
  private def load(text: String): ViewerGraph =
    val result = ScalaGraphviz.renderFormats(text, Seq("dot_json"))
    val json   = result.output.getOrElse("dot_json", fail(s"parse failed: ${result.errors.mkString("; ")}"))
    dotJsonToViewerGraph(read[SimpleGraph](json))

  private def typeGraph(body: String): ViewerGraph =
    load(s"""digraph G { notation="type-hierarchy"; $body }""")

  private def attr(attrs: Attributes, name: String): Option[String] =
    attrs.get(AttributeId(name)).map(_.toString)

  private def nodeAttrs(g: ViewerGraph, id: String): Attributes = g.nodes(NodeId(id)).attributes

  private def arrowAttrs(g: ViewerGraph): Attributes = g.arrows.values.head.attributes

  /** The tokens of the `style` that the DOT text of the element gets. */
  private def styleTokens(attrs: Attributes): Set[String] =
    StyleSubAttributes.fromExpandedAttributes(attrs).toStyleStrings.fold(Set.empty)(_.split(",").toSet)

  test("a diagram with no notation draws as its source"):
    val g = load("""digraph G { A [kind="trait"]; B -> A [kind="extends"]; }""")
    assertEquals(Notation.drawn(g), g)

  test("a diagram with an unknown notation draws as its source"):
    val g = load("""digraph G { notation="no-such-notation"; A [kind="trait"]; }""")
    assertEquals(Notation.drawn(g), g)

  test("a trait gets the look of its kind"):
    val a = nodeAttrs(Notation.drawn(typeGraph("""A [kind="trait"];""")), "A")
    assertEquals(attr(a, "shape"), Some("box"))
    assertEquals(attr(a, "fillcolor"), Some("#56B4E9"))
    assertEquals(styleTokens(a), Set("filled", "rounded"))

  test("an unknown kind gets no look"):
    val g = typeGraph("""A [kind="no-such-kind"];""")
    assertEquals(nodeAttrs(Notation.drawn(g), "A"), nodeAttrs(g, "A"))

  test("an attribute in the source wins over the look of the kind"):
    // On load, the graph drops a fillcolor with no `filled` style, as Graphviz ignores it. So the source fills.
    val a = nodeAttrs(Notation.drawn(typeGraph("""A [kind="trait" style="filled" fillcolor="red" shape="ellipse"];""")), "A")
    assertEquals(attr(a, "fillcolor"), Some("red"))
    assertEquals(attr(a, "shape"), Some("ellipse"))

  test("a part of style in the source wins, and the other parts of the look stay"):
    val a = nodeAttrs(Notation.drawn(typeGraph("""A [kind="trait" style="dashed"];""")), "A")
    assertEquals(styleTokens(a), Set("filled", "rounded", "dashed"))

  test("a default node attribute of the source also wins over the look of the kind"):
    // On load, Graphviz gives each node the defaults of `node [...]`, so a default is a source attribute.
    val a = nodeAttrs(Notation.drawn(typeGraph("""node [style=filled fillcolor="yellow"]; A [kind="trait"];""")), "A")
    assertEquals(attr(a, "fillcolor"), Some("yellow"))
    assertEquals(attr(a, "shape"), Some("box"))

  test("a modifier changes the look of the kind"):
    val a = nodeAttrs(Notation.drawn(typeGraph("""A [kind="trait" external="true" sealed="true"];""")), "A")
    assertEquals(attr(a, "fillcolor"), Some("#DDDDDD"))
    assertEquals(attr(a, "peripheries"), Some("2"))
    assertEquals(styleTokens(a), Set("filled", "rounded", "dashed"))

  test("a modifier with an other value has no effect"):
    val a = nodeAttrs(Notation.drawn(typeGraph("""A [kind="class" external="false"];""")), "A")
    assertEquals(attr(a, "fillcolor"), Some("#009E73"))

  test("an arrow kind gets its look, and a guess is light grey"):
    val a = arrowAttrs(Notation.drawn(typeGraph("""B -> A [kind="implements" resolved="guess"];""")))
    assertEquals(attr(a, "arrowhead"), Some("onormal"))
    assertEquals(attr(a, "color"), Some("#999999"))
    assertEquals(styleTokens(a), Set("dashed"))

  test("the label of a self-type arrow comes from the look, and a label in the source wins"):
    val look   = arrowAttrs(Notation.drawn(typeGraph("""B -> A [kind="self-type"];""")))
    val source = arrowAttrs(Notation.drawn(typeGraph("""B -> A [kind="self-type" label="needs"];""")))
    assertEquals(attr(look, "label"), Some("«self»"))
    assertEquals(attr(source, "label"), Some("needs"))

  test("a group kind gets its look"):
    val g = Notation.drawn(typeGraph("""subgraph cluster_p { kind="package"; label="p"; A; }"""))
    val attrs = g.groups.values.head.attributes
    assertEquals(attr(attrs, "color"), Some("#999999"))
    assertEquals(styleTokens(attrs), Set("rounded"))

  test("the graph look puts supertypes on top, and a rankdir in the source wins"):
    assertEquals(attr(Notation.drawn(typeGraph("A;")).elements.graphAttributes, "rankdir"), Some("BT"))
    assertEquals(attr(Notation.drawn(typeGraph("rankdir=LR; A;")).elements.graphAttributes, "rankdir"), Some("LR"))

  test("the drawn graph keeps its element ids"):
    val g = typeGraph("""A [kind="trait"]; B [kind="class"]; B -> A [kind="extends"];""")
    val d = Notation.drawn(g)
    assertEquals(d.nodeIds, g.nodeIds)
    assertEquals(d.arrowIds, g.arrowIds)

  test("Graphviz draws the look of each kind with no error"):
    val g = typeGraph(
      """subgraph cluster_p { kind="package"; label="p";
        |  T [kind="trait" sealed="true"]; C [kind="class"]; O [kind="object"]; X [kind="abstract"];
        |  E [kind="enum"]; EC [kind="enum-case"]; EV [kind="enum-value"]; L [kind="alias"]; Ext [kind="trait" external="true"]; }
        |C -> T [kind="extends"]; O -> T [kind="implements"]; X -> T [kind="instance" label="given"];
        |T -> Ext [kind="self-type"]; L -> C [kind="alias-of"]; EC -> E [kind="extends"]; EV -> E [kind="opaque-of" resolved="guess"];
        |""".stripMargin
    )
    val text   = viewerGraphToText(Notation.drawn(g), omitInternal = true)
    val result = ScalaGraphviz.renderFormats(text, Seq("svg"))
    assertEquals(result.errors, Vector.empty, text)
    val svg = result.output.getOrElse("svg", fail("no svg")).toLowerCase
    for color <- Seq("#56b4e9", "#009e73", "#cc79a7", "#e69f00", "#f0e442", "#dddddd") do
      assert(svg.contains(color), s"the SVG has no $color\n$text")

  // --- the values that the panels show ---

  private def ids(xs: ElementId*): ElementIds = ElementIds(xs.toSet)

  test("the panel values of a node are the look of its kind and its modifiers, without the source values"):
    val g    = typeGraph("""A [kind="trait" focus="true" fillcolor="red" style="filled"];""")
    val look = Notation.lookValues(g, ids(NodeId("A")))
    assertEquals(look.notation, "Type hierarchy")
    assertEquals(look.single(AttributeId("shape")), Some("box"))
    assertEquals(look.single(AttributeId("penwidth")), Some("3"))
    // The panel shows the source value of fillcolor; the look keeps its own value, and the row decides.
    assertEquals(look.single(AttributeId("fillcolor")), Some("#56B4E9"))
    assertEquals(look.single(AttributeId("kind")), None)

  test("two nodes of two kinds give Multiple for a value that differs, and Single for a value that they share"):
    val g    = typeGraph("""A [kind="trait"]; B [kind="class"];""")
    val look = Notation.lookValues(g, ids(NodeId("A"), NodeId("B")))
    assertEquals(look.values.statuses.get(AttributeId("fillcolor")), Some(AttrStatus.Multiple))
    assertEquals(look.single(AttributeId("shape")), Some("box"))

  test("the panel values of an arrow and of a group come from their own rules"):
    val g     = typeGraph("""subgraph cluster_p { kind="package"; A; B; } B -> A [kind="implements"];""")
    val arrow = g.arrows.keys.head
    val group = g.groups.keys.find(_.value.contains("p")).get
    assertEquals(Notation.lookValues(g, ids(arrow)).single(AttributeId("arrowhead")), Some("onormal"))
    assertEquals(Notation.lookValues(g, ids(group)).single(AttributeId("color")), Some("#999999"))

  test("a diagram with no notation gives no panel values"):
    val g = load("""digraph G { A [kind="trait"]; }""")
    assertEquals(Notation.lookValues(g, ids(NodeId("A"))), LookValues.none)
    assertEquals(Notation.graphLookValues(g), LookValues.none)

  test("the Diagram panel gets the graph look of the notation"):
    assertEquals(Notation.graphLookValues(typeGraph("A;")).single(AttributeId("rankdir")), Some("BT"))

  // --- rules that each notation must keep ---

  private def allLooks: Seq[(String, Look)] =
    for
      n     <- Notation.all
      rules <- Seq(n.nodes, n.arrows, n.groups)
      look  <- rules.kinds.map(k => s"${n.id}/${k.name}" -> k.look) ++ rules.modifiers.map(m => s"${n.id}/${m.attribute}" -> m.look)
    yield look

  test("a look with a fill color also fills the element"):
    // Without `filled`, Graphviz ignores the fill color, and the graph drops it.
    for (name, look) <- allLooks if look.dot.contains("fillcolor") do
      assert(look.dot.get("style").exists(_.split(",").contains("filled")), s"$name has a fillcolor but no filled style")

  test("two kinds of one type of element never have the same look"):
    // One symbol for one meaning (Moody, semiotic clarity).
    for n <- Notation.all; rules <- Seq(n.nodes, n.arrows, n.groups) do
      val looks = rules.kinds.map(_.look.dot)
      assertEquals(looks.distinct.size, looks.size, s"${n.id} has two kinds with one look")

  test("the names of the kinds are unique, and each notation has a unique id"):
    assertEquals(Notation.all.map(_.id).distinct.size, Notation.all.size)
    for n <- Notation.all; rules <- Seq(n.nodes, n.arrows, n.groups) do
      assertEquals(rules.kinds.map(_.name).distinct.size, rules.kinds.size, n.id)
