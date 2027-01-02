package org.jpablo.graphexplorer.viewer.notation

import munit.ScalaCheckSuite
import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.graphviz.html.{HtmlLabel, HtmlParser}
import org.jpablo.graphexplorer.graphviz.layout.NodeSize
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{SimpleGraph, toViewerGraph as dotJsonToViewerGraph}
import org.jpablo.graphexplorer.viewer.formats.dot.LabelSummary
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph.viewerGraphToText
import org.jpablo.graphexplorer.viewer.models.*
import org.scalacheck.Gen
import org.scalacheck.Prop.*
import upickle.default.read

import scala.collection.immutable.VectorMap

/** The drawing of a call graph (`docs/plan-notations.md`, "Flow"): the labels with the type name, the ends of the arrows,
  * and the stacks of the overrides.
  */
class CallGraphFlowSpec extends ScalaCheckSuite:

  // The read of the app for the `dot` engine. It gives the form of each label.
  private def load(text: String): ViewerGraph =
    val json = ScalaGraphviz.structureJson(text).fold(e => fail(s"parse failed: $e"), identity)
    dotJsonToViewerGraph(read[SimpleGraph](json))

  private def source(body: String): ViewerGraph = load(s"""digraph G { notation="call-graph"; $body }""")

  private def draw(
      g:         ViewerGraph,
      hidden:    Set[ElementId] = Set.empty,
      collapsed: Set[GroupId] = Set.empty,
      open:      Set[NodeId] = Set.empty,
      free:      Boolean = false
  ): ViewerGraph =
    Notation.drawnView(Notation.drawn(g), ElementIds(hidden), collapsed, open, free, columns = false)

  private def attr(attrs: Attributes, name: String): Option[String] = attrs.get(AttributeId(name)).map(_.toString)
  private def node(g: ViewerGraph, id: String): Attributes          = g.nodes(NodeId(id)).attributes
  private def labelText(g: ViewerGraph, id: String): String         = node(g, id).get(AttributeId("label")).fold("")(_.toString)
  private def lines(g: ViewerGraph, id: String): Vector[String] =
    LabelSummary.lines(node(g, id).get(AttributeId("label")).getOrElse(AttrValue.empty))

  extension (label: HtmlLabel)
    /** Each text that Graphviz draws for the label, in the order of the label. */
    private def runs: Vector[String] = label match
      case HtmlLabel.Text(t)     => t.spans.toVector.flatMap(_.items.map(_.str))
      case HtmlLabel.Table(t)    => t.rows.toVector.flatten.flatMap(_.content.runs)
      case HtmlLabel.Image(_, _) => Vector.empty

  private def group(g: ViewerGraph, name: String): GroupId =
    g.groupIds.find(_.value == name).getOrElse(fail(s"no group $name in ${g.groupIds}"))

  private def Types =
    """subgraph cluster_p { kind="package"; label="app.core";
      |  subgraph cluster_t { kind="type"; label="object Settings"; f [label="read" kind="function" focus="true"]; v [label="path" kind="value" truncated="true"]; }
      |  subgraph cluster_f { kind="file"; label="main.scala"; m [label="main" kind="function"]; }
      |}
      |subgraph cluster_q { kind="package"; label="app.util"; subgraph cluster_u { kind="type"; label="trait Io"; w [label="a<b" kind="function"]; } }
      |x [label="loose" kind="function"];
      |m -> f [kind="call"]; f -> v [kind="call"]; w -> f [kind="call"]; x -> f [kind="call"];
      |""".stripMargin

  // ------------------------------------------------------------ the labels

  test("the label shows the type of the member above its name, with no keyword"):
    val g = draw(source(Types))
    assertEquals(lines(g, "f"), Vector("■ Settings", "read"))
    assertEquals(lines(g, "m"), Vector("■ main.scala", "main"))
    assertEquals(lines(g, "x"), Vector("loose"))

  test("a truncated member has a mark after its name"):
    assertEquals(lines(draw(source(Types)), "v"), Vector("■ Settings", "path ⋯"))

  // Graphviz reads POINT-SIZE as an integer. With a fraction, the drawing has a smaller text than the source says.
  test("the type name has the size 10, and the size 11 on the focus"):
    val g = draw(source(Types))
    def sizes(id: String): Vector[String] =
      "POINT-SIZE='([^']*)'".r.findAllMatchIn(labelText(g, id)).map(_.group(1)).toVector
    assertEquals(sizes("m"), Vector("9", "10"))
    assertEquals(sizes("f"), Vector("10", "11"))
    assertEquals(sizes("v"), Vector("9", "10", "11"))

  test("the text of a name is not markup"):
    val g = draw(source(Types))
    assertEquals(lines(g, "w"), Vector("■ Io", "a<b"))
    for id <- g.nodeIds do
      assert(HtmlParser.parse(labelText(g, id.value)).isDefined, labelText(g, id.value))
      // The Mermaid writer escapes a double quote, and then Mermaid reads a wrong color.
      assert(!labelText(g, id.value).contains('"'), labelText(g, id.value))

  // The label of a member is an HTML-like label, and Graphviz changes `\N` in it into the name of the node.
  for label <- List(""""C:\\New"""", """<<b>C:\\New</b>>""") do
    test(s"a backslash in the name of a type is a character, for the label $label"):
      val g     = draw(source(Types.replace(""""object Settings"""", label)))
      val drawn = NodeSize.htmlLabel(labelText(g, "f"), NodeSize.LabelCtx(node = Some("NODE"), graphName = "G", latin1 = false))
      val texts = drawn.fold(Vector.empty)(l => l.runs)
      assertEquals(texts, Vector("■ ", """C:\New""", "read"))

      val stack = draw(source(overrides(5).replace(""""class base1"""", label)))
      val tip   = attr(node(stack, stackNode(stack).value), "tooltip").getOrElse(fail("the stack has no tooltip"))
      assert(tip.split("""\\n(?=base)""").contains("""C:\\New"""), s"the tooltip is $tip")

  // Found on 2026-12-30: the drawing had the two lines `C:` and `ogs`.
  test("a backslash in the name of a member does not end the line"):
    val g = draw(source(Types.replace(""""read"""", """"C:\\logs"""")))
    assertEquals(lines(g, "f"), Vector("■ Settings", """C:\logs"""))

  test("the drawing has no box for a package, a type or a file, and it keeps a group with no kind"):
    val g = draw(source(Types + """subgraph cluster_mine { label="my notes"; x; }"""))
    assertEquals(g.groupIds.map(_.value), Set("mine"))
    assertEquals(g.membership(NodeId("x")), Some(group(g, "mine")))
    assertEquals(g.nodeIds, source(Types).nodeIds)

  test("each package has its own color, and a hide of a package does not change the color of an other package"):
    val s     = source(Types)
    val color = "COLOR='(#[0-9A-F]{6})'>■".r
    def mark(g: ViewerGraph, id: String) = color.findFirstMatchIn(labelText(g, id)).map(_.group(1))
    val all  = draw(s)
    val less = draw(s, hidden = Set(NodeId("f"), NodeId("v"), NodeId("m")))
    assert(mark(all, "m").isDefined && mark(all, "m") != mark(all, "w"), s"${mark(all, "m")} ${mark(all, "w")}")
    assertEquals(mark(less, "w"), mark(all, "w"))

  test("a label with markup in the source does not change, and a font of the source stays"):
    val g = draw(source("""a [label=<<b>mine</b>> kind="function"]; b [label="b" kind="function" fontname="Arial"];"""))
    assertEquals(labelText(g, "a"), "<b>mine</b>")
    assertEquals(attr(node(g, "b"), "fontname"), Some("Arial"))

  test("the form of the source label decides if a label is a name or markup"):
    val g = draw(source("""a [label="Map<b> k" kind="function"]; b [label=<hello> kind="function"];"""))
    assertEquals(lines(g, "a"), Vector("Map<b> k"))
    assertEquals(labelText(g, "b"), "hello")

  test("a member with no label shows its id"):
    assertEquals(lines(draw(source("""a [kind="function"];""")), "a"), Vector("a"))

  test("the names of the keywords go away only at the start"):
    assertEquals(CallGraphRules.withoutKeyword("case class Point"), "Point")
    assertEquals(CallGraphRules.withoutKeyword("Settings.scala"), "Settings.scala")
    assertEquals(CallGraphRules.withoutKeyword("anonymous class in A"), "anonymous class in A")
    assertEquals(CallGraphRules.withoutKeyword("type"), "type")

  test("a collapsed type is one node with the name of the type"):
    val s = source(Types)
    val g = draw(s, collapsed = Set(group(s, "t")))
    assertEquals(labelText(g, group(s, "t").value), "object Settings")

  // ------------------------------------------------------------ the arrows

  private def ports(g: ViewerGraph): Set[(Option[String], Option[String])] =
    g.arrows.values.map(a => (a.drawnSourcePort, a.drawnTargetPort)).toSet

  test("an arrow leaves on the right and arrives on the left, and the ends follow the rankdir"):
    assertEquals(ports(draw(source(Types))), Set((Option("e"), Option("w"))))
    assertEquals(ports(draw(source("rankdir=TB;" + Types))), Set((Option("s"), Option("n"))))

  test("the ends of the arrows do not change the ids of the elements"):
    val s = source(Types)
    val g = draw(s)
    assertEquals(g.arrowIds, s.arrowIds)
    assertEquals(g.nodeIds, s.nodeIds)
    for (id, a) <- g.arrows do assertEquals(a.id, id)

  test("a port of the source stays, and a self-loop, a free layout and an other engine get no port"):
    assertEquals(ports(draw(source("""a -> b [kind="call" tailport="n"];"""))), Set((Option("n"), Option("w"))))
    assertEquals(ports(draw(source("""a -> a [kind="call"];"""))), Set((Option.empty[String], Option.empty[String])))
    assertEquals(ports(draw(source(Types), free = true)), Set((Option.empty[String], Option.empty[String])))
    assertEquals(ports(draw(source("layout=neato;" + Types))), Set((Option.empty[String], Option.empty[String])))

  // Found on 2026-12-29 in the desktop app: the arrow from a stack back to its base started on the left of the stack and
  // ended on the right of the base.
  // For each direction: how far the point `(x, y)` is from the center of a node, toward the callees.
  Seq[(String, (Double, Double) => Double)]("LR" -> ((x, _) => x), "RL" -> ((x, _) => -x), "TB" -> ((_, y) => -y), "BT" -> ((_, y) => y)).foreach: (rankdir, toCallees) =>
    test(s"rankdir=$rankdir: when two members call each other, each arrow leaves on the side of the callees and arrives on the side of the callers"):
      val calls  = """f [kind="function" focus="true"]; g [label="a longer name" kind="function"]; f -> g [kind="call"]; g -> f [kind="call"];"""
      val text   = viewerGraphToText(draw(source(s"rankdir=$rankdir; $calls")), omitInternal = true)
      val json   = ujson.read(ScalaGraphviz.renderFormats(text, Seq("json0")).output("json0"))
      val nodes  = json("objects").arr.toVector
      def along(node: ujson.Value, end: String): Double =
        val Seq(at, center) = Seq(end, node("pos").str).map(_.split(",").takeRight(2).map(_.toDouble)): @unchecked
        toCallees(at(0) - center(0), at(1) - center(1))
      val arrows = json("edges").arr.toVector
      assertEquals(arrows.size, 2)
      for a <- arrows do
        val (tail, head)  = (nodes(a("tail").num.toInt), nodes(a("head").num.toInt))
        val (tips, curve) = a("pos").str.split(" ").toVector.partition(_.startsWith("e,"))
        assert(along(tail, curve.head) > 0, s"the arrow from ${tail("name").str} leaves on the wrong side: ${a("pos").str}")
        assert(along(head, tips.head) < 0, s"the arrow to ${head("name").str} arrives on the wrong side: ${a("pos").str}")

  // ------------------------------------------------------------ the stacks

  /** `base` with `n` overrides. Each override calls the focus F. */
  private def overrides(n: Int, base: String = "base"): String =
    (1 to n)
      .map(i => s"""subgraph cluster_${base}_T$i { kind="type"; label="class $base$i"; ${base}_o$i [label="$base" kind="function" tooltip="t$i"]; } $base -> ${base}_o$i [kind="dispatch" tooltip="d$i"]; ${base}_o$i -> F [kind="call"];""")
      .mkString(s"""F [kind="function" focus="true"]; $base [label="$base" kind="function"];""", "\n", "\n")

  private def stackNode(g: ViewerGraph): NodeId =
    g.stacks.keySet.toSeq match
      case Seq(one) => one
      case other    => fail(s"the view has ${other.size} stacks: $other")

  test("four overrides stay four nodes, and five overrides become one node"):
    assertEquals(draw(source(overrides(4))).stacks.size, 0)
    val g = draw(source(overrides(5)))
    assertEquals(g.nodeIds.map(_.value), Set("F", "base", stackNode(g).value))
    assertEquals(lines(g, stackNode(g).value), Vector("5 overrides", "base"))
    assertEquals(attr(node(g, stackNode(g).value), "peripheries"), Some("2"))

  test("a stack shows the name of its base also when the name has a tag in it"):
    val g = draw(source(overrides(5).replace("base [label=\"base\"", "base [label=\"get<b>\"")))
    assertEquals(lines(g, stackNode(g).value), Vector("5 overrides", "get<b>"))

  test("the arrows of the overrides become one arrow for each neighbor, with no tooltip of one of them"):
    val g = draw(source(overrides(6)))
    val s = stackNode(g)
    assertEquals(g.arrows.values.map(a => a.source.value -> a.target.value).toSeq.sorted, Seq("base" -> s.value, s.value -> "F").sorted)
    val dispatch = g.arrows.values.find(_.target == s).get
    assertEquals(attr(dispatch.attributes, "kind"), Some("dispatch"))
    assertEquals(attr(dispatch.attributes, "tooltip"), None)
    for (id, a) <- g.arrows do assertEquals(a.id, id)

  test("a method that also calls an override directly keeps the dispatch arrow to the stack"):
    val g = draw(source(overrides(5) + """base -> base_o1 [kind="call"];"""))
    val toStack = g.arrows.values.filter(_.target == stackNode(g)).toSeq
    assertEquals(toStack.map(a => attr(a.attributes, "kind")), Seq(Option("dispatch")))

  test("an open stack draws each override"):
    val s = source(overrides(5))
    val g = draw(s, open = Set(NodeId("base")))
    assertEquals(g.nodeIds, s.nodeIds)
    assertEquals(g.stacks.size, 0)

  test("a stack has the color of the member that is nearest to the focus"):
    val g = draw(source(overrides(5)))
    assertEquals(attr(node(g, stackNode(g).value), "fillcolor"), Some("#B5D8F0"))

  test("a stack is truncated when one of its members is truncated"):
    val g = draw(source(overrides(5) + """base_o3 [truncated="true"];"""))
    assertEquals(lines(g, stackNode(g).value), Vector("5 overrides", "base ⋯"))

  test("the focus, a hidden override and an override in a collapsed type are not in the stack"):
    val s = source(overrides(6) + """base_o6 [focus="true"];""")
    assertEquals(stackMembers(draw(s)), (1 to 5).map(i => s"base_o$i").toSet)
    val t = source(overrides(7))
    val g = draw(t, hidden = Set(NodeId("base_o1")), collapsed = Set(group(t, "base_T2")))
    assertEquals(stackMembers(g), (3 to 7).map(i => s"base_o$i").toSet)

  private def stackMembers(g: ViewerGraph): Set[String] = g.stacks.values.flatMap(_.members.map(_.value)).toSet

  test("a selection of a stack is a selection of its members, and a member shows as its stack"):
    val g = draw(source(overrides(5)))
    val s = stackNode(g)
    assertEquals(g.resolveProxies(ElementIds.from(s, NodeId("F"))).ids.map(_.value), stackMembers(g) + "F")
    assertEquals(g.renderedId(NodeId("base_o2")), s: ElementId)

  test("the view of the neighbor badges has the same stacks as the canvas, and it gives back each original arrow"):
    val s      = source(overrides(6))
    val hidden = ElementIds.from(NodeId("base_o1"))
    val canvas = draw(s, hidden = Set(NodeId("base_o1")))
    val view   = s.collapsedView(Set.empty, hidden)
    assertEquals(view.graph.stacks.view.mapValues(_.members).toMap, canvas.stacks.view.mapValues(_.members).toMap)
    assert(view.graph.nodeIds.contains(NodeId("base_o1")), "the hidden override must stay a neighbor of its base")
    val toStack = view.graph.arrows.values.find(a => a.target == stackNode(canvas)).get
    assertEquals(
      view.originalArrows(Set(toStack.id)),
      s.arrows.values.filter(a => a.source.value == "base" && a.target.value != "base_o1").map(_.id).toSet
    )

  test("the legend explains a stack and the side of its members"):
    val s = source(overrides(5))
    val l = Legend.of(s).getOrElse(fail("no legend"))
    assertEquals(l.rows.filter(_.part == LegendPart.Node).map(_.name), Seq("function", "caller", "focus", "stack"))
    assertEquals(l.rows.filter(_.part == LegendPart.Group).map(_.name), Seq("type"))

  test("Graphviz draws a stack with no error"):
    val text   = viewerGraphToText(draw(source(overrides(9))), omitInternal = true)
    val result = ScalaGraphviz.renderFormats(text, Seq("svg"))
    assertEquals(result.errors, Vector.empty, text)

  /** Call graphs with some methods, some members, and random dispatch arrows between them. */
  private def dispatchGraphs: Gen[ViewerGraph] =
    for
      bases   <- Gen.choose(1, 4)
      members <- Gen.choose(1, 14)
      focus   <- Gen.choose(0, members)
      pairs   <- Gen.listOf(Gen.zip(Gen.choose(1, bases), Gen.choose(1, members)))
      calls   <- Gen.listOf(Gen.zip(Gen.choose(1, members), Gen.choose(1, members)))
    yield
      val nodes = (1 to bases).map(b => NodeId(s"b$b") -> Attributes.of("kind" -> "function")) ++
        (1 to members).map(m => NodeId(s"m$m") -> Attributes.of((Seq("kind" -> "function") ++ Option.when(m == focus)("focus" -> "true"))*))
      val arrows = pairs.distinct.map((b, m) => Arrow(NodeId(s"b$b"), NodeId(s"m$m"), Attributes.of("kind" -> "dispatch"))) ++
        calls.distinct.map((a, b) => Arrow(NodeId(s"m$a"), NodeId(s"m$b"), Attributes.of("kind" -> "call"), seq = 2))
      ViewerGraph().modifyElements.using(
        _.copy(
          nodes = VectorMap.from(nodes.map((id, a) => id -> ViewerNode.nodeNoDefaults(id, a))),
          arrows = arrows.map(a => a.id -> a).toMap,
          graphAttributes = Attributes.of("notation" -> "call-graph")
        )
      )

  property("two stacks have no common member, each has more than four, and none has the focus"):
    forAll(dispatchGraphs): g =>
      val stacks  = Notation.stacksOf(g)
      val members = stacks.toVector.flatMap(_.members.toVector)
      assertEquals(members.distinct.size, members.size)
      for s <- stacks do
        assert(s.members.sizeIs > CallGraphRules.LargestOpenSet)
        assert(!s.members.contains(s.base) && !g.nodeIds.contains(s.id))
        assert(s.members.forall(m => attr(g.nodes(m).attributes, "focus").isEmpty))

  property("to open one stack does not change an other stack, and the view finds the open stacks again"):
    forAll(dispatchGraphs): g =>
      val all = Notation.stacksOf(g)
      for s <- all do
        val view = g.toVisibleGraph(openStacks = Set(s.base))
        assertEquals(view.stacks.values.map(_.members).toSet, all.filterNot(_.base == s.base).map(_.members).toSet)
        assertEquals(Notation.stacksOf(view).map(o => o.base -> o.members), Seq(s.base -> s.members))

  property("a view with stacks has no arrow with a missing end"):
    forAll(dispatchGraphs): g =>
      val view = g.toVisibleGraph()
      for a <- view.arrows.values do assert(view.nodeIds.contains(a.source) && view.nodeIds.contains(a.target), a.id.value)
