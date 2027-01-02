package org.jpablo.graphexplorer.viewer.graph

import munit.FunSuite
import org.jpablo.graphexplorer.viewer.backends.mermaid.{MermaidFlowchartParser, toViewerGraph as toMermaidViewerGraph}
import org.jpablo.graphexplorer.viewer.backends.mermaid.MermaidAttrKeys.MermaidGraphId
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Label
import org.jpablo.graphexplorer.viewer.models.*
import org.jpablo.graphexplorer.viewer.models.ViewerGroup.{group, groupWithId}
import org.jpablo.graphexplorer.viewer.models.ViewerNode.nodeWithId

import scala.collection.immutable.VectorMap

class GroupsOpsSpec extends FunSuite:

  val rootId    = ViewerGraphElements.defaultRootId
  val rootGroup = group(rootId)

  val g            = rootId
  val initialGroup = groupWithId(g)

  val a = NodeId("a")
  val b = NodeId("b")
  val c = NodeId("c")

  test("membersInOrder gives the groups and then the nodes of each group, in the order of the source") {
    val (g1, g2, g3) = (GroupId("g1"), GroupId("g2"), GroupId("g3"))
    // Nine nodes: a hash map with more than four entries does not keep the order.
    val nodes = Vector("z", "y", "x", "w", "v", "u", "t", "s", "r").map(NodeId(_))
    val graph = ViewerGraph(
      ViewerGraphElements(
        nodes = VectorMap.from(nodes.map(nodeWithId(_))),
        groups = VectorMap(groupWithId(g1), groupWithId(g2), groupWithId(g3)),
        memberships = Map(g3 -> g1) ++ nodes.take(7).map(_ -> g1) + (nodes(7) -> g2)
      )
    )
    assertEquals(
      graph.membersInOrder,
      Map[Option[GroupId], Vector[GroupMemberId]](
        None     -> Vector(g1, g2, nodes(8)),
        Some(g1) -> (g3 +: nodes.take(7)),
        Some(g2) -> Vector(nodes(7))
      )
    )
  }

  test("moveToNewGroup (without name) should create a new group with elements") {
    val graph = ViewerGraph(ViewerGraphElements(nodes = VectorMap(nodeWithId(a), nodeWithId(b), nodeWithId(c))))
    // sanity check
    assert(graph.groups == Map.empty)
    assert(graph.memberships.isEmpty)

    // Move elements to a new group with a label
    val updatedGraph = graph.moveToNewGroup(ElementIds.from(a))

    val newGroupId = updatedGraph.membership(a).get
    val newGroup =
      newGroupId -> group(newGroupId, Attributes.of(Label -> ""))

    val expected =
      ViewerGraph.minimal.modifyElements.using(
        _.copy(
          nodes = VectorMap(nodeWithId(a), nodeWithId(b), nodeWithId(c)),
          memberships = VectorMap(a -> newGroupId),
          groups = Map(newGroup)
        )
      )
    assertEquals(updatedGraph, expected, "The graph should be updated with the new group and memberships")
  }

  // The owner decided on 2027-01-01: a new Mermaid group with no typed title shows its id. A DOT group with no label
  // shows the label of its parent or of the diagram, thus a new DOT group has an empty label.
  test("moveToNewGroup with no title gives no label in a Mermaid graph, and an empty label in a DOT graph") {
    def labelOfNew(graph: ViewerGraph, label: String) =
      val after = graph.moveToNewGroup(label, a)
      (after.groupIds -- graph.groupIds).headOption.map(id => after.groups(id).attributes.get(Label).map(_.toString))
    def nodesWith(attributes: (String, String)*) =
      ViewerGraphElements(nodes = VectorMap(nodeWithId(a, attributes*), nodeWithId(b, attributes*)))
    val mermaid = ViewerGraph(nodesWith(), id = MermaidGraphId)
    val dot     = ViewerGraph(nodesWith("_gvid" -> "1"), id = "G")
    // A DOT graph can have the name `mermaid`. The load of a DOT text gives a `_gvid` to each node.
    val dotWithTheName = ViewerGraph(nodesWith("_gvid" -> "1"), id = MermaidGraphId)

    assertEquals(labelOfNew(mermaid, ""), Some(None))
    assertEquals(labelOfNew(dot, ""), Some(Some("")))
    assertEquals(labelOfNew(dotWithTheName, ""), Some(Some("")))
    for graph <- List(mermaid, dot, dotWithTheName) do assertEquals(labelOfNew(graph, "T"), Some(Some("T")))
  }

  // "Copy as DOT", a change of the format and the Graphviz drawing write the DOT text of a Mermaid graph. A DOT cluster
  // with no label shows the label of the diagram, and Mermaid shows the id.
  test("the DOT text of a Mermaid graph gives a group with no label its id as the label") {
    def dotLabels(graph: ViewerGraph) =
      val text = ViewerGraph.viewerGraphToText(graph, omitInternal = true)
      text.linesIterator.map(_.trim.stripSuffix(",")).filter(l => l.startsWith("subgraph") || l.startsWith("label=")).toList
    def mermaid(head: String) =
      MermaidFlowchartParser
        .parse(s"---\ntitle: Title\n---\nflowchart LR\n  $head\n    a\n  end\n  b\n")
        .fold(fail(_), toMermaidViewerGraph)

    val title = "label=\"Title\""
    assertEquals(dotLabels(mermaid("subgraph A")), List(title, "subgraph \"cluster_A\" {", "label=\"A\""))
    assertEquals(dotLabels(mermaid("subgraph A[\" \"]")), List(title, "subgraph \"cluster_A\" {", "label=\"\""))
    assertEquals(
      dotLabels(mermaid("subgraph A[T]").moveToNewGroup("", b)),
      List(title, "subgraph \"cluster_A\" {", "label=\"T\"", "subgraph \"cluster_g1\" {", "label=\"g1\"")
    )
    // In a DOT graph, the group has no label in the text either.
    val dot = mermaid("subgraph A").copy(id = "G")
    assertEquals(dotLabels(dot), List(title, "subgraph \"cluster_A\" {"))
  }

  test("moveToNewGroup should create a new group and add elements to it") {
    val graph = ViewerGraph(ViewerGraphElements(nodes = VectorMap(nodeWithId(a), nodeWithId(b), nodeWithId(c))))
    // sanity check
    assert(graph.groups == Map.empty)
    assert(graph.memberships.isEmpty)

    // Add elements to a new group with a label
    val updatedGraph = graph.moveToNewGroup("New Group", a, b)

    val newGroupId = updatedGraph.membership(a).get
    val newGroup =
      newGroupId -> group(newGroupId, Attributes.of(Label -> "New Group"))

    val expected =
      ViewerGraph.minimal.modifyElements.using(
        _.copy(
          nodes = VectorMap(nodeWithId(a), nodeWithId(b), nodeWithId(c)),
          memberships = VectorMap(a -> newGroupId, b -> newGroupId),
          groups = Map(newGroup)
        )
      )
    assertEquals(updatedGraph, expected, "The graph should be updated with the new group and memberships")
  }

  test("moveToNewGroup should add the new group to a common parent when elements share a parent") {
    val graphWithGroup =
      ViewerGraph(ViewerGraphElements(nodes = VectorMap(nodeWithId(a), nodeWithId(b), nodeWithId(c))))
        .moveToNewGroup("Parent group", a, b)

    val parentGroup = graphWithGroup.membership(a).get

    // Add elements to a new group
    val updatedGraph = graphWithGroup.moveToNewGroup("Nested Group", a, b)

    // Verify the new group was created
    val newGroup = updatedGraph.membership(a).get
    assertEquals(updatedGraph.memberships(b), newGroup, "Both nodes should be in the same group")

    // Verify the new group is a child of group1
    assertEquals(updatedGraph.memberships(newGroup), parentGroup, "New group should be a child of group1")
  }

  test("moveToGroup should move nodes to an existing group") {
    // Create a graph with nodes and a group
    val graph          = ViewerGraph(ViewerGraphElements(nodes = VectorMap(nodeWithId(a), nodeWithId(b), nodeWithId(c))))
    val graphWithGroup = graph.moveToNewGroup("Group 1", c)
    val groupId        = graphWithGroup.membership(c).get

    // Move nodes to the existing group
    val updatedGraph = graphWithGroup.moveToGroup(groupId, Seq(a, b))

    // Verify nodes were moved to the group
    val expected = Map[GroupMemberId, GroupId](a -> groupId, b -> groupId, c -> groupId)
    assertEquals(updatedGraph.memberships, expected, "All nodes should be in the group")
  }

  test("ungroupSelection should move elements to their grandparent group") {
    // Create a nested group structure
    val graph =
      ViewerGraph(ViewerGraphElements(nodes = VectorMap(nodeWithId(a), nodeWithId(b), nodeWithId(c))))
        .moveToNewGroup("Parent Group", a, b, c)

    val parentGroupId = graph.membership(a).get

    val graphWithNestedGroup = graph.moveToNewGroup("Nested Group", a, b)
    val nestedGroupId        = graphWithNestedGroup.membership(a).get

    assertEquals(
      graphWithNestedGroup.memberships,
      Map[GroupMemberId, GroupId](a -> nestedGroupId, b -> nestedGroupId) ++ Map(c -> parentGroupId, nestedGroupId -> parentGroupId),
      "Verify initial group structure"
    )

    // Ungroup selection
    val updatedGraph = graphWithNestedGroup.ungroupSelection(ElementIds.from(a, b))

    // Verify nodes were moved to parent group and empty nested group was removed
    assertEquals(
      updatedGraph.memberships,
      Map[GroupMemberId, GroupId](a -> parentGroupId, b -> parentGroupId, c -> parentGroupId),
      "Nodes a, b should be moved to parent group and empty nested group should be removed"
    )
    
    // Verify the empty nested group was removed
    assert(!updatedGraph.groups.contains(nestedGroupId), "Empty nested group should be automatically removed")
  }

  test("getDirectChildren should return direct children of a group") {
    // Create a nested group structure
    val graph                = ViewerGraph(ViewerGraphElements(nodes = VectorMap(nodeWithId(a), nodeWithId(b), nodeWithId(c))))
    val graphWithParentGroup = graph.moveToNewGroup("Parent Group", a, b, c)
    val parentGroupId        = graphWithParentGroup.membership(a).get

    val graphWithNestedGroup = graphWithParentGroup.moveToNewGroup("Nested Group", a, b)
    val nestedGroupId        = graphWithNestedGroup.membership(a).get

    // Get direct children of parent group
    val parentGroupChildren = graphWithNestedGroup.getDirectChildren(Set(parentGroupId))

    // Verify direct children
    assertEquals(
      parentGroupChildren,
      Set(c, nestedGroupId),
      "Direct children of parent group should be c and nested group"
    )
  }

  test("getDirectChildren should include elements without explicit membership when root group is specified") {
    // Create a graph with some nodes in groups and some not
    val graph        = ViewerGraph(ViewerGraphElements(nodes = VectorMap(nodeWithId(a), nodeWithId(b), nodeWithId(c))))
    val updatedGraph = graph.moveToNewGroup("Group 1", a, b)

    // Get direct children of root group
    val rootChildren = updatedGraph.getRootChildren

    // Verify direct children of root
    val group1 = updatedGraph.membership(a).get
    assertEquals(rootChildren, Set(c, group1), "Direct children of root group should include c and group containing a")
    assertEquals(updatedGraph.membership(c), None, "Node b should not be included as it is in a group")
    assertEquals(updatedGraph.membership(group1), None, "Node b should not be included as it is in a group")
  }

  test("getAllChildren should return all nested children of a group") {
    // Create a nested group structure
    val graph                = ViewerGraph(ViewerGraphElements(nodes = VectorMap(nodeWithId(a), nodeWithId(b), nodeWithId(c))))
    val graphWithParentGroup = graph.moveToNewGroup("Parent Group", a, b, c)
    val parentGroupId        = graphWithParentGroup.membership(a).get

    val graphWithNestedGroup = graphWithParentGroup.moveToNewGroup("Nested Group", a, b)
    val nestedGroupId        = graphWithNestedGroup.membership(a).get

    // Get all children of parent group
    val allChildren = graphWithNestedGroup.getAllChildren(Set(parentGroupId))

    // Verify all children
    assertEquals(allChildren, Set(a, b, c, nestedGroupId))
  }

  test("getEmptyGroups should identify groups with no children") {
    // Create a graph with nodes
    val graph = ViewerGraph(ViewerGraphElements(nodes = VectorMap(nodeWithId(a), nodeWithId(b), nodeWithId(c))))
    
    // Create a group with nodes
    val graphWithGroup = graph.moveToNewGroup("Group with nodes", a, b)
    val groupWithNodes = graphWithGroup.membership(a).get
    
    // Manually create an empty group
    val emptyGroupId = GroupId("empty_group")
    val emptyGroup = group(emptyGroupId, Attributes.of(Label -> "Empty Group"))
    val graphWithEmptyGroup = graphWithGroup.modifyElements.using(_.copy(
      groups = graphWithGroup.groups + (emptyGroupId -> emptyGroup)
    ))
    
    // Test getEmptyGroups
    val emptyGroups = graphWithEmptyGroup.getEmptyGroups()
    
    assertEquals(emptyGroups, Set(emptyGroupId), "Only the empty group should be identified as empty")
    assert(!emptyGroups.contains(groupWithNodes), "Group with nodes should not be considered empty")
  }

  test("removeEmptyGroups should remove groups with no children") {
    // Create a graph with nodes
    val graph = ViewerGraph(ViewerGraphElements(nodes = VectorMap(nodeWithId(a), nodeWithId(b), nodeWithId(c))))
    
    // Create a group with nodes
    val graphWithGroup = graph.moveToNewGroup("Group with nodes", a, b)
    val groupWithNodes = graphWithGroup.membership(a).get
    
    // Manually create an empty group
    val emptyGroupId = GroupId("empty_group")
    val emptyGroup = group(emptyGroupId, Attributes.of(Label -> "Empty Group"))
    val graphWithEmptyGroup = graphWithGroup.modifyElements.using(_.copy(
      groups = graphWithGroup.groups + (emptyGroupId -> emptyGroup)
    ))
    
    // Remove empty groups
    val cleanedGraph = graphWithEmptyGroup.removeEmptyGroups()
    
    // Verify empty group was removed
    assert(!cleanedGraph.groups.contains(emptyGroupId), "Empty group should be removed")
    assert(cleanedGraph.groups.contains(groupWithNodes), "Group with nodes should remain")
    assertEquals(cleanedGraph.memberships, graphWithGroup.memberships, "Memberships should remain unchanged")
  }

  test("removeEmptyGroups should recursively remove empty groups") {
    // Create a graph with nodes
    val graph = ViewerGraph(ViewerGraphElements(nodes = VectorMap(nodeWithId(a))))
    
    // Create a nested structure: parent -> child -> node a
    val graphWithChild = graph.moveToNewGroup("Child Group", a)
    val childGroupId = graphWithChild.membership(a).get
    
    val graphWithParent = graphWithChild.moveToNewGroup("Parent Group", childGroupId)
    val parentGroupId = graphWithParent.membership(childGroupId).get
    
    // Verify initial structure
    assertEquals(graphWithParent.memberships, Map[GroupMemberId, GroupId](
      a -> childGroupId,
      childGroupId -> parentGroupId
    ))
    
    // Remove node a, which should make child group empty, which should then make parent group empty
    val graphAfterRemoval = graphWithParent.removeElements(ElementIds.from(a))
    
    // Verify both empty groups were removed
    assert(!graphAfterRemoval.groups.contains(childGroupId), "Child group should be removed after node removal")
    assert(!graphAfterRemoval.groups.contains(parentGroupId), "Parent group should be removed after child group removal")
    assertEquals(graphAfterRemoval.memberships, Map.empty[GroupMemberId, GroupId], "All memberships should be removed")
  }

  test("removeElements should automatically clean up empty groups") {
    // Create a graph with a group containing one node
    val graph = ViewerGraph(ViewerGraphElements(nodes = VectorMap(nodeWithId(a), nodeWithId(b))))
    val graphWithGroup = graph.moveToNewGroup("Single Node Group", a)
    val groupId = graphWithGroup.membership(a).get
    
    // Verify initial state
    assert(graphWithGroup.groups.contains(groupId), "Group should exist initially")
    assertEquals(graphWithGroup.memberships(a), groupId, "Node should be in the group")
    
    // Remove the node
    val updatedGraph = graphWithGroup.removeElements(ElementIds.from(a))
    
    // Verify the group was automatically removed
    assert(!updatedGraph.groups.contains(groupId), "Empty group should be automatically removed")
    assert(!updatedGraph.nodes.contains(a), "Node should be removed")
    assert(!updatedGraph.memberships.contains(a), "Node membership should be removed")
    assertEquals(updatedGraph.nodes, Map(b -> nodeWithId(b)._2), "Other nodes should remain")
  }

  test("ungroupSelection should automatically clean up empty groups") {
    // Create a nested group structure where ungrouping will leave a group empty
    val graph = ViewerGraph(ViewerGraphElements(nodes = VectorMap(nodeWithId(a), nodeWithId(b))))
    
    // Create parent group with both nodes
    val graphWithParent = graph.moveToNewGroup("Parent Group", a, b)
    val parentGroupId = graphWithParent.membership(a).get
    
    // Create child group with only node a
    val graphWithChild = graphWithParent.moveToNewGroup("Child Group", a)
    val childGroupId = graphWithChild.membership(a).get
    
    // Verify initial state
    assertEquals(graphWithChild.memberships, Map[GroupMemberId, GroupId](
      a -> childGroupId,
      b -> parentGroupId,
      childGroupId -> parentGroupId
    ))
    
    // Ungroup node a, which should leave child group empty
    val updatedGraph = graphWithChild.ungroupSelection(ElementIds.from(a))
    
    // Verify the empty child group was automatically removed
    assert(!updatedGraph.groups.contains(childGroupId), "Empty child group should be automatically removed")
    assertEquals(updatedGraph.memberships, Map[GroupMemberId, GroupId](
      a -> parentGroupId,
      b -> parentGroupId
    ), "Node a should be moved to parent group and child group should be removed")
  }

  // `ungroupSelection` called `removeEmptyGroups()`, which removes EACH empty
  // group of the graph. Thus an empty group that the ungroup did not touch,
  // for example an empty legend cluster, also went out of the file.
  test("ungroupSelection keeps an empty group that the ungroup did not empty") {
    val graph = ViewerGraph(ViewerGraphElements(nodes = VectorMap(nodeWithId(a), nodeWithId(b))))
      .moveToNewGroup("Services", a, b)
    val services = graph.membership(a).get

    val legend = GroupId("cluster_legend")
    val withLegend = graph.modifyElements.using(_.copy(
      groups = graph.groups + (legend -> group(legend, Attributes.of(Label -> "Legend")))
    ))

    val updatedGraph = withLegend.ungroupSelection(ElementIds.from(a, b))

    assert(!updatedGraph.groups.contains(services), "the ungroup empties this group, so it goes away")
    assert(updatedGraph.groups.contains(legend), "the ungroup did not touch this group, so it must stay")
  }

  /** A graph with the group "Services" (a, b), the node c, and an empty group
    * `legend` that no operation below names.
    */
  private def withEmptyLegend(): (ViewerGraph, GroupId, GroupId) =
    val graph = ViewerGraph(ViewerGraphElements(nodes = VectorMap(nodeWithId(a), nodeWithId(b), nodeWithId(c))))
      .moveToNewGroup("Services", a, b)
    val services = graph.membership(a).get
    val legend   = GroupId("cluster_legend")
    val withLegend = graph.modifyElements.using(_.copy(
      groups = graph.groups + (legend -> group(legend, Attributes.of(Label -> "Legend")))
    ))
    (withLegend, services, legend)

  // `removeElements` and `moveToNewGroup` called `removeEmptyGroups()`, which
  // removes EACH empty group of the graph. The reader now keeps an empty DOT
  // cluster as a group (`EmptySubgraphSpec`), so a delete or a new group in
  // the desktop or in `gx group` removed an empty legend from the file.
  test("removeElements keeps an empty group that the removal did not empty") {
    val (graph, services, legend) = withEmptyLegend()
    val updatedGraph = graph.removeElements(ElementIds.from(a, b))
    assert(!updatedGraph.groups.contains(services), "the removal empties this group, so it goes away")
    assert(updatedGraph.groups.contains(legend), "the removal did not touch this group, so it must stay")
  }

  test("moveToNewGroup keeps an empty group that the move did not empty") {
    // a and b come from two groups. Thus the new group goes to the root, and
    // the move empties both former groups. (Members with one common parent
    // put the new group into that parent, which then is not empty.)
    val graph = ViewerGraph(ViewerGraphElements(nodes = VectorMap(nodeWithId(a), nodeWithId(b), nodeWithId(c))))
      .moveToNewGroup("First", a)
      .moveToNewGroup("Second", b)
    val first  = graph.membership(a).get
    val second = graph.membership(b).get
    val legend = GroupId("cluster_legend")
    val withLegend = graph.modifyElements.using(_.copy(
      groups = graph.groups + (legend -> group(legend, Attributes.of(Label -> "Legend")))
    ))

    val updatedGraph = withLegend.moveToNewGroup("Moved", a, b)

    assert(!updatedGraph.groups.contains(first), "the move empties this group, so it goes away")
    assert(!updatedGraph.groups.contains(second), "the move empties this group, so it goes away")
    assert(updatedGraph.groups.contains(legend), "the move did not touch this group, so it must stay")
  }

  test("moveToNewGroup should create nested structure when moving nodes within a group") {
    // Create a group with one node, then move that node to a new group
    val graph = ViewerGraph(ViewerGraphElements(nodes = VectorMap(nodeWithId(a), nodeWithId(b))))
    val graphWithGroup = graph.moveToNewGroup("Original Group", a)
    val originalGroupId = graphWithGroup.membership(a).get
    
    // Move node to a new group, which should create a nested structure
    val updatedGraph = graphWithGroup.moveToNewGroup("New Group", a)
    val newGroupId = updatedGraph.membership(a).get
    
    // Verify the new group is nested within the original group
    assertEquals(updatedGraph.memberships(newGroupId), originalGroupId, "New group should be nested in original group")
    assertEquals(updatedGraph.memberships(a), newGroupId, "Node should be in the new group")
    
    // Verify original group now contains the new group instead of the node
    assertEquals(updatedGraph.getDirectChildren(Set(originalGroupId)), Set[GroupMemberId](newGroupId), "Original group should contain the new group")
  }

  test("moveToNewGroup should clean up empty groups when moving all nodes from different groups") {
    // Create two separate groups with one node each
    val graph = ViewerGraph(ViewerGraphElements(nodes = VectorMap(nodeWithId(a), nodeWithId(b), nodeWithId(c))))
    val graphWithGroupA = graph.moveToNewGroup("Group A", a)
    val groupAId = graphWithGroupA.membership(a).get
    
    val graphWithGroupB = graphWithGroupA.moveToNewGroup("Group B", b) 
    val groupBId = graphWithGroupB.membership(b).get
    
    // Move both nodes to a new group at root level, which should leave original groups empty
    val updatedGraph = graphWithGroupB.moveToNewGroup("Combined Group", a, b)
    val combinedGroupId = updatedGraph.membership(a).get
    
    // Verify original groups were removed since they became empty
    assert(!updatedGraph.groups.contains(groupAId), "Group A should be removed after moving its only node")
    assert(!updatedGraph.groups.contains(groupBId), "Group B should be removed after moving its only node") 
    
    // Verify new group exists at root level and contains both nodes
    assert(updatedGraph.groups.contains(combinedGroupId), "Combined group should exist")
    assertEquals(updatedGraph.membership(combinedGroupId), None, "Combined group should be at root level")
    assertEquals(updatedGraph.memberships(a), combinedGroupId, "Node a should be in combined group")
    assertEquals(updatedGraph.memberships(b), combinedGroupId, "Node b should be in combined group")
  }

  test("moveToNewGroup should generate sequential group IDs (g1, g2, g3, etc.)") {
    val graph = ViewerGraph(ViewerGraphElements(nodes = VectorMap(nodeWithId(a), nodeWithId(b), nodeWithId(c))))
    
    // Create first group - should get ID "g1"
    val graph1 = graph.moveToNewGroup(ElementIds.from(a), AttrValue("First Group"))
    val groupId1 = graph1.membership(a).get
    assertEquals(groupId1.value, "g1", "First group should have ID 'g1'")
    
    // Create second group - should get ID "g2" 
    val graph2 = graph1.moveToNewGroup(ElementIds.from(b), AttrValue("Second Group"))
    val groupId2 = graph2.membership(b).get
    assertEquals(groupId2.value, "g2", "Second group should have ID 'g2'")
    
    // Create third group - should get ID "g3"
    val graph3 = graph2.moveToNewGroup(ElementIds.from(c), AttrValue("Third Group"))
    val groupId3 = graph3.membership(c).get
    assertEquals(groupId3.value, "g3", "Third group should have ID 'g3'")
  }
