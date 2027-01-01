package org.jpablo.graphexplorer.viewer.backends.mermaid

import munit.FunSuite
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{Style, Target, Tooltip, URL}
import org.jpablo.graphexplorer.viewer.models.AttributeId
import org.jpablo.graphexplorer.viewer.models.GroupId
import org.jpablo.graphexplorer.viewer.models.GroupMemberId
import org.jpablo.graphexplorer.viewer.models.NodeId

import scala.collection.immutable.VectorMap

class ToViewerGraphSpec extends FunSuite:

  test("toViewerGraph should preserve classDefs including default and text styles"):
    val mg = MermaidGraph(
      vertices = VectorMap("A" -> MermaidVertex(id = "A", text = "A")),
      classDefs = VectorMap(
        "default" -> MermaidClassDef(
          styles = List("fill:#fafafa", "stroke:#222"),
          textStyles = List("fill:#111")
        ),
        "highlight" -> MermaidClassDef(
          styles = List("fill:#f9f", "stroke:#333")
        )
      )
    )

    val attrs = toViewerGraph(mg).elements.graphAttributes.values

    assertEquals(
      attrs.get(AttributeId("mermaid_classDef_default")).map(_.toString),
      Some("fill:#fafafa,stroke:#222")
    )
    assertEquals(
      attrs.get(AttributeId("mermaid_classDefText_default")).map(_.toString),
      Some("fill:#111")
    )
    assertEquals(
      attrs.get(AttributeId("mermaid_classDef_highlight")).map(_.toString),
      Some("fill:#f9f,stroke:#333")
    )

  test("toViewerGraph should preserve edge style inputs needed for flattening"):
    val mg = MermaidGraph(
      vertices = VectorMap(
        "A" -> MermaidVertex(id = "A", text = "A"),
        "B" -> MermaidVertex(id = "B", text = "B")
      ),
      edges = List(
        MermaidEdge(
          start = "A",
          end = "B",
          stroke = Some("dotted"),
          styles = List("stroke:#f00", "stroke-width:3px"),
          interpolate = Some("basis")
        )
      ),
      defaultEdgeStyle = List("stroke:#00f", "stroke-width:2px"),
      defaultEdgeInterpolate = Some("linear")
    )

    val viewerGraph = toViewerGraph(mg)
    val graphAttrs  = viewerGraph.elements.graphAttributes.values
    val edgeAttrs   = viewerGraph.elements.arrows.values.head.attributes.values

    assertEquals(
      graphAttrs.get(AttributeId("mermaid_linkStyle_default")).map(_.toString),
      Some("stroke:#00f,stroke-width:2px")
    )
    assertEquals(
      graphAttrs.get(AttributeId("mermaid_linkInterpolate_default")).map(_.toString),
      Some("linear")
    )
    assertEquals(
      edgeAttrs.get(AttributeId("mermaid_edgeStyle")).map(_.toString),
      Some("stroke:#f00,stroke-width:3px")
    )
    assertEquals(
      edgeAttrs.get(AttributeId("mermaid_edgeInterpolate")).map(_.toString),
      Some("basis")
    )
    assertEquals(edgeAttrs.get(Style.attrId).map(_.toString), Some("dashed"))

  test("toViewerGraph should preserve Mermaid subgraph classes"):
    val mg = MermaidGraph(
      vertices = VectorMap("A" -> MermaidVertex(id = "A", text = "A")),
      subgraphs = List(
        MermaidSubgraph(
          id = "ClusterA",
          title = Some("Cluster A"),
          nodes = List("A"),
          classes = List("clusterX")
        )
      )
    )

    val groupAttrs = toViewerGraph(mg).elements.groups(GroupId("ClusterA")).attributes.values

    assertEquals(
      groupAttrs.get(AttributeId("mermaid_class")).map(_.toString),
      Some("clusterX")
    )

  // A subgraph that a link, a `style` line or a `:::` names has a vertex too. Mermaid draws the subgraph with the classes
  // of that vertex, and the last class has priority.

  /** The attribute `attrId` of the group `S`, when the subgraph `S` is `subgraph` and has the vertex `vertex`. */
  private def groupAttribute(attrId: AttributeId, subgraph: MermaidSubgraph, vertex: Option[MermaidVertex]): Option[String] =
    val mg = MermaidGraph(
      vertices = VectorMap("A" -> MermaidVertex(id = "A", text = "A"), "B" -> MermaidVertex(id = "B", text = "B")) ++ vertex.map("S" -> _),
      edges = List(MermaidEdge(start = "B", end = "S")),
      subgraphs = List(subgraph)
    )
    toViewerGraph(mg).groups(GroupId("S")).attributes.get(attrId).map(_.toString)

  /** The classes of the group `S`, when the subgraph `S` has the classes `subgraph` and the vertex `vertex`. */
  private def groupClasses(subgraph: List[String], vertex: MermaidVertex): Option[String] =
    groupAttribute(AttributeId("mermaid_class"), MermaidSubgraph(id = "S", nodes = List("A"), classes = subgraph), Some(vertex))

  test("toViewerGraph should give a group the classes that only its vertex has"):
    // B --> S:::c | class S d | subgraph S
    val vertex = MermaidVertex(id = "S", text = "S", classes = List("c", "d"))
    assertEquals(groupClasses(subgraph = Nil, vertex), Some("c d"))

  test("toViewerGraph should put the classes that only the subgraph has before the classes of its vertex"):
    // subgraph S | class S a | class S b | B --> S:::c | class S d
    val vertex = MermaidVertex(id = "S", text = "S", classes = List("c", "d"))
    assertEquals(groupClasses(subgraph = List("a", "b", "d"), vertex), Some("a b c d"))

  test("toViewerGraph should keep the order of the classes of the vertex of a group, with a class that comes again"):
    // subgraph S | class S c | B --> S | class S c | class S d | class S c
    val vertex = MermaidVertex(id = "S", text = "S", classes = List("c", "d", "c"))
    assertEquals(groupClasses(subgraph = List("c", "c", "d", "c"), vertex), Some("c d c"))

  test("toViewerGraph should not give a group the class `clickable` of a link"):
    // `click S href "u"` gives `clickable` to the vertex. It gives `clickable` to the subgraph too, if the subgraph is
    // before that line.
    val vertex = MermaidVertex(id = "S", text = "S", classes = List("c", "clickable"), link = Some("u"))
    assertEquals(groupClasses(subgraph = Nil, vertex), Some("c"))
    assertEquals(groupClasses(subgraph = List("a", "clickable"), vertex), Some("a c"))
    assertEquals(groupClasses(subgraph = List("clickable"), vertex.copy(classes = List("clickable"))), None)

  test("toViewerGraph should give a group the link of its subgraph, or else the link of its vertex"):
    val subgraph     = MermaidSubgraph(id = "S", nodes = List("A"))
    val withLink     = subgraph.copy(link = Some(MermaidClickLink("s", Some("Open s"), Some("_blank"))))
    val vertex       = MermaidVertex(id = "S", text = "S")
    val vertexOfLink = vertex.copy(link = Some("v"), tooltip = Some("Open v"), linkTarget = Some("_self"))
    def link(subgraph: MermaidSubgraph, vertex: Option[MermaidVertex]) =
      List(URL.attrId, Tooltip.attrId, Target.attrId).map(groupAttribute(_, subgraph, vertex))

    assertEquals(link(withLink, None), List(Some("s"), Some("Open s"), Some("_blank")))
    assertEquals(link(withLink, Some(vertex)), List(Some("s"), Some("Open s"), Some("_blank")))
    assertEquals(link(subgraph, Some(vertexOfLink)), List(Some("v"), Some("Open v"), Some("_self")))
    assertEquals(link(subgraph, Some(vertex)), List(None, None, None))
    // The three values come from one link. Thus the tooltip of the vertex is not the tooltip of the subgraph.
    assertEquals(link(subgraph.copy(link = Some(MermaidClickLink("s"))), Some(vertexOfLink)), List(Some("s"), None, None))

  test("toViewerGraph should keep the class `clickable` of a group only when the group has no link"):
    def classes(subgraph: MermaidSubgraph, vertex: Option[MermaidVertex]) = groupAttribute(AttributeId("mermaid_class"), subgraph, vertex)
    val noLink   = MermaidSubgraph(id = "S", nodes = List("A"), classes = List("a", "clickable"))
    val withLink = noLink.copy(link = Some(MermaidClickLink("s")))
    val vertex   = MermaidVertex(id = "S", text = "S", classes = List("c", "clickable"))

    assertEquals(classes(withLink, None), Some("a"))
    assertEquals(classes(withLink, Some(vertex)), Some("a c"))
    assertEquals(classes(noLink, None), Some("a clickable"))
    assertEquals(classes(noLink, Some(vertex)), Some("a c clickable"))

  test("toViewerGraph should key nodes by vertex.id when parser dictionary keys are synthetic"):
    val mg = MermaidGraph(
      vertices = VectorMap(
        "flowchart-A-0" -> MermaidVertex(id = "A", text = "CodeMirror", classes = List("pink")),
        "flowchart-B-0" -> MermaidVertex(id = "B", text = "Parser")
      ),
      edges = List(MermaidEdge(start = "A", end = "B", text = Some("parses"))),
      subgraphs = List(MermaidSubgraph(id = "G1", title = Some("Service Layer"), nodes = List("A", "B"), classes = List("pink")))
    )

    val vg = toViewerGraph(mg)

    assert(vg.nodes.contains(NodeId("A")), "Node A should exist with canonical id")
    assert(vg.nodes.contains(NodeId("B")), "Node B should exist with canonical id")
    assert(!vg.nodes.contains(NodeId("flowchart-A-0")), "Synthetic parser key must not leak as node id")
    assert(!vg.nodes.contains(NodeId("flowchart-B-0")), "Synthetic parser key must not leak as node id")
    assertEquals(vg.nodes(NodeId("A")).attributes.get(AttributeId("label")).map(_.toString), Some("CodeMirror"))
    assertEquals(vg.nodes(NodeId("A")).attributes.get(AttributeId("mermaid_class")).map(_.toString), Some("pink"))
    assertEquals(vg.nodes(NodeId("B")).attributes.get(AttributeId("label")).map(_.toString), Some("Parser"))

  test("toViewerGraph should keep parser dictionary keys when they are the ids referenced by edges/subgraphs"):
    val mg = MermaidGraph(
      vertices = VectorMap(
        "A" -> MermaidVertex(id = "flowchart-A-0", text = "CodeMirror", classes = List("pink")),
        "B" -> MermaidVertex(id = "flowchart-B-0", text = "Parser")
      ),
      edges = List(MermaidEdge(start = "A", end = "B", text = Some("parses"))),
      subgraphs = List(MermaidSubgraph(id = "G1", title = Some("Service Layer"), nodes = List("A", "B"), classes = List("pink")))
    )

    val vg = toViewerGraph(mg)

    assert(vg.nodes.contains(NodeId("A")), "Node A should exist using dictionary key id")
    assert(vg.nodes.contains(NodeId("B")), "Node B should exist using dictionary key id")
    assert(!vg.nodes.contains(NodeId("flowchart-A-0")), "DOM-like vertex ids must not replace referenced graph ids")
    assert(!vg.nodes.contains(NodeId("flowchart-B-0")), "DOM-like vertex ids must not replace referenced graph ids")
    assertEquals(vg.nodes(NodeId("A")).attributes.get(AttributeId("label")).map(_.toString), Some("CodeMirror"))
    assertEquals(vg.nodes(NodeId("A")).attributes.get(AttributeId("mermaid_class")).map(_.toString), Some("pink"))
    assertEquals(vg.nodes(NodeId("B")).attributes.get(AttributeId("label")).map(_.toString), Some("Parser"))

  test("toViewerGraph should convert <br/> in labels to the stored line-break escape"):
    val mg = MermaidGraph(
      vertices = VectorMap(
        "A" -> MermaidVertex(id = "A", text = "line1<br/>line2"),
        "B" -> MermaidVertex(id = "B", text = "B")
      ),
      edges = List(MermaidEdge(start = "A", end = "B", text = Some("up<br>down"))),
      subgraphs = List(MermaidSubgraph(id = "G1", title = Some("Top<br />Bottom"), nodes = List("A")))
    )

    val vg = toViewerGraph(mg)

    // Stored form is DOT-escaped: \n (2 chars) is a line break
    assertEquals(vg.nodes(NodeId("A")).attributes.get(AttributeId("label")).map(_.toString), Some("line1\\nline2"))
    assertEquals(vg.arrows.values.head.attributes.get(AttributeId("label")).map(_.toString), Some("up\\ndown"))
    assertEquals(vg.groups(GroupId("G1")).attributes.get(AttributeId("label")).map(_.toString), Some("Top\\nBottom"))

  test("toViewerGraph should store a verbatim \\n in mermaid text as literal characters, not a line break"):
    val mg = MermaidGraph(
      vertices = VectorMap("A" -> MermaidVertex(id = "A", text = "a\\nb"))
    )

    val vg = toViewerGraph(mg)

    // Mermaid renders a\nb literally, so the stored form must be the escaped literal a\\nb
    assertEquals(vg.nodes(NodeId("A")).attributes.get(AttributeId("label")).map(_.toString), Some("a\\\\nb"))

  test("toViewerGraph should reconstruct nested subgraphs as group-in-group memberships"):
    val mg = MermaidGraph(
      vertices = VectorMap(
        "a" -> MermaidVertex(id = "a", text = "a"),
        "b" -> MermaidVertex(id = "b", text = "b"),
        // mermaid.js also reports subgraph ids as entries in the vertices dictionary
        "G2" -> MermaidVertex(id = "G2", text = "G2")
      ),
      subgraphs = List(
        // Mermaid lists the nested subgraph's id in the parent's member list
        MermaidSubgraph(id = "G1", nodes = List("a", "G2")),
        MermaidSubgraph(id = "G2", nodes = List("b"))
      )
    )

    val vg = toViewerGraph(mg)

    assertEquals(vg.memberships.get(NodeId("a")), Some(GroupId("G1")))
    assertEquals(vg.memberships.get(GroupId("G2")), Some(GroupId("G1")), "child subgraph must be a group member, not a node")
    assertEquals(vg.memberships.get(NodeId("b")), Some(GroupId("G2")))
    assert(!vg.nodes.contains(NodeId("G2")), "child subgraph id must not appear as a node")

  test("toViewerGraph should keep a membership only for a group of the diagram or a node of the graph"):
    val mg = MermaidGraph(
      vertices = VectorMap("a" -> MermaidVertex(id = "a", text = "a")),
      edges = List(MermaidEdge(start = "a", end = "z")),
      subgraphs = List(
        // mermaid.js lists the value of each statement as a member. `e1` is the id of a link, and it has no vertex.
        MermaidSubgraph(id = "G1", nodes = List("e1", "a", "G2")),
        // `z` has no vertex, but it is the end of an arrow. Thus it is a node of the graph.
        MermaidSubgraph(id = "G2", nodes = List("z"))
      )
    )

    val vg = toViewerGraph(mg)

    assertEquals(vg.nodes.keySet, Set(NodeId("a"), NodeId("z")))
    assertEquals(
      vg.memberships.toMap,
      Map[GroupMemberId, GroupId](
        NodeId("a")   -> GroupId("G1"),
        GroupId("G2") -> GroupId("G1"),
        NodeId("z")   -> GroupId("G2")
      )
    )

  // An arrow to a subgraph ends at a node that has the id of the subgraph. These nodes come after the nodes of the source.
  test("toViewerGraph should give the nodes of the arrow ends that have no vertex the order of the arrows"):
    val ends  = List("g5" -> "g3", "g1" -> "g4", "g2" -> "g5", "g4" -> "g6", "g3" -> "g7", "g6" -> "g1")
    val edges = ends.map((start, end) => MermaidEdge(start, end))
    val order = ends.flatMap((start, end) => List(start, end)).distinct
    assertEquals(toViewerGraph(MermaidGraph(edges = edges)).nodes.keys.map(_.value).toList, order)
