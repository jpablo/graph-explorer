package org.jpablo.graphexplorer.viewer.notation

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.viewer.attributes.styleSubAttributes.StyleSubAttributes
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{SimpleGraph, toViewerGraph as dotJsonToViewerGraph}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph.viewerGraphToText
import org.jpablo.graphexplorer.viewer.models.*
import upickle.default.read

/** The call graph notation (ADR 0006): the kinds, the grades, the modifiers, and their looks. `CallGraphFlowSpec` has the
  * labels, the ends of the arrows, and the stacks.
  */
class CallGraphNotationSpec extends FunSuite:

  /** DOT text → ViewerGraph, the same path that the app uses on load. */
  private def load(text: String): ViewerGraph =
    val result = ScalaGraphviz.renderFormats(text, Seq("dot_json"))
    val json   = result.output.getOrElse("dot_json", fail(s"parse failed: ${result.errors.mkString("; ")}"))
    dotJsonToViewerGraph(read[SimpleGraph](json))

  private def source(body: String): ViewerGraph = load(s"""digraph G { notation="call-graph"; $body }""")

  private def callGraph(body: String): ViewerGraph = Notation.drawn(source(body))

  private def attr(attrs: Attributes, name: String): Option[String] =
    attrs.get(AttributeId(name)).map(_.toString)

  private def node(g: ViewerGraph, id: String): Attributes = g.nodes(NodeId(id)).attributes

  private def arrow(g: ViewerGraph): Attributes = g.arrows.values.head.attributes

  private def arrow(g: ViewerGraph, tail: String, head: String): Attributes =
    g.arrows.values.find(a => a.source.value == tail && a.target.value == head).getOrElse(fail(s"no arrow $tail -> $head")).attributes

  private def styleTokens(attrs: Attributes): Set[String] =
    StyleSubAttributes.fromExpandedAttributes(attrs).toStyleStrings.fold(Set.empty)(_.split(",").toSet)

  test("the source names the call graph notation by its id"):
    assertEquals(Notation.byId("call-graph"), Some(CallGraph.notation))

  test("a function has round corners, and a value has sharp corners"):
    val g = callGraph("""f [kind="function"]; v [kind="value"];""")
    assertEquals(attr(node(g, "f"), "shape"), Some("box"))
    assertEquals(styleTokens(node(g, "f")), Set("rounded", "filled"))
    assertEquals(attr(node(g, "v"), "shape"), Some("box"))
    assertEquals(styleTokens(node(g, "v")), Set("filled"))

  test("the graph look puts the callers on the left, and a rankdir in the source wins"):
    assertEquals(attr(callGraph("f [kind=\"function\"];").elements.graphAttributes, "rankdir"), Some("LR"))
    assertEquals(attr(callGraph("rankdir=TB; f [kind=\"function\"];").elements.graphAttributes, "rankdir"), Some("TB"))

  test("the graph look ranks the members by their calls, and not by their groups"):
    assertEquals(attr(callGraph("f [kind=\"function\"];").elements.graphAttributes, "newrank"), Some("true"))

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

  test("the focus is dark with a white text, and a truncated member has no red border"):
    val g = callGraph("""f [kind="function" focus="true"]; t [kind="function" truncated="true"];""")
    assertEquals(attr(node(g, "f"), "fillcolor"), Some("#16323C"))
    assertEquals(attr(node(g, "f"), "fontcolor"), Some("#FFFFFF"))
    assertNotEquals(attr(node(g, "t"), "color"), Some("#D55E00"))

  // ------------------------------------------------------------ the side and the distance

  /** far → near → F → callee → far2, and side, which no arrow connects to the focus. */
  private def Chain =
    """F [kind="function" focus="true"]; far [kind="function"]; near [kind="function"]; callee [kind="function"];
      |far2 [kind="function"]; side [kind="function"];
      |far -> near [kind="call"]; near -> F [kind="call"]; F -> callee [kind="call"]; callee -> far2 [kind="call"];
      |""".stripMargin

  private def fill(g: ViewerGraph, id: String) = attr(node(g, id), "fillcolor")

  test("the color of a caller gets lighter with its distance from the focus, and a callee is amber"):
    val g = callGraph(Chain)
    assertEquals(fill(g, "near"), Some("#B5D8F0"))
    assertEquals(fill(g, "far"), Some("#CBE3F4"))
    assertEquals(fill(g, "callee"), Some("#FCE9C4"))
    assertEquals(fill(g, "far2"), Some("#FCE9C4"))

  test("a member that the focus does not reach, and each member of a view with no focus, has the neutral color"):
    assertEquals(fill(callGraph(Chain), "side"), Some("#F4F7F9"))
    val noFocus = callGraph(Chain.replace("focus=\"true\"", ""))
    assertEquals(noFocus.nodeIds.map(id => fill(noFocus, id.value)), Set(Option("#F4F7F9")))

  test("an arrow has the color of its side, and the arrows of the focus are thick"):
    val g = callGraph(Chain)
    assertEquals(attr(arrow(g, "near", "F"), "color"), Some("#1F6FA6"))
    assertEquals(attr(arrow(g, "near", "F"), "penwidth"), Some("1.9"))
    assertEquals(attr(arrow(g, "far", "near"), "color"), Some("#4287B5"))
    assertEquals(attr(arrow(g, "far", "near"), "penwidth"), Some("1.2"))
    assertEquals(attr(arrow(g, "F", "callee"), "color"), Some("#D8951C"))
    assertEquals(attr(arrow(g, "callee", "far2"), "color"), Some("#EFD6A6"))

  test("a caller more than seven calls away has the last color"):
    val names = (1 to 9).map(i => s"c$i")
    val body  = names.map(n => s"$n [kind=\"function\"];").mkString + "F [kind=\"function\" focus=\"true\"]; c1 -> F [kind=\"call\"];" +
      names.zip(names.drop(1)).map((near, far) => s"$far -> $near [kind=\"call\"];").mkString
    val g = callGraph(body)
    assertEquals(fill(g, "c6"), Some("#F7FBFD"))
    assertEquals(fill(g, "c7"), Some("#F9FCFE"))
    assertEquals(fill(g, "c9"), Some("#F9FCFE"))

  test("a member on the two sides has the color of the nearer side, and a caller wins when the distances are equal"):
    val g = callGraph(
      """F [kind="function" focus="true"]; both [kind="function"]; mid [kind="function"]; near [kind="function"]; first [kind="function"];
        |both -> F [kind="call"]; F -> both [kind="call"];
        |F -> first [kind="call"]; first -> mid [kind="call"]; mid -> near [kind="call"]; near -> F [kind="call"];
        |""".stripMargin
    )
    assertEquals(fill(g, "both"), Some("#B5D8F0"))
    assertEquals(fill(g, "first"), Some("#FCE9C4"))
    assertEquals(fill(g, "mid"), Some("#CBE3F4"))
    assertEquals(fill(g, "near"), Some("#B5D8F0"))

  test("with two foci, the distance counts from the nearest focus"):
    val g = callGraph(
      """F [kind="function" focus="true"]; G [kind="function" focus="true"]; a [kind="function"]; b [kind="function"];
        |a -> b [kind="call"]; b -> F [kind="call"]; a -> G [kind="call"];
        |""".stripMargin
    )
    assertEquals(fill(g, "a"), Some("#B5D8F0"))
    assertEquals(fill(g, "F"), Some("#16323C"))
    assertEquals(fill(g, "G"), Some("#16323C"))

  test("an attribute in the source wins over the color of the distance"):
    val g = callGraph(Chain.replace("near [kind=\"function\"]", "near [kind=\"function\" fillcolor=\"#ABCDEF\" style=\"filled\"]"))
    assertEquals(fill(g, "near"), Some("#ABCDEF"))
    assertEquals(attr(node(g, "near"), "color"), Some("#1F6FA6"))

  test("the source cannot set the side of a member, and the drawn graph does not hold the side"):
    val g = callGraph("""a [kind="function" caller="1"]; b [kind="function" focus="true"]; c [kind="function"]; c -> b [kind="call"];""")
    assertEquals(fill(g, "a"), Some("#F4F7F9"))
    assertEquals(attr(node(g, "c"), "caller"), None)

  test("the panels read the same look as the canvas"):
    val s     = source(Chain)
    val drawn = Notation.drawn(s)
    for id <- Seq("near", "far", "callee", "side") do
      assertEquals(Notation.lookValues(s, ElementIds.from(NodeId(id))).single(AttributeId("fillcolor")), fill(drawn, id), id)

  test("an unresolved callee has no fill, on the canvas and in the panels"):
    val s = source("""F [kind="function" focus="true"]; u [kind="unresolved"]; F -> u [kind="call"];""")
    assertEquals(fill(Notation.drawn(s), "u"), None)
    assertEquals(Notation.lookValues(s, ElementIds.from(NodeId("u"))).single(AttributeId("fillcolor")), None)

  test("a grade has no style, because the panel writes the style of the look into the source"):
    for
      n     <- Notation.all
      rules <- Seq(n.nodes, n.arrows, n.groups)
      g     <- rules.grades
      look  <- g.first +: g.later
    do assertEquals(look.dot.get("style"), None, s"${n.id} ${g.attribute}")

  // ------------------------------------------------------------ the whole drawing

  test("Graphviz draws the look of each kind and each modifier with no error"):
    val s = source(
      """subgraph cluster_p { kind="package"; label="p";
        |  subgraph cluster_t { kind="type"; label="class T"; f [kind="function" focus="true"]; v [kind="value"]; }
        |  subgraph cluster_f { kind="file"; label="F.scala"; l [kind="lambda"]; g [kind="function" truncated="true"]; }
        |}
        |u [kind="unresolved" label="?run"]; x [kind="function" external="true"];
        |f -> v [kind="call"]; g -> f [kind="call" certainty="reference"]; f -> x [kind="dispatch"];
        |l -> u [kind="call" resolved="guess"]; g -> l [kind="call" mode="async"]; x -> g [kind="call" certainty="dynamic"];
        |""".stripMargin
    )
    val drawn  = Notation.drawnView(Notation.drawn(s), ElementIds(), Set.empty, Set.empty, freeLayout = false, columns = false)
    val text   = viewerGraphToText(drawn, omitInternal = true)
    val result = ScalaGraphviz.renderFormats(text, Seq("svg"))
    assertEquals(result.errors, Vector.empty, text)
    val svg = result.output.getOrElse("svg", fail("no svg")).toLowerCase
    for color <- Seq("#16323c", "#dddddd", "#fce9c4", "#0f7c9b") do assert(svg.contains(color), s"the SVG has no $color\n$text")
    assert(!svg.contains("#d55e00"), "the SVG has the red frame of a truncated member")

  test("the legend of a call graph names the kinds, the sides and the modifiers that the view shows"):
    val g = load(
      """digraph G { notation="call-graph";
        |  subgraph cluster_t { kind="type"; f [kind="function" focus="true"]; v [kind="value"]; }
        |  c [kind="function"]; w [kind="value"];
        |  f -> v [kind="call"]; v -> f [kind="dispatch"]; c -> f [kind="call"]; f -> w [kind="call"];
        |}""".stripMargin
    )
    val legend = Legend.of(g).getOrElse(fail("no legend"))
    assertEquals(legend.title, "Call graph")
    assertEquals(
      legend.rows.map(r => r.part -> r.name),
      Seq(
        LegendPart.Node  -> "function",
        LegendPart.Node  -> "value",
        LegendPart.Node  -> "caller",
        LegendPart.Node  -> "callee",
        LegendPart.Node  -> "focus",
        LegendPart.Group -> "type",
        LegendPart.Arrow -> "call",
        LegendPart.Arrow -> "dispatch"
      )
    )
