package org.jpablo.graphexplorer.viewer.backends.mermaid

import munit.ScalaCheckSuite
import org.scalacheck.{Arbitrary, Gen}
import org.scalacheck.Prop.forAll

class MermaidLabelTextSpec extends ScalaCheckSuite:

  /** A text with many backslashes, line breaks and `<br/>` tags, or any text. */
  private val genTitle: Gen[String] =
    val piece = Gen.oneOf("\\", "\n", "\r", "n", "l", "r", "N", "\"", " ", "<br/>", "<BR>")
    Gen.oneOf(Gen.listOf(piece).map(_.mkString), Arbitrary.arbitrary[String])

  // Stored form is DOT-escaped: the 2-char sequence \n is a line break, \\ a literal backslash.

  test("fromStored converts the stored line-break escape to <br/>"):
    assertEquals(MermaidLabelText.fromStored("a\\nb"), "a<br/>b")

  test("fromStored converts justified line breaks (\\l, \\r) to <br/>"):
    assertEquals(MermaidLabelText.fromStored("a\\lb\\rc"), "a<br/>b<br/>c")

  test("fromStored renders an escaped backslash as a literal backslash (no line break)"):
    // Stored a\\nb is the literal text a\nb — must NOT become a line break
    assertEquals(MermaidLabelText.fromStored("a\\\\nb"), "a\\nb")

  test("fromStored passes unknown escapes through untouched"):
    assertEquals(MermaidLabelText.fromStored("a\\Nb\\"), "a\\Nb\\")

  test("toStored converts <br/> variants to the stored line-break escape"):
    assertEquals(MermaidLabelText.toStored("a<br/>b"), "a\\nb")
    assertEquals(MermaidLabelText.toStored("a<br>b"), "a\\nb")
    assertEquals(MermaidLabelText.toStored("a<br />b"), "a\\nb")
    assertEquals(MermaidLabelText.toStored("a<BR/>b"), "a\\nb")

  // Graphviz draws `\n` in an HTML-like label as text.
  test("toStored keeps a line break of a text with markup as `<br/>`"):
    for text <- List("<b>a</b><br/>b", "<b>a</b><br>b", "<b>a</b><BR />b", "<b>a</b>\nb") do
      assertEquals(MermaidLabelText.toStored(text), "<b>a</b><br/>b", s"text: $text")
    assertEquals(MermaidLabelText.toStored("<b>C:\\n</b>"), "<b>C:\\\\n</b>")

  test("toStored escapes literal backslashes so verbatim \\n text stays verbatim"):
    assertEquals(MermaidLabelText.toStored("a\\nb"), "a\\\\nb")

  test("toStored and fromStored are inverses on stored labels"):
    for stored <- List("a\\nb", "a\\\\nb", "plain", "x\\ny\\\\z", "\\n") do
      assertEquals(MermaidLabelText.toStored(MermaidLabelText.fromStored(stored)), stored, s"stored: $stored")

  // The title has its own pair of functions, because Mermaid draws the title as plain text.

  property("titleFromStored is the inverse of titleToStored, for each text"):
    forAll(genTitle): title =>
      assertEquals(MermaidLabelText.titleFromStored(MermaidLabelText.titleToStored(title)), title)

  test("titleToStored writes a backslash as `\\\\` and a line break as `\\n`"):
    assertEquals(MermaidLabelText.titleToStored("C:\\logs\nb"), "C:\\\\logs\\nb")

  test("titleToStored keeps `<br/>`, because it is text in a title"):
    assertEquals(MermaidLabelText.titleToStored("a<br/>b"), "a<br/>b")

  test("titleFromStored gives a real line break for `\\n`, `\\l` and `\\r`"):
    assertEquals(MermaidLabelText.titleFromStored("a\\nb\\lc\\rd"), "a\nb\nc\nd")

  test("titleFromStored keeps an unknown pair, and a backslash at the end"):
    assertEquals(MermaidLabelText.titleFromStored("a\\Nb\\"), "a\\Nb\\")

  // Real Mermaid changes `#name;` into `ﬂ°name¶ß` and `#123;` into `ﬂ°°123¶ß`
  // before it parses (`encodeEntities`), and the parser results keep that code.

  test("decodeEntityCodes gives back a quote for the code of #quot;"):
    assertEquals(MermaidSourceScan.decodeEntityCodes("say ﬂ°quot¶ßhiﬂ°quot¶ß"), "say \"hi\"")

  test("decodeEntityCodes gives back the source form of each other code"):
    assertEquals(MermaidSourceScan.decodeEntityCodes("a ﬂ°amp¶ß b ﬂ°°35¶ß"), "a #amp; b #35;")

  test("decodeEntityCodes keeps a text with no code"):
    for text <- List("plain", "Stage [beta]", "a $1 \\ b", "#quot", "") do
      assertEquals(MermaidSourceScan.decodeEntityCodes(text), text, s"text: $text")

  test("decodeQuotes is the inverse of encodeQuotes"):
    for label <- List("say \"hi\"", "\"core\"", "no quote", "\"\"") do
      val encoded = MermaidSourceScan.encodeQuotes(label)
      assert(!encoded.contains("\""), s"encoded: $encoded")
      assertEquals(MermaidSourceScan.decodeQuotes(encoded), label)
