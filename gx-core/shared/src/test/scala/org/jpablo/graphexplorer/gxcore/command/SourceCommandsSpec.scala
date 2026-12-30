package org.jpablo.graphexplorer.gxcore.command

import munit.FunSuite
import org.jpablo.graphexplorer.viewer.formats.dot.HtmlLabelOps
import org.jpablo.graphexplorer.viewer.formats.dot.ast.{AttrEq, AttrValue}
import org.jpablo.graphexplorer.viewer.graph.{AttributesOps, RankAlignment, RankPlacement, ViewerGraph, ViewerGraphElements}
import org.jpablo.graphexplorer.viewer.models.*

import scala.collection.immutable.VectorMap

/** The source tier, run against a real graph.
  *
  * The property worth protecting is D7.1's: a command must do *exactly* what
  * the corresponding `Ops` call does, because the UI's menu item and a socket
  * client's request are supposed to be the same operation. So each of these
  * compares the command's result against calling the op directly — a test that
  * fails if the two ever drift, which is the failure the vocabulary exists to
  * prevent.
  */
class SourceCommandsSpec extends FunSuite:

  private def graph: ViewerGraph =
    ViewerGraph(
      elements = ViewerGraphElements(
        nodes = VectorMap(
          // Deliberately out of alphabetical order: a VectorMap keeps insertion
          // order, so a query answering in THIS order would be reporting how the
          // file was parsed rather than answering the question.
          NodeId("b") -> ViewerNode.nodeNoDefaults(NodeId("b"), Attributes.of("label" -> "Bee")),
          NodeId("a") -> ViewerNode.nodeNoDefaults(NodeId("a"), Attributes.of("label" -> "Ay")),
          NodeId("c") -> ViewerNode.nodeNoDefaults(NodeId("c"), Attributes.empty)
        ),
        arrows = Map(
          ArrowId("a->b") -> Arrow(NodeId("a"), NodeId("b")),
          ArrowId("b->c") -> Arrow(NodeId("b"), NodeId("c"))
        ),
        memberships = VectorMap.empty,
        groups = Map(GroupId("g1") -> ViewerGroup.group(GroupId("g1"), Attributes.of("label" -> "Group One"))),
        graphAttributes = Attributes.empty
      )
    )

  private def run(command: SourceCommand, g: ViewerGraph = graph) =
    SourceCommands.run(g, command)

  private def updated(command: SourceCommand, g: ViewerGraph = graph): ViewerGraph =
    run(command, g).fold(e => fail(e.message), _.updatedGraph.getOrElse(fail("expected a graph")))

  private def answer(command: SourceCommand, g: ViewerGraph = graph): ujson.Value =
    run(command, g).fold(e => fail(e.message), _.answer.getOrElse(fail("expected an answer")))

  // ------------------------------------------------ the vocabulary IS the ops

  test("set-attribute does exactly what updateAttributes does"):
    val targets = Set[ElementId](NodeId("a"), NodeId("c"))
    val viaCommand = updated(SourceCommand.SetAttribute(targets, "color", "red"))
    val viaOps = graph.updateAttributes(
      ElementIds(targets),
      AttributeUpdates(
        Map(AttributeId("color") -> AttrStatus.Single(
          org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue("red")
        ))
      )
    )
    assertEquals(viaCommand.elements, viaOps.elements)
    assertEquals(attr(viaCommand, "a", "color"), Some("red"))

  test("remove-attribute does exactly what the op does"):
    val targets = Set[ElementId](NodeId("a"))
    val viaCommand = updated(SourceCommand.RemoveAttribute(targets, "label"))
    val viaOps =
      graph.updateAttributes(ElementIds(targets), AttributeUpdates.remove(Set(AttributeId("label"))))
    assertEquals(viaCommand.elements, viaOps.elements)
    assertEquals(attr(viaCommand, "a", "label"), None)
    // And only the named target: a command must not touch what it did not name.
    assertEquals(attr(viaCommand, "b", "label"), Some("Bee"))

  test("group gives the new group a label with its form"):
    for (text, html) <- List("Map<b> k" -> false, "Map<b> k" -> true, "hello" -> true) do
      val before  = graph.groupIds
      val grouped = updated(SourceCommand.Group(Set(NodeId("a")), text, html))
      val label   = (grouped.groupIds -- before).headOption.flatMap(id => grouped.groups(id).attributes.get(AttributeId("label")))
      assertEquals(label, Some(AttrValue(AttrEq(text, html))))

  test("group does exactly what moveToNewGroup does"):
    val targets = Set[ElementId](NodeId("a"), NodeId("b"))
    val viaCommand = updated(SourceCommand.Group(targets, "cluster"))
    val viaOps     = graph.moveToNewGroup(ElementIds(targets), AttrValue("cluster"))
    assertEquals(viaCommand.elements, viaOps.elements)

    // A new group appears with both nodes. The empty g1 stays, because the
    // move did not empty it. Before, `moveToNewGroup` ended with
    // `removeEmptyGroups()`, which removed g1 too. Then the group COUNT did not
    // change, so a count of the groups "passed" for a command that did
    // nothing. Thus the test names the new group and its members.
    val newGroups = viaCommand.elements.groups.keySet -- graph.elements.groups.keySet
    assertEquals(newGroups.size, 1, "exactly one new group")
    val gid = newGroups.head
    assertEquals(
      viaCommand.elements.memberships.collect { case (m, g) if g == gid => m }.toSet,
      Set[GroupMemberId](NodeId("a"), NodeId("b"))
    )
    assert(viaCommand.elements.groups.contains(GroupId("g1")), "the move did not touch the empty g1, so it must stay")

  test("rank placement commands accept one node for first or last and require two for same rank"):
    val a = NodeId("a")
    val b = NodeId("b")
    assert(run(SourceCommand.CreateRankAlignment(Set(a))).isLeft)
    val first = updated(SourceCommand.CreateRankAlignment(Set(a), RankPlacement.First))
    val id    = first.rankAlignments.keys.head
    assertEquals(first.rankAlignments(id), RankAlignment(RankPlacement.First, Set(a)))
    assert(run(SourceCommand.SetRankAlignmentPlacement(id, RankPlacement.Same), first).isLeft)
    val last = updated(SourceCommand.SetRankAlignmentPlacement(id, RankPlacement.Last), first)
    val two  = updated(SourceCommand.MoveToRankAlignment(id, Set(b)), last)
    val one  = updated(SourceCommand.RemoveRankAlignmentMember(id, b), two)
    assertEquals(one.rankAlignments, Map(id -> RankAlignment(RankPlacement.Last, Set(a))))

  // ------------------------------------------- attribute edits at a focus (D1)

  test("change-attributes does exactly what updateAttributes does, in one write"):
    val targets = Set[ElementId](NodeId("a"), NodeId("b"))
    val changes = Vector(AttributeChange.Put("color", "red"), AttributeChange.Remove("label"))
    val viaCommand = updated(SourceCommand.ChangeAttributes(targets, changes))
    val viaOps = graph.updateAttributes(
      ElementIds(targets),
      AttributeUpdates(Map(AttributeId("color") -> AttrStatus.Single(AttrValue("red")), AttributeId("label") -> AttrStatus.Missing))
    )
    assertEquals(viaCommand.elements, viaOps.elements)
    assertEquals(attr(viaCommand, "a", "color"), Some("red"))
    assertEquals(attr(viaCommand, "b", "label"), None)
    // Only the named targets.
    assertEquals(attr(viaCommand, "c", "color"), None)

  test("change-attributes writes an HTML-like value as an HTML-like value"):
    val change = AttributeChange.Put("label", "<b>Ay</b>", html = true)
    val next   = updated(SourceCommand.ChangeAttributes(Set(NodeId("a")), Vector(change)))
    assertEquals(next.nodes(NodeId("a")).attributes.get(AttributeId("label")), Some(AttrValue(AttrEq("<b>Ay</b>", html = true))))

  test("change-attributes refuses a list that names one attribute two times"):
    // Which of the two values wins would depend on the order of a map.
    val changes = Vector(AttributeChange.Put("color", "red"), AttributeChange.Remove("color"))
    run(SourceCommand.ChangeAttributes(Set(NodeId("a")), changes)) match
      case Left(CommandError.BadArgument(command, detail)) =>
        assertEquals(command, "change-attributes")
        assert(detail.contains("color"), detail)
      case other => fail(s"expected BadArgument, got $other")

  test("change-attributes refuses an element that does not exist"):
    assert(run(SourceCommand.ChangeAttributes(Set(NodeId("ghost")), Vector(AttributeChange.Remove("color")))).isLeft)

  test("set-diagram-attribute and remove-diagram-attribute do what the lens of the Diagram panel does"):
    val set     = updated(SourceCommand.SetDiagramAttribute("rankdir", "LR"))
    val viaLens = AttributesOps.diagramAttributesUpdates.update(
      graph,
      AttributeUpdates(Map(AttributeId("rankdir") -> AttrStatus.Single(AttrValue("LR"))))
    )
    assertEquals(set.elements, viaLens.elements)
    assertEquals(set.elements.graphAttributes.get(AttributeId("rankdir")), Some(AttrValue("LR")))
    val removed = updated(SourceCommand.RemoveDiagramAttribute("rankdir"), set)
    assertEquals(removed.elements.graphAttributes.get(AttributeId("rankdir")), None)
    // The elements do not change.
    assertEquals(removed.elements.nodes, graph.elements.nodes)

  test("set-diagram-attribute with html gives an HTML-like title"):
    val titled = updated(SourceCommand.SetDiagramAttribute("label", "<b>T</b>", html = true))
    assertEquals(titled.elements.graphAttributes.get(AttributeId("label")), Some(AttrValue(AttrEq("<b>T</b>", html = true))))

  test("a diagram command names no element, so it runs on an empty graph"):
    assert(run(SourceCommand.SetDiagramAttribute("rankdir", "LR"), ViewerGraph()).isRight)

  test("set-cell-attribute writes one attribute of one cell, and keeps the other cells"):
    val next = updated(SourceCommand.SetCellAttribute(NodeId("t"), List(0, 1), "bgcolor", "red"), tableGraph)
    assertEquals(cellAttrs(next, List(0, 1)), Map("bgcolor" -> "red", "align" -> "left"))
    assertEquals(cellAttrs(next, List(0, 0)), Map("port" -> "p1"))

  test("set-cell-attribute does what the write of the cell rows does"):
    val updates = AttributeUpdates(Map(AttributeId("align") -> AttrStatus.Single(AttrValue("right"))))
    val viaRows = tableGraph.updateCellAttributes(NodeId("t"), List(0, 1), updates).getOrElse(fail("no cell"))
    val viaCommand = updated(SourceCommand.SetCellAttribute(NodeId("t"), List(0, 1), "align", "right"), tableGraph)
    assertEquals(viaCommand.elements, viaRows.elements)

  test("a new color on a cell with no border also gives the border 1"):
    // The table has cellborder="0", and the engine draws no border with a width of 0.
    val next = updated(SourceCommand.SetCellAttribute(NodeId("t"), List(0, 0), "color", "blue"), tableGraph)
    assertEquals(cellAttrs(next, List(0, 0)), Map("port" -> "p1", "color" -> "blue", "border" -> "1"))

  test("a new port name of a cell moves the arrows of the old port"):
    val next  = updated(SourceCommand.SetCellAttribute(NodeId("t"), List(0, 0), "port", "q"), tableGraph)
    val arrow = next.arrows.values.find(_.source == NodeId("a")).getOrElse(fail("no arrow"))
    assertEquals(arrow.drawnTargetArrowPort.cell, Some("q"))

  test("remove-cell-attribute and an empty value both remove the attribute"):
    val removed = updated(SourceCommand.RemoveCellAttribute(NodeId("t"), List(0, 1), "align"), tableGraph)
    assertEquals(cellAttrs(removed, List(0, 1)), Map.empty[String, String])
    val emptied = updated(SourceCommand.SetCellAttribute(NodeId("t"), List(0, 1), "align", ""), tableGraph)
    assertEquals(emptied.elements, removed.elements)

  test("a cell command is refused when the node has no such cell"):
    val noTable = SourceCommand.SetCellAttribute(NodeId("a"), List(0, 0), "bgcolor", "red")
    val noCell  = SourceCommand.RemoveCellAttribute(NodeId("t"), List(5, 0), "align")
    for command <- Vector(noTable, noCell) do
      run(command, tableGraph) match
        case Left(CommandError.NotApplicable(name, detail)) =>
          assertEquals(name, command.name)
          assert(detail.contains("cell"), detail)
        case other => fail(s"expected NotApplicable, got $other")
    // A node that does not exist gets the refusal of each command.
    run(SourceCommand.SetCellAttribute(NodeId("ghost"), List(0, 0), "bgcolor", "red"), tableGraph) match
      case Left(CommandError.NotApplicable(_, detail)) => assert(detail.contains("node:ghost"), detail)
      case other                                       => fail(s"expected NotApplicable, got $other")

  // ---------------------------------------------------------------- queries

  test("list-nodes answers with references and labels, in a stable order"):
    val result = answer(SourceCommand.ListNodes).arr
    assertEquals(result.map(_("ref").str).toVector, Vector("node:a", "node:b", "node:c"))
    assertEquals(result.head("label").str, "Ay")

  test("a node with no label answers null rather than an empty string"):
    // "no label" and "an empty label" are the same thing in the model, since a
    // label is an AttrValue and an absent one is empty. A client asking what
    // the nodes are called should not have to know that.
    val result = answer(SourceCommand.ListNodes).arr
    assertEquals(result.last("label"), ujson.Null)

  test("list-arrows answers with both endpoints"):
    val result = answer(SourceCommand.ListArrows).arr
    assertEquals(result.map(_("ref").str).toVector, Vector("arrow:a->b", "arrow:b->c"))
    assertEquals(result.head("source").str, "node:a")
    assertEquals(result.head("target").str, "node:b")

  test("list-groups answers with references and labels"):
    val result = answer(SourceCommand.ListGroups).arr
    assertEquals(result.map(_("ref").str).toVector, Vector("group:g1"))
    assertEquals(result.head("label").str, "Group One")

  test("get-attributes answers keyed by reference"):
    val result = answer(SourceCommand.GetAttributes(Set(NodeId("a"), NodeId("b"))))
    assertEquals(result("node:a")("label").str, "Ay")
    assertEquals(result("node:b")("label").str, "Bee")

  test("a query returns no graph, and a mutation returns no answer"):
    // The distinction a caller depends on to know whether it must write
    // anything back.
    assert(run(SourceCommand.ListNodes).exists(_.updatedGraph.isEmpty))
    assert(run(SourceCommand.ResetAttributes(Set(NodeId("a")))).exists(_.answer.isEmpty))

  // ------------------------------------------------------------ refusals

  test("an inapplicable command is refused with a reason, not silently ignored"):
    // The UI greys out the menu item. A socket client has no menu, so the
    // applicability check has to live with the command rather than the button —
    // otherwise headless callers get a no-op that looks like success.
    run(SourceCommand.SplitRecord(NodeId("a"))) match
      case Left(CommandError.NotApplicable(command, detail)) =>
        assertEquals(command, "split-record")
        assert(detail.contains("node:a"), detail)
      case other => fail(s"expected NotApplicable, got $other")

  test("transposing a node that is not a record is refused"):
    assert(run(SourceCommand.TransposeRecord(NodeId("a"))).isLeft)

  test("a command naming an element that does not exist is refused"):
    // The reason this rule exists, found by writing the test that assumed the
    // opposite: `updateAttributes` treats an unknown id ASYMMETRICALLY —
    // arrows and groups are filtered out, but a node is CREATED. In the UI
    // that never shows, because a selection only ever contains elements that
    // exist. On a socket it shows immediately: one stale `node:foo` from an
    // agent would silently add a node to the user's diagram, and the reply
    // would say the command succeeded.
    run(SourceCommand.SetAttribute(Set(NodeId("ghost")), "color", "red")) match
      case Left(CommandError.NotApplicable(command, detail)) =>
        assertEquals(command, "set-attribute")
        assert(detail.contains("node:ghost"), detail)
      case other => fail(s"expected NotApplicable, got $other")

  test("the refusal names every missing element, not just the first"):
    run(SourceCommand.SetAttribute(Set(NodeId("ghost"), NodeId("a"), NodeId("wraith")), "color", "red")) match
      case Left(CommandError.NotApplicable(_, detail)) =>
        assert(detail.contains("node:ghost"), detail)
        assert(detail.contains("node:wraith"), detail)
        assert(!detail.contains("node:a"), s"should not blame the element that DOES exist: $detail")
      case other => fail(s"expected NotApplicable, got $other")

  test("a query naming a missing element is refused too"):
    // A query that silently answers about nothing is as misleading as a
    // mutation that silently does nothing.
    assert(run(SourceCommand.GetAttributes(Set(ArrowId("nope")))).isLeft)

  test("the check covers all three kinds"):
    assert(run(SourceCommand.RemoveAttribute(Set(ArrowId("nope")), "style")).isLeft)
    assert(run(SourceCommand.Ungroup(Set(GroupId("nope")))).isLeft)
    assert(run(SourceCommand.Ungroup(Set(GroupId("g1")))).isRight)

  /** A node `t` with an HTML-like table label of one row, and an arrow from `a` to the port `p1` of its first cell. */
  private def tableGraph: ViewerGraph =
    val table =
      """<table border="0" cellborder="0"><tr><td port="p1">A</td><td align="left">B</td></tr></table>"""
    val label = Attributes(Map(AttributeId("label") -> AttrValue(AttrEq(table, html = true))))
    ViewerGraph(
      elements = ViewerGraphElements(
        nodes = VectorMap(
          NodeId("a") -> ViewerNode.nodeNoDefaults(NodeId("a"), Attributes.empty),
          NodeId("t") -> ViewerNode.nodeNoDefaults(NodeId("t"), label)
        ),
        arrows = Map(ArrowId("a->t:p1") -> Arrow(NodeId("a"), NodeId("t"), targetPort = Some("p1"))),
        memberships = VectorMap.empty,
        groups = Map.empty,
        graphAttributes = Attributes.empty
      )
    )

  private def cellAttrs(g: ViewerGraph, path: List[Int]): Map[String, String] =
    (for
      node <- g.nodes.get(NodeId("t"))
      tbl  <- HtmlLabelOps.parseTable(node.label.toString)
      cell <- HtmlLabelOps.cellAt(tbl, path)
    yield cell.attrs).getOrElse(fail(s"no cell at $path"))

  private def attr(g: ViewerGraph, node: String, name: String): Option[String] =
    g.nodes.get(NodeId(node)).flatMap(_.attributes.get(AttributeId(name)).map(_.toString)).filter(_.nonEmpty)
