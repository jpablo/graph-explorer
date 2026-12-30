package org.jpablo.graphexplorer.viewer.backends.graphviz

import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.formats.dot.DotText
import org.jpablo.graphexplorer.viewer.utils.TestHelpers
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global

/** Graphviz draws the same HTML-like label for the source and for the printed text.
  *
  * Found on 2026-12-30: the printer added blanks to a label with more than one line. Graphviz drew these blanks. It also
  * refused two correct labels after the print: a table in a `<font>` tag, and an image in a cell. The canvas draws the
  * printed text, thus the canvas was wrong with no edit.
  *
  * The engine is `fdp`, because the app draws it with viz-js, which has the grammar of Graphviz. The engine of the app
  * for `dot` accepts more labels (see `HtmlLabelPrintSpec` in `shared`).
  */
class HtmlLabelPrintDrawingSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "HtmlLabelPrintDrawingSpec"

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  private val rows = "<tr><td>one\n  two</td><td>\n three </td></tr>"

  private val labels: List[(String, String)] = List(
    "a text with two lines"              -> "hello\nworld",
    "a text with blanks at the two ends" -> " hello ",
    "a text with a line of blanks"       -> "one \n   \n two",
    "a tag and a text on two lines"      -> "<b>a</b>\ntext",
    "a text with line tags"              -> "<b>a</b><br/>\n  text<br align=\"left\"/>\nend",
    "a table"                            -> s"\n<table>\n  $rows\n\n<hr/>\n<tr><td>c</td></tr>\n</table>\n",
    "a table in a cell"                  -> s"<table>\n<tr><td>\n<table>\n$rows\n</table>\n</td></tr>\n</table>",
    "a table in a font tag"              -> s"<font color=\"red\">\n<table>\n$rows\n</table>\n</font>",
    "a table in a font tag in a cell" -> s"<table>\n<tr><td>\n<font color=\"red\"><table>\n$rows\n</table></font>\n</td></tr>\n</table>",
    "a cell with an image"            -> s"<table>\n$rows\n<tr><td>\n<img src=\"a.png\"/>\n</td></tr>\n</table>"
  )

  private val places: List[(String, String => String)] = List(
    "a node"   -> (l => s"digraph G { layout=fdp; n [shape=plain, label=<$l>] }"),
    "an arrow" -> (l => s"digraph G { layout=fdp; n -> m [label=<$l>] }"),
    "a group"  -> (l => s"digraph G { layout=fdp; subgraph cluster_c { label=<$l>; n } }")
  )

  /** The texts of the drawing of `dot` with their positions, and the size of the drawing. Or the error of Graphviz. */
  private def drawing(graphviz: Graphviz, dot: String): Either[String, Vector[String]] =
    graphviz.textToSvgOnly(DotText(dot)).toEither.left.map(_.getMessage).map(drawn)

  private def drawn(svg: dom.svg.SVG): Vector[String] =
    val texts = svg.querySelectorAll("text").toSeq.toVector
      .map(t => s"'${t.textContent}' at ${t.getAttribute("x")},${t.getAttribute("y")}")
    texts :+ s"size ${svg.getAttribute("viewBox")}"

  for
    (kind, label) <- labels
    (place, dot)  <- places
  do
    test(s"Graphviz draws $kind of $place in the same way after a print"):
      val source = dot(label)
      withGraphvizAsync: graphviz =>
        val expected = drawing(graphviz, source)
        check(expected.exists(_.size > 1), s"precondition: Graphviz draws no text of the source: $expected")
        DotExtractor(graphviz).textToGraph(source).map: graph =>
          for (what, omitInternal) <- List("file" -> true, "layout" -> false) do
            val printed = DotPrinter.graphToText(graph, omitInternal)
            val actual  = drawing(graphviz, printed)
            check(actual == expected, s"$what: Graphviz draws $actual, and not $expected, for this text:\n$printed")

end HtmlLabelPrintDrawingSpec
