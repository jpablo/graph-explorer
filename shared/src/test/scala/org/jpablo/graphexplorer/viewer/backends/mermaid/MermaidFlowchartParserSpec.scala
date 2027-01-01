package org.jpablo.graphexplorer.viewer.backends.mermaid

import munit.FunSuite
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{Label, Style}
import org.jpablo.graphexplorer.viewer.models.{AttributeId, GroupId, NodeId}

class MermaidFlowchartParserSpec extends FunSuite:

  private val representative =
    """%% a comment before the header
      |flowchart LR
      |  subgraph outer["Outer group"]
      |    direction TB
      |    A["Alpha<br/>line"]
      |    subgraph inner["Inner group"]
      |      B["Beta"]
      |    end
      |  end
      |  C["Gamma"]
      |
      |  A -->|"plain label"| B
      |  B -.->|"dashed label"| C
      |  C <-->|"both ways"| A
      |
      |  classDef active fill:#eef,stroke:#225,color:#111
      |  class A,B active
      |""".stripMargin

  test("headless parser reads representative Mermaid flowchart syntax"):
    val parsed = MermaidFlowchartParser.parse(representative).fold(fail(_), identity)
    val graph  = toViewerGraph(parsed)

    assertEquals(graph.nodeIds, Set(NodeId("A"), NodeId("B"), NodeId("C")))
    assertEquals(graph.arrows.size, 3)
    assertEquals(graph.groups.keySet, Set(GroupId("outer"), GroupId("inner")))
    assertEquals(graph.memberships.get(NodeId("A")), Some(GroupId("outer")))
    assertEquals(graph.memberships.get(GroupId("inner")), Some(GroupId("outer")))
    assertEquals(graph.memberships.get(NodeId("B")), Some(GroupId("inner")))

    assertEquals(graph.nodes(NodeId("A")).attributes.get(Label.attrId).map(_.toString), Some("Alpha\\nline"))
    assertEquals(graph.groups(GroupId("outer")).attributes.get(Label.attrId).map(_.toString), Some("Outer group"))
    assertEquals(graph.nodes(NodeId("A")).attributes.get(AttributeId("mermaid_class")).map(_.toString), Some("active"))
    assertEquals(graph.arrows.values.count(_.attributes.get(Style.attrId).exists(_.toString == "dashed")), 1)

  test("headless parser rejects non-flowchart Mermaid kinds"):
    val result = MermaidFlowchartParser.parse("sequenceDiagram\n  Alice->>Bob: hello\n")
    assert(result.left.exists(_.contains("expected a flowchart header")), result)

  test("headless parser reads each flowchart header that real Mermaid reads, with the direction of Mermaid"):
    // Real Mermaid 11.12 reads each header below, and `getDirection()` gives the direction on the right. A header with
    // no direction gives TB. Mermaid changes `>` to LR, `<` to RL, `^` to BT and `v` to TB, and it keeps BR. The five
    // letter forms keep the letters of the text, as before. (Mermaid itself gives TB for TD.)
    val headersAndDirections = Vector(
      "graph"        -> "TB",
      "graph "       -> "TB",
      "flowchart"    -> "TB",
      "graph >"      -> "LR",
      "graph>"       -> "LR",
      "graph <"      -> "RL",
      "graph ^"      -> "BT",
      "graph v"      -> "TB",
      "graph BR"     -> "BR",
      "graph >;"     -> "LR",
      "graph\tTD"    -> "TD",
      "flowchart >"  -> "LR",
      "flowchart v"  -> "TB",
      "graph LR"     -> "LR",
      "flowchart TD" -> "TD"
    )
    val obtained = headersAndDirections.map: (header, _) =>
      header -> MermaidFlowchartParser.parse(s"$header\n  A --> B").map(g => (g.direction, g.vertices.keySet))
    val expected = headersAndDirections.map: (header, direction) =>
      header -> (Right((Some(direction), Set("A", "B"))): Either[String, (Option[String], Set[String])])
    assertEquals(obtained, expected)

  test("headless parser rejects the flowchart headers that real Mermaid rejects"):
    // Real Mermaid 11.12 gives a lexical error or a parse error for each header below.
    val headers = Vector("graph;", "flowchart;", "graph lr", "graph V", "graph vv", "graph v1", "graph LR1", "graph ><", "graph >x")
    val accepted = headers.filterNot(h => MermaidFlowchartParser.parse(s"$h\n  A --> B").left.exists(_.contains("expected a flowchart header")))
    assertEquals(accepted, Vector.empty)

  test("headless parser reports unclosed nested subgraphs"):
    val result = MermaidFlowchartParser.parse("flowchart LR\n  subgraph open[Open]\n    A\n")
    assert(result.left.exists(_.contains("no matching 'end'")), result)

  // ------------------------------------------------------------------ nodes and links, as the Mermaid lexer reads them
  //
  // Each expected value below is the result of real Mermaid 11.12 for the same statement. The facts of a statement are
  // its nodes (`id`, or `id=label` when the label is not the id, then `::class`) and its arrows (`start>end`, the type,
  // and the label).

  private def factsOf(graph: MermaidGraph): String =
    val nodes = graph.vertices.values.toVector
      .sortBy(_.id)
      .map(v => v.id + (if v.text == v.id then "" else s"=${v.text}") + v.classes.map("::" + _).mkString)
    val arrows = graph.edges.map: e =>
      s"${e.start}>${e.end} ${e.edgeType.getOrElse("")}" + e.stroke.fold("")(" " + _) + e.text.fold("")(t => s" |$t|")
    (nodes ++ arrows).mkString("; ")

  private def read(statement: String): Either[String, String] =
    MermaidFlowchartParser.parse(s"flowchart LR\n  $statement\n").map(factsOf)

  private def checkFacts(expected: (String, String)*)(using munit.Location): Unit =
    assertEquals(
      expected.toVector.map((statement, _) => statement -> read(statement)),
      expected.toVector.map((statement, facts) => statement -> (Right(facts): Either[String, String]))
    )

  /** The statements that the parser accepts, with the facts that it gives them. Each statement must be an error. */
  private def checkRefused(statements: String*)(using munit.Location): Unit =
    val accepted = statements.toVector.flatMap(s => read(s).toOption.map(s -> _))
    assertEquals(accepted, Vector.empty)
    val otherErrors = statements.toVector.flatMap(s => read(s).left.toOption).filterNot(_.contains("at line 2"))
    assertEquals(otherErrors, Vector.empty)

  test("a link with no space before it: `A[x]-->B[y]` has two nodes and an arrow"):
    checkFacts("A[x]-->B[y]" -> "A=x; B=y; A>B arrow_point")

  test("a link with no spaces: `A-->B`"):
    checkFacts("A-->B" -> "A; B; A>B arrow_point")

  test("a link with a label and no spaces: `B-->|yes|C`"):
    checkFacts("B-->|yes|C" -> "B; C; B>C arrow_point |yes|")

  test("a link with a label and one space: `B-->|yes| C`"):
    checkFacts("B-->|yes| C" -> "B; C; B>C arrow_point |yes|")

  test("the spaces around a link are optional"):
    checkFacts(
      "A -->B"             -> "A; B; A>B arrow_point",
      "A--> B"             -> "A; B; A>B arrow_point",
      "A  -->   B"         -> "A; B; A>B arrow_point",
      "A\t-->\tB"          -> "A; B; A>B arrow_point",
      "A-->B;"             -> "A; B; A>B arrow_point",
      "A-->B ;"            -> "A; B; A>B arrow_point",
      "B --> |yes| C"      -> "B; C; B>C arrow_point |yes|",
      "B--> |yes|C"        -> "B; C; B>C arrow_point |yes|",
      "A-->|a b c|B[d e]"  -> "A; B=d e; A>B arrow_point |a b c|",
      "A-->|\"a | b\"|B"   -> "A; B; A>B arrow_point |a | b|",
      "A-->|\"x --> y\"|B" -> "A; B; A>B arrow_point |x --> y|"
    )

  test("each link token can touch the two nodes"):
    checkFacts(
      "A<-->B"         -> "A; B; A>B double_arrow_point",
      "A---B"          -> "A; B; A>B arrow_open",
      "A--->B"         -> "A; B; A>B arrow_point",
      "A==>B"          -> "A; B; A>B arrow_point thick",
      "A===B"          -> "A; B; A>B arrow_open thick",
      "A-.->B"         -> "A; B; A>B arrow_point dotted",
      "A-.-B"          -> "A; B; A>B arrow_open dotted",
      "A~~~B"          -> "A; B; A>B arrow_open invisible",
      "A--xB"          -> "A; B; A>B arrow_cross",
      "A--oB"          -> "A; B; A>B arrow_circle",
      "A[x]x--xB[y]"   -> "A=x; B=y; A>B double_arrow_cross",
      "A[x]o--oB"      -> "A=x; B; A>B double_arrow_circle"
    )

  test("an `x` or an `o` next to a link belongs to the id or to the link, as in Mermaid"):
    checkFacts(
      // Before the link, the id takes the letter.
      "ax-->b"   -> "ax; b; ax>b arrow_point",
      "Ao--oB"   -> "Ao; B; Ao>B arrow_circle",
      "a x--x b" -> "a; b; a>b double_arrow_cross",
      // After the link, the link takes the letter when it has no `>`.
      "a--oops"  -> "a; ops; a>ops arrow_circle",
      "a---ob"   -> "a; b; a>b arrow_circle",
      "a --- ob" -> "a; ob; a>ob arrow_open",
      "a-->ob"   -> "a; ob; a>ob arrow_point",
      // A digit or a letter that is not ASCII ends its token. Thus the link takes the letter after it.
      "1x-->b"      -> "1; b; 1>b arrow_point",
      "\u00e9x-->b" -> "b; \u00e9; \u00e9>b arrow_point"
    )
    checkRefused("x-->b", "a---x", "a--o")

  test("a node id can have a `-`, and a link ends it"):
    checkFacts(
      "my-node --> b" -> "b; my-node; my-node>b arrow_point",
      "my-node-->b"   -> "b; my-node; my-node>b arrow_point",
      "my-node--->b"  -> "b; my-node; my-node>b arrow_point",
      "my-node-.->b"  -> "b; my-node; my-node>b arrow_point dotted",
      "my-node==>b"   -> "b; my-node; my-node>b arrow_point thick",
      "a-x-->b"       -> "a-x; b; a-x>b arrow_point",
      "a- --> b"      -> "a-; b; a->b arrow_point",
      "a-->b-c"       -> "a; b-c; a>b-c arrow_point",
      "a-->-b"        -> "-b; a; a>-b arrow_point",
      "a-->b-"        -> "a; b-; a>b- arrow_point",
      "A-x-B"         -> "A-x-B"
    )
    // Mermaid reads `--` as the start of a link: `my--node --> b` is the arrow `my -- node --> b`.
    checkRefused("my--node --> b", "my--node", "a-->b--c", "a--")

  test("each bracket shape can touch a link"):
    checkFacts(
      "A(x)-->B([y])"      -> "A=x; B=y; A>B arrow_point",
      "A{x}-->|no|B{{y}}"  -> "A=x; B=y; A>B arrow_point |no|",
      "A(((x)))-->B((y))"  -> "A=x; B=y; A>B arrow_point",
      "A[(x)]-->B[[y]]"    -> "A=x; B=y; A>B arrow_point",
      "A[/x/]-->B[\\y\\]"  -> "A=x; B=y; A>B arrow_point",
      "A[/x\\]-->B[\\y/]"  -> "A=x; B=y; A>B arrow_point",
      "A>x]-->B(-y-)"      -> "A=x; B=y; A>B arrow_point"
    )
    val shapes = MermaidFlowchartParser.parse("flowchart LR\n  A[/x/]-->B[(y)]\n  C>z]-->D{{w}}").map(_.vertices.view.mapValues(_.shape.get).toMap)
    assertEquals(shapes, Right(Map("A" -> "lean_right", "B" -> "cylinder", "C" -> "odd", "D" -> "hexagon")))

  test("a label with spaces does not stop a link"):
    checkFacts(
      "A[b c] --> B[d e]"                   -> "A=b c; B=d e; A>B arrow_point",
      "A[\"b c\"] --> B[\"d e\"]"           -> "A=b c; B=d e; A>B arrow_point",
      "A[\"b c\"]-->|\"l m\"|B[\"d e\"]"    -> "A=b c; B=d e; A>B arrow_point |l m|"
    )

  test("a class can touch a link"):
    checkFacts(
      "A:::c-->B"               -> "A::c; B; A>B arrow_point",
      "A-->B:::c"               -> "A; B::c; A>B arrow_point",
      "A[x]:::c-d --> B[y]:::d" -> "A=x::c-d; B=y::d; A>B arrow_point"
    )

  test("link text in a label is text"):
    checkFacts(
      "A[\"x --> y\"]"             -> "A=x --> y",
      "A[\"x --> y\"]-->B"         -> "A=x --> y; B; A>B arrow_point",
      "A[\"x]-->B[y\"]"            -> "A=x]-->B[y",
      "A[\"x]-->B[y\"]-->C"        -> "A=x]-->B[y; C; A>C arrow_point",
      "A[x --> y]"                 -> "A=x --> y",
      "A[x-->y]-->B"               -> "A=x-->y; B; A>B arrow_point",
      "A[\"x:::y\"]"               -> "A=x:::y",
      "A[x:::y]:::c"               -> "A=x:::y::c",
      "A[\"a;b\"];"                -> "A=a;b"
    )

  test("a label with no quotes that Mermaid refuses is an error"):
    checkRefused(
      "A[a(b)]", "A[a[b]", "A[a]b]", "A[a{b]", "A[a|b]", "A[a\"b]", "A[a \"b\"]", "A[ \"x\" ]", "A[]", "A[~~~]",
      "A(a]", "A(a)b)", "A((a)b))", "A((a)", "A((((a))))", "A([a)b])", "A[[a]b]]", "A[(a)b)]", "A{{a}", "A{{a}b}}",
      // `[/`, `[\` and `(-` open a shape of their own.
      "A[/b]", "A[\\b]", "A(-5)", "A((-5))",
      "A -->|a (b)| B", "A -->|a [b]| B", "A -->|a \"b\"| B", "A -->|| B", "A-->|a|b|B"
    )

  test("a label with no quotes that Mermaid accepts stays as it is"):
    checkFacts(
      "A[a<b]"         -> "A=a<b",
      "A[a/b]"         -> "A=a/b",
      "A[b/]"          -> "A=b/",
      "A[-5]"          -> "A=-5",
      "A{/a}"          -> "A=/a",
      "A[a ~~~ b]"     -> "A=a ~~~ b",
      "A[/a|b/]"       -> "A=a|b",
      "A[/a \"b\"/]"   -> "A=a \"b\"",
      "A>a>b]"         -> "A=a>b",
      "A[ x ]"         -> "A=x",
      "A[\"x\" ]"      -> "A=x"
    )

  test("a subgraph title with no quotes that Mermaid refuses is an error"):
    def title(text: String) =
      MermaidFlowchartParser.parse(s"flowchart LR\n  subgraph $text\n    n\n  end\n").map(_.subgraphs.map(g => g.id -> g.title))
    val accepted = Vector("a[x(y)]", "a[x]y]", "a[x{y]", "a[x|y]", "a[x\"y]", "a[]", "a[/x/]", "a[x]-->b[y]").filter(title(_).isRight)
    assertEquals(accepted, Vector.empty)
    assertEquals(title("a[x --> y]"), Right(List("a" -> Some("x --> y"))))
    assertEquals(title("a [\"x]-->b[y\"]"), Right(List("a" -> Some("x]-->b[y"))))

  test("a statement form that the parser does not support is an error, and not one node"):
    checkRefused(
      "A-->B-->C", "A[x]-->B[y]-->C[z]", "A[x] --> B[y] --> C[z]", "A-->B & C", "A & B", "A[x] & B[y]",
      "A--text-->B", "A-- text -->B", "A[x] -- text --> B[y]", "A-.text.->B", "A==text==>B",
      "A-->B;B-->C", "A[x];B[y]", "A e1@-->B"
    )

  test("a statement that Mermaid refuses is an error"):
    checkRefused(
      "A[x] B[y]", "A[x]B[y]", "A-->B C", "A-->", "-->B", "A-->|x|", "A-->|x B", "A-->B]", "A-->B[x]y", "A[x", "A->B",
      "A-->>B", "A [x]", "A:::c[x]", "A-->B %% comment", "end-->A", "A-->end"
    )

  test("the shape data of a node ends at its brace"):
    checkFacts(
      "A@{ shape: rect }-->B"                     -> "A; B; A>B arrow_point",
      "A@{ shape: rect } --> B@{ shape: circle }" -> "A; B; A>B arrow_point",
      "A --> B@{ shape: circle, label: \"x\" }"   -> "A; B=x; A>B arrow_point",
      "A@{ shape: rect, label: \"x } y\" }"       -> "A=x } y"
    )
    checkRefused("A@{ shape: rect } B")

  test("an `@` in a label with no quotes starts a link id, when no space comes before it"):
    checkRefused("A[me@example.com]", "A-->B[x@y]", "A -->|x@y| B", "A:::c@d")
    checkFacts(
      "A[\"me@example.com\"]-->B" -> "A=me@example.com; B; A>B arrow_point",
      "A[to me@example.com]"      -> "A=to me@example.com",
      "A -->|\"x@y\"| B"          -> "A; B; A>B arrow_point |x@y|"
    )

  test("a quoted text with more text or space around it"):
    checkFacts(
      "A[\"x\" y]"     -> "A=x y",
      "A[/ \"x\" /]"   -> "A=x",
      "A(-\"a b\" -)"  -> "A=a b"
    )
    checkRefused("A[\"x\" \"y\"]", "A[/a/\"b\"/]", "A(-a~~~b-)")

  test("a list of classes after a node is the form that the writer prints, and it takes no other statement"):
    // Real Mermaid refuses this form. The parser reads it, because the writer prints it for a node with two classes.
    checkFacts("A[x]:::c d" -> "A=x::c::d", "A:::c d.e f;" -> "A::c::d.e::f")
    checkRefused("A:::c & B", "A:::c &B", "A:::c d & B", "A:::c d --> B", "A[x]:::c B[y]")
