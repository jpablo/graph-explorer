package org.jpablo.graphexplorer.viewer.components

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.{div, render}
import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.components.inspector.InspectorPane
import org.jpablo.graphexplorer.viewer.components.leftPanel.ElementsList
import org.jpablo.graphexplorer.viewer.models.{ElementIds, NodeId}
import org.jpablo.graphexplorer.viewer.state.{SelectedCell, ViewTarget, ViewerState}
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The lists and the headings show the text of a label with markup as the canvas draws it: with no tag, and each
  * backslash one time.
  *
  * Found on 2026-12-30: for `label=<<b>C:\\logs</b>>`, the canvas showed `C:\logs`, and the Elements list and the
  * headings showed `C:\\logs`. The rows for the cells of a table also showed the tags of a cell. A Mermaid label with
  * markup and a `<br/>` showed `\n`.
  */
class MarkupLabelListsSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "MarkupLabelListsSpec"

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  override def munitFixtures = List(mockStorageFixture())

  private final class View(val state: ViewerState, box: dom.html.Element):
    private def all(selector: String): List[dom.html.Element] =
      val found = box.querySelectorAll(selector)
      (0 until found.length).map(found(_).asInstanceOf[dom.html.Element]).toList

    /** The labels of the elements in the Elements list, in the order of the list. The titles of its parts are no elements. */
    def rows: List[String] = all("#elements-list .el-label").map(_.textContent).filterNot(Set("Nodes", "Arrows"))

    /** The labels of the rows for the cells of a table, with their tooltips. */
    def cells: List[(String, String)] =
      all("#elements-list .el-cell-row .el-label").map(r => r.textContent -> r.getAttribute("title"))

    def filter(text: String): Unit =
      val input = all("#elements-list input").head.asInstanceOf[dom.html.Input]
      input.value = text
      input.dispatchEvent(new dom.Event("input", new dom.EventInit { bubbles = true }))

    /** The label of the selected element under its id, and its step in the path. */
    def heading: List[String] = all("#inspector .gx-identity-label").map(_.textContent)
    def path: List[String]    = all("#inspector .gx-crumb-focus").map(_.textContent)

  private def withLists(source: String)(body: View => Future[Unit]): Future[Unit] =
    val owner = ManualOwner()
    val box   = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    dom.document.body.appendChild(box)
    TestHelpers.sharedGraphviz
      .flatMap: graphviz =>
        val state = ViewerState(ViewTarget.diagram("markup-label-lists"), graphviz, initialSource = Some(source))(using owner)
        def ready = state.fullGraphNow().nodeIds.contains(NodeId("nd"))
        Waits
          .settle(ready, timeoutMs = 10000)
          .flatMap: _ =>
            check(ready, s"precondition: the source did not load:\n$source")
            val root = render(box, div(ElementsList(state), InspectorPane(state)))
            body(View(state, box)).transform(outcome => { root.unmount(); outcome })
      .transform: outcome =>
        box.remove()
        owner.killSubscriptions()
        outcome

  private def same(found: List[String], want: List[String], what: String): Unit =
    check(found == want, s"$what: $found, not $want")

  for (language, source, shown) <- List(
      ("DOT", """digraph Gr { nd [label=<<b>C:\\logs</b><br/>x>]; nd -> t }""", """C:\logs x"""),
      ("Mermaid", "flowchart TD\n  nd[\"<b>C:\\logs</b><br/>x\"] --> t\n", """C:\logs x""")
    )
  do
    test(s"$language: the list and the headings show the drawn text of a label with markup"):
      withLists(source): view =>
        same(view.rows.filter(_.contains("logs")), List(shown, s"$shown → t"), "the rows")
        view.state.selection.set(ElementIds(Set(NodeId("nd"))))
        Waits
          .settle(view.heading.nonEmpty, timeoutMs = 2000)
          .map: _ =>
            same(view.heading, List(shown), "the heading")
            same(view.path, List(shown), "the path")

    test(s"$language: the filter finds the drawn text of a label with markup"):
      withLists(source): view =>
        view.filter("""C:\logs x""")
        Waits
          .settle(!view.rows.contains("t"), timeoutMs = 2000)
          .map(_ => same(view.rows, List(shown, s"$shown → t"), "the rows"))

  test("the rows for the cells of a table show the drawn text of each cell"):
    val table =
      """<table><tr><td port="p"><b>Task 1</b></td><td>C:\\logs</td><td><i>a</i><br/>b</td><td></td></tr></table>"""
    withLists(s"digraph Gr { nd [shape=plaintext, label=<$table>]; nd:p -> t }"): view =>
      Waits
        .settle(view.cells.nonEmpty, timeoutMs = 2000)
        .map: _ =>
          val texts = List("Task 1", """C:\logs""", "a b")
          same(view.cells.map(_._1), texts :+ "—", "the rows")
          same(view.cells.map(_._2), texts :+ "", "the tooltips")
          // The Cell list of the Arrow ends card.
          val choices = view.state.recordCells.cellChoicesIn(view.state.fullGraphNow(), NodeId("nd"))
          same(choices.map(_.text).toList, texts :+ "", "the choices")

  // The Edit Cell dialog edits the markup, thus its text keeps the tags and each escape.
  test("the text of the Edit Cell dialog keeps the markup"):
    val table = """<table><tr><td><b>Task 1</b></td><td>C:\\logs</td></tr></table>"""
    withLists(s"digraph Gr { nd [shape=plaintext, label=<$table>] }"): view =>
      Future:
        val cells = view.state.recordCells
        same(
          cells.cellBoxes(NodeId("nd")).map(b => cells.cellDisplayText(SelectedCell(NodeId("nd"), b.path))).toList,
          List("<b>Task 1</b>", """C:\\logs"""),
          "the texts of the dialog"
        )

end MarkupLabelListsSpec
