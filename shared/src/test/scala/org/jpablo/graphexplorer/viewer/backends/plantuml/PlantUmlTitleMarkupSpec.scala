package org.jpablo.graphexplorer.viewer.backends.plantuml

import munit.FunSuite
import org.jpablo.graphexplorer.viewer.backends.{DiagramFormat, SourceTitle}

/** The title of a PlantUML diagram comes from its `title` line. PlantUML reads that line as creole text: it can
  * have icons (`<&cart>`), emoji (`<:1f600:>`), sprites (`<$database>`), style tags (`<b>`, `<color:red>`) and
  * style marks (`**bold**`). The title is one line of plain text (a library card, the breadcrumb of the page), so
  * the title has the words of the line only.
  *
  * Found on 2026-12-03 in the desktop app: the breadcrumb showed `Checkout <&cart> <:1f600:>`.
  */
class PlantUmlTitleMarkupSpec extends FunSuite:

  private def title(line: String): Option[String] =
    PlantUmlSourceScan.diagramTitle(s"@startuml\ntitle $line\nAlice -> Bob\n@enduml\n")

  test("an icon and an emoji are not in the title"):
    assertEquals(title("Checkout <&cart> <:1f600:>"), Some("Checkout"))
    assertEquals(title("Pay <&credit-card> now"), Some("Pay now"))

  test("a sprite and a colored emoji are not in the title"):
    assertEquals(title("<$database> Store <#green:sunny:>"), Some("Store"))

  test("a style tag goes, and its text stays"):
    assertEquals(title("<b>Bold</b> and <color:red>red</color> and <size:18>big</size>"), Some("Bold and red and big"))
    assertEquals(title("<i>a</i> <u>b</u> <font:Arial>c</font> <back:yellow>d</back>"), Some("a b c d"))

  test("a style mark goes, and its text stays"):
    assertEquals(
      title("**Orders** and //drafts// and \"\"code\"\" and __under__ and --gone-- and ~~wave~~"),
      Some("Orders and drafts and code and under and gone and wave")
    )

  test("a \\n in the title line is a line break, and becomes a space"):
    assertEquals(title("""First line\nSecond line"""), Some("First line Second line"))

  test("a URL and a generic type are text, not markup"):
    assertEquals(title("Docs at https://example.com/a"), Some("Docs at https://example.com/a"))
    assertEquals(title("Cache of Map<String, Int>"), Some("Cache of Map<String, Int>"))

  test("a title of markup only gives no title"):
    assertEquals(title("<&cart> <:1f600:>"), None)

  test("a title with no markup does not change"):
    assertEquals(title("Checkout flow"), Some("Checkout flow"))

  test("SourceTitle gives the same plain title"):
    val text = "@startuml\ntitle Checkout <&cart> <:1f600:>\nAlice -> Bob\n@enduml\n"
    assertEquals(SourceTitle.of(DiagramFormat.PlantUML, text), Some("Checkout"))
