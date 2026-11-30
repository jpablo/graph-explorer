package org.jpablo.graphexplorer.viewer.graph

import munit.FunSuite
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{HeadPort, Label, Shape, TailPort}
import org.jpablo.graphexplorer.viewer.models.*
import org.jpablo.graphexplorer.viewer.models.ViewerNode.nodeWithDefaults

import scala.collection.immutable.VectorMap

/** One port of an arrow end has two places: the port in the arrow text
  * (`sourcePort`/`targetPort`, from the import) and the `tailport`/`headport`
  * attribute (from the toolbar). The attribute wins (`Arrow.drawnSourcePort`).
  *
  * A port has two parts: the cell (`f1`) and the compass point (`n`). Each
  * edit must change the port that the app draws, and keep the part that the
  * edit does not name:
  *
  *   - a drag of an arrow end to a cell changes the cell,
  *   - the Tail Port / Head Port row of the toolbar changes the compass point,
  *   - combine, split and rename of a record change the cell and keep the
  *     compass point.
  */
class ArrowPortSpec extends FunSuite:

  private val a = NodeId("a")
  private val b = NodeId("b")
  private val r = NodeId("r")
  private val x = NodeId("x")

  private val record = nodeWithDefaults(r, Attributes.of(Shape -> Shape.record, Label -> "<f0> A | <f1> B"))

  private def graphOf(nodes: Seq[ViewerNode], arrows: Arrow*): ViewerGraph =
    ViewerGraph(
      ViewerGraphElements(
        nodes = VectorMap.from(nodes.map(n => n.id -> n)),
        arrows = VectorMap.from(arrows.map(ar => ar.id -> ar))
      ),
      nodeCounter = nodes.size
    )

  private def only(graph: ViewerGraph): Arrow =
    assertEquals(graph.arrows.size, 1, graph.arrows.keys.mkString(", "))
    graph.arrows.values.head

  private def setPort(graph: ViewerGraph, id: ArrowId, attr: AttributeId, value: AttrValueWithStatus): ViewerGraph =
    graph.updateAttributes(ElementIds.from(id), AttributeUpdates(Map(attr -> value)))

  /** The compass part of a drawn port, with `c` (the centre) as no compass. */
  private def compassOf(port: Option[String]): Option[String] =
    val compass = Set("n", "ne", "e", "se", "s", "sw", "w", "nw", "c", "_")
    port.flatMap: p =>
      val last = p.split(':').last
      Option.when(compass(last))(last).filterNot(_ == "c")

  // ----------------------------------------------------------------- drag

  test("a drag of the tail to a different cell draws the new cell, also after a Tail Port edit"):
    val arrow  = Arrow(r, x, Attributes.of("tailport" -> "s", "headport" -> "n"), sourcePort = Some("f0"))
    val graph  = graphOf(Seq(record, nodeWithDefaults(x)), arrow)
    val (moved, newId) = graph.moveArrowEndpoint(arrow.id, ArrowEndpointId.SourceId(r), Some("f1"))
    val after  = moved.arrows(newId)
    assertEquals(after.drawnSourcePort.map(_.split(':').head), Some("f1"))
    assertEquals(after.drawnTargetPort, Some("n"), "the head end did not move, so it keeps its port")

  test("a drag of the head to a plain node removes the old head port"):
    val arrow  = Arrow(x, r, Attributes.of("headport" -> "f1:w"), targetPort = Some("f1"))
    val graph  = graphOf(Seq(record, nodeWithDefaults(x), nodeWithDefaults(a)), arrow)
    val (moved, newId) = graph.moveArrowEndpoint(arrow.id, ArrowEndpointId.TargetId(a), None)
    assertEquals(moved.arrows(newId).drawnTargetPort, None)

  // ------------------------------------------------------ the toolbar rows

  test("a Head Port edit on an arrow into a cell keeps the cell"):
    val arrow = Arrow(x, r, targetPort = Some("f1"))
    val graph = graphOf(Seq(record, nodeWithDefaults(x)), arrow)
    val north = setPort(graph, arrow.id, HeadPort.attrId, AttrStatus.Single(AttrValue("n")))
    assertEquals(only(north).drawnTargetPort, Some("f1:n"))
    val south = setPort(north, arrow.id, HeadPort.attrId, AttrStatus.Single(AttrValue("s")))
    assertEquals(only(south).drawnTargetPort, Some("f1:s"))

  test("a Head Port edit replaces the compass point of an imported cell port"):
    val arrow = Arrow(x, r, targetPort = Some("f1:n"))
    val graph = graphOf(Seq(record, nodeWithDefaults(x)), arrow)
    val east  = setPort(graph, arrow.id, HeadPort.attrId, AttrStatus.Single(AttrValue("e")))
    assertEquals(only(east).drawnTargetPort, Some("f1:e"))

  test("the removal of the Head Port value removes the compass point and keeps the cell"):
    val arrow = Arrow(x, r, targetPort = Some("f1:n"))
    val graph = graphOf(Seq(record, nodeWithDefaults(x)), arrow)
    val reset = setPort(graph, arrow.id, HeadPort.attrId, AttrStatus.Missing)
    val drawn = only(reset).drawnTargetPort
    assertEquals(drawn.map(_.split(':').head), Some("f1"), s"the cell is gone: $drawn")
    assertEquals(compassOf(drawn), None, s"the compass point stays: $drawn")

  test("the removal of the Tail Port value on a plain node removes the compass point"):
    val arrow = Arrow(a, b, sourcePort = Some("se"))
    val graph = graphOf(Seq(nodeWithDefaults(a), nodeWithDefaults(b)), arrow)
    val reset = setPort(graph, arrow.id, TailPort.attrId, AttrStatus.Missing)
    assertEquals(compassOf(only(reset).drawnSourcePort), None, s"${only(reset).drawnSourcePort}")

  test("the Tail Port and Head Port rows read the compass point of the drawn port"):
    val arrow = Arrow(x, r, sourcePort = Some("s"), targetPort = Some("f1:n"))
    val graph = graphOf(Seq(record, nodeWithDefaults(x)), arrow)
    val read  = graph.getAttributesUpdatesById(ElementIds.from(arrow.id)).statuses
    assertEquals(read.get(TailPort.attrId), Some(AttrStatus.Single(AttrValue("s"))))
    assertEquals(read.get(HeadPort.attrId), Some(AttrStatus.Single(AttrValue("n"))))

  test("the Head Port row reads no value for a cell port with no compass point"):
    val arrow = Arrow(x, r, targetPort = Some("f1"))
    val graph = graphOf(Seq(record, nodeWithDefaults(x)), arrow)
    val read  = graph.getAttributesUpdatesById(ElementIds.from(arrow.id)).statuses
    assertEquals(read.get(HeadPort.attrId), None)

  // ------------------------------------------------------ record commands

  test("combine into a record keeps the compass point of each arrow end"):
    val graph = graphOf(
      Seq(nodeWithDefaults(a, Attributes.of(Label -> "A")), nodeWithDefaults(b, Attributes.of(Label -> "B")), nodeWithDefaults(x)),
      Arrow(x, a, targetPort = Some("n")),
      Arrow(x, b, Attributes.of("headport" -> "s"))
    )
    val combined = graph.combineIntoRecord(Set(a, b))
    val ports    = combined.arrows.values.map(_.drawnTargetPort).toSet
    assertEquals(ports, Set[Option[String]](Some("f0:n"), Some("f1:s")))

  test("split of a record keeps the compass point, and the arrow goes to the node of its cell"):
    val graph = graphOf(Seq(record, nodeWithDefaults(x)), Arrow(x, r, targetPort = Some("f1:n")))
    val split = graph.splitRecordNode(r)
    val arrow = only(split)
    assertEquals(split.nodes(arrow.target).label.toString, "B", "the arrow goes to the node of cell f1")
    assertEquals(arrow.drawnTargetPort, Some("n"))

  test("split of a record follows an attribute port"):
    val graph = graphOf(Seq(record, nodeWithDefaults(x)), Arrow(x, r, Attributes.of("headport" -> "f1:w"), targetPort = Some("f0")))
    val arrow = only(graph.splitRecordNode(r))
    assertEquals(graph.splitRecordNode(r).nodes(arrow.target).label.toString, "B")
    assertEquals(arrow.drawnTargetPort, Some("w"))

  test("a port rename keeps the compass point, and follows an attribute port"):
    val graph = graphOf(
      Seq(record, nodeWithDefaults(x), nodeWithDefaults(a)),
      Arrow(x, r, targetPort = Some("f0:n")),
      Arrow(a, r, Attributes.of("headport" -> "f0:s"))
    )
    val renamed = graph.renamePort(r, "f0", Some("head"))
    assertEquals(renamed.arrows.values.map(_.drawnTargetPort).toSet, Set[Option[String]](Some("head:n"), Some("head:s")))

  test("a port rename to no port keeps the compass point on the whole node"):
    val graph   = graphOf(Seq(record, nodeWithDefaults(x)), Arrow(x, r, targetPort = Some("f0:n")))
    val renamed = graph.renamePort(r, "f0", None)
    assertEquals(only(renamed).drawnTargetPort, Some("n"))

  // ------------------------------------------------------------ the writer

  test("the DOT text has the drawn port of a cell with a compass point"):
    val arrow = Arrow(x, r, targetPort = Some("f1"))
    val graph = setPort(graphOf(Seq(record, nodeWithDefaults(x)), arrow), arrow.id, HeadPort.attrId, AttrStatus.Single(AttrValue("n")))
    val text  = viewerGraphElementsToText(graph.elements)
    assert(text.contains("\"r\":\"f1\":\"n\"") || text.contains("\"r\":\"f1:n\""), text)
