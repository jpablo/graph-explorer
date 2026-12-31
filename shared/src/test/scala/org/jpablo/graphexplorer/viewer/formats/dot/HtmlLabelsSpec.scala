package org.jpablo.graphexplorer.viewer.formats.dot

import munit.FunSuite
import org.jpablo.graphexplorer.viewer.formats.dot.ast.{AttrEq, AttrValue}

class HtmlLabelsSpec extends FunSuite:

  test("multi-line tables are html (the old UI regex was newline-blind)"):
    assert(HtmlLabels.isHtml("<table>\n  <tr><td>a</td></tr>\n</table>"))

  test("uppercase markup is html (the old serializer sniff was case-sensitive)"):
    assert(HtmlLabels.isHtml("<TABLE><TR><TD>a</TD></TR></TABLE>"))
    assert(HtmlLabels.isHtml("a<BR/>b"))

  test("simple formatting tags are html"):
    assert(HtmlLabels.isHtml("<b>bold</b>"))
    assert(HtmlLabels.isHtml("x <font color=\"red\">y</font>"))

  test("plain labels are not html"):
    assert(!HtmlLabels.isHtml("just text"))
    assert(!HtmlLabels.isHtml("a < b > c"))

  test("record labels are not html (ports are not tags)"):
    assert(!HtmlLabels.isHtml("{<f0> alpha | <f1> beta}"))

  // ---- the form of a stored value --------------------------------------

  test("a value with a known form gives this form, and the content does not matter"):
    assert(!HtmlLabels.isHtml(AttrValue(AttrEq("<b>x</b>", html = false))))
    assert(HtmlLabels.isHtml(AttrValue(AttrEq("hello", html = true))))

  test("a bare text has no known form, so its content decides"):
    assert(HtmlLabels.isHtml(AttrValue("<b>x</b>")))
    assert(!HtmlLabels.isHtml(AttrValue("hello")))

  test("a value of a known form keeps its form, and an ordinary string stays a bare text"):
    assertEquals(HtmlLabels.labelValue("hello", html = true), AttrValue(AttrEq("hello", html = true)))
    assertEquals(HtmlLabels.labelValue("<b>x</b>", html = true), AttrValue(AttrEq("<b>x</b>", html = true)))
    assertEquals(HtmlLabels.labelValue("Map<b> k", html = false), AttrValue(AttrEq("Map<b> k", html = false)))
    // Equal to the value that each other source gives for the same text.
    assertEquals(HtmlLabels.labelValue("hello", html = false), AttrValue("hello"))

  test("only a label and the name of an arrow can have an HTML-like value"):
    val markup = AttrValue(AttrEq("<b>x</b>", html = true))
    for key <- List("label", "xlabel", "headlabel", "taillabel", "key") do assert(HtmlLabels.isHtmlFor(key, markup), key)
    assert(!HtmlLabels.isHtmlFor("tooltip", markup))
