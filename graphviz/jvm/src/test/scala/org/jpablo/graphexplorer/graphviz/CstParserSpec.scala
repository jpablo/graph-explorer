package org.jpablo.graphexplorer.graphviz

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.dotlang.*

/** The concrete syntax tree: the same statements as the AST, with a text range for each part, and the comments. */
class CstParserSpec extends FunSuite:

  private def cst(text: String): Cst.Graph =
    CstParser.parse(text) match
      case Right(g)  => g
      case Left(err) => fail(s"no tree:\n$err")

  private def textOf(g: Cst.Graph, span: Span): String = span.text(g.text)

  test("each corpus file gives the AST of DotParser"):
    val bad = OracleHarness.corpusNames.filter: name =>
      val text = OracleHarness.corpusSource(name)
      CstParser.parse(text).map(_.toAst) != DotParser.parse(text)
    assertEquals(bad.toVector, Vector.empty[String])

  test("a text that DotParser refuses has no tree"):
    assert(CstParser.parse("digraph { a -> }").isLeft)

  test("ranges of a node statement, its attribute list, its attributes and its ids"):
    val text = """digraph G { web [color="red", shape=box]; }"""
    val g    = cst(text)
    g.body.stmts match
      case Vector(Cst.Stmt.Node(Vector(ref), Vector(list), span, semi)) =>
        assertEquals(textOf(g, ref.span), "web")
        assertEquals(textOf(g, span), """web [color="red", shape=box]""")
        assertEquals(semi.map(text.charAt), Some(';'))
        assertEquals(textOf(g, list.span), """[color="red", shape=box]""")
        assertEquals(list.attrs.map(a => textOf(g, a.span)), Vector("""color="red"""", "shape=box"))
        assertEquals(list.attrs.map(a => textOf(g, a.value.span)), Vector("\"red\"", "box"))
        assertEquals(list.attrs.map(_.separator.map(text.charAt)), Vector(Some(','), None))
      case other => fail(s"unexpected statements: $other")
    assertEquals(text.charAt(g.body.open), '{')
    assertEquals(text.charAt(g.body.close), '}')

  test("an edge chain keeps its ends, a port, and a node list"):
    val text = "graph { a:p:n -- b -- c, d [w=2] }"
    val g    = cst(text)
    g.body.stmts match
      case Vector(Cst.Stmt.Edge(ends, Vector(list), span, None)) =>
        assertEquals(ends.map(e => textOf(g, e.span)), Vector("a:p:n", "b", "c, d"))
        assertEquals(textOf(g, span), "a:p:n -- b -- c, d [w=2]")
        assertEquals(textOf(g, list.span), "[w=2]")
      case other => fail(s"unexpected statements: $other")

  test("subgraphs, defaults, and graph attributes"):
    val text =
      """digraph {
        |  rankdir = LR
        |  node [shape=box][style=rounded];
        |  subgraph cluster_a { label="A"; x }
        |  { rank=same; y z }
        |}""".stripMargin
    val g = cst(text)
    g.body.stmts match
      case Vector(
            Cst.Stmt.Assign(name, value, assign, None),
            Cst.Stmt.Attr(AttrTarget.Node, lists, _, Some(_)),
            Cst.Stmt.Sub(cluster, Vector(), clusterSpan, None),
            Cst.Stmt.Sub(anonymous, Vector(), _, None)
          ) =>
        assertEquals(textOf(g, assign), "rankdir = LR")
        assertEquals((textOf(g, name.span), textOf(g, value.span)), ("rankdir", "LR"))
        assertEquals(lists.map(l => textOf(g, l.span)), Vector("[shape=box]", "[style=rounded]"))
        assertEquals(cluster.id.map(i => textOf(g, i.span)), Some("cluster_a"))
        assertEquals(textOf(g, clusterSpan), """subgraph cluster_a { label="A"; x }""")
        assertEquals(anonymous.id, None)
        assertEquals(text.charAt(anonymous.body.open), '{')
        assertEquals(anonymous.body.stmts.size, 3)
      case other => fail(s"unexpected statements: $other")

  test("a quoted id, a concatenation and an HTML-like id keep their whole token"):
    val text = """digraph { "a b" [label="x" + "y", xlabel=<<b>z</b>>] }"""
    val g    = cst(text)
    g.body.stmts match
      case Vector(Cst.Stmt.Node(Vector(ref), Vector(list), _, _)) =>
        assertEquals(textOf(g, ref.id.span), "\"a b\"")
        assertEquals(ref.id.id.value, "a b")
        assertEquals(list.attrs.map(a => textOf(g, a.value.span)), Vector("\"x\" + \"y\"", "<<b>z</b>>"))
        assertEquals(list.attrs.map(_.value.id), Vector(Id("xy"), Id("<b>z</b>", html = true)))
      case other => fail(s"unexpected statements: $other")

  test("the tree keeps each comment, and a // in a string is not a comment"):
    val text =
      """// head
        |digraph { # hash
        |  a [label="http://x"] /* block
        |  two */ b // tail
        |}""".stripMargin
    val g = cst(text)
    assertEquals(
      g.comments.map(c => (textOf(g, c.span), c.block)),
      Vector(("// head", false), ("# hash", false), ("/* block\n  two */", true), ("// tail", false))
    )
    assert(g.body.stmts.forall(s => !g.hasComment(s.span)))

  test("the range of a statement does not hold the spaces and the comment after it"):
    val text = "digraph {\n  web;   // the web app\n  mobile\n}"
    val g    = cst(text)
    assertEquals(g.body.stmts.map(s => textOf(g, s.span)), Vector("web", "mobile"))
    assertEquals(g.body.stmts.map(_.semicolon.isDefined), Vector(true, false))
