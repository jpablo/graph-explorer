package org.jpablo.graphexplorer.viewer.formats.dot

import munit.ScalaCheckSuite
import org.jpablo.graphexplorer.graphviz.layout.NodeSize
import org.jpablo.graphexplorer.viewer.backends.DiagramFormat
import org.jpablo.graphexplorer.viewer.formats.dot.ast.{AttrEq, AttrValue}
import org.scalacheck.Gen
import org.scalacheck.Prop.forAll

/** RecordTreeSpec has the rules of the record syntax, and TextUtilsSpec has the rules of the text of a Mermaid label. */
class LabelSyntaxSpec extends ScalaCheckSuite:

  private def string(text: String): LabelText = LabelText(text, html = false)
  private def html(text: String): LabelText   = LabelText(text, html = true)

  private def text(label: String): String = LabelSyntax.Plain.toText(HtmlLabels.labelValue(label, html = false)).text
  private def label(text: String): String = LabelSyntax.Plain.toLabel(string(text)).toString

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

  /** Stored labels with each form: a known form, or a bare text, whose form is the form of its content. */
  private val genStoredLabel: Gen[AttrValue] =
    for
      parts  <- Gen.listOf(Gen.frequency(2 -> genPair, 3 -> genChar, 2 -> Gen.oneOf("<b>", "</b>", "<a>", "<br/>", "<", ">")))
      text    = parts.mkString
      stored <- Gen.oneOf(AttrValue(text), AttrValue(AttrEq(text, html = false)), AttrValue(AttrEq(text, html = true)))
    yield stored

  private val syntaxes = List(LabelSyntax.Plain, LabelSyntax.Record, LabelSyntax.Mermaid)

  test("HTML-like markup is the same in the label and in the dialog, for each Graphviz syntax"):
    val markup = "<table>\n  <tr><td>a\\nb \\\"c\\\" C:\\\\logs \\N</td></tr>\n</table>"
    for syntax <- List(LabelSyntax.Plain, LabelSyntax.Record) do
      assertEquals(syntax.toText(AttrValue(markup)), html(markup), s"$syntax")
      assertEquals(syntax.toLabel(html(markup)), AttrValue(AttrEq(markup, html = true)), s"$syntax")

  // ---- the form of the label: a string or an HTML-like label ----

  test("the text of a stored label has the form of the label, and the content does not count"):
    for syntax <- syntaxes do
      assertEquals(syntax.toText(AttrValue(AttrEq("Map<b> k", html = false))), string("Map<b> k"), s"$syntax")
      assertEquals(syntax.toText(AttrValue(AttrEq("hello", html = true))), html("hello"), s"$syntax")
      assertEquals(syntax.toLabel(string("Map<b> k")), AttrValue(AttrEq("Map<b> k", html = false)), s"$syntax")
      assertEquals(syntax.toLabel(html("hello")), AttrValue(AttrEq("hello", html = true)), s"$syntax")

  /** The form of the typed text for each start of the edit, for the syntaxes `in`. */
  private def typedForm(what: String, in: List[LabelSyntax])(cases: (LabelText, LabelText)*): Unit =
    for syntax <- in do
      test(s"$syntax: $what"):
        for (base, want) <- cases do assertEquals(syntax.typed(want.text, base), want, s"the start is $base")

  typedForm("an empty text and a blank text are a string", syntaxes)(
    html("hello")    -> string(""),
    html("hello")    -> string(" \n"),
    html("<b>x</b>") -> string(""),
    string("x")      -> string("")
  )

  // The content of these labels does not agree with their form, so it is no guide for them.
  typedForm("a string with a tag stays a string", List(LabelSyntax.Plain))(
    string("Map<b> k") -> string("Map<b> kX"),
    string("Map<b> k") -> string("Map<> k"),
    string("Map<b> k") -> string("Map<b> k"),
    string("Map<b> k") -> string("<b>x</b>")
  )

  typedForm("an HTML-like label with no tag keeps the HTML form", List(LabelSyntax.Plain, LabelSyntax.Record))(
    html("hello") -> html("hello X"),
    html("hello") -> html("hi")
  )

  typedForm("typed markup in a plain label makes an HTML-like label", syntaxes)(
    string("x")     -> html("x <b>y</b>"),
    LabelText.empty -> html("<table><tr><td>a</td></tr></table>")
  )

  typedForm("markup with a tag stays markup, and markup with no tag becomes a string", syntaxes)(
    html("<b>x</b>") -> html("<b>x</b> X"),
    html("<b>x</b>") -> string("x")
  )

  // The label editor then shows the error of the markup.
  typedForm("markup with an error is markup", List(LabelSyntax.Plain, LabelSyntax.Mermaid))(string("x") -> html("x <b>y"))

  typedForm("a port with the name of a tag is not markup", List(LabelSyntax.Record))(
    string("<a> x")         -> string("<a> x | <b> y"),
    string("<a> x | <b> y") -> string("<a> x | <b> y X"),
    LabelText.empty         -> string("<a> x | <b> y")
  )

  typedForm("typed markup in a record that has the port <b> makes an HTML-like label", List(LabelSyntax.Record))(
    string("<a> x | <b> y") -> html("x <b>y</b>")
  )

  // `<b>y</b>` is also correct markup, but Graphviz reads the port `b` and the text `y</b>` in this record.
  typedForm("a string that is also correct markup stays a string", List(LabelSyntax.Record))(
    string("x | <b>y</b>") -> string("x | <b>y</b> X")
  )

  typedForm("the content of an HTML-like label of a record gives the form", List(LabelSyntax.Record))(
    html("<b>x</b> | y") -> html("<b>x</b> | y X"),
    html("<b>x</b> | y") -> string("<a> x | y")
  )

  typedForm("the content always gives the form", List(LabelSyntax.Mermaid))(
    string("Map<b> k") -> html("Map<b> kX"),
    html("hello")      -> string("hello X")
  )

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

  property("an open and a save keep the form of each stored label"):
    forAll(genStoredLabel, Gen.oneOf(syntaxes)): (stored, syntax) =>
      assertEquals(HtmlLabels.isHtml(syntax.toLabel(syntax.toText(stored))), HtmlLabels.isHtml(stored))

  // A person can type, and then type the text of the start again.
  property("the text of the start of an edit has the form of the start"):
    forAll(genStoredLabel, Gen.oneOf(LabelSyntax.Plain, LabelSyntax.Record)): (stored, syntax) =>
      val start = syntax.toText(stored)
      if !start.text.isBlank then assertEquals(syntax.typed(start.text, start), start)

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

  // ---- Mermaid: the reader and the printer convert each label, also one with markup. Thus the dialog converts it. ----

  // `\n` ends a line only in a string. An HTML-like label has `<br/>` for it, as in Graphviz.
  for (stored, shown) <- List(
      AttrValue("""C:\\new\nx""")                              -> string("C:\\new\nx"),
      AttrValue(AttrEq("""<b>C:\\logs</b>""", html = true))    -> html("""<b>C:\logs</b>"""),
      AttrValue(AttrEq("""<b>C:\\n</b><br/>b""", html = true)) -> html("<b>C:\\n</b>\nb")
    )
  do
    test(s"Mermaid: `$stored` shows each backslash one time, and each line break"):
      assertEquals(LabelSyntax.Mermaid.toText(stored), shown)
      assertEquals(LabelSyntax.Mermaid.toLabel(shown), stored)

  // The Mermaid reader gives a string for this text (MermaidMarkupLabelSpec).
  test("Mermaid: a typed `<br/>` with no other tag is a line break of a string"):
    val typed = LabelSyntax.Mermaid.typed("a<br/>b", string("a"))
    assertEquals(typed, string("a<br/>b"))
    assertEquals(LabelSyntax.Mermaid.toLabel(typed), AttrValue("""a\nb"""))

  test("the title of a Mermaid diagram is always a string"):
    val syntax = LabelSyntax.title(DiagramFormat.Mermaid)
    for text <- List("""C:\logs<br/>x""", "<b>a</b>\nb", "Map<b> k", "hello") do
      val stored = TextUtils.escape(text)
      for isHtml <- List(true, false) do
        assertEquals(syntax.toText(AttrValue(AttrEq(stored, isHtml))), string(text))
        assertEquals(syntax.toLabel(LabelText(text, isHtml)), HtmlLabels.labelValue(stored, html = false))
      for start <- List(LabelText.empty, html("hello"), html("<b>x</b>")) do assertEquals(syntax.typed(text, start), string(text))

  test("the title of a Graphviz diagram has the syntax of a plain label"):
    assertEquals(LabelSyntax.title(DiagramFormat.DOT), LabelSyntax.Plain)
