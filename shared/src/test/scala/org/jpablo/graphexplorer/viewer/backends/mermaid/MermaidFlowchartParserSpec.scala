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

  test("a subgraph with no title has no label, and a subgraph with an empty title has an empty label"):
    // Mermaid draws the id for no title, and no text for an empty title.
    val labels =
      for head <- Vector("subgraph A", "subgraph A[\" \"]", "subgraph A [ ]", "subgraph A[\"A\"]", "subgraph A[T]") yield
        val parsed = MermaidFlowchartParser.parse(s"flowchart LR\n  $head\n    x\n  end\n").fold(fail(_), identity)
        head -> toViewerGraph(parsed).groups(GroupId("A")).attributes.get(Label.attrId).map(_.toString)
    assertEquals(
      labels,
      Vector(
        "subgraph A"            -> None,
        "subgraph A[\" \"]"     -> Some(""),
        "subgraph A [ ]"        -> Some(""),
        "subgraph A[\"A\"]"     -> Some("A"),
        "subgraph A[T]"         -> Some("T")
      )
    )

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

  // Real Mermaid reads two statements on each of these lines. The parser reads one statement on a line. Thus each line is
  // an error: a change of `gx` prints the whole file, and a wrong reading removes the second statement with no message.
  test("a line with a second statement after a `;` is an error, and the parser does not lose that statement"):
    checkRefused(
      "class A c; class B d", "class A c;class B d", "class A c; A[x]", "class A,B c;; A[x]",
      "style A fill:red; B[x]", "style A fill:#f00;stroke:#00f", "style A fill:#f00; class A c",
      "classDef c fill:red; class A c", "classDef c fill:#f00;stroke:#00f",
      "linkStyle 0 stroke:red; B[x]", "linkStyle default stroke:red; B[x]",
      "click A \"u\"; B[x]", "click A href \"u\" \"tip\" _blank; B[x]", "click A callback; B[x]",
      "click A call f(\"a;b\"); B[x]", "accDescr { one }; B[x]"
    )
    // The block ends on the second line of the statement, which is the line 3 of the text.
    val afterBlock = MermaidFlowchartParser.parse("flowchart LR\n  accDescr { one\n  two }; B[x]\n")
    assert(afterBlock.left.exists(_.contains("at line 3")), afterBlock)

  test("a `;` at the end of a line or in a quoted text does not start a second statement"):
    def facts(statement: String): Either[String, String] =
      MermaidFlowchartParser
        .parse(s"flowchart LR\n  A\n  $statement\n")
        .map: graph =>
          val nodes = graph.vertices.values.toVector.map: v =>
            v.id + v.classes.map(" ::" + _).mkString + v.styles.map(" " + _).mkString +
              v.link.fold("")(" -> " + _) + v.tooltip.fold("")(t => s" ($t)")
          val classDefs = graph.classDefs.toVector.map((name, c) => s"$name{${c.styles.mkString(",")}}")
          (nodes ++ classDefs).mkString("; ") + graph.defaultEdgeStyle.map(" default " + _).mkString
    val expected = Vector(
      "class A c;"                                        -> "A ::c",
      "class A c;;"                                       -> "A ::c",
      "class A c;;;"                                      -> "A ::c",
      "style A fill:#f00;"                                -> "A fill:#f00",
      "style A fill:red;;;"                               -> "A fill:red",
      "classDef c fill:#f00;"                             -> "A; c{fill:#f00}",
      "classDef c fill:red;;;"                            -> "A; c{fill:red}",
      "linkStyle default stroke:red;;;"                   -> "A default stroke:red",
      "click A \"u\";"                                    -> "A -> u",
      "click A href \"http://x/?a=1;b=2\" \"one; two\";"  -> "A -> http://x/?a=1;b=2 (one; two)",
      "click A callback \"one; two\""                     -> "A",
      "click A call f(\"a;b\");"                          -> "A",
      // Mermaid reads the rest of the line as the text.
      "accTitle: one; B[x]"                               -> "A",
      "accDescr: one; B[x]"                               -> "A",
      "accDescr { one; two }"                             -> "A",
      "%% one; B[x]"                                      -> "A"
    )
    assertEquals(
      expected.map((statement, _) => statement -> facts(statement)),
      expected.map((statement, result) => statement -> (Right(result): Either[String, String]))
    )

  // Mermaid removes each `%%{...}%%` from the text, and then it reads the statements. Thus it reads the node `B` here.
  test("a statement after a `%%{...}%%` directive is an error, and the parser does not lose that statement"):
    val init = "%%{init: {\"theme\": \"dark\"}}%%"
    checkRefused(s"$init; B[x]", s"$init;; B[x]", s"$init B[x]", s"$init $init; B[x]", "%%{wrap}%%; B[x]")
    // The directive ends on the second line of the statement, which is the line 3 of the text.
    val afterBlock = MermaidFlowchartParser.parse("flowchart LR\n  %%{init: {\"theme\":\n  \"dark\"}}%%; B[x]\n")
    assert(afterBlock.left.exists(_.contains("at line 3")), afterBlock)
    checkFacts(
      init                                                  -> "",
      s"$init;;"                                            -> "",
      s"$init $init"                                        -> "",
      s"$init %% one; B[x]"                                 -> "",
      "%%{init: {\"theme\":\n  \"dark\"}}%%;\n  A"           -> "A",
      s"$init %%{init: {\"theme\":\n  \"dark\"}}%%\n  A"     -> "A"
    )

  test("quotes do not make a `;` text in a style or in a class, as in Mermaid"):
    checkRefused(
      "style A font-family:\"a;b\"", "classDef c font-family:\"a;b\"", "linkStyle 0 font-family:\"a;b\"",
      "linkStyle default font-family:\"a;b\"", "class A \"c;d\""
    )

  test("a `;` in the arguments of a callback does not start a second statement"):
    checkFacts("click A call f(a;b)" -> "", "click A call f(a;b) \"one; two\";" -> "")
    checkRefused("click A call f(a;b); B[x]", "click A call f(\"a)b;c\")")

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
    // The list keeps a class that comes again, because the last class has priority in the drawing.
    checkFacts("A[x]:::c d" -> "A=x::c::d", "A:::c d.e f;" -> "A::c::d.e::f", "A:::c d c" -> "A::c::d::c")
    checkRefused("A:::c & B", "A:::c &B", "A:::c d & B", "A:::c d --> B", "A[x]:::c B[y]")

  // ------------------------------------------------------------------ a node with more than one declaration
  //
  // Real Mermaid makes one node from all its declarations (`FlowDB.addVertex`). Each expected value below is the result
  // of real Mermaid 11.12 for the same lines. The facts of a node are its label in brackets, its shape, its classes
  // with `::`, its image with its size, and its styles in braces.

  private def nodesOf(lines: Seq[String]): Either[String, String] =
    MermaidFlowchartParser
      .parse(lines.map("  " + _).mkString("flowchart LR\n", "\n", "\n"))
      .map: graph =>
        graph.vertices.values.toVector
          .sortBy(_.id)
          .map: v =>
            val size  = Vector(v.assetWidth, v.assetHeight).map(_.fold("?")(n => n.toInt.toString)).mkString("x")
            val image = v.img.fold("")(src => s" $src $size")
            val style = if v.styles.isEmpty then "" else v.styles.mkString(" {", ",", "}")
            s"${v.id}[${v.text}]" + v.shape.fold("")(" " + _) + v.classes.map(" ::" + _).mkString + image + style
          .mkString("; ")

  private def checkNodes(expected: (Seq[String], String)*)(using munit.Location): Unit =
    assertEquals(
      expected.toVector.map((lines, _) => lines -> nodesOf(lines)),
      expected.toVector.map((lines, nodes) => lines -> (Right(nodes): Either[String, String]))
    )

  test("a later declaration of a node gives its class and its label: the reported file"):
    checkNodes(
      Seq("classDef red fill:#f00", "A[x] --> B[y]", "C --> B:::red", "A[z] --> C") -> "A[z] square; B[y] square ::red; C[C]"
    )

  test("the last label of a node wins, with the shape of its bracket"):
    checkNodes(
      Seq("A[x]", "A(y)")         -> "A[y] round",
      Seq("A[x]", "A[y]", "A{z}") -> "A[z] diamond",
      Seq("A", "A[x]")            -> "A[x] square",
      // A label that is the same as the id is a label too.
      Seq("A[x]", "A[A]")         -> "A[A] square",
      Seq("A[x]", "B --> A((A))") -> "A[A] circle; B[B]",
      // An empty label is a label too.
      Seq("A[x]", "A[\" \"]")     -> "A[] square"
    )

  test("a declaration with no label keeps the label and the shape of the node"):
    checkNodes(
      Seq("A[x]", "A")       -> "A[x] square",
      Seq("A(x)", "A --> B") -> "A[x] round; B[B]",
      Seq("A[\" \"]", "A")   -> "A[] square"
    )

  test("the classes of all the declarations of a node add up, in the order of the text"):
    checkNodes(
      Seq("A[x]:::c", "A:::d")       -> "A[x] square ::c ::d",
      Seq("A:::c", "A[x]")           -> "A[x] square ::c",
      Seq("A:::c", "A(x):::d")       -> "A[x] round ::c ::d",
      // The last class has priority in the drawing. Thus Mermaid keeps a class that comes again.
      Seq("A:::c", "A:::d", "A:::c") -> "A[A] ::c ::d ::c"
    )

  test("a `class` line between two declarations of a node keeps its position"):
    checkNodes(
      Seq("A:::c", "class A d", "A:::e")        -> "A[A] ::c ::d ::e",
      Seq("A", "class A c", "A[x]:::d")         -> "A[x] square ::c ::d",
      Seq("A:::c", "class A d", "class A c")    -> "A[A] ::c ::d ::c",
      Seq("A --> B", "class A,B c", "B[y]:::d") -> "A[A] ::c; B[y] square ::c ::d"
    )

  // As `FlowDB.setClass`, the line gives its class only to an element that exists at that line.
  test("a `class` line before its node gives no class"):
    checkNodes(
      Seq("class A c", "A")                        -> "A[A]",
      Seq("class A,B c", "A --> B")                -> "A[A]; B[B]",
      Seq("A", "class A,B c", "A --> B")           -> "A[A] ::c; B[B]",
      Seq("class A c", "A", "class A d", "A:::e")  -> "A[A] ::d ::e",
      Seq("class A c", "style A fill:#f00")        -> "A[A] {fill:#f00}",
      Seq("subgraph g", "class A c", "A", "end")   -> "A[A]"
    )

  test("the two nodes of a link can be one node with two declarations"):
    checkNodes(
      Seq("A[x]-->A[y]")      -> "A[y] square",
      Seq("A-->A[y]")         -> "A[y] square",
      Seq("A[x]-->A")         -> "A[x] square",
      Seq("A:::c-->A(y):::d") -> "A[y] round ::c ::d"
    )

  test("the shape data of a node changes only the values that it has"):
    checkNodes(
      Seq("A[x]", "A@{ shape: circle }")                 -> "A[x] circle",
      Seq("A[x]:::c", "A@{ shape: circle }")             -> "A[x] circle ::c",
      Seq("A@{ shape: circle }", "A[x]")                 -> "A[x] square",
      Seq("A@{ shape: circle }", "A")                    -> "A[A] circle",
      Seq("A[x]", "A@{ shape: circle, label: \"y\" }")   -> "A[y] circle",
      Seq("A(x)", "A@{ label: \"y\" }")                  -> "A[y] round",
      Seq("A[x]", "A@{ label: \"A\" }")                  -> "A[A] square",
      Seq("A[x]", "A@{ label: \"\" }")                   -> "A[x] square",
      Seq("A[x] --> A@{ shape: circle }")                -> "A[x] circle"
    )

  test("an image and its size stay with the node, and only an image with no label of its own has an empty text"):
    checkNodes(
      Seq("A[x]", "A@{ img: \"i.png\", w: 10, h: 20 }")                            -> "A[x] square i.png 10x20",
      Seq("A@{ img: \"i.png\", w: 10, h: 20 }", "A[x]")                            -> "A[x] square i.png 10x20",
      Seq("A", "A@{ img: \"i.png\" }")                                             -> "A[] i.png ?x?",
      Seq("A@{ img: \"i.png\" }", "A")                                             -> "A[] i.png ?x?",
      Seq("A@{ img: \"i.png\", w: 10, h: 20 }", "A@{ img: \"j.png\", w: 30 }")     -> "A[] j.png 30x20",
      Seq("A@{ img: \"i.png\", label: \"y\" }", "A@{ img: \"j.png\" }")            -> "A[y] j.png ?x?",
      Seq("A@{ img: \"i.png\" }", "A@{ shape: rect }")                             -> "A[] rect i.png ?x?"
    )

  test("the `style` lines of a node add up, in the order of the text"):
    checkNodes(
      Seq("style A fill:#f00", "style A stroke:#00f", "A[x]")        -> "A[x] square {fill:#f00,stroke:#00f}",
      Seq("A[x]", "style A fill:#f00", "style A stroke:#00f;")       -> "A[x] square {fill:#f00,stroke:#00f}",
      Seq("A", "style A fill:#f00,stroke:#333", "style A fill:#0f0") -> "A[A] {fill:#f00,stroke:#333,fill:#0f0}",
      // The last value of a property has priority in the drawing. Thus Mermaid keeps a value that comes again.
      Seq("A", "style A fill:#f00", "style A fill:#0f0", "style A fill:#f00") -> "A[A] {fill:#f00,fill:#0f0,fill:#f00}",
      Seq("style A fill:#f00", "A(y):::c", "style A stroke:#00f")    -> "A[y] round ::c {fill:#f00,stroke:#00f}"
    )

  test("a `style` line makes a node, but it does not put the node in a subgraph"):
    checkNodes(
      Seq("style B fill:#f00", "style B stroke:#00f")  -> "B[B] {fill:#f00,stroke:#00f}",
      // The node exists at the `class` line, thus the class `c` comes before the class `d`.
      Seq("style A fill:#f00", "class A c", "A:::d")   -> "A[A] ::c ::d {fill:#f00}"
    )
    val graph = MermaidFlowchartParser.parse("flowchart LR\n  subgraph g\n    A\n    style B fill:#f00\n  end\n")
    assertEquals(graph.map(_.subgraphs.map(g => g.id -> g.nodes)), Right(List("g" -> List("A"))))

  test("the `style` lines of a subgraph add up too"):
    def groupStyle(lines: String*) =
      MermaidFlowchartParser
        .parse(lines.map("  " + _).mkString("flowchart LR\n", "\n", "\n"))
        .map(g => toViewerGraph(g).groups.get(GroupId("g")).flatMap(_.attributes.get(Style.attrId)).map(_.toString))
    val expected = Right(Some("fill:#f00,stroke:#00f"))
    assertEquals(groupStyle("subgraph g", "A", "end", "style g fill:#f00", "style g stroke:#00f"), expected)
    assertEquals(groupStyle("style g fill:#f00", "subgraph g", "A", "end", "style g stroke:#00f"), expected)

  // ------------------------------------------------------------------ the subgraph of a node
  //
  // Each expected value below is the result of `getSubGraphs()` of real Mermaid 11.12 for the same lines. An id goes to
  // the subgraph that closes first. Each subgraph that closes later does not get it (`FlowDB.addSubGraph` and
  // `makeUniq`). The rule is the same for a node and for the id of a subgraph. A text has a `;` between its lines.

  private def flowchartOf(body: String): String =
    (("flowchart LR" +: body.split(";").toVector.map("  " + _.trim)).mkString("\n")) + "\n"

  /** The subgraphs of a flowchart, each with its members, in the order of their names. */
  private def subgraphsOf(body: String): Either[String, String] =
    MermaidFlowchartParser
      .parse(flowchartOf(body))
      .map(_.subgraphs.sortBy(_.id).map(g => s"${g.id}=${g.nodes.sorted.mkString("[", ",", "]")}").mkString(" "))

  private def checkSubgraphs(expected: (String, String)*)(using munit.Location): Unit =
    assertEquals(
      expected.toVector.map((body, _) => body -> subgraphsOf(body)),
      expected.toVector.map((body, subgraphs) => body -> (Right(subgraphs): Either[String, String]))
    )

  test("a node that two subgraphs name stays in the subgraph that closes first: the reported file"):
    checkSubgraphs("subgraph g; A; end; subgraph h; A --> B; end" -> "g=[A] h=[B]")

  test("a node that three subgraphs name stays in the subgraph that closes first"):
    checkSubgraphs(
      "subgraph g; A; end; subgraph h; A --> B; end; subgraph i; A; B --> C; end"      -> "g=[A] h=[B] i=[C]",
      // The names of the subgraphs are not in the order of the text.
      "subgraph z; A; end; subgraph m; B --> A; end; subgraph a; A; B; end"            -> "a=[] m=[B] z=[A]",
      "A --> B; subgraph g; A; end; subgraph h; B --> A; end"                          -> "g=[A] h=[B]"
    )

  test("a node in nested subgraphs stays in the subgraph that closes first"):
    checkSubgraphs(
      "subgraph g; subgraph h; A --> B; end; A; end"                                   -> "g=[h] h=[A,B]",
      "subgraph g; A; subgraph h; A --> B; end; end"                                   -> "g=[h] h=[A,B]",
      "subgraph o; subgraph g; A; end; subgraph h; A; B; end; A; B; C; end"            -> "g=[A] h=[B] o=[C,g,h]",
      "subgraph o; subgraph p; A; end; end; subgraph q; A; B; end"                     -> "o=[p] p=[A] q=[B]",
      "subgraph o; A; subgraph p; B; end; end; subgraph q; A; B; C; end"               -> "o=[A,p] p=[B] q=[C]"
    )

  test("a subgraph that another subgraph names goes to the subgraph that closes first"):
    checkSubgraphs(
      "subgraph g; A; end; subgraph h; g; B; end"                                      -> "g=[A] h=[B,g]",
      "subgraph g; A; end; subgraph h; g --> B; end"                                   -> "g=[A] h=[B,g]",
      "subgraph h; g; B; end; subgraph g; A; end"                                      -> "g=[A] h=[B,g]",
      "subgraph g; A; end; subgraph h; g; end; subgraph i; g --> C; end"               -> "g=[A] h=[g] i=[C]",
      "subgraph g; subgraph h; A; end; B; end; subgraph k; h --> C; end"               -> "g=[B,h] h=[A] k=[C]",
      // The subgraph `k` closes before `h` opens inside `g`.
      "subgraph k; h; end; subgraph g; subgraph h; A; end; B; end"                     -> "g=[B] h=[A] k=[h]"
    )

  test("a `style` line or a `class` line in a subgraph does not put the node in that subgraph"):
    checkSubgraphs("subgraph g; style A fill:#f00; class B c; C; end; subgraph h; A; B; end" -> "g=[C] h=[A,B]")

  // Each expected value below is the classes that real Mermaid 11.12 draws. A subgraph exists after its `end`. A link or
  // a `:::` makes a vertex with the id of the subgraph, and Mermaid draws the subgraph with the classes of that vertex.
  test("a `class` line gives its class to a subgraph only after the `end` of that subgraph"):
    def groupClasses(body: String): Either[String, String] =
      MermaidFlowchartParser
        .parse(flowchartOf(body))
        .map: graph =>
          toViewerGraph(graph).groups.toVector
            .map((id, group) => s"${id.value}=${group.attributes.get(MermaidAttrKeys.MermaidClassAttr).fold("")(_.toString)}")
            .sorted
            .mkString("; ")
    val expected = Vector(
      "subgraph S; A; end; class S c"                                                -> "S=c",
      "class S c; subgraph S; A; end"                                                -> "S=",
      "subgraph S; A; class S c; end"                                                -> "S=",
      "subgraph S; class S c; subgraph T; A; end; class T d; end; class S e"         -> "S=e; T=d",
      // The vertex `S` exists at the `class` line.
      "B --> S; class S c; subgraph S; A; end"                                       -> "S=c",
      // The last class has priority in the drawing. Thus Mermaid keeps a class that comes again.
      "subgraph S; A; end; class S c; class S d; class S c"                          -> "S=c d c"
    )
    assertEquals(
      expected.map((body, _) => body -> groupClasses(body)),
      expected.map((body, classes) => body -> (Right(classes): Either[String, String]))
    )

  test("a printed flowchart gives each node and each subgraph the same parent when the parser reads it again"):
    Vector(
      "subgraph g; A; end; subgraph h; A --> B; end",
      "subgraph z; A; end; subgraph m; B --> A; end; subgraph a; A; B; end",
      "subgraph o; subgraph g; A; end; subgraph h; A; B; end; A; B; C; end",
      "subgraph g; A; end; subgraph h; g; B; end; subgraph i; g --> C; end",
      "subgraph k; h; end; subgraph g; subgraph h; A; end; B; end"
    ).foreach: body =>
      val subgraphs = subgraphsOf(body)
      val printed   = viewerGraphToMermaidText(toViewerGraph(MermaidFlowchartParser.parse(flowchartOf(body)).fold(fail(_), identity)))
      val again     = printed.linesIterator.drop(1).mkString(";")
      assertEquals(subgraphsOf(again), subgraphs, s"$body\n$printed")

  // ---- the order of the source ----------------------------------------------------------------------------------------
  // An immutable `Map` keeps the order of its entries only up to four entries. Thus each test has five or more.

  private def graphOf(body: String) = toViewerGraph(MermaidFlowchartParser.parse(flowchartOf(body)).fold(fail(_), identity))

  test("the nodes of a flowchart have the order of the source"):
    val graph = graphOf("a[Start] --> b([Save]); b --> c[(Store)]; d(Round) --> e{Ask}; 2 --> 1")
    assertEquals(graph.nodes.keys.map(_.value).toVector, Vector("a", "b", "c", "d", "e", "2", "1"))

  test("the nodes of a flowchart keep the order of the source for each number of nodes"):
    for count <- 1 to 40 do
      // The ids are not in the order of the alphabet.
      val ids = (1 to count).map(i => s"n${i * 7 % 41}").toVector
      assertEquals(graphOf(ids.mkString("; ")).nodes.keys.map(_.value).toVector, ids)

  test("the classes of a flowchart have the order of the source"):
    val names  = Vector("zeta", "beta", "omega", "alpha", "kappa", "default")
    val parsed = MermaidFlowchartParser.parse(flowchartOf(names.map(n => s"classDef $n fill:#fff").mkString("; "))).fold(fail(_), identity)
    assertEquals(parsed.classDefs.keys.toVector, names)

  test("the subgraphs and the arrows of a flowchart have the order of the source"):
    val graph = graphOf(
      "subgraph z; a; end; subgraph m; b; end; subgraph y; c; end; subgraph k; d; end; subgraph x; e; end; " +
        "e --> a; a --> b; d --> c; b --> e; c --> a; a --> b"
    )
    assertEquals(graph.membersInOrder(None).map(_.toString), Vector("z", "m", "y", "k", "x"))
    assertEquals(
      graph.arrows.values.map(a => s"${a.source.value}>${a.target.value}").toVector,
      Vector("e>a", "a>b", "d>c", "b>e", "c>a", "a>b")
    )

  test("a printed flowchart keeps the order of the nodes that have no arrow"):
    val text = flowchartOf("z[Z]; c[C]; y[Y]; b[B]; x[X]; a[A]")
    assertEquals(viewerGraphToMermaidText(toViewerGraph(MermaidFlowchartParser.parse(text).fold(fail(_), identity))), text)
