package org.jpablo.graphexplorer.viewer.models

import munit.ScalaCheckSuite
import org.jpablo.graphexplorer.graphviz.layout.{NodeSize, RecordLabel}
import org.jpablo.graphexplorer.viewer.backends.mermaid.MermaidAttrKeys.MermaidStateTypeAttr
import org.jpablo.graphexplorer.viewer.backends.mermaid.MermaidStateKind
import org.jpablo.graphexplorer.viewer.formats.dot.{RecordTree, TextUtils}
import org.jpablo.graphexplorer.viewer.formats.dot.ast.{AttrEq, AttrValue}
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Label
import org.scalacheck.Gen
import org.scalacheck.Prop.forAll

/** The label that the canvas draws for a node ([[ViewerNode.drawnLabel]]), the scan for `\N`
  * ([[TextUtils.withNodeName]]), and the label of a record for its cells ([[ViewerNode.recordLabel]]).
  */
class DrawnLabelSpec extends ScalaCheckSuite:

  // The characters of the escapes come often, so that they meet.
  private val genText: Gen[String] =
    Gen.listOf(Gen.frequency(3 -> Gen.oneOf('\\', 'N', 'n', '\n'), 2 -> Gen.asciiPrintableChar)).map(_.mkString)

  private def label(text: String): Attributes = Attributes.of(Label -> text)

  private def drawn(id: String, own: Attributes = Attributes.empty, defaults: Attributes = Attributes.empty): String =
    ViewerNode.nodeNoDefaults(NodeId(id), own).drawnLabel(defaults).toString

  private def record(id: String, own: Attributes = Attributes.empty, defaults: Attributes = Attributes.empty): String =
    ViewerNode.nodeNoDefaults(NodeId(id), own).recordLabel(defaults)

  test("a node with no label draws its name"):
    assertEquals(drawn("A"), "A")

  test("a plain label gets the raw name, with the escapes and the special characters of the name"):
    assertEquals(drawn("""a\nb"""), """a\nb""")
    assertEquals(drawn("""$1 & <x>\"""), """$1 & <x>\""")

  test("a node with no label draws the default label"):
    assertEquals(drawn("A", defaults = label("Default")), "Default")
    assertEquals(drawn("A", defaults = label("""\N (type)""")), "A (type)")
    assertEquals(drawn("A", defaults = label("")), "")

  test("the own label wins over the default label, also when it is empty"):
    assertEquals(drawn("A", own = label("own"), defaults = label("Default")), "own")
    assertEquals(drawn("A", own = label(""), defaults = label("Default")), "")
    assertEquals(drawn("A", own = label("")), "")

  test("each `\\N` becomes the name"):
    assertEquals(drawn("A", own = label("""[\N]""")), "[A]")
    assertEquals(drawn("A", own = label("""\N, \N\N""")), "A, AA")

  test("`\\\\N` stays, and a `\\N` after an escaped backslash becomes the name"):
    assertEquals(drawn("A", own = label("""\\N""")), """\\N""")
    assertEquals(drawn("A", own = label("""\\\N""")), """\\A""")

  test("each other escape and a backslash at the end stay"):
    assertEquals(drawn("A", own = label("""a\nb\lc\G""")), """a\nb\lc\G""")
    assertEquals(drawn("A", own = label("""\N\""")), """A\""")

  test("an HTML-like label gets the name with character entities, and its other text stays"):
    assertEquals(drawn("a&b<c>", own = label("""<B>\N</B> &amp; x""")), "<B>a&amp;b&lt;c&gt;</B> &amp; x")
    assertEquals(drawn("a&b", defaults = label("""<B>\N</B>""")), "<B>a&amp;b</B>")

  test("a label with the HTML flag keeps the flag, and gets the name with character entities"):
    val own = Attributes(Map(Label.attrId -> AttrValue(AttrEq("""\N""", html = true))))
    assertEquals(
      ViewerNode.nodeNoDefaults(NodeId("a&b"), own).drawnLabel(Attributes.empty),
      AttrValue(AttrEq("a&amp;b", html = true))
    )

  // The Edit Label dialog shows the label of a record as record syntax. With no escapes, `<String>` is a port.
  test("a record with no label draws its name in record syntax"):
    for shape <- List("record", "Mrecord") do
      assertEquals(drawn("List<String>", own = Attributes.of("shape" -> shape)), """List\<String\>""", shape)
    assertEquals(drawn("List<String>", own = Attributes.of("shape" -> "box")), "List<String>")

  // The dialog shows each escape of a record label. With the name in place of `\N`, an edit removes the escape.
  test("a record keeps each `\\N` of its own label and of the default label"):
    for shape <- List("record", "Mrecord") do
      val record = Attributes.of("shape" -> shape)
      assertEquals(drawn("a|b", own = record ++ label("""{\N | c}""")), """{\N | c}""", shape)
      assertEquals(drawn("a|b", own = record, defaults = label("""\N | c""")), """\N | c""", shape)

  test("an HTML-like label of a record gets the name with character entities"):
    val own = Attributes.of("shape" -> "record") ++ label("""<B>\N</B> | c""")
    assertEquals(drawn("a&b", own), "<B>a&amp;b</B> | c")

  test("a Mermaid state with a kind draws no name, but it draws its own label"):
    for kind <- MermaidStateKind.values.flatMap(_.keyword) do
      val state = Attributes(Map(MermaidStateTypeAttr -> AttrValue(kind)))
      assertEquals(drawn("root_start", own = state), "", kind)
      assertEquals(drawn("root_start", own = state ++ label("own")), "own", kind)

  // ---- the label of a record, for the operations on its cells ----

  test("a record with no label has its name as the text of one cell"):
    assertEquals(record("A"), "A")
    assertEquals(record("x|<y>"), """x\|\<y\>""")
    assertEquals(
      RecordTree.parse(record("{a|<p> b}")),
      RecordTree.Group(None, Vector(RecordTree.Leaf(None, """\{a\|\<p\> b\}""")))
    )

  test("a record keeps its own label as it is, also when it is empty"):
    assertEquals(record("A", own = label("""<p> \N | b"""), defaults = label("Default")), """<p> \N | b""")
    assertEquals(record("A", own = label(""), defaults = label("Default")), "")

  test("a record with no own label has the default label"):
    assertEquals(record("A", defaults = label("""\N | b""")), """\N | b""")
    assertEquals(record("A", defaults = label("")), "")

  // Graphviz reads a missing label as `\N`. The cell boxes of the viewer use the name, so the two need one size.
  test("the name in one cell has the size of `\\N`"):
    def size(id: String, label: String) =
      val ctx = NodeSize.LabelCtx(Some(id), "", latin1 = false)
      val (_, _, root) = RecordLabel.layout(label, true, 14, "Times-Roman", 0.75, 0.5, false, None, ctx = ctx)
      (root.flds.size, root.sx, root.sy)
    for id <- List("A", "a long name of a node", "{x|<y>}", """a\nlonger line\lb""", "R&amp;D", """a\\b""") do
      assertEquals(size(id, record(id)), size(id, "\\N"), id)

  property("a text with no backslash does not change"):
    forAll(genText.map(_.filter(_ != '\\')), genText): (text, name) =>
      assertEquals(TextUtils.withNodeName(text, name), text)

  property("the stored form of a text does not change: only the escape `\\N` gives the name"):
    forAll(genText, genText): (text, name) =>
      assertEquals(TextUtils.withNodeName(TextUtils.escape(text), name), TextUtils.escape(text))
