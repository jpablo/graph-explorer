package org.jpablo.graphexplorer.viewer.components.nodeTable

import com.raquo.airstream.core.Signal
import com.raquo.airstream.ownership.ManualOwner
import com.raquo.airstream.state.Var
import com.raquo.laminar.api.L.{div, render}
import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.models.NodeId
import org.jpablo.graphexplorer.viewer.state.{ViewTarget, ViewerState}
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global

/** The state of the rows of the table: a change reaches only the rows that change. */
class NodeFlagsSpec extends FunSuite, TestHelpers, LoggedChecks:
  def checkPrefix = "NodeFlagsSpec"

  override def munitFixtures = List(mockStorageFixture())

  private def ids(names: String*): Set[NodeId] = names.map(NodeId(_)).toSet

  private def withOwner(body: ManualOwner => Unit): Unit =
    val owner = ManualOwner()
    try body(owner)
    finally owner.killSubscriptions()

  /** The value of a signal for a reader that comes now. */
  private def now(signal: Signal[Boolean]): Boolean =
    var value = Option.empty[Boolean]
    withOwner(signal.foreach(v => value = Some(v))(using _))
    value.getOrElse(fail("the signal has no value"))

  test("a change reaches only the nodes that change"):
    withOwner: owner =>
      val flags = NodeFlags()
      var calls = Vector.empty[String]
      for name <- List("a", "b", "c", "d") do flags.of(NodeId(name)).changes.foreach(on => calls :+= s"$name $on")(using owner)
      def change(names: String*): Set[String] =
        calls = Vector.empty
        flags.set(ids(names*))
        check(calls.distinct == calls, s"a node got a value two times: $calls")
        calls.toSet
      check(change("a") == Set("a true"), s"the first node: $calls")
      check(change("b", "c") == Set("a false", "b true", "c true"), s"two other nodes: $calls")
      check(change("c", "d") == Set("b false", "d true"), s"c stays: $calls")
      check(change("c", "d").isEmpty, s"the same nodes: $calls")
      check(change() == Set("c false", "d false"), s"no node: $calls")

  test("a row that comes later has the value of now"):
    val flags = NodeFlags()
    flags.set(ids("a", "b"))
    check(now(flags.of(NodeId("a"))) && !now(flags.of(NodeId("c"))), "the first rows")
    // No row reads these nodes while the set changes.
    flags.set(ids("b", "c"))
    check(!now(flags.of(NodeId("a"))) && now(flags.of(NodeId("b"))) && now(flags.of(NodeId("c"))), "after a change")

  test("the value is correct for a row that comes while the selection changes"):
    withOwner: owner =>
      val flags    = NodeFlags()
      val selected = Var(ids("a"))
      var seen     = Vector.empty[Boolean]
      // A subscription sets the flags, and the next one makes the rows, as in the table.
      selected.signal.foreach(flags.set)(using owner)
      selected.signal.foreach(_ => seen :+= now(flags.of(NodeId("b"))))(using owner)
      selected.set(ids("b"))
      check(seen.head == false, s"at the start: $seen")
      check(now(flags.of(NodeId("b"))) && !now(flags.of(NodeId("a"))), "at the end")

  test("in the table, one row has the highlight of the keys"):
    val owner = ManualOwner()
    val box   = dom.document.createElement("div")
    TestHelpers.sharedGraphviz
      .flatMap: graphviz =>
        val state = ViewerState(ViewTarget.diagram("node-flags"), graphviz, initialSource = Some("digraph G { a; b; c }"))(using owner)
        state.nodeTable.update(_.copy(isOpen = true))
        dom.document.body.appendChild(box)
        val root = render(box, div(NodeTablePane(state)))
        Waits
          .settle(box.querySelectorAll(".nt-row").length == 3, timeoutMs = 10000)
          .map: _ =>
            for name <- List("a", "b") do
              val down = new dom.KeyboardEventInit:
                key = "ArrowDown"
                bubbles = true
              box.querySelector(".nt-table").dispatchEvent(new dom.KeyboardEvent("keydown", down))
              val rows = box.querySelectorAll(".nt-cursor .nt-label").toList.map(_.textContent)
              check(rows == List(name), s"the rows with the highlight are $rows, and not $name")
          .transform: outcome =>
            // The stored settings outlive the mock storage of a test.
            state.nodeTable.update(_.copy(isOpen = false))
            root.unmount()
            outcome
      .transform: outcome =>
        box.remove()
        owner.killSubscriptions()
        outcome
