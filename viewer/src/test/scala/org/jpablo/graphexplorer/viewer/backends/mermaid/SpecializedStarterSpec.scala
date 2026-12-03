package org.jpablo.graphexplorer.viewer.backends.mermaid

import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.backends.{RenderOnlyDiagram, SpecializedDiagram}
import org.jpablo.graphexplorer.viewer.backends.mermaid.RealMermaid.*

import scala.concurrent.ExecutionContext.Implicits.global
import scala.util.{Failure, Success}

/** The real Mermaid library reads and draws the starter text of each specialized diagram (M.13), as the canvas does.
  *
  * The app makes a graph only of a flowchart and of a state diagram. For the other notations, Mermaid reads the text,
  * and the extractor then fails with [[RenderOnlyDiagram]]: the text is correct, and the person edits it in the source
  * editor. A text that Mermaid cannot read fails with a different error.
  */
class SpecializedStarterSpec extends FunSuite with LoggedChecks:

  def checkPrefix = "SpecializedStarterSpec"

  /** The names that the drawing of each starter text must show. */
  private val shownNames: Map[SpecializedDiagram, Seq[String]] = Map(
    SpecializedDiagram.Class    -> Seq("Customer", "Order", "name", "places"),
    SpecializedDiagram.Sequence -> Seq("Client", "Server", "request"),
    SpecializedDiagram.ER       -> Seq("CUSTOMER", "ORDER", "name", "places"),
    SpecializedDiagram.State    -> Seq("Idle", "Running", "start", "stop")
  )

  test("Mermaid reads each starter text: a graph for the state diagram, render-only for the others"):
    oneByOne(SpecializedDiagram.values.toSeq)(d => readWithMermaid(d.starterText).map(d -> _)).map: results =>
      results.foreach:
        case (SpecializedDiagram.State, Success(graph)) =>
          same(
            graph.nodes.keySet.map(_.value).filter(id => id == "Idle" || id == "Running"),
            Set("Idle", "Running"),
            s"the graph of the state diagram does not have its states: ${graph.nodes.keys.toList}"
          )
          check(graph.arrows.size >= 3, s"the graph of the state diagram has ${graph.arrows.size} arrows, not 3")
        case (SpecializedDiagram.State, Failure(e)) =>
          check(false, s"Mermaid did not read the state diagram: ${firstLine(e)}")
        case (_, Failure(RenderOnlyDiagram(_, _))) => ()
        case (diagram, Failure(e)) =>
          check(false, s"Mermaid did not read the ${diagram.label}: ${firstLine(e)}\n${literal(diagram.starterText)}")
        case (diagram, Success(graph)) =>
          check(false, s"the ${diagram.label} gave a graph, but it must be render-only: ${graph.nodes.keys.toList}")

  test("Mermaid draws each starter text, with the names of its elements"):
    oneByOne(SpecializedDiagram.values.toSeq)(d => drawWithMermaid(d.starterText).map(d -> _)).map: results =>
      results.foreach:
        case (diagram, Success(svg)) =>
          val text    = svg.textContent
          val missing = shownNames(diagram).filterNot(text.contains)
          check(missing.isEmpty, s"the drawing of the ${diagram.label} does not show $missing: ${literal(text)}")
        case (diagram, Failure(e)) =>
          check(false, s"Mermaid did not draw the ${diagram.label}: ${firstLine(e)}")
