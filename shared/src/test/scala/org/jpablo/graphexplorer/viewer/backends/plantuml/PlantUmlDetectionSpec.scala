package org.jpablo.graphexplorer.viewer.backends.plantuml

import munit.FunSuite
import org.jpablo.graphexplorer.viewer.backends.{DiagramFormat, PastedDiagram, SourceTitle}

/** The app finds a PlantUML text and a PlantUML file next to DOT and Mermaid (M.17). It also finds each include
  * that names a URL, because the renderer blocks it.
  */
class PlantUmlDetectionSpec extends FunSuite:

  private val sequence =
    """@startuml
      |Alice -> Bob : hello
      |@enduml
      |""".stripMargin

  private val classes =
    """@startuml
      |class Customer {
      |  name : String
      |}
      |Customer --> Order : places
      |@enduml
      |""".stripMargin

  test("a text with @startuml is PlantUML"):
    assertEquals(DiagramFormat.detect(sequence), DiagramFormat.PlantUML)
    assertEquals(DiagramFormat.declared(classes), Some(DiagramFormat.PlantUML))

  test("blank lines and comment lines can come before @startuml"):
    val text = "\n  \n' a comment\n/' a block\n   comment '/\n@startuml\nA -> B\n@enduml\n"
    assertEquals(DiagramFormat.declared(text), Some(DiagramFormat.PlantUML))

  test("the other @start lines are PlantUML too"):
    assertEquals(DiagramFormat.declared("@startmindmap\n* root\n@endmindmap"), Some(DiagramFormat.PlantUML))
    assertEquals(DiagramFormat.declared("@startgantt\n[Task] lasts 5 days\n@endgantt"), Some(DiagramFormat.PlantUML))

  test("DOT and Mermaid texts stay DOT and Mermaid"):
    assertEquals(DiagramFormat.declared("digraph G { a -> b }"), Some(DiagramFormat.DOT))
    assertEquals(DiagramFormat.declared("sequenceDiagram\n  A->>B: hi"), Some(DiagramFormat.Mermaid))
    assertEquals(DiagramFormat.declared("digraph G { a [label=\"@startuml\"] }"), Some(DiagramFormat.DOT))

  test("a text with no @start line declares nothing"):
    assertEquals(DiagramFormat.declared("Alice -> Bob : hello"), None)
    assertEquals(DiagramFormat.declared("hello\n@startuml\nA -> B\n@enduml"), None)

  test("the file extensions .puml and .plantuml are PlantUML"):
    assertEquals(DiagramFormat.ofPath("/tmp/flow.puml"), Some(DiagramFormat.PlantUML))
    assertEquals(DiagramFormat.ofPath("/tmp/FLOW.PUML"), Some(DiagramFormat.PlantUML))
    assertEquals(DiagramFormat.ofPath("/tmp/flow.plantuml"), Some(DiagramFormat.PlantUML))
    assertEquals(DiagramFormat.PlantUML.fileExtension, ".puml")

  test("the text wins over the extension, and the extension decides when the text tells nothing"):
    assertEquals(DiagramFormat.ofFile("/tmp/a.puml", "digraph G { a }"), Some(DiagramFormat.DOT))
    assertEquals(DiagramFormat.ofFile("/tmp/a.dot", sequence), Some(DiagramFormat.PlantUML))
    assertEquals(DiagramFormat.ofFile("/tmp/a.puml", "Alice -> Bob"), Some(DiagramFormat.PlantUML))

  test("the title is the `title` line of the diagram"):
    val text = "@startuml\ntitle Checkout flow\nAlice -> Bob\n@enduml"
    assertEquals(PlantUmlSourceScan.diagramTitle(text), Some("Checkout flow"))
    assertEquals(SourceTitle.of(DiagramFormat.PlantUML, text), Some("Checkout flow"))

  test("a member named `title` in a class body is not the title"):
    val text = "@startuml\nclass Book {\n  title : String\n}\n@enduml"
    assertEquals(PlantUmlSourceScan.diagramTitle(text), None)

  test("the kind is the word of the @start line, except uml"):
    assertEquals(PlantUmlSourceScan.diagramKind("@startmindmap\n* a\n@endmindmap"), Some("mindmap"))
    assertEquals(PlantUmlSourceScan.diagramKind(sequence), None)

  test("a fence with plantuml or puml gives PlantUML"):
    val fenced = "```plantuml\n@startuml\nA -> B\n@enduml\n```"
    assertEquals(PastedDiagram.from(fenced).map(_.format), Some(DiagramFormat.PlantUML))
    assertEquals(PastedDiagram.from("```puml\nA -> B\n```").map(_.format), Some(DiagramFormat.PlantUML))
    assertEquals(PastedDiagram.from(sequence).map(_.format), Some(DiagramFormat.PlantUML))

  test("each include that names a URL is remote, with its line number"):
    val text =
      """@startuml
        |!include https://example.com/a.puml
        |!includeurl http://example.com/b.puml
        |  !include_many HTTPS://example.com/c.puml
        |!include_once //example.com/d.puml
        |!includesub https://example.com/e.puml!PART
        |!theme amiga from https://example.com/themes
        |!import ftp://example.com/f.zip
        |Alice -> Bob
        |@enduml
        |""".stripMargin
    assertEquals(PlantUmlSourceScan.remoteIncludes(text).map(_.line), List(2, 3, 4, 5, 6, 7, 8))
    assertEquals(PlantUmlSourceScan.remoteIncludes(text).head.directive, "!include https://example.com/a.puml")

  test("a local include, a library include and a theme name are not remote"):
    val text =
      """@startuml
        |!include styles/common.puml
        |!include <C4/C4_Context>
        |!theme cerulean
        |' !include https://example.com/in-a-comment.puml
        |Alice -> Bob : see https://example.com
        |@enduml
        |""".stripMargin
    assertEquals(PlantUmlSourceScan.remoteIncludes(text), Nil)
