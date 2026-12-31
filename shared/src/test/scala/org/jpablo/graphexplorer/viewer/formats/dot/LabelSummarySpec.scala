package org.jpablo.graphexplorer.viewer.formats.dot

import munit.ScalaCheckSuite
import org.jpablo.graphexplorer.graphviz.html.HtmlLabel
import org.jpablo.graphexplorer.graphviz.layout.{NodeSize, RecordLabel}
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.scalacheck.Gen
import org.scalacheck.Prop.forAll

import scala.language.implicitConversions

class LabelSummarySpec extends ScalaCheckSuite:

  /** A text in these tests is a label with no known form: its content gives the form. */
  private given Conversion[String, AttrValue] = AttrValue(_)

  /** The lines of text that the engine draws for `label`. */
  private def drawnRuns(label: HtmlLabel): Vector[String] = label match
    case HtmlLabel.Text(t)     => t.spans.toVector.map(_.items.map(_.str).mkString)
    case HtmlLabel.Table(t)    => t.rows.toVector.flatten.flatMap(cell => drawnRuns(cell.content))
    case HtmlLabel.Image(_, _) => Vector.empty

  // The shape from the task-board example: a title cell beside a number column.
  private val taskTable =
    """<table border="1" cellborder="0" cellspacing="0">
      |  <tr><td><b>Task 1</b></td><td>1</td></tr>
      |  <tr><td>Choose Menu</td><td>2</td></tr>
      |  <tr><td bgcolor="yellow"><font color="green">done</font></td><td>3</td></tr>
      |</table>""".stripMargin

  test("a table summarizes to its first meaningful cell, not the whole grid"):
    assertEquals(LabelSummary.short(taskTable), "Task 1")

  test("a weak first cell pulls in the next one"):
    // a numbering column first: "1" alone identifies nothing
    val numbered = """<table><tr><td>1</td><td>Buy ingredients</td></tr></table>"""
    assertEquals(LabelSummary.short(numbered), "1 Buy ingredients")

  test("a symbol-only first cell pulls in the next one"):
    val icon = """<table><tr><td>✓</td><td>Cook</td></tr></table>"""
    assertEquals(LabelSummary.short(icon), "✓ Cook")

  test("an empty first cell is skipped entirely"):
    val leading = """<table><tr><td></td><td>Send invitation</td></tr></table>"""
    assertEquals(LabelSummary.short(leading), "Send invitation")

  test("pulling in extra parts stops after a few"):
    val allWeak = """<table><tr><td>1</td><td>2</td><td>3</td><td>4</td></tr></table>"""
    assertEquals(LabelSummary.short(allWeak), "1 2 3")

  test("markup never reaches the summary"):
    val summary = LabelSummary.short(taskTable)
    assert(!summary.contains("<"), s"markup leaked: $summary")
    assert(!summary.contains("cellborder"), s"attributes leaked: $summary")

  test("html text labels lose their tags"):
    assertEquals(LabelSummary.short("<b>bold</b> and <i>italic</i>"), "bold and italic")

  test("nested tables flatten in reading order"):
    val nested = """<table><tr><td><table><tr><td>Inner</td></tr></table></td><td>Outer</td></tr></table>"""
    // the summary stops at the first strong cell — the nested one comes first
    assertEquals(LabelSummary.short(nested), "Inner")
    assertEquals(LabelSummary.full(nested), "Inner Outer")

  test("record labels summarize to their first field"):
    assertEquals(LabelSummary.short("{<f0> alpha | <f1> beta}", isRecord = true), "alpha")

  test("a record with a port that has the name of a tag keeps its fields"):
    val record = HtmlLabels.labelValue("<a> alpha | <b> beta", html = false)
    assertEquals(LabelSummary.short(record, isRecord = true), "alpha")
    assertEquals(LabelSummary.full(record, isRecord = true), "alpha beta")
    assertEquals(LabelSummary.lines(record, isRecord = true), Vector("alpha", "beta"))

  test("the form of the label decides, not the text"):
    val string = HtmlLabels.labelValue("Map<b> k", html = false)
    assertEquals(LabelSummary.short(string), "Map<b> k")
    assertEquals(LabelSummary.full(string), "Map<b> k")
    assertEquals(LabelSummary.lines(string), Vector("Map<b> k"))
    // `label=<a &amp; b>` has no tag, but its entity is one character.
    val markup = HtmlLabels.labelValue("a &amp; b", html = true)
    assertEquals(LabelSummary.short(markup), "a & b")
    assertEquals(LabelSummary.full(markup), "a & b")
    assertEquals(LabelSummary.lines(markup), Vector("a & b"))

  // Found on 2026-12-30: the lists showed `C:\\logs`, and the canvas showed `C:\logs`.
  test("a backslash of an HTML-like label shows one time, as Graphviz draws it"):
    for (label, shown) <- List(
        """<b>C:\\logs</b>"""                                  -> """C:\logs""",
        """<table><tr><td>C:\\logs</td></tr></table>"""        -> """C:\logs""",
        """<table><tr><td><b>C:\\logs</b></td></tr></table>""" -> """C:\logs""",
        // Graphviz refuses this tag, and the list shows the markup.
        """<span>C:\\logs</span>"""                            -> """<span>C:\logs</span>"""
      )
    do
      assertEquals(LabelSummary.short(label), shown)
      assertEquals(LabelSummary.full(label), shown)
      assertEquals(LabelSummary.lines(label), Vector(shown))

  // In an HTML-like label, only `<br/>` ends a line. Graphviz draws the two characters `\n`.
  test("`\\n` in an HTML-like label is text"):
    assertEquals(LabelSummary.short("""<b>a</b>\nb"""), """a\nb""")
    assertEquals(LabelSummary.lines("""<b>a</b>\nb"""), Vector("""a\nb"""))

  // `\N` and `\G` need the names of the element and of the graph, and a list does not have them here.
  property("the text of an HTML-like label is the text that the engine draws"):
    val piece = Gen.frequency(
      4 -> Gen.const("\\"),
      4 -> Gen.oneOf("n", "l", "r", "x", " ", "a"),
      2 -> Gen.oneOf("<br/>", "<i>y</i>", "&amp;", "&#92;", "&lt;")
    )
    forAll(Gen.listOf(piece).map(_.mkString), Gen.oneOf(true, false)): (text, inTable) =>
      val markup = if inTable then s"<table><tr><td>$text</td></tr></table>" else s"<b>x$text</b>"
      val drawn  = NodeSize.htmlLabel(markup, NodeSize.LabelCtx.Plain).getOrElse(fail(s"the engine refuses $markup"))
      val runs   = drawnRuns(drawn).map(_.replaceAll("\\s+", " ").trim).filter(_.nonEmpty)
      val shown = LabelSummary.lines(HtmlLabels.labelValue(markup, html = true), maxLen = Int.MaxValue, maxLines = Int.MaxValue)
      assertEquals(shown.mkString(" "), runs.mkString(" "), s"markup: $markup")

  // Found on 2026-12-30: the lists showed `one\ltwo\l` and `C:\\logs` (in a record). The canvas showed `one two` and
  // `C:\logs`. The 3D view showed `C:` and `ogs` for the label `C:\\logs`.
  test("the escapes of a plain label show as Graphviz draws them"):
    for (label, shown) <- List(
        """one\ltwo\l"""      -> Vector("one", "two"),
        """one\rtwo\r"""      -> Vector("one", "two"),
        """one\ntwo"""        -> Vector("one", "two"),
        "one\ntwo"            -> Vector("one", "two"),
        """C:\\logs"""        -> Vector("""C:\logs"""),
        """C:\\new\\report""" -> Vector("""C:\new\report"""),
        """a\{b\}"""          -> Vector("a{b}"),
        """say \"hi\""""      -> Vector("""say "hi""""),
        """a\"""              -> Vector("a"),
        "a &amp; b"           -> Vector("a & b")
      )
    do
      val string = HtmlLabels.labelValue(label, html = false)
      assertEquals(LabelSummary.lines(string), shown, s"label: $label")
      assertEquals(LabelSummary.short(string), shown.mkString(" "), s"label: $label")
      assertEquals(LabelSummary.full(string), shown.mkString(" "), s"label: $label")

  test("the escapes of a record field show as Graphviz draws them"):
    for (label, shown) <- List(
        """C:\\logs|x\l"""            -> Vector("""C:\logs""", "x"),
        """{one\ltwo\l|<p> a\rb}"""   -> Vector("one two", "a b"),
        """a\\ | b"""                 -> Vector("""a\""", "b"),
        """a\\\|b | c\ \ d"""        -> Vector("""a\|b""", "c d"),
        "a &amp; b | &lt;c&gt;"       -> Vector("a & b", "<c>")
      )
    do
      val record = HtmlLabels.labelValue(label, html = false)
      assertEquals(LabelSummary.lines(record, isRecord = true), shown, s"label: $label")
      assertEquals(LabelSummary.full(record, isRecord = true), shown.mkString(" "), s"label: $label")

  // A list does not have the names of the element and of the graph here. Thus it shows the escape and not a wrong text.
  test("an escape for a name stays as it is in the source"):
    for name <- List("N", "G", "E", "T", "H", "L") do
      val label = HtmlLabels.labelValue(s"\\$name x", html = false)
      for isRecord <- List(false, true) do assertEquals(LabelSummary.short(label, isRecord), s"\\$name x")

  /** A text of a string label: escapes, blanks, entities and record specials, with no escape for a name. */
  private def stringLabel: Gen[String] =
    val piece = Gen.frequency(
      4 -> Gen.const("\\"),
      4 -> Gen.oneOf("n", "l", "r", "x", " ", "a", "\n", "\""),
      1 -> Gen.oneOf("&amp;", "&#92;", "&lt;"),
      2 -> Gen.oneOf("|", "{", "}", "<p>")
    )
    Gen.listOf(piece).map(_.mkString)

  private def oneLine(text: String): String = text.replaceAll("\\s+", " ").trim

  property("the lines of a plain label are the lines that the engine draws"):
    forAll(stringLabel): text =>
      val drawn = NodeSize.labelLinesJust(text, NodeSize.LabelCtx.Plain).map(_._1).map(oneLine).filter(_.nonEmpty)
      val shown = LabelSummary.lines(HtmlLabels.labelValue(text, html = false), maxLen = Int.MaxValue, maxLines = Int.MaxValue)
      assertEquals(shown.toList, drawn, s"label: $text")

  property("the lines of a record label are the fields that the engine draws"):
    def fields(f: RecordLabel.Field): Vector[String] =
      if f.isLeaf then f.text.toVector else f.flds.flatMap(fields)
    forAll(stringLabel): text =>
      val drawn = fields(RecordLabel.parse(text, topLR = true))
        .map(t => oneLine(NodeSize.labelLinesJust(t, NodeSize.LabelCtx.Plain).map(_._1).mkString(" ")))
        .filter(_.nonEmpty)
      val shown =
        LabelSummary.lines(HtmlLabels.labelValue(text, html = false), isRecord = true, maxLen = Int.MaxValue, maxLines = Int.MaxValue)
      assertEquals(shown, drawn, s"label: $text")

  test("record escapes are unescaped, not shown raw"):
    assertEquals(LabelSummary.short("{<f0> a \\| b | <f1> c}", isRecord = true), "a | b")

  test("plain labels unescape and collapse to one line"):
    assertEquals(LabelSummary.short("two\\nlines"), "two lines")

  test("long summaries truncate with an ellipsis"):
    val long = "<table><tr><td>" + "x" * 100 + "</td></tr></table>"
    val s    = LabelSummary.short(long, maxLen = 12)
    assertEquals(s.length, 12)
    assert(s.endsWith("…"))

  test("full text keeps every cell — this is what search matches"):
    val f = LabelSummary.full(taskTable)
    assert(f.contains("Choose Menu"), f)
    assert(f.contains("done"), f)
    assert(!f.contains("cellborder"), s"attribute names must not be searchable: $f")

  test("markup the engine cannot render falls back to the raw value"):
    // <span> is outside the html-label subset, so the parser rejects the whole
    // label — the engine will not render it either, and inventing text for it
    // would hide that.
    val unsupported = "<span>nope</span>"
    assertEquals(LabelSummary.short(unsupported, maxLen = 100), unsupported)

  test("a truncated-but-parseable table still summarizes (the parser is lenient)"):
    assertEquals(LabelSummary.short("<table><tr><td>unclosed", maxLen = 100), "unclosed")

  test("an empty label summarizes to nothing (callers fall back to the id)"):
    assertEquals(LabelSummary.short(""), "")

  // ---- lines (the 3D pill's stacked view) --------------------------------

  test("lines keeps an HTML text label's BR structure"):
    // label VALUES carry the markup without DOT's outer <...> delimiters
    val dep = "org.scala-js<BR/>scalajs-library_2.13<BR/>1.7.1"
    assertEquals(LabelSummary.lines(dep), Vector("org.scala-js", "scalajs-library_2.13", "1.7.1"))

  test("lines splits a plain label on \\n and justified breaks"):
    assertEquals(LabelSummary.lines("""first\nsecond\lthird"""), Vector("first", "second", "third"))

  test("lines of a record label are its fields"):
    assertEquals(LabelSummary.lines("RecordName|{x|y}", isRecord = true), Vector("RecordName", "x", "y"))

  test("lines caps the count with an ellipsis line"):
    val many = (1 to 12).map(i => s"line$i").mkString("""\n""")
    val ls   = LabelSummary.lines(many, maxLines = 4)
    assertEquals(ls, Vector("line1", "line2", "line3", "…"))

  test("a single-line label is a single line"):
    assertEquals(LabelSummary.lines("plain"), Vector("plain"))
