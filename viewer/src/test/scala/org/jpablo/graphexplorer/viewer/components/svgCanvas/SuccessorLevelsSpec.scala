package org.jpablo.graphexplorer.viewer.components.svgCanvas

import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.components.selection.MermaidSelectionStrategy
import org.jpablo.graphexplorer.viewer.models.NodeId
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global

/** Each press of `s` (select direct successors) or `p` (select direct predecessors) gives its elements a LEVEL, and the
  * casing of a selected element has the color of its level (requested on 2026-12-01: "consecutive presses of s change
  * color in a coherent way, so that it is easy to see level 0 outward arrows, level 1, etc.").
  *
  * The rule:
  *   - The start selection is level 0.
  *   - A press adds the arrows that leave the nodes of the selection. An arrow has the level of its source node (of its
  *     target node for `p`), and a node that it reaches has that level plus 1.
  *   - An element keeps the level that it got first.
  *   - `Shift+S` (all successors) and `Shift+P` give the same levels as repeated presses, in one step.
  *   - The canvas marks the svg element of each element that has a level with `data-gx-level="N"`. N stops at 5: each
  *     level from 5 has the last color of the ramp. The CSS maps the attribute to the casing color.
  *   - A change of the selection that is not one of these commands clears the levels.
  *
  * The unit tests run without the CSS of the app, so they check the attribute, not the color.
  */
class SuccessorLevelsSpec extends FunSuite with TestHelpers with LoggedChecks with CanvasFixture:

  def checkPrefix     = "SuccessorLevelsSpec"
  def canvasDiagramId = "successor-levels"

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  override def munitFixtures = List(mockStorageFixture())

  private val a = NodeId("a")
  private val d = NodeId("d")

  // a -> b -> c -> d, a -> e -> c, and the back arrow d -> b.
  private val dot =
    """digraph G {
      |  rankdir=LR;
      |  a -> b;
      |  a -> e;
      |  b -> c;
      |  e -> c;
      |  c -> d;
      |  d -> b;
      |}""".stripMargin

  /** The level mark of `g` or of an element in it (the halo of an arrow can carry it), or None. */
  private def levelIn(g: dom.Element): Option[Int] =
    Option(g.getAttribute("data-gx-level"))
      .orElse(Option(g.querySelector("[data-gx-level]")).map(_.getAttribute("data-gx-level")))
      .map(_.toInt)

  private def edgeGroup(canvas: TestCanvas, title: String): dom.Element =
    canvas.svg.querySelectorAll("g.edge").toSeq
      .find(_.querySelector("title").textContent == title)
      .getOrElse(throw AssertionError(s"[$checkPrefix] no arrow $title"))

  private def nodeGroup(canvas: TestCanvas, name: String): dom.Element =
    canvas.nodeGroup(NodeId(name)).getOrElse(throw AssertionError(s"[$checkPrefix] no node $name"))

  private def arrowLevel(canvas: TestCanvas, title: String): Option[Int] = levelIn(edgeGroup(canvas, title))
  private def nodeLevel(canvas: TestCanvas, name: String): Option[Int]   = levelIn(nodeGroup(canvas, name))

  private def expectLevels(canvas: TestCanvas, arrows: Map[String, Int], nodes: Map[String, Int]): Unit =
    arrows.foreach: (t, n) =>
      check(arrowLevel(canvas, t) == Some(n), s"the arrow $t has the level ${arrowLevel(canvas, t)}, not $n")
    nodes.foreach: (name, n) =>
      check(nodeLevel(canvas, name) == Some(n), s"the node $name has the level ${nodeLevel(canvas, name)}, not $n")

  private val levelsFromA =
    (
      arrows = Map("a->b" -> 0, "a->e" -> 0, "b->c" -> 1, "e->c" -> 1, "c->d" -> 2, "d->b" -> 3),
      nodes = Map("a" -> 0, "b" -> 1, "e" -> 1, "c" -> 2, "d" -> 3)
    )

  test("each press of s gives its arrows the level of their source, and a node the level after it"):
    withCanvas(dot, a): canvas =>
      canvas.state.selection.set2(a)
      canvas.state.selection.selectDirectSuccessors()
      Waits.after(50).flatMap: _ =>
        expectLevels(canvas, Map("a->b" -> 0, "a->e" -> 0), Map("a" -> 0, "b" -> 1, "e" -> 1))
        check(arrowLevel(canvas, "b->c").isEmpty, s"the arrow b->c has a level before the second press")
        canvas.state.selection.selectDirectSuccessors()
        canvas.state.selection.selectDirectSuccessors()
        canvas.state.selection.selectDirectSuccessors()
        Waits.after(50).map: _ =>
          // The fourth press adds d->b at level 3. The node b keeps its level 1.
          expectLevels(canvas, levelsFromA.arrows, levelsFromA.nodes)

  test("Shift+S (all successors) gives the same levels as repeated presses of s"):
    withCanvas(dot, a): canvas =>
      canvas.state.selection.set2(a)
      canvas.state.selection.selectSuccessors()
      Waits.after(50).map: _ =>
        expectLevels(canvas, levelsFromA.arrows, levelsFromA.nodes)

  test("each press of p gives its arrows the level of their target"):
    withCanvas(dot, a): canvas =>
      canvas.state.selection.set2(d)
      canvas.state.selection.selectDirectPredecessors()
      canvas.state.selection.selectDirectPredecessors()
      Waits.after(50).map: _ =>
        expectLevels(
          canvas,
          Map("c->d" -> 0, "b->c" -> 1, "e->c" -> 1),
          Map("d" -> 0, "c" -> 1, "b" -> 2, "e" -> 2)
        )

  test("a different change of the selection clears the levels"):
    withCanvas(dot, a): canvas =>
      canvas.state.selection.set2(a)
      canvas.state.selection.selectDirectSuccessors()
      canvas.state.selection.selectDirectSuccessors()
      Waits.after(50).flatMap: _ =>
        check(arrowLevel(canvas, "b->c") == Some(1), "precondition: the arrow b->c has no level 1")
        canvas.state.selection.set2(NodeId("b"))
        Waits.after(50).map: _ =>
          val marked = canvas.svg.querySelectorAll("[data-gx-level]").length
          check(marked == 0, s"$marked elements keep a level after a new selection")

  test("the level mark stops at 5"):
    val chain = (0 to 7).map(i => s"n$i").sliding(2).map(p => s"${p(0)} -> ${p(1)};").mkString("\n")
    withCanvas(s"digraph G { rankdir=LR; $chain }", NodeId("n0")): canvas =>
      canvas.state.selection.set2(NodeId("n0"))
      canvas.state.selection.selectSuccessors()
      Waits.after(50).map: _ =>
        expectLevels(
          canvas,
          Map("n4->n5" -> 4, "n5->n6" -> 5, "n6->n7" -> 5),
          Map("n4" -> 4, "n5" -> 5, "n7" -> 5)
        )

  test("a Mermaid flowchart marks the levels of its arrows too"):
    val mermaid =
      """flowchart LR
        |  A --> B
        |  B --> C
        |""".stripMargin
    def node(cv: TestCanvas, id: String) =
      cv.svg.querySelectorAll(MermaidSelectionStrategy.nodeSelector).toSeq.find(e => MermaidSelectionStrategy.extractNodeId(e) == NodeId(id))
    withCanvasWhen(mermaid, "the Mermaid drawing shows the node C")(cv => node(cv, "C").isDefined): canvas =>
      canvas.state.selection.set2(NodeId("A"))
      canvas.state.selection.selectDirectSuccessors()
      canvas.state.selection.selectDirectSuccessors()
      Waits.after(50).map: _ =>
        val halos  = canvas.svg.querySelectorAll("path.edge-hit-area.gx-casing-on").toSeq
        val levels = halos.map(h => Option(h.getAttribute("data-gx-level")).map(_.toInt)).toSet
        check(halos.size == 2, s"${halos.size} arrows show a casing, not 2")
        check(levels == Set(Some(0), Some(1)), s"the casings of the arrows have the levels $levels, not 0 and 1")
        val nodeLevels = Seq("A", "B", "C").map(id => id -> node(canvas, id).flatMap(levelIn))
        check(nodeLevels == Seq("A" -> Some(0), "B" -> Some(1), "C" -> Some(2)), s"the nodes have the levels $nodeLevels")

  // Found on 2026-12-01: in Mermaid, every selected arrow pointed to ONE shared selected marker with a fixed blue fill,
  // so the arrowheads kept the blue of level 0 at each level. A marker does not inherit from the arrow that uses it:
  // each level needs a marker of its own, which carries `data-gx-level` for the CSS.
  test("a Mermaid arrow with a level points to an arrowhead marker of its level"):
    val mermaid =
      """flowchart LR
        |  A --> B
        |  A --> D
        |  B --> C
        |""".stripMargin
    def node(cv: TestCanvas, id: String) =
      cv.svg.querySelectorAll(MermaidSelectionStrategy.nodeSelector).toSeq.find(e => MermaidSelectionStrategy.extractNodeId(e) == NodeId(id))
    def markerLevels(cv: TestCanvas): Seq[Option[String]] =
      cv.svg.querySelectorAll("path.flowchart-link:not(.edge-hit-area)").toSeq.map: link =>
        val id     = Option(link.getAttribute("marker-end")).getOrElse("").stripPrefix("url(#").stripSuffix(")")
        val marker = cv.svg.querySelectorAll("marker").toSeq.find(_.id == id)
        check(marker.isDefined, s"the arrow ${link.id} points to no marker: '$id'")
        marker.flatMap(m => Option(m.getAttribute("data-gx-level")))
    withCanvasWhen(mermaid, "the Mermaid drawing shows the node C")(cv => node(cv, "C").isDefined): canvas =>
      canvas.state.selection.set2(NodeId("A"))
      canvas.state.selection.selectDirectSuccessors()
      canvas.state.selection.selectDirectSuccessors()
      Waits.after(50).flatMap: _ =>
        val levels = markerLevels(canvas)
        check(levels.sorted == Seq(Some("0"), Some("0"), Some("1")), s"the arrowhead markers have the levels $levels, not 0, 0 and 1")
        // A different selection clears the levels: the selected arrow B->C shows the plain selected marker again.
        val bc = canvas.state.fullGraphNow().arrows.values
          .find(a => a.source == NodeId("B") && a.target == NodeId("C"))
          .getOrElse(throw AssertionError(s"[$checkPrefix] no arrow B->C"))
        canvas.state.selection.set2(NodeId("B"), NodeId("C"), bc.id)
        Waits.after(50).map: _ =>
          val after = markerLevels(canvas)
          check(after.forall(_.isEmpty), s"the arrowhead markers keep the levels $after after a new selection")
          val selected = canvas.svg.querySelectorAll("path.flowchart-link.selected:not(.edge-hit-area)").toSeq
          check(selected.size == 1, s"${selected.size} arrows are selected, not B->C only")
          check(selected.forall(_.getAttribute("marker-end").contains("-selected")), "the selected arrow B->C lost its selected marker")
