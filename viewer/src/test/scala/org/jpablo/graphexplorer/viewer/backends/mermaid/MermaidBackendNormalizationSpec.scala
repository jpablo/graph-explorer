package org.jpablo.graphexplorer.viewer.backends.mermaid

import munit.FunSuite
import scala.scalajs.js

class MermaidBackendNormalizationSpec extends FunSuite:

  test("extractDefaultEdgeMarkerColor should prefer stroke from linkStyle default") {
    val source =
      """flowchart LR
        |A --> B
        |linkStyle default stroke:#0044ff,stroke-width:2px,color:#663300,font-size:12px
        |linkStyle 0 stroke:#ff0000,stroke-width:3px
        |""".stripMargin

    assertEquals(MermaidBackend.extractDefaultEdgeMarkerColor(source), Some("#0044ff"))
  }

  test("extractDefaultEdgeMarkerColor should fallback to color when stroke is absent") {
    val source =
      """flowchart LR
        |A --> B
        |linkStyle default color:#663300,font-size:12px
        |""".stripMargin

    assertEquals(MermaidBackend.extractDefaultEdgeMarkerColor(source), Some("#663300"))
  }

  test("withImportantDeclarations should add !important and keep existing markers") {
    val styleText = "stroke:#00aa00;stroke-width:4px;fill:#ff99dd !important;font-size:20px"

    val normalized = MermaidBackend.withImportantDeclarations(styleText)

    assertEquals(
      normalized,
      "stroke:#00aa00 !important;stroke-width:4px !important;fill:#ff99dd !important;font-size:20px !important"
    )
  }

  test("firstCssDeclarationValue should return the first declaration for repeated keys") {
    val styleText = "stroke:#0044ff;stroke-width:2px;stroke:#ff0000"
    assertEquals(MermaidBackend.firstCssDeclarationValue(styleText, "stroke"), Some("#0044ff"))
  }

  test("extractNodeInlineTextDeclarations should expose inline text attrs and mirror color to fill") {
    val styleText = "stroke:#00aa00;stroke-width:4px;fill:#ff99dd;font-size:20px;color:#ffffff;font-family:Verdana"

    assertEquals(
      MermaidBackend.extractNodeInlineTextDeclarations(styleText),
      List(
        "font-size"   -> "20px",
        "color"       -> "#ffffff",
        "font-family" -> "Verdana",
        "fill"        -> "#ffffff"
      )
    )
  }

  test("hasFlowchartAccessors should detect valid DiagramYY accessor shape") {
    val emptyYy = js.Dynamic.literal().asInstanceOf[DiagramYY]
    val goodYy = js.Dynamic.literal(
      getVertices = (() => js.Dictionary.empty[MermaidVertexJS])
    ).asInstanceOf[DiagramYY]

    assertEquals(MermaidBackend.hasFlowchartAccessors(emptyYy), false)
    assertEquals(MermaidBackend.hasFlowchartAccessors(goodYy), true)
  }

  test("selectDiagramYY should prefer diagram.db over parser.yy") {
    val yyFromParser = js.Dynamic.literal(
      getVertices = (() => js.Dictionary("A" -> js.Dynamic.literal(id = "A", text = "A").asInstanceOf[MermaidVertexJS]))
    ).asInstanceOf[DiagramYY]

    val yyFromDb = js.Dynamic.literal(
      getVertices = (() => js.Dictionary("A" -> js.Dynamic.literal(id = "A", text = "CodeMirror").asInstanceOf[MermaidVertexJS]))
    ).asInstanceOf[DiagramYY]

    val parser = js.Dynamic.literal(
      yy = yyFromParser
    ).asInstanceOf[DiagramParser]

    val diagram = js.Dynamic.literal(
      parser = parser,
      db = yyFromDb
    ).asInstanceOf[Diagram]

    val selected = MermaidBackend.selectDiagramYY(diagram)
    assert(selected.nonEmpty)
    assertEquals(selected.get.getVertices()("A").text, "CodeMirror")
  }

  test("selectDiagramYY should fallback to parser.yy when diagram.db is missing") {
    val yyFromParser = js.Dynamic.literal(
      getVertices = (() => js.Dictionary("A" -> js.Dynamic.literal(id = "A", text = "Parser").asInstanceOf[MermaidVertexJS]))
    ).asInstanceOf[DiagramYY]

    val parser = js.Dynamic.literal(
      yy = yyFromParser
    ).asInstanceOf[DiagramParser]

    val diagram = js.Dynamic.literal(
      parser = parser
    ).asInstanceOf[Diagram]

    val selected = MermaidBackend.selectDiagramYY(diagram)
    assert(selected.nonEmpty)
    assertEquals(selected.get.getVertices()("A").text, "Parser")
  }

  test("entriesOf should give the entries of a JS Map in their order") {
    // Mermaid v11 returns Map objects from getVertices()/getClasses()
    val jsMap = js.Dynamic.newInstance(js.Dynamic.global.Map)()
    // A plain object puts the number keys first, and an immutable Map loses the order of more than four entries.
    val ids = Vector("B", "2", "A", "1", "D", "C")
    ids.foreach(id => jsMap.set(id, js.Dynamic.literal(id = id, text = s"text $id")))

    // Verify: Object.keys on a Map returns empty
    val objectKeys = js.Dynamic.global.Object.keys(jsMap).asInstanceOf[js.Array[String]]
    assertEquals(objectKeys.length, 0, "Object.keys on a Map should be empty (this is the bug)")

    val entries = MermaidBackend.entriesOf(jsMap.asInstanceOf[js.Dictionary[js.Dynamic]])
    assertEquals(entries.toVector.map((id, v) => id -> v.text.asInstanceOf[String]), ids.map(id => id -> s"text $id"))
  }

  test("entriesOf should give the entries of a plain object") {
    val plainObj = js.Dictionary[js.Dynamic](
      "X" -> js.Dynamic.literal(id = "X", text = "Hello")
    )

    val entries = MermaidBackend.entriesOf(plainObj)
    assertEquals(entries.toVector.map((id, v) => id -> v.text.asInstanceOf[String]), Vector("X" -> "Hello"))
  }
