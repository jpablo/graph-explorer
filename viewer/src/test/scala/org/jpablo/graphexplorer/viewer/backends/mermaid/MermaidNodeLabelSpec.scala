package org.jpablo.graphexplorer.viewer.backends.mermaid

import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.backends.mermaid.RealMermaid.*
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Label
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js

/** The graph of the app gives a node the label of real Mermaid.
  *
  * Mermaid makes one node from all the declarations of an id, and the last label wins. That label can be empty or equal
  * to the id. A canvas edit prints the whole text from the graph. Thus an old label in the graph goes into the source.
  */
class MermaidNodeLabelSpec extends FunSuite with LoggedChecks:

  def checkPrefix = "MermaidNodeLabelSpec"

  private def source(declarations: Seq[String]): String =
    ("flowchart LR" +: declarations.map("  " + _)).mkString("", "\n", "\n")

  /** The label of each node that the parser of real Mermaid gives (`FlowDB`), with no code of the app in the path. */
  private def mermaidLabels(text: String): Future[Map[String, String]] =
    MermaidBackend.ensureInitialized()
    MermaidBackend.enqueue:
      MermaidJS.mermaidAPI.getDiagramFromText(text).toFuture.map: diagram =>
        val vertices = diagram.asInstanceOf[js.Dynamic].db.getVertices().asInstanceOf[js.Map[String, js.Dynamic]]
        vertices.toMap.map((id, vertex) => id -> vertex.text.asInstanceOf[String])

  private def read(text: String): Future[ViewerGraph] = readWithMermaid(text).map(_.get)

  /** The label of each node in the graph of the app. A node with no label attribute shows its id. */
  private def appLabels(graph: ViewerGraph): Map[String, String] =
    graph.nodes.toVector.map((id, node) => id.value -> node.attributes.values.get(Label.attrId).fold(id.value)(_.toString)).toMap

  /** `A` has the label `label` in real Mermaid, in the graph of the app, and in the text that a canvas edit prints.
    *
    * The printer writes the id in place of an empty label (`A[" "]` becomes `A[A]`). That is a different fault, thus this
    * test does not read the printed text when the label is empty.
    */
  private def labelOfA(declarations: String*)(label: String)(using munit.Location): Unit =
    test(s"${declarations.mkString(", then ")} gives the label \"$label\""):
      val text = source(declarations)
      for
        mermaid <- mermaidLabels(text)
        graph   <- read(text)
        printed  = MermaidPrinter.graphToText(graph, omitInternal = false)
        after   <- mermaidLabels(printed)
      yield
        check(mermaid("A") == label, s"setup: real Mermaid gives the label ${literal(mermaid("A"))}")
        check(appLabels(graph) == mermaid, s"the app gives ${appLabels(graph)}, and real Mermaid gives $mermaid")
        check(label.isEmpty || after == mermaid, s"after an edit, real Mermaid gives $after, and not $mermaid. The text:\n$printed")

  // A later label that is empty.
  labelOfA("A[x]", "A[\" \"]")("")
  labelOfA("A[[x y]]", "A[\" \"]")("")
  labelOfA("A[x]", "B --> A[\" \"]")("")

  // A later label that is equal to the id.
  labelOfA("A[x]", "B --> A[A]")("A")
  labelOfA("A[x]", "A@{ label: \"A\" }")("A")
  labelOfA("A[x]", "B; A[A]")("A")

  // One declaration with a label that is empty or equal to the id.
  labelOfA("A[[ ]]")("")
  labelOfA("A[\" \"]")("")
  labelOfA("A[A]")("A")

  // A later declaration with no label keeps the label.
  labelOfA("A[x]", "A")("x")
  labelOfA("A[x]", "B --> A")("x")
  labelOfA("A[x]", "A@{ shape: circle }")("x")

  // Mermaid removes markup that it does not permit, and the label can then be empty. The graph keeps the source text of
  // such a label. Without it, a canvas edit removes the text of the user.
  for label <- Seq("<T>", "<foo> <bar>", "<!-- note -->") do
    test(s"a canvas edit keeps the label $label, which Mermaid draws as an empty label"):
      val text = source(Seq(s"A[\"$label\"]"))
      for
        mermaid <- mermaidLabels(text)
        graph   <- read(text)
        printed  = MermaidPrinter.graphToText(graph, omitInternal = false)
        after   <- mermaidLabels(printed)
      yield
        check(mermaid("A").trim.isEmpty, s"setup: real Mermaid gives the label ${literal(mermaid("A"))}")
        check(appLabels(graph)("A") == label, s"the app gives ${appLabels(graph)}")
        check(after("A").trim.isEmpty && printed.contains(label), s"the text after an edit:\n$printed")
