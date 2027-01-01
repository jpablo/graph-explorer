package org.jpablo.graphexplorer.viewer.backends.mermaid

import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.backends.mermaid.RealMermaid.*
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.Attributes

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

  /** The nodes and the arrows of a graph, with all their attributes, in one text. Only the DOM id of a node is not in
    * the text: Mermaid makes it for the drawing, and a file does not have it.
    */
  private def facts(g: ViewerGraph): String =
    def attributes(as: Attributes): String =
      (as.values - MermaidAttrKeys.MermaidDomIdAttr).toVector.map((k, v) => s"${k.value}=$v").sorted.mkString(",")
    val nodes  = g.nodes.toVector.map((id, n) => s"${id.value} ${attributes(n.attributes)}")
    val arrows = g.arrows.values.toVector.map(a => s"${a.source.value}>${a.target.value} ${attributes(a.attributes)}")
    (nodes.sorted ++ arrows.sorted).mkString(" ; ")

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
    // A label of only spaces is not here. Mermaid and the parser give an empty label, but the canvas reads `[` from
    // `A[[ ]]` (MermaidVertexLabelFallback).
    val brackets = MermaidShapes.brackets.map((open, close, _) => open -> close).toVector
    val labels = Vector(
      "x", "x y", "x --> y", "x-->y", "~~~", "a ~~~ b", "-5", "/a", "a/", "\\a", "a\\", "a|b", "a(b", "a)b", "a[b", "a]b",
      "a{b", "a}b", "x:::y", "a;b", "a>b", "\"x --> y\"", "\"a]-->B[b\"", "\"a|b\"", "\"a)b\"", "\"x\" ", " \"x\"", "a \"b\""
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
