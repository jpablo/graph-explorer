package org.jpablo.graphexplorer.viewer.backends

import munit.FunSuite
import org.jpablo.graphexplorer.viewer.settings.{Drawer, Drawing, RendererChoice}
import org.jpablo.graphexplorer.viewer.utils.TestHelpers

import scala.concurrent.ExecutionContext.Implicits.global

/** Law 5 of ADR 0005: the UI, the renderer and the CLI get the drawer from one function. The renderer of the view
  * (`DiagramLanguages.rendererFor`) is the renderer of [[Drawing.of]] for every input.
  */
class RendererChoiceSpec extends FunSuite with TestHelpers:

  test("rendererFor and Drawing.of agree on every input"):
    withGraphviz: graphviz =>
      val languages = DefaultDiagramLanguages(graphviz)
      for
        format   <- DiagramFormat.values.toList
        selected <- List(None, Some("graphviz"), Some("mermaid"), Some("plantuml"), Some("unknown"))
        noGraph  <- List(true, false)
        manual   <- List(true, false)
        layout   <- List(None, Some("dot"), Some("neato"))
      do
        val renderer = languages.rendererFor(format, selected, noGraph, manual)
        val drawer   = Drawing.of(format, selected, noGraph, manual, threeD = false, layout).drawer
        val choice   = RendererChoice.forDiagram(format, selected, noGraph, manual)
        assertEquals(renderer.id, choice.id, s"$format $selected noGraph=$noGraph manual=$manual")
        assertEquals(drawer == Drawer.Mermaid, renderer.id == RendererChoice.Mermaid.id, s"$format $selected $layout")
