package org.jpablo.graphexplorer.graphviz

import munit.ScalaCheckSuite
import org.scalacheck.{Gen, Prop}

/** The object escapes in the text of an HTML-like label.
  *
  * Graphviz parses the markup first. Then `size_html_txt` (htmltable.c:991) sends each text run through
  * `strdup_and_subst_obj` (labels.c): `\N` is the name of the node, `\G` is the name of the graph, and `\\` is `\`. The
  * text run is not markup at that time, thus a name such as `<init>` is literal text. The scan does not read the escapes
  * of the name again. Before, the port did not do this step: the canvas showed `\N`, and the node had the size of that
  * text.
  *
  * Each expected line comes from viz-js 3.14.0 (Graphviz 13.0.1). The corpus case `440-html-label-escapes` compares the
  * full output.
  */
class HtmlLabelEscapeSpec extends ScalaCheckSuite:

  private def render(src: String): Map[String, String] =
    val r = Graphviz.renderFormats(src, Seq("svg", "json0"))
    assertEquals(r.status, "success", r.errors.toString)
    r.output

  private def texts(svg: String): Vector[String] =
    svg.linesIterator.filter(_.startsWith("<text")).toVector

  private def text(x: String, y: String, s: String, style: String = "", anchor: String = "start"): String =
    s"""<text xml:space="preserve" text-anchor="$anchor" x="$x" y="$y" font-family="Times,serif"$style font-size="14.00">$s</text>"""

  private val bold   = """ font-weight="bold""""
  private val italic = """ font-style="italic""""

  /** Compares all the `<text>` lines, and looks for each `json` line (`"key": "value"`) in the json0 output. */
  private def check(src: String)(expectedTexts: String*)(json: (String, String)*)(using munit.Location): Unit =
    val out = render(src)
    assertEquals(texts(out("svg")), expectedTexts.toVector)
    val lines = out("json0").linesIterator.map(_.trim.stripSuffix(",")).toSet
    json.foreach { (k, v) =>
      assert(lines.contains(s""""$k": "$v""""), s"""no "$k": "$v" in\n${out("json0")}""")
    }

  test("\\N is the name of the node, and the node has the size of the name"):
    check("""digraph G { controller [label=<<B>\N</B>>] }""")(
      text("22.25", "-14.8", "controller", bold)
    )("bb" -> "0,0,103.58,36", "width" -> "1.4386")

  test("the json output keeps the raw label"):
    check("""digraph G { controller [label=<<B>\N</B>>] }""")(
      text("22.25", "-14.8", "controller", bold)
    )("label" -> """<B>\\N<\/B>""")

  test("a name with the characters < > & is literal text"):
    check("""digraph G { "<init> & run" [label=<\N>] }""")(
      text("24.51", "-13.8", "&lt;init&gt; &amp; run")
    )("width" -> "1.6672")

  test("the escapes of the name are not read"):
    check("""digraph G { "first\nsecond" [label=<\N>] }""")(
      text("24.76", "-13.8", """first\nsecond""")
    )("width" -> "1.6922")

  test("the scan reads the escapes from left to right: \\\\N is the text \\N"):
    check("""digraph G { controller [label=<\\N \\\N \n \x>] }""")(
      text("30.89", "-13.8", """\N \controller \n \x""")
    )("width" -> "2.3106")

  test("an entity can make the escape"):
    check("""digraph G { controller [label=<&#92;N>] }""")(
      text("21.36", "-13.8", "controller")
    )("width" -> "1.3493")

  test("\\N in a table: each cell shows the name, and an arrow ends at the port of the wide cell"):
    check(
      """digraph G { controller [shape=plain, label=<<TABLE><TR><TD>\N</TD><TD PORT="q"><I>\N</I></TD></TR></TABLE>>]; b -> controller:q }"""
    )(
      text("6", "-10.2", "controller"),
      text("68.42", "-11.2", "controller", italic),
      text("96.21", "-78.6", "b", anchor = "middle")
    )(
      "width" -> "1.8113",
      "pos"   -> "e,96.417,26.8 96.307,64.46 96.346,56.763 96.385,47.346 96.405,38.016"
    )

  test("\\N in a nested table"):
    check(
      """digraph G { controller [shape=plain, label=<<TABLE><TR><TD><TABLE><TR><TD>\N</TD></TR></TABLE></TD></TR></TABLE>>] }"""
    )(text("12", "-16.2", "controller"))("width" -> "1.0892")

  test("\\N in a record with an HTML-like label"):
    check("""digraph G { controller [shape=record, label=<<B>\N</B>|x>] }""")(
      text("8", "-15.3", "controller", bold),
      text("83.08", "-14.3", "x")
    )("width" -> "1.3623", "rects" -> "0,0.5,75.083,36.5 75.083,0.5,98.083,36.5")

  test("\\N in an HTML-like xlabel"):
    check("""digraph G { controller [label="q", xlabel=<<B>\N</B>>] }""")(
      text("86.08", "-13.8", "q", anchor = "middle"),
      text("0", "-41.2", "controller", bold)
    )("bb" -> "0,0,113.08,52.8", "xlp" -> "29.542,44.4")

  test("\\G is the name of the root graph, or of the cluster for a cluster label. \\N stays in these labels"):
    check("""digraph Overview { label=<\G \N>; subgraph cluster_services { label=<\G>; a [label=<\G>] } }""")(
      text("28.65", "-8.2", """Overview \N"""),
      text("20.3", "-93", "cluster_services"),
      text("37.4", "-54.6", "Overview")
    )("bb" -> "0,0,130,117.6", "bb" -> "8,32.8,122,109.6", "width" -> "1.3642")

  test("\\G and \\\\ in the labels of an arrow. \\N stays"):
    check("""digraph Overview { a -> b [label=<\G \N \\>, headlabel=<\G>, xlabel=<\G x>] }""")(
      text("65.7", "-102.6", "a", anchor = "middle"),
      text("65.7", "-13.8", "b", anchor = "middle"),
      text("65.7", "-58.2", """Overview \N \"""),
      text("0", "-67.01", "Overview x"),
      text("10.5", "-40.61", "Overview")
    )("bb" -> "0,0,145.79,124.8", "lp" -> "105.75,62.4", "head_lp" -> "38.1,44.81", "xlp" -> "32.85,71.211")

  test("a run that becomes empty draws no text"):
    check("""digraph G { "" [label=<left<B>\N</B>right>] }""")(
      text("19.6", "-14.8", "left"),
      text("38.25", "-14.8", "right")
    )("width" -> "1.1706")

  /** The law of the substitution: `\N` draws the same picture as the name, written as literal text. */
  property("a label with \\N gives the same svg as a label with the literal name"):
    val name = Gen.nonEmptyListOf(Gen.oneOf("abNG<>&\\|{} é".toSeq)).map(_.mkString).suchThat(_.trim.nonEmpty)
    val template = Gen.oneOf(
      "%s",
      "<B>%s</B> x",
      "<TABLE><TR><TD>%s</TD><TD PORT=\"p\"><I>%s</I></TD></TR></TABLE>"
    )
    Prop.forAll(name, template): (n, t) =>
      // In a quoted DOT string only `\"` is an escape, and an odd count of `\` at the end hides the end quote.
      val id      = n.reverse.dropWhile(_ == '\\').reverse + "."
      val literal = id.replace("\\", "\\\\").replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
      def svg(text: String) =
        render(s"""digraph G { "$id" [label=<${t.replace("%s", text)}>]; b -> "$id":p }""")("svg")
      assertEquals(svg("\\N"), svg(literal))

end HtmlLabelEscapeSpec
