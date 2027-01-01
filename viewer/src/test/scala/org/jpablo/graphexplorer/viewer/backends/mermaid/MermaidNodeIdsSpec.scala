package org.jpablo.graphexplorer.viewer.backends.mermaid

import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.backends.mermaid.RealMermaid.*
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js

/** The graph of the app has the nodes of real Mermaid, and no other node.
  *
  * A canvas edit prints the whole text from the graph. Thus a node that real Mermaid does not have goes into the source
  * of the user.
  */
class MermaidNodeIdsSpec extends FunSuite with LoggedChecks:

  def checkPrefix = "MermaidNodeIdsSpec"

  private def source(statements: String*): String = ("flowchart LR" +: statements).mkString("", "\n", "\n")

  /** The ids of the nodes that the parser of real Mermaid gives (`FlowDB`), with no code of the app in the path.
    * `FlowDB` also has a vertex for a subgraph that a link or a `style` line names. That vertex is not a node.
    */
  private def mermaidNodes(text: String): Future[Set[String]] =
    MermaidBackend.ensureInitialized()
    MermaidBackend.enqueue:
      MermaidJS.mermaidAPI.getDiagramFromText(text).toFuture.map: diagram =>
        val db        = diagram.asInstanceOf[js.Dynamic].db
        val vertices  = db.getVertices().asInstanceOf[js.Map[String, js.Any]]
        val subgraphs = db.getSubGraphs().asInstanceOf[js.Array[js.Dynamic]]
        vertices.keys.toSet -- subgraphs.map(_.id.asInstanceOf[String])

  /** The ids of the nodes of the app. The graph has a node for a group that is the end of an arrow. That node is the
    * group, thus it is not in the result.
    */
  private def appNodes(graph: ViewerGraph): Set[String] =
    graph.nodes.keySet.map(_.value) -- graph.groups.keySet.map(_.value)

  /** The members of the groups that are not a node or a group of the graph. */
  private def membersWithNoElement(graph: ViewerGraph): Set[String] =
    (graph.memberships.keySet -- graph.nodes.keySet -- graph.groups.keySet).map(_.value)

  /** The faults of the graph of the app for `text`, or `None`. Real Mermaid must give the same nodes before and after a
    * canvas edit, and the graph must have the same nodes.
    */
  private def faults(text: String): Future[Option[String]] =
    for
      mermaid <- mermaidNodes(text)
      graph   <- readWithMermaid(text).map(_.get)
      printed  = MermaidPrinter.graphToText(graph, omitInternal = false)
      after   <- mermaidNodes(printed)
    yield
      val app     = appNodes(graph)
      val members = membersWithNoElement(graph)
      Option.unless(app == mermaid && after == mermaid && members.isEmpty):
        s"real Mermaid gives $mermaid, the app gives $app with the members $members that are not an element, and after " +
          s"an edit real Mermaid gives $after. The text:\n$text\nThe text after an edit:\n$printed"

  /** The text has the nodes `expected` in real Mermaid, in the graph of the app, and after a canvas edit. */
  private def nodesOf(name: String, text: String)(expected: String*)(using munit.Location): Unit =
    test(s"$name: the nodes are ${expected.mkString(", ")}"):
      for
        mermaid <- mermaidNodes(text)
        fault   <- faults(text)
      yield
        same(mermaid, expected.toSet, "setup: the nodes of real Mermaid")
        check(fault.isEmpty, fault.getOrElse(""))

  nodesOf("a label of more than one line", source("A[\"first", "B[y]", "last\"]"))("A")
  nodesOf("a `class` line for an id that is not a node", source("A", "class Z c"))("A")
  nodesOf("an `accDescr` block", source("accDescr {", "B[y]", "}", "A"))("A")

  // `FlowDB` lists the value of each statement of a subgraph as a member, also when the statement is not a node.
  nodesOf("the id of a link in a subgraph", source("subgraph S", "A e1@--> B", "e1@{ animate: true }", "end"))("A", "B")
  nodesOf("an `accTitle` line in a subgraph", source("subgraph S", "accTitle: B[y]", "A", "end"))("A")
  nodesOf("an `accDescr` block in a subgraph", source("subgraph S", "accDescr {", "B[y]", "}", "A", "end"))("A")

  test("each pair of statements, at the top level and in a subgraph, gives the nodes of real Mermaid"):
    val statements = Vector(
      "A", "A[x]:::c", "A --> B --> C", "A & B --> C & D", "A e1@--> B", "e1@{ animate: true }", "A@{ shape: circle }",
      "class A,Z c", "class S c", "class e1 c", "style Z fill:#f00", "style S fill:#f00", "click Z href \"u\"",
      "A --> S", "S --> T", "S", "subgraph S\nend", "subgraph S\nA\nend", "subgraph S\nsubgraph T\nend\nend",
      "subgraph S\nsubgraph T\nB\nend\nend", "subgraph T\nS\nend", "subgraph one two\ndirection TB\nA\nend",
      "accTitle: B[y]", "%% B[y]", "A -->|\"x\nB[y]\"| C"
    )
    val texts =
      for
        first  <- statements
        second <- statements
        text   <- Vector(source(first, second), source("subgraph W", first, second, "end"))
      yield text
    oneByOne(texts)(faults).map: results =>
      val found = results.flatten
      check(found.isEmpty, s"${found.size} of ${texts.size} texts have a fault. The first ones:\n${found.take(5).mkString("\n")}")
