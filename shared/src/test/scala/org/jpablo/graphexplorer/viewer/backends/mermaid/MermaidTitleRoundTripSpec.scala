package org.jpablo.graphexplorer.viewer.backends.mermaid

import munit.ScalaCheckSuite
import org.jpablo.graphexplorer.viewer.backends.{DiagramFormat, RoundTripLoss, UnmodeledContent}
import org.jpablo.graphexplorer.viewer.formats.dot.{HtmlLabels, LabelSyntax, LabelText, TextUtils}
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Label
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.NodeId
import org.scalacheck.Gen
import org.scalacheck.Prop.forAllNoShrink

/** The flowchart title through the headless path: `MermaidFlowchartParser`,
  * then the printer. The `gx` CLI uses this path on the JVM.
  *
  * The printer writes the title as the YAML front matter `title:`. In plain
  * YAML, `: ` makes a second mapping, and ` #` starts a comment. Thus such a
  * title must stay in quotes, and the parser must read the quotes back.
  * `FlowchartTitleSpec` in the viewer shows what Mermaid itself draws.
  *
  * In the graph, the title has the DOT form, as each other label of a Mermaid
  * diagram: `\\` is one backslash, and `\n` is a line break. Found on
  * 2026-12-30: the title was raw text in the graph. The Edit Title dialog
  * writes the DOT form, so each edit of `C:\logs` doubled the backslash.
  */
class MermaidTitleRoundTripSpec extends ScalaCheckSuite:

  private def parse(text: String) =
    toViewerGraph(MermaidFlowchartParser.parse(text).fold(e => fail(s"could not parse:\n$text\n$e"), identity))

  private def titleOf(text: String): Option[String] =
    parse(text).elements.graphAttributes.values.get(Label.attrId).map(_.toString)

  private def print(text: String): String = viewerGraphToMermaidText(parse(text))

  private def withTitle(graph: ViewerGraph, stored: AttrValue): ViewerGraph =
    val attrs = graph.elements.graphAttributes
    graph.copy(elements = graph.elements.copy(graphAttributes = attrs.copy(values = attrs.values.updated(Label.attrId, stored))))

  private def storedTitle(graph: ViewerGraph): AttrValue =
    graph.elements.graphAttributes.get(Label.attrId).getOrElse(fail("the graph has no title"))

  /** A flowchart and a state diagram with the title `title`. */
  private def graphsWith(title: String): List[ViewerGraph] =
    val states = MermaidStateGraph.fromLayout(
      nodes = Seq(MermaidStateGraph.LayoutNode("A", "A"), MermaidStateGraph.LayoutNode("B", "B")),
      edges = Seq(MermaidStateGraph.LayoutEdge("edge0", "A", "B")),
      title = Some(title)
    )
    List(parse(source(s"title: ${MermaidSourceScan.titleToYaml(title)}")), stateDiagramToViewerGraph(states))

  /** A title with many backslashes, quotes, line breaks and tags. It has no space at its ends, because the reader of a
    * state diagram removes it.
    * The properties do not shrink a title, because ScalaCheck shrinks it to an empty one, and that is no title.
    */
  private val genTitle: Gen[String] =
    Gen
      .nonEmptyListOf(Gen.frequency(
        3 -> Gen.const("\\"),
        5 -> Gen.oneOf("l", "r", "n", "N", "a", " ", "\"", "'", ":", "#", "\n"),
        1 -> Gen.oneOf("<br/>", "<b>", "</b>")
      ))
      .map(_.mkString.trim)
      .suchThat(_.nonEmpty)

  private def source(titleLine: String) = s"---\n$titleLine\n---\nflowchart TD\n  A --> B\n"

  private val titles = List("My chart", "Deps: v2", "Bug #1", "say \"hi\"", "it's", "a \\ b")

  /** The lines of a YAML `title:` entry, and the title that YAML gives. `MermaidTitleSpec` in the viewer shows that
    * real Mermaid draws the same titles.
    */
  private val multiLineTitles: List[(String, String)] = List(
    "title: |\n  first\n  second"          -> "first\nsecond\n",
    "title: |-\n  first\n  second"         -> "first\nsecond",
    "title: |+\n  first\n  second"         -> "first\nsecond\n",
    "title: |2-\n  first\n    second"      -> "first\n  second",
    "title: | # note\n  first\n  second"   -> "first\nsecond\n",
    "title: |\n  first\n\n  ---\n  second" -> "first\n\n---\nsecond\n",
    "title: |-\n  first\n  title: second"  -> "first\ntitle: second",
    "title: >\n  first\n  second"          -> "first second\n",
    "title: >-\n  first\n\n  second"       -> "first\nsecond",
    "title: first\n  second"               -> "first second",
    "title:\n  first\n\n  second"          -> "first\nsecond",
    "title: \"first\n  second\""           -> "first second",
    "title: \"first\\\n  second\""         -> "firstsecond",
    "title: 'it''s\n  second'"             -> "it's second"
  )

  test("a printed title is written in a form that the YAML front matter keeps"):
    assert(!print(source("title: \"Deps: v2\"")).contains("title: Deps: v2"), print(source("title: \"Deps: v2\"")))
    assert(!print(source("title: \"Bug #1\"")).contains("title: Bug #1"), print(source("title: \"Bug #1\"")))
    assert(print(source("title: My chart")).contains("title: My chart\n"), print(source("title: My chart")))

  test("the parser reads the printed title back"):
    for title <- titles do
      val stored  = TextUtils.escape(title)
      val printed = viewerGraphToMermaidText(withTitle(parse(source("title: My chart")), AttrValue(stored)))
      assertEquals(titleOf(printed), Some(stored), s"printed:\n$printed")

  test("a second print does not change the title"):
    for title <- titles do
      val once  = print(source(s"title: \"${title.replace("\\", "\\\\").replace("\"", "\\\"")}\""))
      val twice = print(once)
      assertEquals(twice, once, s"the title changed on the second print")
      assertEquals(titleOf(once), Some(TextUtils.escape(title)), s"printed:\n$once")

  test("the state-diagram printer writes the title in the same form"):
    for title <- titles do
      val diagram = MermaidStateGraph.fromLayout(
        nodes = Seq(MermaidStateGraph.LayoutNode("A", "A"), MermaidStateGraph.LayoutNode("B", "B")),
        edges = Seq(MermaidStateGraph.LayoutEdge("edge0", "A", "B")),
        title = Some(title)
      )
      val printed = viewerGraphToMermaidText(stateDiagramToViewerGraph(diagram))
      assert(printed.startsWith(s"---\ntitle: ${MermaidSourceScan.titleToYaml(title)}\n---\n"), printed)
      assertEquals(MermaidSourceScan.frontmatterTitle(printed), Some(title), s"printed:\n$printed")

  test("an accTitle is not the title, and not a node"):
    val text  = "flowchart TD\n  accTitle: Service map\n  A --> B\n"
    val graph = parse(text)
    assertEquals(graph.nodeIds, Set(NodeId("A"), NodeId("B")))
    assertEquals(titleOf(text), None)
    assert(!print(text).contains("title:"), print(text))

  // ---- the title in the graph has the DOT form ----

  test("a backslash of the title is `\\\\` in the graph, as in the label of a node"):
    val graph = parse("---\ntitle: \"C:\\\\logs\"\n---\nflowchart TD\n  A[\"C:\\logs\"]\n")
    assertEquals(graph.nodes(NodeId("A")).attributes.get(Label.attrId).map(_.toString), Some("""C:\\logs"""))
    assertEquals(graph.elements.graphAttributes.get(Label.attrId).map(_.toString), Some("""C:\\logs"""))

  property("the reader and the printer keep each title"):
    forAllNoShrink(genTitle): title =>
      for graph <- graphsWith(title) do
        val printed = viewerGraphToMermaidText(graph)
        assertEquals(MermaidSourceScan.frontmatterTitle(printed), Some(title), s"printed:\n$printed")

  property("a label dialog shows the title as it is, and an edit changes only what the person typed"):
    forAllNoShrink(genTitle, genTitle): (title, typed) =>
      for graph <- graphsWith(title) do
        val syntax = LabelSyntax.title(DiagramFormat.Mermaid)
        val shown  = syntax.toText(storedTitle(graph))
        assertEquals(shown, LabelText(title, html = false))
        val stored  = syntax.toLabel(syntax.typed(shown.text + typed, shown))
        assert(!HtmlLabels.isHtml(stored), s"the title is an HTML-like label: $stored")
        val printed = viewerGraphToMermaidText(withTitle(graph, stored))
        assertEquals(MermaidSourceScan.frontmatterTitle(printed), Some(title + typed), s"printed:\n$printed")

  // Mermaid draws the title with no markup, so `<br/>` is text there. In the label of a node it is a line break.
  test("a `<br/>` in the title stays text"):
    for graph <- graphsWith("a<br/>b") do
      val printed = viewerGraphToMermaidText(graph)
      assertEquals(MermaidSourceScan.frontmatterTitle(printed), Some("a<br/>b"), s"printed:\n$printed")

  // The content check reads this text as markup, but Mermaid has no HTML-like title.
  test("a title with a tag is a string, also in a DOT source"):
    for graph <- graphsWith("C:\\logs<br/>x") do
      assert(!HtmlLabels.isHtml(storedTitle(graph)), "the title is an HTML-like label")
      val dot = ViewerGraph.viewerGraphToText(graph, omitInternal = true)
      assert(dot.contains("""label="C:\\logs<br/>x""""), dot)

  test("a Mermaid title in a DOT source keeps its backslash"):
    val dot = ViewerGraph.viewerGraphToText(parse(source("title: \"C:\\\\logs\"")), omitInternal = true)
    assert(dot.contains("""label="C:\\logs""""), dot)

  test("a DOT title in a Mermaid source has its line breaks, and one backslash for `\\\\`"):
    for graph <- graphsWith("x") do
      val printed = viewerGraphToMermaidText(withTitle(graph, AttrValue("""a\nb\lc\rd\\e""")))
      assertEquals(MermaidSourceScan.frontmatterTitle(printed), Some("a\nb\nc\nd\\e"), s"printed:\n$printed")

  // ---- a title on more than one line ----

  test("the parser and the title scan read a title on more than one line"):
    for (yaml, title) <- multiLineTitles do
      val text = source(yaml)
      assertEquals(MermaidSourceScan.frontmatterTitle(text), Some(title), s"scan:\n$text")
      assertEquals(titleOf(text), Some(TextUtils.escape(title)), s"parser:\n$text")
      assertEquals(parse(text).nodeIds, Set(NodeId("A"), NodeId("B")), s"parser:\n$text")

  test("a print keeps a title on more than one line"):
    for (yaml, title) <- multiLineTitles do
      val printed = print(source(yaml))
      assertEquals(MermaidSourceScan.frontmatterTitle(printed), Some(title), s"printed:\n$printed")

  test("the loss scan permits an edit of a file with a title on more than one line"):
    for (yaml, _) <- multiLineTitles do
      val expected = if yaml.contains("# note") then Set(UnmodeledContent.Comments) else Set.empty[UnmodeledContent]
      assertEquals(RoundTripLoss.scan(source(yaml), DiagramFormat.Mermaid), expected, source(yaml))

  test("a title is longer than the lines that the card scan reads"):
    val lines = (1 to 80).map(i => s"line $i")
    val text  = source(s"title: |-\n${lines.map("  " + _).mkString("\n")}")
    assertEquals(MermaidSourceScan.frontmatterTitle(text), Some(lines.mkString("\n")))
    assertEquals(MermaidSourceScan.diagramKind(text), Some("flowchart"))

  test("the name of a diagram is its title on one line"):
    assertEquals(MermaidSourceScan.diagramTitle(source("title: |\n  first\n\n  second")), Some("first second"))

  test("a title that the app cannot read is no title, and the loss scan names it"):
    val forms = List(
      "title: [first, second]", "title:\n  - first", "title:\n- first", "title: {a: b}", "title:\n  a: b", "title: !!str first",
      "title: &name first", "title: *name", "title: &name |\n  first\n  second", "title: \"first\n  second", "title: \"first\" second",
      "title: 'first' second", "title: |x\n  first", "title: first: second", "title: first\n  second: third", "title: first\ntitle: second"
    )
    for yaml <- forms do
      val text = source(yaml)
      assertEquals(MermaidSourceScan.frontmatterTitle(text), None, text)
      assertEquals(titleOf(text), None, text)
      val lost = UnmodeledContent.listed(RoundTripLoss.scan(text, DiagramFormat.Mermaid))
      assert(lost.contains("the title"), s"the loss scan gives `$lost` for:\n$text")
