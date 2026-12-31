package org.jpablo.graphexplorer.viewer.components.leftPanel

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.render
import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.state.{ViewerState, ViewTarget}
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The Elements list with no row says why, and it gives the next step when there is one. */
class ElementsGapSpec extends FunSuite, TestHelpers, LoggedChecks:

  def checkPrefix = "ElementsGapSpec"

  override def munitFixtures = List(mockStorageFixture())

  private def withList(source: String)(body: (ViewerState, dom.Element) => Future[Unit]): Future[Unit] =
    val owner = ManualOwner()
    val box   = dom.document.createElement("div")
    withGraphvizAsync: graphviz =>
      val state = ViewerState(ViewTarget.diagram("elements-gap"), graphviz, initialSource = Some(source))(using owner)
      dom.document.body.appendChild(box)
      val root = render(box, ElementsList(state))
      body(state, box).transform: outcome =>
        root.unmount()
        box.remove()
        owner.killSubscriptions()
        outcome

  private def title(box: dom.Element): String =
    Option(box.querySelector(".gx-empty-title")).map(_.textContent).getOrElse("")

  private def settled(what: String)(condition: => Boolean): Future[Unit] =
    Waits.settle(condition, timeoutMs = 5000).map(_ => check(condition, what))

  private def typeFilter(box: dom.Element, text: String): Unit =
    val filter = box.querySelector("input").asInstanceOf[dom.html.Input]
    filter.value = text
    filter.dispatchEvent(new dom.Event("input", new dom.EventInit { bubbles = true }))

  private def clickButton(box: dom.Element): Unit =
    box.querySelector(".gx-empty button").asInstanceOf[dom.html.Button].click()

  test("a diagram with no element says so"):
    withList("digraph G {}"): (_, box) =>
      settled("the list does not say that there are no elements")(title(box) == "No elements yet")

  test("a filter that matches nothing names its text, and the button clears it"):
    withList("digraph G { a -> b }"): (_, box) =>
      for
        _ <- settled("a list with rows shows an empty state")(box.querySelector(".el-row") != null && title(box).isEmpty)
        _ = typeFilter(box, "zebra")
        _ <- settled("the list does not name the filter")(title(box) == "Nothing found for “zebra”")
        _ = clickButton(box)
        _ <- settled("the button does not clear the filter")(title(box).isEmpty && box.querySelector("input").asInstanceOf[dom.html.Input].value.isEmpty)
      yield ()
