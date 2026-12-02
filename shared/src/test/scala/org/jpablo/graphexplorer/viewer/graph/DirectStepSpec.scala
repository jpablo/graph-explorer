package org.jpablo.graphexplorer.viewer.graph

import munit.FunSuite
import org.jpablo.graphexplorer.viewer.models.*
import org.jpablo.graphexplorer.viewer.models.ViewerNode.nodeWithId

import scala.collection.immutable.VectorMap

/** One step of the walk: `directSuccessorsGraph` and `directPredecessorsGraph`.
  *
  * Found on 2026-12-02: the user selected `Closed` and pressed `s`. The step selected the arrow `Closed -> NoTurn` and
  * `NoTurn`, but also the arrow `NoTurn -> Closed` and the loop `NoTurn -> NoTurn`. These two arrows do not leave the
  * selection, so they are not a step from it.
  *
  * The rule: one step keeps the given nodes, the arrows that leave them (enter them, for predecessors), and the nodes
  * at the other end of these arrows. An arrow between two given nodes leaves a given node, so it stays.
  */
class DirectStepSpec extends FunSuite:

  private def graph(arrows: (String, String)*): ViewerGraph =
    val ids = arrows.flatMap((s, t) => Seq(s, t)).distinct.map(NodeId(_))
    ViewerGraph(
      ViewerGraphElements(
        nodes = VectorMap(ids.map(id => nodeWithId(id))*),
        arrows = arrows.map((s, t) => Arrow(NodeId(s), NodeId(t))).map(a => a.id -> a).toMap
      )
    )

  private def ids(s: String*): Set[NodeId] = s.map(NodeId(_)).toSet

  private def pairs(g: ViewerGraph): Set[(String, String)] =
    g.arrowsSet.map(a => (a.source.toString, a.target.toString))

  // The case of the user: closed -> noTurn, noTurn -> closed, and the loop noTurn -> noTurn.
  private val g = graph("closed" -> "noTurn", "noTurn" -> "closed", "noTurn" -> "noTurn", "other" -> "closed")

  test("one step forward keeps only the arrows that leave the given nodes"):
    val s = g.directSuccessorsGraph(ids("closed"))
    assertEquals(s.nodeIds, ids("closed", "noTurn"))
    assertEquals(pairs(s), Set("closed" -> "noTurn"))

  test("one step back keeps only the arrows that enter the given nodes"):
    val p = g.directPredecessorsGraph(ids("closed"))
    assertEquals(p.nodeIds, ids("closed", "noTurn", "other"))
    assertEquals(pairs(p), Set("noTurn" -> "closed", "other" -> "closed"))

  test("an arrow between two given nodes, and a loop on a given node, leave a given node"):
    val s = g.directSuccessorsGraph(ids("closed", "noTurn"))
    assertEquals(pairs(s), Set("closed" -> "noTurn", "noTurn" -> "closed", "noTurn" -> "noTurn"))
    val p = g.directPredecessorsGraph(ids("noTurn"))
    assertEquals(pairs(p), Set("closed" -> "noTurn", "noTurn" -> "noTurn"))
