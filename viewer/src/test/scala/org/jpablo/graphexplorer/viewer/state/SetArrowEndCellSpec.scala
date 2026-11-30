package org.jpablo.graphexplorer.viewer.state

import com.raquo.airstream.ownership.ManualOwner
import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.components.attributes.views.toolbarViews.ArrowEndCells
import org.jpablo.graphexplorer.viewer.models.*
import org.jpablo.graphexplorer.viewer.state.mouseActions.ArrowEndpoint
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** `ViewerState.setArrowEndCell` and the model of the cell rows of the Arrow ends card (`ArrowEndCells`). */
class SetArrowEndCellSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "SetArrowEndCellSpec"

  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  override def munitFixtures = List(mockStorageFixture())

  private val source =
    """digraph G {
      |  r [shape=record label="<f0> A|<f1> B|C"]
      |  r:f0 -> x
      |  r:"f1:e" -> y
      |}""".stripMargin

  private def withState(name: String)(body: ViewerState => Future[Unit]): Future[Unit] =
    val owner = ManualOwner()
    TestHelpers.sharedGraphviz
      .flatMap: graphviz =>
        val state = ViewerState(ViewTarget.diagram(name), graphviz, initialSource = Some(source))(using owner)
        Waits.settle(state.fullGraphNow().nodeIds.nonEmpty, timeoutMs = 10000).flatMap(_ => body(state))
      .transform: outcome =>
        owner.killSubscriptions()
        outcome

  private def arrowTo(state: ViewerState, target: String): Arrow =
    state.fullGraphNow().arrows.values.find(_.target == NodeId(target))
      .getOrElse(throw AssertionError(s"[$checkPrefix] no arrow to $target"))

  test("the value of an option gives the path of its cell, and the whole node gives no path"):
    check(ArrowEndCells.pathOf("node").isEmpty, "the whole node gives a path")
    check(ArrowEndCells.pathOf("1.0").contains(List(1, 0)), s"1.0 gives ${ArrowEndCells.pathOf("1.0")}")
    check(ArrowEndCells.pathOf("x").isEmpty, "a bad value gives a path")

  test("two arrows from one record attach at different cells, so the row has no current cell"):
    withState("end-cell-current"): state =>
      val g     = state.fullGraphNow()
      val ids   = g.arrows.keySet
      val cells = ArrowEndCells.of(g, ids, ArrowEndpoint.source, state.recordCells.cellChoicesIn)
      check(cells.exists(_.current.isEmpty), s"the cells are $cells")
      check(cells.exists(_.currentText == "Multiple"), s"the current text is ${cells.map(_.currentText)}")
      val one = ArrowEndCells.of(g, Set(arrowTo(state, "y").id), ArrowEndpoint.source, state.recordCells.cellChoicesIn)
      check(one.flatMap(_.current).contains("1"), s"the arrow to y is at ${one.map(_.current)}")
      check(one.exists(_.currentText == "B"), s"the arrow to y shows ${one.map(_.currentText)}")
      Future.unit

  test("a choice of a cell for two arrows mints one port, keeps each compass point and keeps the ids"):
    withState("end-cell-two"): state =>
      val before = state.fullGraphNow().arrows.keySet
      state.setArrowEndCell(before, ArrowEndpoint.source, Some(List(2)))
      val g     = state.fullGraphNow()
      val label = g.nodes(NodeId("r")).label.toString
      check(g.arrows.keySet == before, s"the ids changed: ${g.arrows.keySet} != $before")
      val toX = arrowTo(state, "x").drawnSourceArrowPort
      val toY = arrowTo(state, "y").drawnSourceArrowPort
      check(toX.cell.isDefined && toX.cell == toY.cell, s"the tails are at $toX and $toY")
      check(toX.compass.isEmpty && toY.compass.contains("e"), s"the compass points are ${toX.compass} and ${toY.compass}")
      check(label.contains(s"<${toX.cell.get}>"), s"the cell C has no port ${toX.cell}: $label")
      Future.unit
