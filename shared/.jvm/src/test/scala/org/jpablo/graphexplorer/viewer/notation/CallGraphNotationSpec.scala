package org.jpablo.graphexplorer.viewer.notation

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.viewer.attributes.styleSubAttributes.StyleSubAttributes
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{SimpleGraph, toViewerGraph as dotJsonToViewerGraph}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph.viewerGraphToText
import org.jpablo.graphexplorer.viewer.models.*
import upickle.default.read

/** The call graph notation (ADR 0006): the kinds, the modifiers, and their looks. */
class CallGraphNotationSpec extends FunSuite:

  /** DOT text → ViewerGraph, the same path that the app uses on load. */
  private def load(text: String): ViewerGraph =
    val result = ScalaGraphviz.renderFormats(text, Seq("dot_json"))
    val json   = result.output.getOrElse("dot_json", fail(s"parse failed: ${result.errors.mkString("; ")}"))
    dotJsonToViewerGraph(read[SimpleGraph](json))

  private def callGraph(body: String): ViewerGraph =
    Notation.drawn(load(s"""digraph G { notation="call-graph"; $body }"""))

  private def attr(attrs: Attributes, name: String): Option[String] =
    attrs.get(AttributeId(name)).map(_.toString)

  private def node(g: ViewerGraph, id: String): Attributes = g.nodes(NodeId(id)).attributes

  private def arrow(g: ViewerGraph): Attributes = g.arrows.values.head.attributes

  private def styleTokens(attrs: Attributes): Set[String] =
    StyleSubAttributes.fromExpandedAttributes(attrs).toStyleStrings.fold(Set.empty)(_.split(",").toSet)

  test("the source names the call graph notation by its id"):
    assertEquals(Notation.byId("call-graph"), Some(CallGraph.notation))

  test("a function is a rounded box, and a value is an ellipse"):
    val g = callGraph("""f [kind="function"]; v [kind="value"];""")
    assertEquals(attr(node(g, "f"), "shape"), Some("box"))
    assertEquals(styleTokens(node(g, "f")), Set("rounded"))
    assertEquals(attr(node(g, "v"), "shape"), Some("ellipse"))

  test("the graph look puts the callers on the left, and a rankdir in the source wins"):
    assertEquals(attr(callGraph("f [kind=\"function\"];").elements.graphAttributes, "rankdir"), Some("LR"))
    assertEquals(attr(callGraph("rankdir=TB; f [kind=\"function\"];").elements.graphAttributes, "rankdir"), Some("TB"))

  test("a call is a solid arrow, and a dispatch is a dashed arrow with a hollow head"):
    val call = arrow(callGraph("""a -> b [kind="call"];"""))
    assertEquals(attr(call, "arrowhead"), Some("normal"))
    assertEquals(styleTokens(call), Set.empty[String])
    val dispatch = arrow(callGraph("""a -> b [kind="dispatch"];"""))
    assertEquals(attr(dispatch, "arrowhead"), Some("onormal"))
    assertEquals(styleTokens(dispatch), Set("dashed"))

  test("the certainty of a call sets its line style"):
    assertEquals(styleTokens(arrow(callGraph("""a -> b [kind="call" certainty="dynamic"];"""))), Set("dashed"))
    val reference = arrow(callGraph("""a -> b [kind="call" certainty="reference"];"""))
    assertEquals(styleTokens(reference), Set("dotted"))
    assertEquals(attr(reference, "arrowhead"), Some("vee"))

  test("an external function keeps its rounded corners, and it is filled grey and dashed"):
    val ext = node(callGraph("""f [kind="function" external="true"];"""), "f")
    assertEquals(styleTokens(ext), Set("rounded", "filled", "dashed"))
    assertEquals(attr(ext, "fillcolor"), Some("#DDDDDD"))

  test("the focus has a thick border, and a truncated member has a red border"):
    val g = callGraph("""f [kind="function" focus="true"]; t [kind="function" truncated="true"];""")
    assertEquals(attr(node(g, "f"), "penwidth"), Some("3"))
    assertEquals(attr(node(g, "t"), "color"), Some("#D55E00"))

  test("Graphviz draws the look of each kind and each modifier with no error"):
    val g = callGraph(
      """subgraph cluster_p { kind="package"; label="p";
        |  subgraph cluster_t { kind="type"; label="class T"; f [kind="function" focus="true"]; v [kind="value"]; }
        |  subgraph cluster_f { kind="file"; label="F.scala"; l [kind="lambda"]; g [kind="function" truncated="true"]; }
        |}
        |u [kind="unresolved" label="?run"]; x [kind="function" external="true"];
        |f -> v [kind="call"]; g -> f [kind="call" certainty="reference"]; f -> x [kind="dispatch"];
        |l -> u [kind="call" resolved="guess"]; g -> l [kind="call" mode="async"]; x -> g [kind="call" certainty="dynamic"];
        |""".stripMargin
    )
    val text   = viewerGraphToText(g, omitInternal = true)
    val result = ScalaGraphviz.renderFormats(text, Seq("svg"))
    assertEquals(result.errors, Vector.empty, text)
    val svg = result.output.getOrElse("svg", fail("no svg")).toLowerCase
    for color <- Seq("#d55e00", "#dddddd", "#eef1f5", "#fbf6e9") do assert(svg.contains(color), s"the SVG has no $color\n$text")

  test("the legend of a call graph names the kinds and the modifiers that the view shows"):
    val g = load(
      """digraph G { notation="call-graph";
        |  subgraph cluster_t { kind="type"; f [kind="function" focus="true"]; v [kind="value"]; }
        |  f -> v [kind="call"]; v -> f [kind="dispatch"];
        |}""".stripMargin
    )
    val legend = Legend.of(g).getOrElse(fail("no legend"))
    assertEquals(legend.title, "Call graph")
    assertEquals(
      legend.rows.map(r => r.part -> r.name),
      Seq(
        LegendPart.Node  -> "function",
        LegendPart.Node  -> "value",
        LegendPart.Node  -> "focus",
        LegendPart.Group -> "type",
        LegendPart.Arrow -> "call",
        LegendPart.Arrow -> "dispatch"
      )
    )
