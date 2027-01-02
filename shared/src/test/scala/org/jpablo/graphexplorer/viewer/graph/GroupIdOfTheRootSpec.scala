package org.jpablo.graphexplorer.viewer.graph

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{SimpleGraph, toViewerGraph}
import org.jpablo.graphexplorer.viewer.backends.mermaid.{MermaidFlowchartParser, toViewerGraph as mermaidToViewerGraph}
import org.jpablo.graphexplorer.viewer.inspector.{Focus, FocusPath}
import org.jpablo.graphexplorer.viewer.models.*
import org.jpablo.graphexplorer.viewer.selection.{ElementKind, SelectByKind}
import org.jpablo.graphexplorer.viewer.settings.GraphFacts
import upickle.default.read

/** A group with the id `G`, or with the name of its graph, is a group. It is not the root graph.
  *
  * A DOT cluster `cluster_G` has the group id `G`, and a cluster `cluster_web` of `digraph web` has the id of its graph.
  * The reader gives the id `mermaid` to each Mermaid graph. Each test reads such a graph with the reader of the app.
  */
class GroupIdOfTheRootSpec extends FunSuite:

  private def graph(source: String): ViewerGraph =
    if source.startsWith("flowchart") then
      MermaidFlowchartParser.parse(source).fold(e => fail(s"setup: could not read $source: $e"), mermaidToViewerGraph)
    else
      val json = ScalaGraphviz.structureJson(source).fold(e => fail(s"setup: could not read $source: $e"), identity)
      toViewerGraph(read[SimpleGraph](json))

  private val fixtures: Vector[(String, GroupId)] = Vector(
    "digraph payments { subgraph cluster_G { a; b } c -> a }"             -> GroupId("G"),
    "digraph G { subgraph cluster_G { a; b } c -> a }"                    -> GroupId("G"),
    "digraph web { subgraph cluster_web { a; b } c -> a }"                -> GroupId("web"),
    "digraph web { subgraph cluster_o { subgraph cluster_web { a; b } } c -> a }" -> GroupId("web"),
    "flowchart LR\n subgraph G\n a\n b\n end\n c --> a\n"                 -> GroupId("G"),
    "flowchart LR\n subgraph mermaid\n a\n b\n end\n c --> a\n"           -> GroupId("mermaid")
  )

  for (source, id) <- fixtures do
    val name = source.linesIterator.map(_.trim).mkString("; ")
    test(s"the reader makes no group for the root graph: $name"):
      val g = graph(source)
      assert(g.groups.contains(id), s"${g.groups.keySet}")
      assertEquals(g.groups.size, source.split("subgraph").length - 1)

    test(s"the focus path has the group as a step: $name"):
      val g = graph(source)
      assertEquals(FocusPath.follow(g, FocusPath.diagram, Set(id)).focus, Focus.Element(id))
      assert(FocusPath.at(Focus.Element(NodeId("a"))).steps(g).contains(Focus.Element(id)))

    test(s"the selection of all the groups has the group: $name"):
      val g = graph(source)
      assertEquals(SelectByKind.idsForGraph(g, ElementKind.Groups), ElementIds(g.groupIds))
      assert(SelectByKind.optionsForGraph(g).map(_.label).contains(s"Groups (${g.groups.size})"))

    test(s"the facts of the graph count the group: $name"):
      val g     = graph(source)
      val open  = GraphFacts.of(g, g, ElementIds(), Set.empty)
      assert(open.groups && open.expandedGroups && !open.collapsedGroups, s"$open")
      val closed = GraphFacts.of(g, g.toVisibleGraph(collapsedGroups = g.groupIds), ElementIds(), g.groupIds)
      assert(closed.groups && closed.collapsedGroups && !closed.expandedGroups, s"$closed")
      assert(GraphFacts.of(g, g, ElementIds(Set(id)), Set.empty).hidden)
