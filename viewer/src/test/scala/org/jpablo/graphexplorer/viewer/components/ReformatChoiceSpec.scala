package org.jpablo.graphexplorer.viewer.components

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.render
import munit.FunSuite
import org.jpablo.graphexplorer.gxcore.command.SourceCommand
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.models.{ElementId, NodeId}
import org.jpablo.graphexplorer.viewer.state.{ViewerState, ViewTarget}
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The alert that gives the choice "Apply and reformat" (M.15, question 6).
  *
  * A canvas edit that would remove content from the source does not apply. The alert shows why, and two buttons. The
  * tests click the buttons of the real alert, in the corner of the error alert, as `TopLevel` puts it.
  */
class ReformatChoiceSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "ReformatChoiceSpec"

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  override def munitFixtures = List(mockStorageFixture())

  private val api = NodeId("api")

  private val withComment = "// a note\ndigraph G {\n  api -> db\n}"

  private final class Page(val state: ViewerState, val box: dom.Element):
    def alert: Option[dom.Element] = Option(box.querySelector(".reformat-choice"))
    def button(label: String): dom.html.Button =
      val found = alert.toList
        .flatMap(a => (0 until a.querySelectorAll("button").length).map(a.querySelectorAll("button")(_)))
        .collectFirst { case b: dom.html.Button if b.textContent.trim == label => b }
      check(found.isDefined, s"the alert has no button '$label': ${box.innerHTML.take(400)}")
      found.get
    /** A canvas edit: set `color=red` on the node `api`, as a click of the toolbar does. */
    def colorApiRed(): Unit =
      state.history.markGesture()
      state.runSourceCommand(SourceCommand.SetAttribute(Set[ElementId](api), "color", "red"))

  private def withAlert(body: Page => Future[Unit]): Future[Unit] =
    val owner = ManualOwner()
    val box   = dom.document.createElement("div")
    dom.document.body.appendChild(box)
    TestHelpers.sharedGraphviz
      .flatMap: graphviz =>
        val state = ViewerState(ViewTarget.diagram("reformat-choice-spec"), graphviz, initialSource = Some(withComment))(using owner)
        val root  = render(box, ErrorAlert(state.errorBus, ReformatChoice(state)))
        Waits
          .settle(state.fullGraphNow().nodeIds.contains(api), timeoutMs = 10000)
          .flatMap: _ =>
            check(state.fullGraphNow().nodeIds.contains(api), "precondition: the diagram did not load")
            body(Page(state, box))
          .transform(outcome => { root.unmount(); outcome })
      .transform: outcome =>
        box.remove()
        owner.killSubscriptions()
        outcome

  test("a refused canvas edit shows why, and Apply and reformat applies it as one undo step"):
    withAlert: p =>
      p.colorApiRed()
      afterMicrotasks:
        same(p.state.sourceText.now(), withComment, "the canvas edit removed the comment")
        check(p.alert.isDefined, "the refused edit shows no alert")
        check(p.alert.exists(_.textContent.toLowerCase.contains("comments")), s"the alert does not name the comments: ${p.alert.map(_.textContent)}")

        p.button("Apply and reformat").click()
        val reformatted = p.state.sourceText.now()
        check(reformatted.contains("color=\"red\""), s"Apply and reformat did not apply the edit:\n$reformatted")
        check(!reformatted.contains("a note"), s"Apply and reformat kept the comment:\n$reformatted")
        check(p.alert.isEmpty, "the alert stays after the choice")

        p.state.history.undo()
        same(p.state.sourceText.now(), withComment, "one undo did not put back the source")

  test("Dismiss removes the alert, and the source stays as it is"):
    withAlert: p =>
      p.colorApiRed()
      afterMicrotasks:
        p.button("Dismiss").click()
        check(p.alert.isEmpty, "the alert stays after Dismiss")
        same(p.state.sourceText.now(), withComment, "Dismiss changed the source")
        check(!p.state.history.canUndoNow, "Dismiss made an undo step")

  test("a change of the source removes the alert, because the offer is stale"):
    withAlert: p =>
      p.colorApiRed()
      afterMicrotasks:
        check(p.alert.isDefined, "precondition: the refused edit shows an alert")
        p.state.sourceText.set(withComment + "\n")
        check(p.alert.isEmpty, "the alert stays after a change of the source")
