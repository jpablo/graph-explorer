package org.jpablo.graphexplorer.viewer.formats.dot

import munit.ScalaCheckSuite
import org.jpablo.graphexplorer.graphviz.layout.NodeSize
import org.jpablo.graphexplorer.viewer.formats.dot.ast.{AttrEq, AttrValue}
import org.scalacheck.Gen
import org.scalacheck.Prop.forAll

/** RecordTreeSpec has the rules of the record syntax, and TextUtilsSpec has the rules of the text of a Mermaid label. */
class LabelSyntaxSpec extends ScalaCheckSuite:

  private def text(label: String): String = LabelSyntax.Plain.toText(label)
  private def label(text: String): String = LabelSyntax.Plain.toLabel(text).toString

  /** Labels as the DOT reader gives them: escape pairs, and other characters. */
  private val genPair: Gen[String]  = Gen.oneOf('l', 'r', 'n', 'N', 'G', 'E', 'x', '\\', ' ', '|', '{').map(c => s"\\$c")
  private val genChar: Gen[String]  = Gen.oneOf("a", "b", "n", "l", "r", "N", " ", "\t", "\"", "|", "é")
  private val genLabel: Gen[String] = Gen.listOf(Gen.frequency(2 -> genPair, 3 -> genChar)).map(_.mkString)

  /** Labels as the DOT reader gives them, also with real line breaks. */
  private val genLabelLines: Gen[String] =
    Gen.listOf(Gen.frequency(1 -> Gen.const("\n"), 2 -> genPair, 3 -> genChar)).map(_.mkString)

  /** Texts as a person can type them. A backslash comes often, so that it meets each other character. */
  private val genTyped: Gen[String] =
    Gen.listOf(Gen.frequency(3 -> Gen.const('\\'), 4 -> Gen.oneOf('l', 'r', 'n', 'N', 'a', ' ', '"', '\n'))).map(_.mkString)

  /** Each stored value, also one that the DOT reader does not give: a backslash can be before a real line break, before
    * a quote, or at the end.
    */
  private val genStored: Gen[String] =
    Gen.listOf(Gen.frequency(3 -> Gen.const('\\'), 4 -> Gen.oneOf('l', 'n', 'a', ' ', '"', '\t', '\n', '\r'))).map(_.mkString)

  test("HTML-like markup is the same in the label and in the dialog, for each syntax"):
    val markup = "<table>\n  <tr><td>a\\nb \\\"c\\\"</td></tr>\n</table>"
    for syntax <- LabelSyntax.values do
      assertEquals(syntax.toText(markup), markup, s"$syntax")
      assertEquals(syntax.toLabel(markup), AttrValue(AttrEq(markup, html = true)), s"$syntax")

  // ---- a plain label: the dialog shows each escape as it is in the source ----

  test("the text of a plain label keeps each escape, and `\\n` is a line break"):
    for stored <- List("""a\lb""", """a\rb""", """\N \G \E \T \H \L""", """a\xb""", """C:\\temp""", """a\\lb""", """a\ b""") do
      assertEquals(text(stored), stored)
      assertEquals(label(stored), stored)
    assertEquals(text("""a\nb"""), "a\nb")
    assertEquals(label("a\nb"), """a\nb""")

  test("`\\\\n` is a backslash and an `n`, not a line break"):
    assertEquals(text("""a\\nb"""), """a\\nb""")
    assertEquals(label("""a\\nb"""), """a\\nb""")

  test("a backslash with nothing to escape stays visible, and the source stays correct"):
    assertEquals(label("""a\"""), """a\\""")
    assertEquals(label("a\\\nb"), """a\\\nb""")

  test("a typed `\\\"` is a quote"):
    assertEquals(label("""say \"a\""""), """say "a"""")

  test("a tab of a plain label stays, because Graphviz draws it"):
    assertEquals(label(text("a\tb")), "a\tb")

  test("each form of a line break is one line break"):
    assertEquals(label("a\r\nb\rc\nd"), """a\nb\nc\nd""")

  // ---- laws ----

  /** The lines that the engine draws, with their alignment. */
  private def drawn(label: String): List[(String, Char)] =
    NodeSize.labelLinesJust(label, NodeSize.LabelCtx(Some("node"), "graph", latin1 = false))

  property("an open and a save of a plain label give the same label"):
    forAll(genLabel)(l => assertEquals(label(text(l)), l))

  property("an open and a save of a plain label with real line breaks give the same drawing"):
    forAll(genLabelLines)(l => assertEquals(drawn(label(text(l))), drawn(l)))

  property("a second save gives the same label"):
    forAll(genTyped)(t => assertEquals(label(text(label(t))), label(t)))

  // The DOT printer escapes only a quote. Thus a backslash that is not in a pair escapes the quote after it.
  property("each backslash of a saved label is in a pair, and no pair has a quote"):
    val pair = """\\[^"\n]""".r
    forAll(genTyped): t =>
      val rest = pair.replaceAllIn(label(t), "")
      assert(!rest.contains('\\') && !rest.contains('\n'), s"the label of ${pprint.apply(t)} is ${pprint.apply(label(t))}")

  // ---- the text of a one-line box ----

  test("a one-line box shows each line break as `\\n`, and each other escape as it is in the source"):
    assertEquals(TextUtils.oneLineEscapes("a\nb\r\nc\rd"), """a\nb\nc\nd""")
    for stored <- List("""a\nb\lc\r""", """\N \G""", """C:\\temp""", """a\\nb""", """say "a"""", "a\tb") do
      assertEquals(TextUtils.oneLineEscapes(stored), stored)

  test("a one-line box shows a backslash with nothing to escape as `\\\\`, and `\\\"` as a quote"):
    assertEquals(TextUtils.oneLineEscapes("""a\"""), """a\\""")
    assertEquals(TextUtils.oneLineEscapes("a\\\nb"), """a\\\nb""")
    assertEquals(TextUtils.oneLineEscapes("""a\"b"""), """a"b""")

  property("the text of a one-line box has no real line break"):
    forAll(genStored): v =>
      val shown = TextUtils.oneLineEscapes(v)
      assert(!shown.exists(c => c == '\n' || c == '\r'), pprint.apply(shown).toString)

  property("the text of a one-line box is its own stored form"):
    forAll(genStored): v =>
      val shown = TextUtils.oneLineEscapes(v)
      assertEquals(TextUtils.storeEscapes(shown, keepsControls = true), shown)

  // A box compares the stored form of its text with the text for the stored value. This law makes them equal.
  property("a one-line box shows the stored form of a typed text with no change"):
    forAll(genStored): t =>
      val stored = TextUtils.storeEscapes(t, keepsControls = true)
      assertEquals(TextUtils.oneLineEscapes(stored), stored)

  // The law is not true for a backslash with nothing to escape, or for `\"`: the test above shows the repair. The DOT
  // reader does not give such a value for a quoted string.
  property("the text of a one-line box means the same as the value that the DOT reader gives"):
    forAll(genLabelLines)(v => assertEquals(text(TextUtils.oneLineEscapes(v)), text(v)))
