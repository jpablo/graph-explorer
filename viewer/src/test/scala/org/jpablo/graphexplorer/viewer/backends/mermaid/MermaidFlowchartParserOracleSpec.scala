package org.jpablo.graphexplorer.viewer.backends.mermaid

import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.backends.mermaid.RealMermaid.*
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.{Attributes, GroupId, NodeId}

import scala.concurrent.ExecutionContext.Implicits.global
import scala.util.{Failure, Success}

/** The parser of `gx` (`MermaidFlowchartParser`) must read a node or a link as real Mermaid reads it.
  *
  * Each change of `gx` prints the whole file from the graph. Thus a wrong reading removes data from the file, with no
  * error. There are two laws:
  *   - When the parser accepts a statement, real Mermaid accepts it too, and the two graphs are the same.
  *   - When real Mermaid accepts a statement of a form that the parser supports, the parser accepts it.
  *
  * MermaidFlowchartParserSpec (shared) has the same rules as examples, and it does not need real Mermaid.
  */
class MermaidFlowchartParserOracleSpec extends FunSuite with LoggedChecks:

  def checkPrefix = "MermaidFlowchartParserOracleSpec"

  /** The nodes and the arrows of a graph, with all their attributes, its groups with their classes, and the group of each
    * member, in one text. The nodes have the order of the graph. The text does not have:
    *   - the DOM id of a node. Mermaid makes it for the drawing, and a file does not have it.
    *   - the other attributes of a group. For a subgraph with no title, the parser gives an empty label, and the canvas
    *     gives the id as the label.
    */
  private def facts(g: ViewerGraph): String =
    def attributes(as: Attributes): String =
      (as.values - MermaidAttrKeys.MermaidDomIdAttr).toVector.map((k, v) => s"${k.value}=$v").sorted.mkString(",")
    val nodes  = g.nodes.toVector.map((id, n) => s"${id.value} ${attributes(n.attributes)}")
    val arrows = g.arrows.values.toVector.map(a => s"${a.source.value}>${a.target.value} ${attributes(a.attributes)}")
    val groups = g.groups.toVector.map: (id, group) =>
      s"subgraph ${id.value}" + group.attributes.values.get(MermaidAttrKeys.MermaidClassAttr).fold("")(c => s" class=$c")
    val members = g.memberships.toVector.map:
      case (id: NodeId, group)  => s"node ${id.value} in ${group.value}"
      case (id: GroupId, group) => s"subgraph ${id.value} in ${group.value}"
    (nodes ++ arrows.sorted ++ groups.sorted ++ members.sorted).mkString(" ; ")

  private def source(statement: String): String = s"flowchart LR\n  $statement\n"

  private def parsed(statement: String): Option[String] =
    MermaidFlowchartParser.parse(source(statement)).toOption.map(g => facts(toViewerGraph(g)))

  private def checkLaws(statements: Vector[String], supported: Boolean) =
    oneByOne(statements)(s => readWithMermaid(source(s)).map(s -> _)).map: results =>
      val read = results.count(_._2.isSuccess)
      check(read > 0, "setup: real Mermaid reads no statement")
      val wrong = results.flatMap: (s, mermaid) =>
        (parsed(s), mermaid.map(facts)) match
          case (Some(ours), Success(theirs)) if ours != theirs => Some(s"$s\n  gx:      $ours\n  Mermaid: $theirs")
          case (Some(ours), Failure(_))                        => Some(s"$s\n  gx:      $ours\n  Mermaid refuses it")
          case (None, Success(theirs)) if supported            => Some(s"$s\n  gx refuses it\n  Mermaid: $theirs")
          case _                                               => None
      check(wrong.isEmpty, s"${wrong.size} of ${statements.size} statements are different:\n${wrong.mkString("\n")}")

  private val Links = Vector("-->", "---", "--->", "<-->", "--x", "--o", "x--x", "o--o", "==>", "===", "-.->", "-.-", "-..->", "~~~", "~~~~")

  test("each link token, with and without spaces, gives the graph of real Mermaid"):
    val ids = Vector("A", "my-node", "ax", "a-", "1", "1x", "\u00e9", "\u00e9x", "x", "o", "end", "end-x", "endx")
    val statements =
      for
        link            <- Links
        id              <- ids
        (before, after) <- Vector(("", ""), (" ", " "), ("", " "), (" ", ""))
        statement       <- Vector(s"$id$before$link${after}B", s"B$before$link$after$id")
      yield statement
    checkLaws(statements.distinct, supported = true)

  test("each bracket shape gives the graph of real Mermaid, for each label"):
    val brackets = MermaidShapes.brackets.map((open, close, _) => open -> close).toVector
    val labels = Vector(
      "x", "x y", "x --> y", "x-->y", "~~~", "a ~~~ b", "-5", "/a", "a/", "\\a", "a\\", "a|b", "a(b", "a)b", "a[b", "a]b",
      "a{b", "a}b", "x:::y", "a;b", "a>b", "\"x --> y\"", "\"a]-->B[b\"", "\"a|b\"", "\"a)b\"", "\"x\" ", " \"x\"", "a \"b\"",
      " ", "\" \"", "A"
    )
    val statements =
      for
        (open, close) <- brackets
        label         <- labels
        statement     <- Vector(s"A$open$label$close", s"A$open$label$close-->B", s"B-->A$open$label$close")
      yield statement
    checkLaws(statements, supported = true)

  test("each arrow label gives the graph of real Mermaid"):
    val labels = Vector("x", "x y", "x --> y", "~~~", "-5", "a(b", "a]b", "a{b}", "\"a|b\"", "\"x --> y\"", " x ", " \"x\" ", "a \"b\"", "")
    val statements =
      for
        label        <- labels
        (left, right) <- Vector(("-->", ""), (" --> ", " "), ("-.->", " "), (" ---", ""))
      yield s"A$left|$label|${right}B"
    checkLaws(statements, supported = true)

  // Real Mermaid makes one node from all the declarations of an id. The result depends on their order, thus each test
  // below has each order. A later label can be empty (`A[" "]`) or equal to the id (`A[A]`).
  private def lines(declarations: String*): String = declarations.mkString("\n  ")

  test("two declarations of a node, in each order, give the node of real Mermaid"):
    val declarations = Vector(
      "A", "A[x]", "A(y)", "A((A))", "A[[x y]]", "A:::c", "A:::d", "A[x]:::c", "A(y):::d", "A@{ shape: circle }",
      "A@{ shape: doc, label: \"v\" }", "A@{ label: \"w\" }", "A@{ img: \"i.png\" }", "A@{ img: \"j.png\", w: 30, h: 20 }",
      "A@{ img: \"k.png\", label: \"z\", w: 40 }", "A[\" \"]", "A[[ ]]", "A[A]", "A@{ label: \"A\" }"
    )
    checkLaws(for first <- declarations; second <- declarations yield lines(first, second), supported = true)

  test("three declarations of a node, in each order, give the node of real Mermaid"):
    val declarations = Vector("A", "A[x]", "A(y):::c", "A:::d", "A@{ shape: circle }", "A@{ label: \"w\" }", "A[\" \"]", "A[A]")
    val statements =
      for first <- declarations; second <- declarations; third <- declarations yield lines(first, second, third)
    checkLaws(statements, supported = true)

  test("a node that a link declares again gives the node of real Mermaid"):
    val ends = Vector("A", "A[x]", "A(y)", "A:::c", "A{z}:::d", "A@{ shape: circle }", "A[\" \"]", "A[A]")
    val statements =
      for
        first     <- ends
        second    <- ends
        statement <- Vector(s"$first-->$second", lines(first, s"B --> $second"), lines(s"$first --> B", s"B --> $second"))
      yield statement
    checkLaws(statements, supported = true)

  test("a `class` line between the declarations of a node gives the classes of real Mermaid"):
    val statements =
      for
        first  <- Vector("A", "A[x]", "A:::c", "A(y):::c", "A --> B", "B --> A:::c")
        second <- Vector("A", "A{z}", "A:::e", "A[w]:::e", "B --> A:::e", "A@{ shape: circle }")
      yield lines(first, "class A d", second)
    checkLaws(statements, supported = true)

  test("`style` lines before, between and after the declarations of a node give the node of real Mermaid"):
    val lineSet = Vector("A[x]", "A:::c", "B --> A", "style A fill:#f00", "style A fill:#0f0,stroke:#333", "style A stroke:#00f;", "style B fill:#00f")
    val statements =
      for first <- lineSet; second <- lineSet; third <- lineSet yield lines(first, second, third)
    checkLaws(statements, supported = true)

  // Real Mermaid keeps an id in the subgraph that closes first. Each test below has each combination of the bodies, so
  // that each subgraph can name a node, or a subgraph that is before it, around it, in it or after it.
  private val SubgraphBodies = Vector("", "A", "A --> B", "B --> A", "g", "h --> A", "i")

  private def subgraphForms(layout: (String, String, String) => String): Vector[String] =
    for first <- SubgraphBodies; second <- SubgraphBodies; third <- SubgraphBodies yield layout(first, second, third)

  test("three subgraphs that name the same ids give the memberships of real Mermaid"):
    checkLaws(
      subgraphForms((a, b, c) => lines("subgraph g", a, "end", "subgraph h", b, "end", "subgraph i", c, "end")),
      supported = true
    )

  test("nested subgraphs that name the same ids give the memberships of real Mermaid"):
    val inOneSubgraph = subgraphForms: (a, b, c) =>
      lines("subgraph g", a, "subgraph h", b, "end", "subgraph i", c, "end", "end")
    val afterTheNested = subgraphForms: (a, b, c) =>
      lines("subgraph g", "subgraph h", a, "end", b, "end", "subgraph i", c, "end")
    val threeLevels = subgraphForms: (a, b, c) =>
      lines("subgraph g", a, "subgraph h", "subgraph i", b, "end", c, "end", "end")
    checkLaws(inOneSubgraph ++ afterTheNested ++ threeLevels, supported = true)

  test("a `style` line or a `class` line in a subgraph gives the memberships of real Mermaid"):
    val statements =
      for
        line  <- Vector("style A fill:#f00", "class A c", "style g fill:#f00", "class g c")
        other <- Vector("", "A", "A --> B", "g")
        form <- Vector(
          lines("subgraph g", "A", "end", "subgraph h", line, other, "end"),
          lines("A", "subgraph g", line, "end", "subgraph h", other, "end"),
          lines("A", "subgraph h", "subgraph g", "end", line, "end", other)
        )
      yield form
    checkLaws(statements, supported = true)

  test("a `class` line before, in and after its node or its subgraph gives the classes of real Mermaid"):
    val statements = Vector(
      "A", "A --> B", "B --> S", "B --> A:::e", "S:::e", "class A c", "class S c", "class A,S d", "style A fill:#f00",
      "style S fill:#f00", lines("subgraph S", "A", "end"), lines("subgraph S", "class A,S c", "A", "class A,S d", "end")
    )
    val texts =
      for
        first  <- statements
        second <- statements
        third  <- statements
        // Two subgraphs with one id are an error for the parser.
        if Vector(first, second, third).count(_.startsWith("subgraph S")) <= 1
      yield lines(first, second, third)
    checkLaws(texts, supported = true)

  // This test compares the two graphs. Thus it does not find an order that both graphs lose in the same way.
  // MermaidSourceOrderSpec compares the order with the text.
  test("more than four nodes, and number ids, have the order of the graph from real Mermaid"):
    checkLaws(
      Vector(
        lines("a[Start] --> b([Save])", "b --> c[(Store)]", "d(Round) --> e{Ask}"),
        lines("z", "c", "y", "b", "x", "a"),
        lines("n --> 2", "2 --> 1", "m --> 10", "10 --> 3", "k"),
        lines("subgraph g", "z --> y", "x", "end", "subgraph h", "c --> b", "a --> z", "end"),
        lines("f --> e", "style d fill:#f00", "class c k", "c --> f", "b", "a --> d")
      ),
      supported = true
    )

  test("a second statement after a `;` does not give a wrong graph"):
    val firstStatements = Vector(
      "A", "B --> C", "class A c", "style A fill:red", "style A fill:#f00", "classDef c fill:red",
      "linkStyle 0 stroke:red,fill:none", "linkStyle default stroke:red",
      "click A \"u\"", "click A href \"u;v\" \"one; two\" _blank", "click A callback", "click A call f(\"a;b\")",
      "accTitle: one", "accDescr: one", "accDescr { one }", "accDescr { one\n  two }", "direction LR", "subgraph S", "%% one"
    )
    val statements =
      for
        first     <- firstStatements
        separator <- Vector(";", "; ", ";; ", " ; ")
        second    <- Vector("B[x]", "class B d", "style B fill:red", "stroke:blue", "C --> D")
      yield lines("A --> B", s"$first$separator$second")
    checkLaws(statements, supported = false)

  test("a `;` at the end of a line or in a quoted text gives the graph of real Mermaid"):
    val statements =
      for
        statement <- Vector(
          // Mermaid adds `fill:none` to a link style that has no `fill`, and the parser does not.
          "class A c", "style A fill:red", "style A fill:#f00", "classDef c fill:red", "linkStyle 0 stroke:red,fill:none",
          "click A \"u\"", "click A href \"http://x/?a=1;b=2\"", "click A \"u\" \"one; two\"", "accDescr { one; two }"
        )
        end <- Vector("", ";", ";;", ";;;")
        // Mermaid reads `#f00;` as the code of a character when one more `;` comes after it, and it refuses the line.
        if !statement.contains("#") || end.length <= 1
      yield lines("A --> B", statement + end, "class B d")
    checkLaws(statements, supported = true)

  private val DirectiveBlocks =
    val init = Vector("%%{init: {\"theme\": \"dark\"}}%%", "%%{init: {\"theme\":\n  \"dark\"}}%%")
    init ++ init.map(d => s"$d $d") :+ "%%{wrap}%%"

  test("a statement after a `%%{...}%%` directive does not give a wrong graph"):
    val statements =
      for
        directive <- DirectiveBlocks
        rest      <- Vector("; B[x]", ";; B[x]", " B[x]", "; class B d", " style B fill:red")
      yield lines("A --> B", directive + rest)
    checkLaws(statements, supported = false)

  test("a `%%{...}%%` directive with no statement after it gives the graph of real Mermaid"):
    val statements =
      for
        directive <- DirectiveBlocks
        rest      <- Vector("", ";", ";;", " %% one; B[x]")
      yield lines("A --> B", directive + rest, "class B d")
    checkLaws(statements, supported = true)

  test("a `;` in the quotes of a style, or after the arguments of a callback, does not give a wrong graph"):
    // A callback with no second statement is not in the list. Mermaid gives it the class `clickable`, and `gx` does not.
    val statements = Vector(
      "classDef c font-family:\"a;b\"", "style A font-family:\"a;b\"", "linkStyle 0 font-family:\"a;b\",fill:none",
      "class A \"c;d\"", "click A call f(a;b); B[x]", "click A call f(\"a)b;c\")"
    )
    checkLaws(statements.map(lines("A --> B", _)), supported = false)

  test("a statement that the parser does not support is an error, and not a wrong graph"):
    // Real Mermaid reads most of these forms. The parser can refuse them, but it must not read one as another graph.
    val statements = Vector(
      "A-->B-->C", "A[x]-->B[y]-->C[z]", "A[x] --> B[y] --> C[z]", "A-->B & C", "A & B", "A&B-->C", "A[x] & B[y]",
      "A--text-->B", "A-- text -->B", "A[x] -- text --> B[y]", "A-.text.->B", "A==text==>B", "my--node --> b",
      "A-->B;B-->C", "A[x];B[y]", "A e1@-->B", "A.b-->c", "A-->b/c", "A[|a:b|c]", "A[\"x\" y]", "A[x]@{ shape: circle }",
      "A:::c@{ shape: rect }", "A:::a,b-->B", "A@{ shape: rect }-->B", "A@{ shape: rect } --> B@{ shape: circle }",
      "A@{ shape: rect, label: \"x } y\" }", "A@{ shape: rect } B", "A@{ shape: rect }:::c", "A [x]", "A:::c[x]", "A[x]B[y]",
      "A-->B C", "A-->", "-->B", "A->B", "A-->>B", "A-->B]"
    )
    checkLaws(statements, supported = false)
