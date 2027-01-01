package org.jpablo.graphexplorer.viewer.backends.mermaid

import munit.ScalaCheckSuite
import org.jpablo.graphexplorer.viewer.backends.{DiagramFormat, RoundTripLoss, UnmodeledContent}
import org.jpablo.graphexplorer.viewer.backends.mermaid.MermaidFrontmatter.Title
import org.scalacheck.Gen
import org.scalacheck.Prop.forAllNoShrink

/** The reader of the YAML front matter.
  *
  * Each expected value in this spec is the value that the js-yaml of Mermaid 11.12 gives. The regex of Mermaid finds the
  * two `---` lines. `MermaidTitleSpec` in the viewer compares the usual forms with the drawing of real Mermaid.
  */
class MermaidFrontmatterSpec extends ScalaCheckSuite:

  private def source(yaml: String): String = s"---\n$yaml\n---\nflowchart TD\n  A --> B\n"

  private def titleOf(yaml: String): Title = MermaidFrontmatter.of(source(yaml)).title

  private def lossOf(yaml: String): Set[UnmodeledContent] = RoundTripLoss.scan(source(yaml), DiagramFormat.Mermaid)

  /** The statements that the reader gives to the parsers. */
  private def bodyOf(text: String): List[String] =
    text.linesIterator.drop(MermaidFrontmatter.of(text).bodyStart).filter(_.nonEmpty).toList

  private val blocks: List[(String, String)] = List(
    // One empty line before the closing `---` is no line, because the text of Mermaid ends with its line break.
    "title: |+\n  first\n"                                 -> "first\n",
    "title: |+\n  first\n\n"                               -> "first\n\n",
    "title: |+\n  first\n\n\nfoo: x"                       -> "first\n\n\n",
    "title: |+\n\n\n"                                      -> "\n\n",
    "title: |\n  first\n\n\n"                              -> "first\n",
    "title: |-\n  first\n\n\n"                             -> "first",
    "title: >+\n  first\n  second\n\n\n"                   -> "first second\n\n\n",
    "title: |\n\n\n  first"                                -> "\n\nfirst\n",
    "title: |1\n  first"                                   -> " first\n",
    "title: |+2\n    first"                                -> "  first\n",
    "title: |\n  first\n      \n  second"                  -> "first\n    \nsecond\n",
    "title: |\n  first\n# note\nfoo: x"                    -> "first\n",
    "title: |\n    first\n  # note"                        -> "first\n",
    "title: >\n  first\n    second\n\n    third\n  fourth" -> "first\n  second\n\n  third\nfourth\n",
    "title: >-\n\n  first\n\n\n  second"                   -> "\nfirst\n\nsecond",
    "title:\n  |-\n first\n second"                        -> "first\nsecond"
  )

  private val plainTexts: List[(String, String)] = List(
    "title: first\n  - second\n  \"third\""     -> "first - second \"third\"",
    "title: first\n  \t second  \n\n\n   third" -> "first second\n\nthird",
    "title: a#b:c"                              -> "a#b:c",
    "title: first\n  # note\nfoo: x"            -> "first",
    "title:\n  # note\n  first"                 -> "first",
    "title: # note\n  first"                    -> "first",
    "title: -first"                             -> "-first",
    "title:\tfirst\t# note"                     -> "first",
    "title: first \u2028second"                 -> "first \u2028second"
  )

  private val quotedTexts: List[(String, String)] = List(
    // js-yaml keeps the spaces at the end of a line.
    "title: \"first  \n  second\""                        -> "first   second",
    "title: \"first \\\n\n   second\""                    -> "first second",
    "title: \"\\x41\\u00e9\\U0001F600\\t\\_\\/\""         -> "A\u00e9\ud83d\ude00\t\u00a0/",
    "title: \"\\ud83d\\ude00\""                           -> "\ud83d\ude00",
    "title: \"\n  first\n  \""                            -> " first ",
    "title: 'first\n\n\n  second' # note"                 -> "first\n\nsecond",
    "title: 'a \\n b'"                                    -> "a \\n b",
    "title: \"first\"# note"                              -> "first",
    "title: \"first\ntitle: second\nfoo: x\""             -> "first title: second foo: x"
  )

  private val keys: List[(String, String)] = List(
    "  title: first\n  foo: x"                      -> "first",
    "  title: first\n   second"                     -> "first second",
    "\"title\": first"                              -> "first",
    "'title' : first"                               -> "first",
    "config:\n  title: hidden\ntitle: first"        -> "first",
    "foo: x\ntitle: first"                          -> "first",
    "foo: it's\ntitle: first"                       -> "first",
    "foo:\n- a\n- title: b\ntitle: first"           -> "first",
    "config: {\n  \"a\": \"b\"\n}\ntitle: first"    -> "first",
    "config: {\n  a: {\n    b: c\n},\n  d: e\n} # note\ntitle: first" -> "first",
    "title: first\nconfig: {\n\"a\": \"b\"\n}"    -> "first",
    "config: {theme: 'forest'} # {\ntitle: first"   -> "first",
    "config:\n  css: \"a { b\"\ntitle: first"       -> "first"
  )

  /** The front matter has no title, or Mermaid draws none. */
  private val noTitles: List[String] = List(
    "config:\n  title: hidden",
    "foo:\n- a\n- title: b",
    "title:",
    "title: # note",
    "title:\nfoo: x",
    "title: ''",
    "title: |",
    "title:x: first",
    "titles: first",
    "foo: |\n  text\n...",
    "# title: first"
  )

  /** js-yaml gives an error for most of these texts. For the other ones, the value is no text, or the key `title` has a
    * form that the app does not read. `title:x` is not a key, but a person can mean the title. The last ones are in the
    * value of a different key.
    */
  private val unreadable: List[String] = List(
    "title: first\n...",
    "title: \"first\n--- second\"",
    "title: \"first\n... second\"",
    "title: \"a\\qb\"",
    "title: \"\\UFFFFFFFF\"",
    "title: \"\\x4\"",
    "title: \"first\u0001\"",
    "title: first\u0001",
    "title: |\n  first\u0001",
    "title: 'first",
    "title: first:",
    "title: first: # note",
    "title: - first",
    "title:\n  ? first",
    "title: @first",
    "title: first\n\tsecond",
    "title: first\n  # note\n  second",
    "title: first\nsecond",
    "title: |\n    first\n  second",
    "title: |\n      \n  first",
    "title: |-+\n  first",
    "title: |0\n  first",
    "title: |12\n  first",
    "title: |#x\n  first",
    "title: first\n'title': second",
    "? title\n: first",
    "{title: first}",
    "\"t\\x69tle\": first",
    "title:x",
    "config: {\ntitle: first\n}",
    "config: {\n\"a\": \"b\"\n}\ntitle: first",
    "foo: a ,\"\nconfig: \"b\ntitle: first\"",
    "config: \"first\ntitle: second\""
  )

  /** The lines of a literal block. The last line has text. */
  private val genLines: Gen[List[String]] =
    val genLine = Gen.listOf(Gen.oneOf("a", "b", " ", "\t", "#", ":", "-", "---", "title:", "\"", "'", "\\", "{", "|")).map(_.mkString)
    Gen.zip(Gen.listOf(genLine), genLine.map(_ + "z")).map((first, last) => first :+ last)

  /** A title with lines that look like the statements and the directives of the body. */
  private val statementsInTitle = source("title: |-\n  first\n  ---\n  %% second\n  %%{init: {\"theme\": \"dark\"}}%%\n  C --> D")

  test("a block, a plain text and a quoted text have the value that js-yaml gives"):
    for (yaml, title) <- blocks ++ plainTexts ++ quotedTexts do assertEquals(titleOf(yaml), Title.Text(title), yaml)

  test("only a top-level key is the title"):
    for (yaml, title) <- keys do assertEquals(titleOf(yaml), Title.Text(title), yaml)

  test("a front matter with no title, or with an empty one, has no title"):
    for yaml <- noTitles do
      assertEquals(titleOf(yaml), Title.Absent, yaml)
      assert(!lossOf(yaml).contains(UnmodeledContent.UnreadableTitle), yaml)

  test("a title that the reader cannot read is never a text and never absent"):
    for yaml <- unreadable do
      assertEquals(titleOf(yaml), Title.Unreadable, yaml)
      assert(lossOf(yaml).contains(UnmodeledContent.UnreadableTitle), yaml)

  test("a line break of Windows gives the same front matter"):
    for (yaml, _) <- blocks ++ plainTexts ++ quotedTexts ++ keys do
      val text = source(yaml)
      assertEquals(MermaidFrontmatter.of(text.replace("\n", "\r\n")), MermaidFrontmatter.of(text), yaml)

  // The digit in the header permits a line that starts with a space.
  property("a literal block gives back its lines"):
    forAllNoShrink(genLines): lines =>
      val yaml = s"title: |2-\n${lines.map("  " + _).mkString("\n")}\nfoo: x"
      assertEquals(titleOf(yaml), Title.Text(lines.mkString("\n")), yaml)

  // ---- the two `---` lines ----

  test("the front matter ends at a `---` at the left edge"):
    val body = List("flowchart TD", "  A --> B")
    def text(frontmatter: String) = s"$frontmatter\nflowchart TD\n  A --> B\n"
    for frontmatter <- List(
        "---\ntitle: |\n  first\n  ---\n  second\n---",
        "---  \ntitle: first\n--- \t",
        "---\n\n\ntitle: first\n---",
        "---\ntitle: |\n  ----\n----\n---",
        "---\n\n---",
        "---\n---"
      )
    do assertEquals(bodyOf(text(frontmatter)), body, frontmatter)

  test("a text with no closing `---`, or with an indented first `---`, has no front matter"):
    val texts = List(
      "---\ntitle: first\nflowchart TD",
      "---\ntitle: first\n  ---\nflowchart TD",
      "  ---\ntitle: first\n---\nflowchart TD",
      "---",
      ""
    )
    for text <- texts do
      assertEquals(MermaidFrontmatter.of(text), MermaidFrontmatter(0, Title.Absent, hasOtherKeys = false, hasComments = false), text)
      assertEquals(MermaidFrontmatter.bodyOf(text), text)

  // ---- the other content of the front matter ----

  test("a `#` is a comment only when it is not text"):
    val comments = List(
      "title: first # note", "title: \"first\" # note", "title: | # note\n  first", "title: # note\n  first", "title: # note",
      "title:\n  # note\n  first", "title: |\n  first\n# note", "# note\ntitle: first", "title: first\n  # note"
    )
    val texts = List("title: a#b", "title: \"a # b\"", "title: |\n  # first", "title: |\n  first\n  # second", "title: 'first\n  # second'")
    for yaml <- comments do assertEquals(lossOf(yaml), Set(UnmodeledContent.Comments), yaml)
    for yaml <- texts do assertEquals(lossOf(yaml), Set.empty[UnmodeledContent], yaml)

  test("a title that the reader cannot read is the only loss when the front matter has no other key"):
    for yaml <- List("title:\n- first\n- second", "title:\n  - first", "title: [first]", "title: \"first\n  second") do
      assertEquals(lossOf(yaml), Set(UnmodeledContent.UnreadableTitle), yaml)

  test("a key other than `title` is a loss, and a comment in its value is a loss too"):
    assertEquals(lossOf("config:\n  theme: dark\ntitle: first"), Set(UnmodeledContent.Directives))
    assertEquals(lossOf("title: first\nconfig:\n  # note\n  theme: dark"), Set(UnmodeledContent.Comments, UnmodeledContent.Directives))

  // ---- the other readers of the source ----

  test("the comments and the init directive of a flowchart are not in its title"):
    assertEquals(MermaidComments.scan(statementsInTitle), Vector(MermaidComments.Item.Header, MermaidComments.Item.Edge("A", "B", 1)))
    assertEquals(MermaidInitDirective.configOf(statementsInTitle), None)
    assertEquals(MermaidFlowchartParser.parse(statementsInTitle).map(_.vertices.keySet), Right(Set("A", "B")))

  test("an error of the parser gives the number of the line in the source"):
    val text = "---\ntitle: |\n  first\n  ---\n---\nflowchart TD\n  A -->\n"
    assert(MermaidFlowchartParser.parse(text).left.exists(_.contains("line 7")), MermaidFlowchartParser.parse(text).toString)

  test("the name of a diagram comes from the full front matter, and it is on one line"):
    val lines = (1 to 80).map(i => s"line $i")
    val yaml  = s"config:\n${lines.map("  # " + _).mkString("\n")}\ntitle: |\n${lines.map("  " + _).mkString("\n")}"
    assertEquals(MermaidSourceScan.diagramTitle(source(yaml)), Some(lines.mkString(" ")))
    assertEquals(MermaidSourceScan.diagramTitle(source("title: \"first \\t \\L second\\N\"")), Some("first second"))

  test("a `title` line of the body is the name when the front matter gives no name"):
    val comments = (1 to 80).map(i => s"# line $i").mkString("\n")
    for yaml <- List(comments, "title: [first]", "title: \" \"") do
      val text = s"---\n$yaml\n---\ngantt\n  title second\n"
      assertEquals(MermaidSourceScan.diagramTitle(text), Some("second"), yaml)
