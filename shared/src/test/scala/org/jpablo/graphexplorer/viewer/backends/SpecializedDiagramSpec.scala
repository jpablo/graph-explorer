package org.jpablo.graphexplorer.viewer.backends

import munit.FunSuite
import org.jpablo.graphexplorer.viewer.backends.mermaid.MermaidSourceScan

/** The specialized diagrams of the Create Diagram menu and the ⌘K palette (docs/structure-editor/analysis.md, M.13).
  *
  * Each starter text must be in the home language of its notation, and the scan of the library card must find the
  * Mermaid diagram type of the notation. The browser spec `SpecializedStarterSpec` reads and draws each text with the
  * real Mermaid library.
  */
class SpecializedDiagramSpec extends FunSuite:

  test("the menu lists the class, sequence, ER and state diagrams, in this order"):
    assertEquals(
      SpecializedDiagram.values.toList.map(_.label),
      List("Class diagram", "Sequence diagram", "ER diagram", "State diagram")
    )

  test("each notation has Mermaid as its home language"):
    SpecializedDiagram.values.foreach: diagram =>
      assertEquals(diagram.homeFormat, DiagramFormat.Mermaid, diagram.label)
      assertEquals(diagram.homeFormat.fileExtension, ".mmd", diagram.label)

  test("each starter text declares the home language of its notation"):
    SpecializedDiagram.values.foreach: diagram =>
      assertEquals(DiagramFormat.declared(diagram.starterText), Some(diagram.homeFormat), diagram.label)
      assertEquals(DiagramFormat.detect(diagram.starterText), diagram.homeFormat, diagram.label)

  test("each starter text has the Mermaid diagram type of its notation"):
    val expected = Map(
      SpecializedDiagram.Class    -> ("classDiagram", "class"),
      SpecializedDiagram.Sequence -> ("sequenceDiagram", "sequence"),
      SpecializedDiagram.ER       -> ("erDiagram", "ER"),
      SpecializedDiagram.State    -> ("stateDiagram-v2", "state")
    )
    SpecializedDiagram.values.foreach: diagram =>
      val (header, kind) = expected(diagram)
      assertEquals(diagram.starterText.linesIterator.next(), header, diagram.label)
      assertEquals(MermaidSourceScan.diagramKind(diagram.starterText), Some(kind), diagram.label)

  test("the name of a new diagram and the label of its command name the notation"):
    assertEquals(
      SpecializedDiagram.values.toList.map(_.defaultName),
      List("Untitled class diagram", "Untitled sequence diagram", "Untitled ER diagram", "Untitled state diagram")
    )
    assertEquals(
      SpecializedDiagram.values.toList.map(_.commandLabel),
      List("Create new class diagram", "Create new sequence diagram", "Create new ER diagram", "Create new state diagram")
    )

  test("only the names of new specialized diagrams are default names"):
    SpecializedDiagram.values.foreach(d => assert(SpecializedDiagram.isDefaultName(d.defaultName), d.defaultName))
    assert(!SpecializedDiagram.isDefaultName("Untitled"))
    assert(!SpecializedDiagram.isDefaultName("Orders"))
    assert(!SpecializedDiagram.isDefaultName("untitled class diagram"))
