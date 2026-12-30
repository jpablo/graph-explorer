package org.jpablo.graphexplorer.viewer.formats.dot

import munit.ScalaCheckSuite
import org.jpablo.graphexplorer.viewer.formats.dot.HtmlLabelGaps.Part.{Fixed, Gap}
import org.jpablo.graphexplorer.viewer.formats.dot.HtmlLabelGaps.{multiLine, oneLine, parts}
import org.scalacheck.Gen
import org.scalacheck.Prop.forAll

/** The gaps of an HTML-like label. `HtmlLabelPrintSpec` has the labels in a DOT text. */
class HtmlLabelGapsSpec extends ScalaCheckSuite:

  // Pieces of markup in each order. Thus many of these labels are not correct.
  private val anyText: Gen[String] =
    Gen
      .listOf(
        Gen.frequency(
          4 -> Gen.oneOf(" ", "\n", "\r\n", "\t", "  \n "),
          3 -> Gen.oneOf("a", "b c", "&lt;", "<b>", "</b>", "<br/>", "<!-- <table>\n -->"),
          4 -> Gen.oneOf("<table>", "<TABLE\n border=\"1\">", "</table>", "<tr>", "</tr>", "<td>", "</TD>", "<td/>"),
          1 -> Gen.oneOf("<", ">", "\"", "'", "<!--", "-->", "<b title=\"", "<![CDATA[x]]>")
        )
      )
      .map(_.mkString)

  private def indented(label: String): String = multiLine(label, indent = "    ", endIndent = "  ")

  private def withoutBlanks(text: String): String = text.filterNot(_ <= ' ')

  // ---- the parts -------------------------------------------------------------------------------

  property("the parts of a text, joined, give the text, and a gap has only blanks"):
    forAll(anyText): text =>
      assertEquals(parts(text).map(_.text).mkString, text)
      parts(text).foreach:
        case Gap(blanks) => assertEquals(withoutBlanks(blanks), "")
        case Fixed(_)    => ()

  test("the blanks out of the cells are gaps, and the blanks in a cell are not"):
    assertEquals(
      parts("\n<table> <tr><td> a\n</td>\n</tr></table>").filterNot(_.text.isEmpty),
      Vector(
        Gap("\n"),
        Fixed("<table>"),
        Gap(" "),
        Fixed("<tr>"),
        Fixed("<td>"),
        Fixed(" "),
        Fixed("a"),
        Fixed("\n"),
        Fixed("</td>"),
        Gap("\n"),
        Fixed("</tr>"),
        Fixed("</table>")
      )
    )

  test("a quoted `>` does not end a tag, and a comment with the text of a tag is one part"):
    for markup <- List("<b title=\"a><table>\">", "<b title='a><table>'>", "<!-- a > <table> \" -->") do
      assertEquals(parts(s" $markup\n").map(_.text).filter(_.nonEmpty), Vector(" ", markup, "\n"))
      assertEquals(indented(s" $markup\n"), s" $markup\n")

  test("a cell with no content has no text"):
    assertEquals(
      indented("<table><tr><td/>\n<td>\n</td></tr></table>"),
      "\n    <table><tr><td/>\n    <td>\n</td></tr></table>\n  "
    )

  // ---- the layouts -----------------------------------------------------------------------------

  test("a label that the scan does not know stays as it is"):
    val table = "\n<table>\n<tr><td>a</td></tr>\n</table>\n"
    val labels = List(
      s"<![CDATA[x]]>$table",
      s"<?x y?>$table",
      s"a < b$table",
      s"$table<!-- c",
      s"$table<b title=\"x>",
      s"<b $table",
      s"$table<",
      "\n<table>\n<tr><td>a</td></tr>\n"
    )
    for label <- labels do
      assertEquals(parts(label), Vector(Fixed(label)))
      assertEquals(oneLine(label), label)
      assertEquals(indented(label), label)

  property("a layout changes only blanks, and a second layout changes nothing"):
    forAll(anyText): text =>
      for layout <- List(oneLine, indented) do
        val once = layout(text)
        assertEquals(withoutBlanks(once), withoutBlanks(text))
        assertEquals(layout(once), once)

  test("a long label does not overflow the stack"):
    val row   = s"<tr title=\"${"x" * 100000}\"${" a=\"b\"" * 20000}>\n<td>${"a " * 100000}</td>\n</tr>\n"
    val label = s"<table>${row * 3}${"<tr><td>a</td></tr>" * 20000}</table>"
    assertEquals(parts(label).map(_.text).mkString, label)
    assert(parts(label).size > 1)

end HtmlLabelGapsSpec
