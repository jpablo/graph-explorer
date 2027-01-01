package org.jpablo.graphexplorer.viewer.backends.mermaid

import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.backends.mermaid.RealMermaid.*
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The graph of a Mermaid text has the order of the text. The list of the elements shows this order.
  *
  * Two steps can lose the order:
  *   - An immutable `Map` keeps the order of its entries only up to four entries. Thus the texts have more elements.
  *   - Mermaid 11 gives a JavaScript `Map`. A JavaScript object has its number keys first. Thus some ids are numbers.
  *
  * MermaidFlowchartParserSpec and MermaidStateGraphSpec (shared) have the tests that do not need real Mermaid.
  */
class MermaidSourceOrderSpec extends FunSuite with LoggedChecks:

  def checkPrefix = "MermaidSourceOrderSpec"

  private def read(lines: String*): Future[ViewerGraph] = readWithMermaid(lines.mkString("", "\n", "\n")).map(_.get)

  private def nodeIds(graph: ViewerGraph): Vector[String] = graph.nodes.keys.map(_.value).toVector

  private def classNames(graph: ViewerGraph): Vector[String] =
    graph.elements.graphAttributes.values.keys.map(_.value).toVector
      .filter(_.startsWith(MermaidAttrKeys.MermaidClassDefPrefix))
      .map(_.stripPrefix(MermaidAttrKeys.MermaidClassDefPrefix))

  test("the nodes of a flowchart have the order of the source"):
    read("flowchart TD", "  a[Start] --> b([Save]) --> c[(Store)]", "  d(Round) --> e{Ask}").map: graph =>
      same(nodeIds(graph), Vector("a", "b", "c", "d", "e"))

  test("the nodes of a flowchart with a number as the id have the order of the source"):
    read("flowchart TD", "  n --> 2 --> 1", "  m --> 10").map: graph =>
      same(nodeIds(graph), Vector("n", "2", "1", "m", "10"))

  test("the subgraphs and the arrows of a flowchart have the order of the source"):
    val ids = Vector("z", "m", "y", "k", "x", "b")
    val subgraphs = ids.flatMap(id => Vector(s"  subgraph $id", s"    ${id}1", "  end"))
    read(("flowchart TD" +: subgraphs :+ "  x1 --> m1 & k1 & z1 & b1 & y1")*).map: graph =>
      same(graph.membersInOrder(None).map(_.toString), ids)
      same(graph.arrows.values.map(_.target.value).toVector, Vector("m1", "k1", "z1", "b1", "y1"))

  test("the classes of a flowchart and of a state diagram have the order of the source"):
    val names     = Vector("zeta", "beta", "20", "omega", "10", "alpha")
    val classDefs = names.map(name => s"  classDef $name fill:#fff")
    for
      flowchart <- read((Vector("flowchart TD", "  a --> b") ++ classDefs)*)
      state     <- read((Vector("stateDiagram-v2", "  a --> b") ++ classDefs)*)
    yield
      same(classNames(flowchart), names, "flowchart")
      same(classNames(state), names, "state diagram")

  test("the states of a state diagram have the order of the source"):
    read("stateDiagram-v2", "  n --> 2", "  2 --> 1", "  m --> 10", "  a --> n").map: graph =>
      same(nodeIds(graph), Vector("n", "2", "1", "m", "10", "a"))
