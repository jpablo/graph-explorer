package org.jpablo.graphexplorer.viewer.backends.mermaid

import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.backends.mermaid.RealMermaid.withWarnings

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js

/** The second read of a Mermaid flowchart: which label wins, and what the read leaves in Mermaid.
  *
  * MermaidSourceLabelSpec shows the labels of the graph.
  */
class MermaidSecondReadSpec extends FunSuite with LoggedChecks:

  def checkPrefix = "MermaidSecondReadSpec"

  /** The text of the first read. */
  private val Source = "flowchart LR\n  A[\"v<T>\"] -->|\"l<T>\"| B\n  subgraph one [\"s<T>\"]\n    B\n  end\n  click A href \"https://e.org\" \"t<T>\"\n"

  /** The labels that `FlowDB` stores for `Source`. */
  private val Cleaned = FlowchartLabels(Map("A" -> "v", "B" -> "B"), Vector("l"), Vector("s"), Map("A" -> "t"))

  // ---- which label wins ---------------------------------------------------------------------------------------------

  /** A clean step that removes each tag. */
  private def clean(label: String): String = label.replaceAll("<[^>]*>", "")

  private def node(label: String)     = FlowchartLabels(Map("A" -> label), Vector.empty, Vector.empty, Map.empty)
  private def link(label: String)     = FlowchartLabels(Map.empty, Vector(label), Vector.empty, Map.empty)
  private def subgraph(label: String) = FlowchartLabels(Map.empty, Vector.empty, Vector(label), Map.empty)
  private def tooltip(label: String)  = FlowchartLabels(Map.empty, Vector.empty, Vector.empty, Map("A" -> label))

  private val kinds = List("node" -> node, "link" -> link, "subgraph" -> subgraph, "tooltip" -> tooltip)

  for (kind, labels) <- kinds do
    test(s"a $kind gets the source label only when the clean step makes its cleaned label from it"):
      def chosen(cleaned: String, source: String) = MermaidSecondRead.choose(labels(cleaned), labels(source), clean)
      assertEquals(chosen(cleaned = "v", source = "v<T>"), Some(labels("v<T>")))
      assertEquals(chosen(cleaned = "", source = "<T>"), Some(labels("<T>")))
      // The source label does not agree with the cleaned label.
      assertEquals(chosen(cleaned = "x", source = "v<T>"), Some(labels("x")))
      assertEquals(chosen(cleaned = "w<T>", source = "w<T>"), Some(labels("w<T>")))

  test("only the title of a subgraph can lose spaces at its ends after the clean step"):
    def chosen(labels: String => FlowchartLabels) = MermaidSecondRead.choose(labels("x"), labels("<T> x"), clean)
    assertEquals(chosen(subgraph), Some(subgraph("<T> x")))
    assertEquals(chosen(node), Some(node("x")))
    assertEquals(chosen(link), Some(link("x")))
    assertEquals(chosen(tooltip), Some(tooltip("x")))

  test("only the label of a node or a link can lose a pair of quotes after the clean step"):
    def chosen(labels: String => FlowchartLabels) = MermaidSecondRead.choose(labels("x"), labels("\"x\"<T>"), clean)
    assertEquals(chosen(node), Some(node("\"x\"<T>")))
    assertEquals(chosen(link), Some(link("\"x\"<T>")))
    assertEquals(chosen(subgraph), Some(subgraph("x")))
    assertEquals(chosen(tooltip), Some(tooltip("x")))

  test("no source label is used when the two reads do not give the same elements"):
    val cleaned = FlowchartLabels(Map("A" -> "a"), Vector("l"), Vector("s"), Map("A" -> "t"))
    val source  = FlowchartLabels(Map("A" -> "a<T>"), Vector("l<T>"), Vector("s<T>"), Map("A" -> "t<T>"))
    val others = List(
      source.copy(vertices = Map("B" -> "a<T>")),
      source.copy(vertices = source.vertices + ("B" -> "b")),
      source.copy(links = Vector.empty),
      source.copy(links = source.links :+ "m"),
      source.copy(subgraphs = Vector.empty),
      source.copy(subgraphs = source.subgraphs :+ "t"),
      source.copy(tooltips = Map.empty),
      source.copy(tooltips = Map("B" -> "t<T>"))
    )
    assertEquals(MermaidSecondRead.choose(cleaned, source, clean), Some(source))
    for other <- others do assertEquals(MermaidSecondRead.choose(cleaned, other, clean), None)

  // ---- what the read leaves in Mermaid ------------------------------------------------------------------------------

  private final case class SecondRead(labels: FlowchartLabels, warnings: Vector[String], parserHasItsDatabase: Boolean)

  /** Parse `Source` with real Mermaid, and then do the second read. The second read parses `secondText`. */
  private def secondRead(secondText: String => String): Future[SecondRead] =
    MermaidBackend.ensureInitialized()
    MermaidBackend.enqueue:
      MermaidJS.mermaidAPI.getDiagramFromText(Source).toFuture.map: first =>
        val db      = first.db.get
        val diagram = js.Dynamic.literal(text = secondText(first.text), db = db, parser = first.parser.get).asInstanceOf[Diagram]
        val (labels, warnings) = withWarnings(MermaidSecondRead.labelsOf(diagram, db))
        SecondRead(labels, warnings, first.parser.get.parser.get.yy.asInstanceOf[js.Any] eq db.asInstanceOf[js.Any])

  test("the second read gives the source labels, and the parser has its database again"):
    secondRead(identity).map: read =>
      check(read.labels == FlowchartLabels(Map("A" -> "v<T>", "B" -> "B"), Vector("l<T>"), Vector("s<T>"), Map("A" -> "t<T>")), s"the labels are ${read.labels}")
      check(read.warnings.isEmpty, s"the warnings are ${read.warnings}")
      check(read.parserHasItsDatabase, "the parser has the database of the second read")

  test("a second read that fails gives the cleaned labels and a warning, and the parser has its database again"):
    secondRead(_ + "  A[\"not closed").map: read =>
      check(read.labels == Cleaned, s"the labels are ${read.labels}")
      check(read.warnings.size == 1, s"the warnings are ${read.warnings}")
      check(read.parserHasItsDatabase, "the parser has the database of the second read")

  test("a second read that gives other elements gives the cleaned labels and a warning"):
    secondRead(_ + "  C\n").map: read =>
      check(read.labels == Cleaned, s"the labels are ${read.labels}")
      check(read.warnings.size == 1, s"the warnings are ${read.warnings}")
