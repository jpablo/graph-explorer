package org.jpablo.graphexplorer.viewer.formats.dot

import munit.FunSuite
import org.jpablo.graphexplorer.viewer.formats.dot.ast.{AttrEq, AttrValue}

/** RecordTreeSpec has the rules of the record syntax, and TextUtilsSpec has the rules of plain text. */
class LabelSyntaxSpec extends FunSuite:

  test("HTML-like markup is the same in the label and in the dialog, for each syntax"):
    val markup = "<table>\n  <tr><td>a\\nb \\\"c\\\"</td></tr>\n</table>"
    for syntax <- LabelSyntax.values do
      assertEquals(syntax.toText(markup), markup, s"$syntax")
      assertEquals(syntax.toLabel(markup), AttrValue(AttrEq(markup, html = true)), s"$syntax")
