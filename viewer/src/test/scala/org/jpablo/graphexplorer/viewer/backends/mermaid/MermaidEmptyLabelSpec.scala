package org.jpablo.graphexplorer.viewer.backends.mermaid

import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.backends.mermaid.RealMermaid.*
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Label
import org.jpablo.graphexplorer.viewer.graph.{ViewerGraph, ViewerGraphElements}
import org.jpablo.graphexplorer.viewer.models.*

import scala.collection.immutable.VectorMap
import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** A node with an empty label keeps it in the text that a canvas edit prints.
  *
  * Mermaid draws no text for `A[" "]`, and the graph of the app gives the node the label "". The printer must not write
  * the id in its place: Mermaid draws the text "A" for `A[A]`. Real Mermaid reads each printed text, as the canvas does.
  */
class MermaidEmptyLabelSpec extends FunSuite with LoggedChecks:

  def checkPrefix = "MermaidEmptyLabelSpec"

  private def read(text: String): Future[ViewerGraph] = readWithMermaid(text).map(_.get)

  /** The label attribute of the node `id`. `None` is a node with no label, which shows its id. */
  private def labelOf(graph: ViewerGraph, id: String): Option[String] =
    graph.nodes.get(NodeId(id)).flatMap(_.attributes.get(Label)).map(_.toString)

  /** `A` has an empty label in the graph of `declarations`, and also after a print and a second read. */
  private def staysEmpty(declarations: String*)(using munit.Location): Unit =
    test(s"${declarations.mkString(", then ")} keeps its empty label"):
      val text = ("flowchart LR" +: declarations.map("  " + _)).mkString("", "\n", "\n")
      for
        graph  <- read(text)
        printed = MermaidPrinter.graphToText(graph, omitInternal = false)
        after  <- read(printed)
      yield
        check(labelOf(graph, "A").exists(_.isBlank), s"setup: the graph gives the label ${labelOf(graph, "A")}")
        check(
          labelOf(after, "A").exists(_.isBlank),
          s"after an edit, the label is ${labelOf(after, "A")}. The text:\n$printed"
        )
        check(after.nodes.keySet == graph.nodes.keySet, s"the nodes changed: ${after.nodes.keySet}. The text:\n$printed")

  // Each bracket shape: `A[" "]`, `A(" ")`, `A{" "}`, `A[[" "]]`, and the others.
  for (open, close, _) <- MermaidShapes.brackets do staysEmpty(s"A$open\" \"$close")

  // A node in a link: the printer gives a node a line of its own only when it needs one.
  staysEmpty("A[\" \"] --> B")
  staysEmpty("B --> A[\" \"]")

  // A shape with no bracket form: the shape data.
  staysEmpty("A@{ shape: doc, label: \" \" }")
  staysEmpty("A@{ shape: doc, label: \" \" }", "A --> B")

  // The shape data of a shape with a bracket form. Mermaid gives a label of spaces, and the printer writes the brackets.
  staysEmpty("A@{ shape: rect, label: \" \" }")
  staysEmpty("A@{ shape: rounded, label: \"  \" }")
  staysEmpty("A@{ shape: diam, label: \" \" }", "A --> B")

  // An image node. Mermaid gives an image with no label an empty text.
  staysEmpty("A@{ img: \"i.png\", label: \" \" }")
  staysEmpty("A@{ img: \"i.png\" }", "A --> B")

  staysEmpty("A[\" \"]:::c")
  staysEmpty("subgraph G", "A[\" \"]", "end")

  /** The text of the graph with the one node `id`, and the graph that real Mermaid reads from it. */
  private def printed(id: String, attrs: Attributes): Future[(String, ViewerGraph)] =
    val nodeId = NodeId(id)
    val graph  = ViewerGraph(ViewerGraphElements(nodes = VectorMap(nodeId -> ViewerNode.nodeNoDefaults(nodeId, attrs))))
    val text   = MermaidPrinter.graphToText(graph, omitInternal = false)
    read(text).map(text -> _)

  // A DOT graph can have such a node: `"my node" [label=""]`. Mermaid cannot use the id, thus the printer gives a new id.
  for shape <- Seq("box", "note", "record") do
    test(s"an empty label of a $shape stays empty when the node gets a new id"):
      printed("my node", Attributes.of("label" -> "", "shape" -> shape)).map: (text, after) =>
        check(after.nodes.size == 1, s"the nodes are ${after.nodes.keySet}. The text:\n$text")
        check(
          after.nodes.values.forall(_.attributes.get(Label).exists(_.toString.isBlank)),
          s"the labels are ${after.nodes.values.map(_.attributes.get(Label))}. The text:\n$text"
        )

  test("a node with no label still shows its id"):
    for
      (plain, a)     <- printed("A", Attributes.empty)
      (renamed, b)   <- printed("my node", Attributes.empty)
    yield
      check(labelOf(a, "A").isEmpty, s"A has the label ${labelOf(a, "A")}. The text:\n$plain")
      check(
        b.nodes.values.map(_.attributes.get(Label).map(_.toString)).toList == List(Some("my node")),
        s"the labels are ${b.nodes.values.map(_.attributes.get(Label))}. The text:\n$renamed"
      )
