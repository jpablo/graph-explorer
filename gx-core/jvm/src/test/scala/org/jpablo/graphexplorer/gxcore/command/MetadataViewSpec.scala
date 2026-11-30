package org.jpablo.graphexplorer.gxcore.command

import munit.FunSuite
import org.jpablo.graphexplorer.gxcore.model.DiagramMetadata
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.{ArrowId, AttributeId, ElementIds, GroupId, NodeId}

/** The parts of the metadata that change the drawing of a diagram. The app, its thumbnails and `gx export` use this
  * one rule.
  */
class MetadataViewSpec extends FunSuite:

  private def parse(text: String): ViewerGraph = DiagramText.parse(text).fold(e => fail(e), identity)

  private val Types =
    """digraph G { notation="type-hierarchy"; A [kind="trait"]; B [kind="class"]; B -> A [kind="extends"] }"""

  test("the hidden elements and the collapsed groups are the refs that this build can parse"):
    val m = DiagramMetadata(hiddenElements = Set("node:A", "arrow:x", "nonsense"), collapsedGroups = Set("group:g", "node:B"))
    assertEquals(MetadataView.hiddenIn(m), ElementIds(Set(NodeId("A"), ArrowId("x"))))
    assertEquals(MetadataView.collapsedIn(m), Set(GroupId("g")))

  test("the drawn graph has no hidden element, and it has the looks of the notation"):
    val drawn = MetadataView.drawn(parse(Types), DiagramMetadata(hiddenElements = Set("node:B")))
    assertEquals(drawn.nodeIds.map(_.value), Set("A"))
    assertEquals(drawn.nodes(NodeId("A")).attributes.get(AttributeId("fillcolor")).map(_.toString), Some("#56B4E9"))

  test("with no metadata, the drawn graph has each element"):
    val drawn = MetadataView.drawn(parse(Types), DiagramMetadata.empty)
    assertEquals(drawn.nodeIds.map(_.value), Set("A", "B"))
    assertEquals(drawn.arrows.size, 1)
