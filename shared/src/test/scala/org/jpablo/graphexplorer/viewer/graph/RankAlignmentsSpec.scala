package org.jpablo.graphexplorer.viewer.graph

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.Graphviz
import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.simplegraph.{SimpleGraph, toViewerGraph}
import org.jpablo.graphexplorer.viewer.backends.mermaid.{MermaidFlowchartParser, toViewerGraph as toMermaidViewerGraph}
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Label
import org.jpablo.graphexplorer.viewer.models.{ElementIds, GroupId, NodeId}
import upickle.default.read

class RankAlignmentsSpec extends FunSuite:
  private def parse(text: String): ViewerGraph =
    Graphviz.structureJson(text).fold(fail(_), json => toViewerGraph(read[SimpleGraph](json)))

  private def roundTrip(graph: ViewerGraph): ViewerGraph =
    parse(ViewerGraph.viewerGraphToText(graph, omitInternal = true))

  private def nodes(names:    String*): Set[NodeId]   = names.map(NodeId(_)).toSet
  private def sameRank(names: String*): RankAlignment = RankAlignment(RankPlacement.Same, nodes(names*))

  test("read overlapping rank subgraphs without taking nodes from their cluster"):
    val graph = parse(
      """digraph {
        |  newrank=true;
        |  subgraph cluster_Tools { a -> b }
        |  { graph [rank=same]; a; c }
        |  { rank=same; c; d }
        |}""".stripMargin
    )
    assertEquals(graph.rankAlignments.values.toSet, Set(sameRank("a", "c"), sameRank("c", "d")))
    assertEquals(graph.membership(NodeId("a")), Some(GroupId("Tools")))
    assertEquals(graph.membership(NodeId("c")), None)
    val written = roundTrip(graph)
    assertEquals(written.rankAlignments, graph.rankAlignments)
    assertEquals(written.memberships, graph.memberships)

  test("create, move and remove alignment members without dropping nodes or arrows"):
    val graph = parse(
      """digraph {
        |  a -> b -> c -> d;
        |  { rank=same; a; b }
        |  { rank=same; c; d }
        |}""".stripMargin
    )
    val target = graph.rankAlignments.find(_._2 == sameRank("a", "b")).get._1
    val moved  = roundTrip(graph.moveToRankAlignment(Some(target), nodes("c")))
    assertEquals(moved.rankAlignments, Map(target -> sameRank("a", "b", "c")))

    val edited = roundTrip(moved.setRankAlignmentMembers(target, nodes("a", "c")))
    assertEquals(edited.rankAlignments, Map(target -> sameRank("a", "c")))
    val removed = roundTrip(edited.removeRankAlignment(target))
    assert(removed.rankAlignments.isEmpty)
    assertEquals(removed.nodeIds, graph.nodeIds)
    assertEquals(removed.arrows.values.map(a => a.source -> a.target).toSet, graph.arrows.values.map(a => a.source -> a.target).toSet)

    val added = roundTrip(removed.addRankAlignment(nodes("a", "d")))
    assertEquals(added.rankAlignments.values.toSet, Set(sameRank("a", "d")))

  // The empty label stops the title of the diagram. No person gave it, thus the removal of the alignment removes the group.
  test("a new alignment has an empty label in DOT, no label in Mermaid, and its removal removes its group"):
    val dot     = parse("digraph { label=Title; a; b }")
    val mermaid = MermaidFlowchartParser.parse("flowchart LR\n  a --> b\n").fold(fail(_), toMermaidViewerGraph)
    for (graph, label) <- List(dot -> Some(""), mermaid -> None) do
      val added = graph.addRankAlignment(nodes("a", "b"))
      val id    = added.rankAlignments.keys.head
      assertEquals(added.groups(id).attributes.get(Label).map(_.toString), label)
      assertEquals(added.removeRankAlignment(id).groups, graph.groups)

  test("changing the members of a cluster rank keeps the cluster and its arrows"):
    val graph   = parse("digraph { subgraph cluster_Tools { rank=same; color=red; a -> b; c; d } }")
    val cluster = GroupId("Tools")
    val edited  = roundTrip(graph.setRankAlignmentMembers(cluster, nodes("a", "b", "d")))
    assertEquals(edited.rankAlignments.values.toSet, Set(sameRank("a", "b", "d")))
    assertEquals(edited.nodeIds, graph.nodeIds)
    assert(edited.nodeIds.forall(n => edited.membership(n).contains(cluster)))
    assertEquals(edited.elements.arrowMemberships.values.toSet, Set(cluster))
    assertEquals(edited.groups(cluster).attributes, graph.removeRankAlignment(cluster).groups(cluster).attributes)

  test("a visible drawing cannot restore a hidden member through a rank reference"):
    val graph   = parse("digraph { a -> b; { rank=same; a; b; c } }")
    val visible = roundTrip(graph.toVisibleGraph(ElementIds.from(NodeId("c"))))
    assertEquals(visible.nodeIds, nodes("a", "b"))
    assertEquals(visible.rankAlignments.values.toSet, Set(sameRank("a", "b")))

  test("first and last rank references round-trip with their placement and original cluster membership"):
    val graph = parse(
      """digraph {
        |  newrank=true;
        |  subgraph cluster_Tools { a -> b }
        |  subgraph front { rank=min; a }
        |  subgraph back { graph [rank=max]; b; c }
        |}""".stripMargin
    )
    val expected = Map(
      GroupId("front") -> RankAlignment(RankPlacement.First, nodes("a")),
      GroupId("back")  -> RankAlignment(RankPlacement.Last, nodes("b", "c"))
    )
    assertEquals(graph.rankAlignments, expected)
    assert(expected.keys.forall(graph.isLayoutOnlyAlignment))
    assertEquals(graph.membership(NodeId("a")), Some(GroupId("Tools")))
    assertEquals(graph.membership(NodeId("b")), Some(GroupId("Tools")))
    assertEquals(graph.membership(NodeId("c")), None)
    val written = roundTrip(graph)
    assertEquals(written.rankAlignments, expected)
    assertEquals(written.memberships, graph.memberships)

  test("placement can change in place and a last rank stays valid with one member"):
    val graph = roundTrip(parse("digraph { a -> b -> c }").addRankAlignment(nodes("a", "b"), RankPlacement.First))
    val id    = graph.rankAlignments.keys.head
    val last  = roundTrip(graph.setRankAlignmentPlacement(id, RankPlacement.Last))
    assertEquals(last.rankAlignments, Map(id -> RankAlignment(RankPlacement.Last, nodes("a", "b"))))
    val one = roundTrip(last.setRankAlignmentMembers(id, nodes("b")))
    assertEquals(one.rankAlignments, Map(id -> RankAlignment(RankPlacement.Last, nodes("b"))))
    assertEquals(one.setRankAlignmentPlacement(id, RankPlacement.Same), one)
    val moved = roundTrip(one.moveToRankAlignment(None, nodes("b"), RankPlacement.First))
    assertEquals(moved.rankAlignments.values.toSet, Set(RankAlignment(RankPlacement.First, nodes("b"))))
    assertEquals(moved.nodeIds, graph.nodeIds)
    assertEquals(moved.arrows.values.map(a => a.source -> a.target).toSet, graph.arrows.values.map(a => a.source -> a.target).toSet)
