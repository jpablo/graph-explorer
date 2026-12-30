package org.jpablo.graphexplorer.viewer.backends

import munit.{Location, ScalaCheckSuite}
import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.graphviz.html.{HtmlLabel, HtmlParser}
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{SimpleGraph, toViewerGraph}
import org.jpablo.graphexplorer.viewer.formats.dot.HtmlLabels
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.Attributes
import org.scalacheck.Prop.forAll
import org.scalacheck.{Gen, Shrink}
import upickle.default.read

/** A print does not change the drawn text of an HTML-like label (`label=<...>`).
  *
  * Found on 2026-12-30: the printer wrote each line of the label on a line of its own, with indentation. In a text,
  * Graphviz ignores a line break, but it draws each blank. Thus `<hello⏎world>` drew `helloworld` before a print, and
  * many blanks between the words after it. The printer also removed the blanks at the two ends of the label.
  *
  * Two laws, for each label and for each place of a label:
  *   - The parsed label (`HtmlParser`, the parser of the engine) is the same before and after a print.
  *   - A second read and a second print give the same text.
  *
  * `HtmlParser` accepts more blanks than Graphviz. Thus `HtmlLabelPrintDrawingSpec` (viewer) compares the drawings of
  * viz-js for the same kinds of label.
  */
class HtmlLabelPrintSpec extends ScalaCheckSuite:

  import HtmlLabelPrintCases.*

  private def graphOf(dot: String)(using Location): ViewerGraph =
    toViewerGraph(read[SimpleGraph](ScalaGraphviz.structureJson(dot).fold(e => fail(s"could not read this text: $e\n$dot"), identity)))

  /** The text of the file and the text of the layout. */
  private def prints(graph: ViewerGraph): List[(String, String)] =
    List(
      "file"   -> ViewerGraph.viewerGraphToText(graph, omitInternal = true),
      "layout" -> ViewerGraph.viewerGraphToText(graph, omitInternal = false)
    )

  /** The HTML-like labels of `graph`, with the kind of the owner and the key. */
  private def htmlLabels(graph: ViewerGraph): List[(String, String)] =
    def of(kind: String, attributes: Attributes): List[(String, String)] =
      attributes.values.toList.collect:
        case (key, value) if HtmlLabels.isHtmlFor(key.value, value) => s"$kind ${key.value}" -> value.toString
    val e = graph.elements
    (e.nodes.values.toList.flatMap(n => of(s"node ${n.id.value}", n.attributes)) ++
      e.arrows.values.toList.flatMap(a => of(s"arrow ${a.source.value}-${a.target.value}", a.attributes)) ++
      e.groups.values.toList.flatMap(g => of("group", g.attributes)) ++
      of("diagram", e.graphAttributes) ++
      of("node default", e.defaultNodeAttributes) ++
      of("arrow default", e.defaultArrowAttributes)).sortBy(_._1)

  private def parsed(graph: ViewerGraph): List[(String, Option[HtmlLabel])] =
    htmlLabels(graph).map((owner, text) => owner -> HtmlParser.parse(text))

  /** The two laws, for the text `dot`. `count` is the minimum number of HTML-like labels in it. */
  private def keepsLabels(dot: String, count: Int, place: String)(using Location): Unit =
    val source = graphOf(dot)
    assert(htmlLabels(source).size >= count, s"precondition: the source has only the labels ${htmlLabels(source)}\n$dot")
    prints(source).foreach: (what, text) =>
      val again = graphOf(text)
      assertEquals(parsed(again), parsed(source), s"$place, $what: the print changed a label:\n$text")
      assertEquals(prints(again).toMap.apply(what), text, s"$place, $what: the second print is different")

  private def writes(dot: String, expected: String)(using Location): Unit =
    prints(graphOf(dot)).foreach: (what, text) =>
      assert(text.contains(expected), s"$what: the text does not have this part:\n$expected\n---- the text:\n$text")

  // ---- each kind of label, in each place -------------------------------------------------------

  for (kind, label) <- labels do
    test(s"$kind stays the same after a print, in each place"):
      places.foreach: (place, dot) =>
        val (text, count) = dot(label)
        keepsLabels(text, count, place)

  // ---- the written form ------------------------------------------------------------------------

  // A text has no place for a blank that Graphviz ignores. Thus the printer writes the text of the source.
  for (kind, label) <- labels if !label.toLowerCase.contains("<table") || kind.contains("comment that names") do
    test(s"$kind is written as in the source"):
      writes(s"digraph G { n [color=red, label=<$label>] }", s"label=<$label>")

  // Graphviz refuses a blank before a `<font>` tag that has a table, and a blank next to an image in a cell.
  test("a table in a <font> tag gets no blank before the tag"):
    val label = "<font color=\"red\">\n<table>\n<tr><td>a</td></tr>\n</table>\n</font>"
    writes(s"digraph G { n [color=red, label=<$label>] }", "label=<<font color=\"red\">")
    prints(graphOf(s"digraph G { n [color=red, label=<$label>] }")).foreach: (what, text) =>
      assert(text.contains("</font>>"), s"$what: the text has a blank after </font>:\n$text")

  test("a cell with an image gets no blank next to the image"):
    val cell = "<td>\n<img src=\"a.png\"/>\n</td>"
    writes(s"digraph G { n [color=red, label=<<table>\n<tr>$cell</tr>\n</table>>] }", cell)

  // ---- the layout of a table stays easy to read ------------------------------------------------

  test("the tags of a table keep their indentation in the file"):
    val dot =
      """digraph G {
        |t [label=<
        |<table>
        |
        |    <tr>
        |  <td>a</td><td>b</td>
        |</tr>
        |</table>>];
        |}""".stripMargin
    val expected =
      """digraph "G" {
        |    "t" [
        |        label=<
        |              <table>
        |              <tr>
        |              <td>a</td><td>b</td>
        |              </tr>
        |              </table>
        |        >
        |    ];
        |}""".stripMargin
    assertEquals(ViewerGraph.viewerGraphToText(graphOf(dot), omitInternal = true), expected)

  test("a text in a cell keeps its lines, and the tags around it keep their indentation"):
    writes(
      "digraph G { t [label=<<table>\n<tr>\n<td>one\n two</td>\n</tr>\n</table>>] }",
      """label=<
        |              <table>
        |              <tr>
        |              <td>one
        | two</td>
        |              </tr>
        |              </table>
        |        >""".stripMargin
    )

  // ---- generated labels ------------------------------------------------------------------------

  // A shorter text of a label is not always a correct label.
  private given Shrink[String] = Shrink.shrinkAny

  property("each generated label stays the same after a print"):
    forAll(anyLabel): label =>
      keepsLabels(s"digraph G { subgraph cluster_c { label=<$label>; n [color=red, label=<$label>] } n -> m [label=<$label>] }", 3, "each place")

end HtmlLabelPrintSpec

/** The labels and the places of [[HtmlLabelPrintSpec]]. */
private object HtmlLabelPrintCases:

  private val table =
    """
      |  <table border="1">
      |  <tr><td>one
      |  two</td><td>
      |    three
      |  </td></tr>
      |
      |  <tr><td>
      |    <table><tr><td>a  <b>b</b>
      |    c</td></tr></table>
      |  </td><td>  </td></tr>
      |  </table>
      |""".stripMargin

  val labels: List[(String, String)] = List(
    "a text with two lines"                       -> "hello\nworld",
    "a text with blanks at the two ends"          -> " hello ",
    "a text with blanks at the ends of its lines" -> "one \n  two",
    "a text with a line of blanks"                -> "one\n   \ntwo",
    "a text with a line break at the two ends"    -> "\n  hello\n",
    "a text with a tab"                           -> "\tone\n\ttwo",
    "a text with Windows line breaks"             -> "one\r\ntwo ",
    "a tag and a text on two lines"               -> "<b>a</b>\ntext",
    "a text with line tags"                       -> "<b>a</b><br/>\n  text<br align=\"left\"/>\n",
    "a text with a comment that names a tag"      -> "a<!-- <table>\n -->\n  b",
    "a text with a tag on two lines"              -> "<font color=\"red\"\n   point-size=\"9\">a</font> b",
    "a table with texts of more than one line"    -> table,
    "a table on one line, with blanks at the ends" -> " <table><tr><td> x </td></tr></table> ",
    "a table with capital letters"                -> "<TABLE>\n<TR>\n<TD>one\ntwo</TD>\n</TR>\n</TABLE>",
    "a table with rules"                          -> "<table>\n<tr>\n<td>a</td>\n<vr/>\n<td>b </td>\n</tr>\n<hr/>\n<tr><td>c</td></tr>\n</table>",
    "a table with a tag on two lines"             -> "<table\n   border=\"1\"\n   title=\"a\n   b\">\n<tr><td>c</td></tr>\n</table>",
    "a table with a comment"                      -> "<!-- one\n   </table> <td> -->\n<table>\n<!-- two -->\n<tr><td>c\n d</td></tr>\n</table>",
    "a cell with no end tag"                      -> "<table>\n<tr><td>a\n  b\n</tr>\n</table>"
  )

  /** The places of a label. Each function gives a DOT text, and the number of its HTML-like labels. */
  val places: List[(String, String => (String, Int))] = List(
    "a node"                      -> (l => (s"digraph G { n [label=<$l>]; m }", 1)),
    "a node with more attributes" -> (l => (s"digraph G { n [color=red, label=<$l>, xlabel=<$l>, shape=plain]; m }", 2)),
    "an arrow"                    -> (l => (s"digraph G { n -> m [label=<$l>] }", 1)),
    "an arrow with four labels" ->
      (l => (s"digraph G { n -> m [color=red, label=<$l>, xlabel=<$l>, headlabel=<$l>, taillabel=<$l>] }", 4)),
    "a group"                      -> (l => (s"digraph G { subgraph cluster_c { label=<$l>; n } n -> m }", 1)),
    "a group with more attributes" -> (l => (s"digraph G { subgraph cluster_c { graph [color=red, label=<$l>]; n } n -> m }", 1)),
    "a group in a group" ->
      (l => (s"digraph G { subgraph cluster_a { color=red; subgraph cluster_b { label=<$l>; n -> m [label=<$l>] } } }", 2)),
    "the diagram"                       -> (l => (s"digraph G { label=<$l>; n }", 1)),
    "the diagram, with more attributes" -> (l => (s"digraph G { label=<$l>; rankdir=LR; n }", 1)),
    "the `node` statement"              -> (l => (s"digraph G { node [label=<$l>]; n }", 1)),
    "the `edge` statement"              -> (l => (s"digraph G { edge [color=red, label=<$l>]; n -> m }", 1))
  )

  // ---- generated labels ------------------------------------------------------------------------

  private val blanks: Gen[String]  = Gen.oneOf("", "", " ", "\n", "\n    ", "  \n\n ", "\t", "\r\n")
  private val word: Gen[String]    = Gen.oneOf("a", "b c", "&lt;", "&#32;", "x&amp;y", "&gt;")
  private val text: Gen[String]    =
    Gen.choose(1, 3).flatMap(Gen.listOfN(_, Gen.zip(blanks, word, blanks).map(_ + _ + _))).map(_.mkString)
  private val comment: Gen[String] = Gen.oneOf("<!-- c -->", "<!-- <td>\n  d -->", "<!-- </table>\n -->")

  private def run(depth: Int): Gen[String] =
    val leaf = Gen.frequency(4 -> text, 1 -> Gen.oneOf("<br/>", "<br align=\"left\"/>", "<BR/>"), 1 -> comment)
    if depth <= 0 then leaf
    else
      val inner = Gen.choose(0, 3).flatMap(Gen.listOfN(_, run(depth - 1))).map(_.mkString)
      Gen.frequency(
        3 -> leaf,
        1 -> inner.map(t => s"<b>$t</b>"),
        1 -> inner.map(t => s"<font\n  color=\"red\">$t</font>")
      )

  private val prose: Gen[String] = Gen.choose(1, 4).flatMap(Gen.listOfN(_, run(2))).map(_.mkString)

  private def tableOf(depth: Int): Gen[String] =
    val nested  = if depth <= 0 then prose else Gen.zip(blanks, tableOf(depth - 1), blanks).map(_ + _ + _)
    val content = Gen.frequency(3 -> prose, 1 -> nested, 1 -> blanks)
    val between = Gen.frequency(5 -> blanks, 1 -> Gen.zip(blanks, comment, blanks).map(_ + _ + _))
    val cell    = Gen.zip(content, between).map((c, b) => s"<td>$c</td>$b")
    val row     = Gen.zip(between, Gen.choose(1, 3).flatMap(Gen.listOfN(_, cell)), between).map((a, cs, b) => s"<tr>$a${cs.mkString}</tr>$b")
    for
      open  <- Gen.oneOf("<table>", "<TABLE border=\"1\">", "<table\n  border=\"1\">")
      first <- between
      rows  <- Gen.choose(1, 3).flatMap(Gen.listOfN(_, row))
      close  = if open.startsWith("<TABLE") then "</TABLE>" else "</table>"
    yield s"$open$first${rows.mkString}$close"

  val anyLabel: Gen[String] =
    Gen.oneOf(prose, Gen.zip(blanks, tableOf(2), blanks).map(_ + _ + _))

end HtmlLabelPrintCases
