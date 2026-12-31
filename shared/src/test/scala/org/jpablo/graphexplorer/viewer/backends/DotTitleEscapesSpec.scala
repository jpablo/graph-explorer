package org.jpablo.graphexplorer.viewer.backends

import munit.FunSuite
import org.jpablo.graphexplorer.viewer.backends.graphviz.DotSourceScan

/** The title of a DOT diagram comes from its graph label. In a DOT string, `\n`, `\l` and `\r` are line breaks (the
  * letter sets the alignment). The title is one line of text (a library card, the breadcrumb of the page), so each of
  * these escapes becomes one space.
  *
  * Found on 2026-12-02: the cards and the breadcrumb showed the literal text `\n`, for example
  * `SessionState.scala:133)\nThe arrows are the ...`.
  */
class DotTitleEscapesSpec extends FunSuite:

  private def title(label: String): Option[String] =
    DotSourceScan.graphTitle(s"digraph G {\n  label=\"$label\"\n  a -> b\n}")

  test("a \\n in the graph label becomes a space in the title"):
    assertEquals(title("""SessionState.scala:133)\nThe arrows are the events"""), Some("SessionState.scala:133) The arrows are the events"))

  test("\\l and \\r are line breaks too, and become a space"):
    assertEquals(title("""left\lright\rend"""), Some("left right end"))

  test("a line break at the end goes, and several breaks in a row give one space"):
    assertEquals(title("""first\n\nsecond\l"""), Some("first second"))

  // Found on 2026-12-30: the title bar and the library showed `C:\\new`, and the canvas showed `C:\new`.
  test("the title has the text that Graphviz draws"):
    for (label, shown) <- List(
        """C:\\new"""        -> """C:\new""",
        """Top\lC:\\logs\l""" -> """Top C:\logs""",
        """say \"hi\""""   -> """say "hi"""",
        """a\{b\}"""        -> "a{b}",
        """R &amp; D"""     -> "R & D"
      )
    do assertEquals(title(label), Some(shown), s"label: $label")

  // The scan does not give a name here, as in the lists (see `LabelSummary`).
  test("an escape for a name stays as it is in the source"):
    assertEquals(title("""\G v2"""), Some("""\G v2"""))

  test("a label with only line breaks gives no title"):
    assertEquals(title("""\l"""), None)

  test("a title with no escapes does not change"):
    assertEquals(title("Plain title"), Some("Plain title"))
