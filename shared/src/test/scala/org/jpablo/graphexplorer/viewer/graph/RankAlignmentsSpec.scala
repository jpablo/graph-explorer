package org.jpablo.graphexplorer.viewer.graph

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.Graphviz
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{SimpleGraph, toViewerGraph}
import org.jpablo.graphexplorer.viewer.models.{ElementIds, GroupId, NodeId}
import upickle.default.read

class RankAlignmentsSpec extends FunSuite:
  private def parse(text: String): ViewerGraph =
    Graphviz.structureJson(text).fold(fail(_), json => toViewerGraph(read[SimpleGraph](json)))

  private def roundTrip(graph: ViewerGraph): ViewerGraph =
    parse(ViewerGraph.viewerGraphToText(graph, omitInternal = true))

  private def nodes(names: String*): Set[NodeId] = names.map(NodeId(_)).toSet

  test("read overlapping rank subgraphs without taking nodes from their cluster"):
    val graph = parse(
      """digraph {
        |  newrank=true;
        |  subgraph cluster_Tools { a -> b }
        |  { graph [rank=same]; a; c }
        |  { rank=same; c; d }
        |}""".stripMargin
    )
    assertEquals(graph.sameRankAlignments.values.toSet, Set(nodes("a", "c"), nodes("c", "d")))
    assertEquals(graph.membership(NodeId("a")), Some(GroupId("Tools")))
    assertEquals(graph.membership(NodeId("c")), None)
    val written = roundTrip(graph)
    assertEquals(written.sameRankAlignments, graph.sameRankAlignments)
    assertEquals(written.memberships, graph.memberships)

  test("create, move and remove alignment members without dropping nodes or arrows"):
    val graph = parse(
      """digraph {
        |  a -> b -> c -> d;
        |  { rank=same; a; b }
        |  { rank=same; c; d }
        |}""".stripMargin
    )
    val target = graph.sameRankAlignments.find(_._2 == nodes("a", "b")).get._1
    val moved  = roundTrip(graph.moveToRankAlignment(Some(target), nodes("c")))
    assertEquals(moved.sameRankAlignments, Map(target -> nodes("a", "b", "c")))

    val edited = roundTrip(moved.setRankAlignmentMembers(target, nodes("a", "c")))
    assertEquals(edited.sameRankAlignments, Map(target -> nodes("a", "c")))
    val removed = roundTrip(edited.removeRankAlignment(target))
    assert(removed.sameRankAlignments.isEmpty)
    assertEquals(removed.nodeIds, graph.nodeIds)
    assertEquals(removed.arrows.values.map(a => a.source -> a.target).toSet, graph.arrows.values.map(a => a.source -> a.target).toSet)

    val added = roundTrip(removed.addRankAlignment(nodes("a", "d")))
    assertEquals(added.sameRankAlignments.values.toSet, Set(nodes("a", "d")))

  test("changing the members of a cluster rank keeps the cluster and its arrows"):
    val graph   = parse("digraph { subgraph cluster_Tools { rank=same; color=red; a -> b; c; d } }")
    val cluster = GroupId("Tools")
    val edited  = roundTrip(graph.setRankAlignmentMembers(cluster, nodes("a", "b", "d")))
    assertEquals(edited.sameRankAlignments.values.toSet, Set(nodes("a", "b", "d")))
    assertEquals(edited.nodeIds, graph.nodeIds)
    assert(edited.nodeIds.forall(n => edited.membership(n).contains(cluster)))
    assertEquals(edited.elements.arrowMemberships.values.toSet, Set(cluster))
    assertEquals(edited.groups(cluster).attributes, graph.removeRankAlignment(cluster).groups(cluster).attributes)

  test("a visible drawing cannot restore a hidden member through a rank reference"):
    val graph   = parse("digraph { a -> b; { rank=same; a; b; c } }")
    val visible = roundTrip(graph.toVisibleGraph(ElementIds.from(NodeId("c"))))
    assertEquals(visible.nodeIds, nodes("a", "b"))
    assertEquals(visible.sameRankAlignments.values.toSet, Set(nodes("a", "b")))
