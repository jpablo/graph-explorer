package org.jpablo.graphexplorer.viewer.inspector

import munit.FunSuite
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Label
import org.jpablo.graphexplorer.viewer.graph.{ViewerGraph, ViewerGraphElements}
import org.jpablo.graphexplorer.viewer.models.*
import org.jpablo.graphexplorer.viewer.settings.Kind

import scala.collection.immutable.VectorMap

/** The path at the top of the inspector (design D5): the steps from the diagram down to the focus, a move up, and a
  * change of the selection.
  */
class FocusPathSpec extends FunSuite:

  // The diagram: the group Back holds the group Data, and Data holds the node db. The node web is at the top.
  private val web  = NodeId("web")
  private val api  = NodeId("api")
  private val db   = NodeId("db")
  private val back = GroupId("back")
  private val data = GroupId("data")

  private def graphOf(memberships: (GroupMemberId, GroupId)*): ViewerGraph =
    val nodes  = Seq(web -> "Web app", api -> "", db -> "Orders DB")
    val arrows = Seq(Arrow(web, api), Arrow(api, db))
    ViewerGraph(
      ViewerGraphElements(
        nodes = VectorMap.from(nodes.map((id, l) => id -> ViewerNode.nodeWithDefaults(id, Attributes.of(Label -> l)))),
        arrows = arrows.map(a => a.id -> a).toMap,
        memberships = memberships.toMap,
        groups = Map(
          ViewerGraphElements.defaultRootId -> ViewerGroup.group(ViewerGraphElements.defaultRootId),
          back                              -> ViewerGroup.group(back, Attributes.of(Label -> "Back end")),
          data                              -> ViewerGroup.group(data)
        )
      )
    )

  private val graph = graphOf(api -> back, data -> back, db -> data)

  private def arrow(g: ViewerGraph, source: NodeId, target: NodeId): ArrowId =
    g.arrows.values.find(a => a.source == source && a.target == target).map(_.id).getOrElse(fail(s"no arrow $source -> $target"))

  private def el(id: ElementId): Focus = Focus.Element(id)

  // ------------------------------------------------------------------ the steps

  test("a node in nested groups: diagram › outer group › inner group › node"):
    assertEquals(FocusPath.at(el(db)).steps(graph), Vector(Focus.Diagram, el(back), el(data), el(db)))

  test("a node at the top, and a group: the root graph is the diagram, not a step"):
    val withRoot = graphOf(web -> ViewerGraphElements.defaultRootId, api -> back, data -> back, db -> data)
    assertEquals(FocusPath.at(el(web)).steps(withRoot), Vector(Focus.Diagram, el(web)))
    assertEquals(FocusPath.at(el(data)).steps(withRoot), Vector(Focus.Diagram, el(back), el(data)))

  test("an arrow: diagram › arrow, also when its ends are in a group"):
    val a = arrow(graph, api, db)
    assertEquals(FocusPath.at(el(a)).steps(graph), Vector(Focus.Diagram, el(a)))

  test("several elements: diagram › the selection"):
    val several = Focus.Several(Set(web, api))
    assertEquals(FocusPath.at(several).steps(graph), Vector(Focus.Diagram, several))

  test("a cycle of memberships does not loop"):
    val cyclic = graphOf(db -> data, data -> back, back -> data)
    assertEquals(FocusPath.at(el(db)).steps(cyclic).last, el(db))

  // ------------------------------------------------------------------ the kind of the rows

  test("the kind of a focus gives the rows: one kind for a selection of one kind, none for mixed kinds"):
    assertEquals(Focus.Diagram.kind, Some(Kind.Diagram))
    assertEquals(el(db).kind, Some(Kind.Node))
    assertEquals(el(back).kind, Some(Kind.Group))
    assertEquals(el(arrow(graph, web, api)).kind, Some(Kind.Arrow))
    assertEquals(Focus.Several(Set(web, api)).kind, Some(Kind.Node))
    assertEquals(Focus.Several(Set(web, back)).kind, None)

  // ------------------------------------------------------------------ a change of the selection

  test("a selection of one element gives a new path with the focus on it"):
    val path = FocusPath.follow(graph, FocusPath.diagram, Set(db))
    assertEquals(path, FocusPath(el(db), el(db)))
    assertEquals(path.trail(graph), Vector.empty)

  test("a selection of another element starts a new path"):
    val onDb  = FocusPath.follow(graph, FocusPath.diagram, Set(db))
    val onWeb = FocusPath.follow(graph, onDb, Set(web))
    assertEquals(onWeb, FocusPath(el(web), el(web)))

  test("a selection of several elements gives the selection as the focus"):
    val path = FocusPath.follow(graph, FocusPath.diagram, Set(web, api))
    assertEquals(path.focus, Focus.Several(Set(web, api)))

  test("an empty selection moves the focus to the diagram"):
    val path = FocusPath.follow(graph, FocusPath.diagram, Set.empty)
    assertEquals(path, FocusPath.diagram)

  test("ids that are not in the graph do not count: the root graph, a stale id"):
    val path = FocusPath.follow(graph, FocusPath.diagram, Set(ViewerGraphElements.defaultRootId, NodeId("gone"), db))
    assertEquals(path.focus, el(db))

  // ------------------------------------------------------------------ a move up

  test("a move up to a group keeps the trail, and a move down goes back to the leaf"):
    val onDb = FocusPath.follow(graph, FocusPath.diagram, Set(db))
    val up   = FocusPath.follow(graph, onDb, Set(back))
    assertEquals(up, FocusPath(el(db), el(back)))
    assertEquals(up.trail(graph), Vector(el(data), el(db)))
    val down = FocusPath.follow(graph, up, Set(data))
    assertEquals(down, FocusPath(el(db), el(data)))
    assertEquals(down.trail(graph), Vector(el(db)))

  test("a move up to the diagram keeps the trail, and the leaf is one click away"):
    val onDb = FocusPath.follow(graph, FocusPath.diagram, Set(db))
    val top  = FocusPath.follow(graph, onDb, Set.empty)
    assertEquals(top.focus, Focus.Diagram)
    assertEquals(top.trail(graph), Vector(el(back), el(data), el(db)))
    assertEquals(FocusPath.follow(graph, top, Set(db)), FocusPath(el(db), el(db)))

  test("moveTo a step of the path keeps the leaf; another focus starts a new path"):
    val onDb = FocusPath.at(el(db))
    assertEquals(onDb.moveTo(graph, el(back)), FocusPath(el(db), el(back)))
    assertEquals(onDb.moveTo(graph, el(web)), FocusPath.at(el(web)))

  test("the trail of several elements does not stay after a move to the diagram"):
    val several = FocusPath.follow(graph, FocusPath.diagram, Set(web, api))
    assertEquals(FocusPath.follow(graph, several, Set.empty), FocusPath.diagram)

  // ------------------------------------------------------------------ a change of the graph

  test("the path follows an edit that moves the leaf out of its group"):
    val onDb  = FocusPath.follow(graph, FocusPath.diagram, Set(db))
    val moved = graphOf(api -> back, data -> back)
    val after = FocusPath.follow(moved, onDb, Set(db))
    assertEquals(after.steps(moved), Vector(Focus.Diagram, el(db)))

  test("a removed leaf leaves the trail; a focus that stays keeps its place"):
    val up      = FocusPath.follow(graph, FocusPath.at(el(db)), Set(back))
    val removed = ViewerGraph(graph.elements.copy(nodes = graph.nodes - db, memberships = graph.memberships - db))
    val after   = FocusPath.follow(removed, up, Set(back))
    assertEquals(after, FocusPath.at(el(back)))

  test("a focus on a group that moved out of the path starts a new path at the focus"):
    val up    = FocusPath.follow(graph, FocusPath.at(el(db)), Set(back))
    val moved = graphOf(api -> back, db -> data)
    assertEquals(FocusPath.follow(moved, up, Set(back)), FocusPath.at(el(back)))

  // ------------------------------------------------------------------ the names of the steps

  test("a step shows the label of its element, or its id"):
    assertEquals(FocusPath.nameOf(graph, Focus.Diagram), "Diagram")
    assertEquals(FocusPath.nameOf(graph, el(back)), "Back end")
    assertEquals(FocusPath.nameOf(graph, el(data)), "data")
    assertEquals(FocusPath.nameOf(graph, el(db)), "Orders DB")
    assertEquals(FocusPath.nameOf(graph, el(api)), "api")
    assertEquals(FocusPath.nameOf(graph, el(arrow(graph, web, api))), "web -> api")
    assertEquals(FocusPath.nameOf(graph, Focus.Several(Set(web, api))), "2 nodes")
    assertEquals(FocusPath.nameOf(graph, Focus.Several(Set(web, back))), "2 objects")
