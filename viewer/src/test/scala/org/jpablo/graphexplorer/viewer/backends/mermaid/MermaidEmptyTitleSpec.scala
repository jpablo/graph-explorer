package org.jpablo.graphexplorer.viewer.backends.mermaid

import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.backends.mermaid.RealMermaid.*
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Label
import org.jpablo.graphexplorer.viewer.graph.{ViewerGraph, ViewerGraphElements}
import org.jpablo.graphexplorer.viewer.models.*
import org.scalajs.dom

import scala.collection.immutable.VectorMap
import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** A subgraph with an empty title keeps it in the text that a canvas edit prints.
  *
  * Mermaid draws no title for `subgraph A[" "]`, and it draws the title "A" for `subgraph A`. Thus the printer must not
  * write one in the place of the other. Real Mermaid reads and draws each printed text, as the canvas does. See
  * `MermaidEmptyLabelSpec` for the same rule on a node.
  */
class MermaidEmptyTitleSpec extends FunSuite with LoggedChecks:

  def checkPrefix = "MermaidEmptyTitleSpec"

  private def read(text: String): Future[ViewerGraph] = readWithMermaid(text).map(_.get)

  private def print(graph: ViewerGraph): String = MermaidPrinter.graphToText(graph, omitInternal = false)

  private def flowchart(lines: Seq[String]): String = ("flowchart LR" +: lines.map("  " + _)).mkString("", "\n", "\n")

  /** The label attribute of each group. */
  private def titles(graph: ViewerGraph): Map[String, Option[String]] =
    graph.groups.map((id, group) => id.value -> group.attributes.get(Label).map(_.toString))

  /** The title of each group that Mermaid draws, by the id of the group. */
  private def drawnTitles(svg: dom.svg.SVG, ids: Seq[String]): Map[String, String] =
    val clusters = svg.querySelectorAll("g.cluster").toSeq
    ids.flatMap: id =>
      clusters
        .find(c => c.id == id || c.id.endsWith(s"-$id") || c.getAttribute("data-id") == id)
        .map(c => id -> Option(c.querySelector(".cluster-label")).fold("")(_.textContent.trim))
    .toMap

  /** The groups of `lines` have the titles `expected` in the graph, and also after a print and a second read. */
  private def keepsTitles(name: String)(lines: String*)(expected: (String, String)*)(using munit.Location): Unit =
    test(name):
      val wanted = expected.map((id, title) => id -> Some(title)).toMap
      for
        graph  <- read(flowchart(lines))
        printed = print(graph)
        after  <- read(printed)
      yield
        check(titles(graph) == wanted, s"setup: the titles are ${titles(graph)}")
        check(titles(after) == wanted, s"after an edit, the titles are ${titles(after)}. The text:\n$printed")
        check(after.memberships == graph.memberships, s"the members changed: ${after.memberships}. The text:\n$printed")

  for head <- Seq("""subgraph A[" "]""", """subgraph A["  "]""", "subgraph A[ ]") do
    keepsTitles(s"$head keeps its empty title")(head, "  x --> y", "end")("A" -> "")

  keepsTitles("a subgraph with no title keeps its id as the title")("subgraph A", "  x --> y", "end")("A" -> "A")

  keepsTitles("a nested subgraph keeps its empty title, and its neighbors keep their titles")(
    """subgraph A["T"]""",
    """  subgraph B[" "]""",
    "    x",
    "  end",
    "  subgraph C",
    "    y",
    "  end",
    "end"
  )("A" -> "T", "B" -> "", "C" -> "C")

  keepsTitles("a subgraph with an empty title keeps the title of a nested subgraph")(
    """subgraph A[" "]""",
    "  subgraph B",
    "    x",
    "  end",
    "end"
  )("A" -> "", "B" -> "B")

  keepsTitles("an empty title stays with a link to the subgraph, a style, a class and a direction")(
    """subgraph A[" "]""",
    "  direction TB",
    "  x --> y",
    "end",
    "z --> A",
    "classDef c fill:#eee",
    "class A c",
    "style A stroke:#333"
  )("A" -> "")

  // A text with a `<` gets its labels from a second read (`MermaidSecondRead`).
  keepsTitles("an empty title stays when a label of the text has a tag")(
    """subgraph A[" "]""",
    """  x["List<String>"]""",
    "end",
    "subgraph B",
    "  y",
    "end"
  )("A" -> "", "B" -> "B")

  // The canvas draws the printed text when the view differs from the source, for example with a hidden node.
  test("the drawing of the graph has no title for an empty title, and the id for no title"):
    val text = flowchart(Seq("""subgraph A[" "]""", "  x", "end", "subgraph B", "  y", "end"))
    for
      source <- drawWithMermaid(text).map(_.get)
      graph  <- read(text)
      view   <- MermaidRenderer().graphToSvg(graph).map(_.svg.ref)
    yield
      val wanted = Map("A" -> "", "B" -> "B")
      check(drawnTitles(source, Seq("A", "B")) == wanted, s"setup: Mermaid draws ${drawnTitles(source, Seq("A", "B"))}")
      check(drawnTitles(view, Seq("A", "B")) == wanted, s"the view draws ${drawnTitles(view, Seq("A", "B"))}. The text:\n${print(graph)}")

  /** The text of a graph with the one group `id`, and the titles that real Mermaid reads from it. */
  private def printed(id: String, attrs: Attributes): Future[(String, List[Option[String]])] =
    val (nodeId, groupId) = (NodeId("x"), GroupId(id))
    val graph = ViewerGraph(
      ViewerGraphElements(
        nodes = VectorMap(nodeId -> ViewerNode.nodeNoDefaults(nodeId)),
        groups = Map(groupId -> ViewerGroup.groupNoDefaults(groupId, attrs)),
        memberships = Map(nodeId -> groupId)
      )
    )
    val text = print(graph)
    read(text).map(after => text -> titles(after).values.toList)

  // The reader of `gx` and a new group give such a group. Mermaid cannot use the id `my group`, thus the printer gives a
  // new id, and the old id is the title.
  for (id, attrs, title) <- Seq(
      ("A", Attributes.empty, "A"),
      ("my group", Attributes.empty, "my group"),
      ("A", Attributes.of("label" -> ""), ""),
      ("my group", Attributes.of("label" -> ""), "")
    )
  do
    test(s"the group \"$id\" with ${if attrs.values.isEmpty then "no label" else "an empty label"} has the title \"$title\""):
      printed(id, attrs).map: (text, found) =>
        check(found == List(Some(title)), s"the titles are $found. The text:\n$text")
