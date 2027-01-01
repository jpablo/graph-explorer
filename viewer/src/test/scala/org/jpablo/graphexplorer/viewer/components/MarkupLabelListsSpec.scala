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

/** The lists and the headings show the text of a label as the canvas draws it: with no tag, with each backslash one
  * time, and with no escape for a line end.
  *
  * Found on 2026-12-30: for `label=<<b>C:\\logs</b>>`, the canvas showed `C:\logs`, and the Elements list and the
  * headings showed `C:\\logs`. The rows for the cells of a table also showed the tags of a cell. A Mermaid label with
  * markup and a `<br/>` showed `\n`.
  *
  * Also found then: for `label="one\ltwo\l"`, the lists showed `\l`. A record field `C:\\logs` showed two backslashes.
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

    /** The labels of the rows of the Elements list, in the order of the list. A node also has a row below each node that an
      * arrow connects it to.
      */
    def rows: List[String] = all("#elements-list .el-label").map(_.textContent)

    /** The dim texts at the end of a row: an id, a port or the label of an arrow. */
    def ids: List[String] = all("#elements-list .el-id").map(_.textContent)

    /** The labels of the rows for the cells of a table or a record, with their tooltips. */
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
            // Each node starts closed.
            val closed = box.querySelectorAll("#elements-list .el-closed")
            (0 until closed.length).map(closed(_).asInstanceOf[dom.html.Element]).foreach(_.click())
            body(View(state, box)).transform(outcome => { root.unmount(); outcome })
      .transform: outcome =>
        box.remove()
        owner.killSubscriptions()
        outcome

  private def same(found: List[String], want: List[String], what: String): Unit =
    check(found == want, s"$what: $found, not $want")

  for (language, source, shown) <- List(
      ("DOT, markup", """digraph Gr { nd [label=<<b>C:\\logs</b><br/>x>]; nd -> t }""", """C:\logs x"""),
      ("Mermaid, markup", "flowchart TD\n  nd[\"<b>C:\\logs</b><br/>x\"] --> t\n", """C:\logs x"""),
      ("DOT, no markup", """digraph Gr { nd [label="C:\\logs\lx\l"]; nd -> t }""", """C:\logs x"""),
      ("DOT, record", """digraph Gr { nd [shape=record, label="C:\\logs\lx\l"]; nd -> t }""", """C:\logs x"""),
      ("Mermaid, no markup", "flowchart TD\n  nd[\"C:\\logs<br/>x\"] --> t\n", """C:\logs x""")
    )
  do
    test(s"$language: the list and the headings show the drawn text of a label"):
      withLists(source): view =>
        same(view.rows, List(shown, "t", "t", shown), "the rows")
        view.state.selection.set(ElementIds(Set(NodeId("nd"))))
        Waits
          .settle(view.heading.nonEmpty, timeoutMs = 2000)
          .map: _ =>
            same(view.heading, List(shown), "the heading")
            same(view.path, List(shown), "the path")

    test(s"$language: the filter finds the drawn text of a label"):
      withLists(source): view =>
        view.filter("""C:\logs x""")
        Waits
          .settle(!view.rows.contains("t"), timeoutMs = 2000)
          .map(_ => same(view.rows, List(shown), "the rows"))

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

  test("the rows for the fields of a record show the drawn text of each field"):
    val record = """<p> C:\\logs|one\ltwo\l|{a \| b|}"""
    withLists(s"""digraph Gr { nd [shape=record, label="$record"]; nd:p -> t }"""): view =>
      Waits
        .settle(view.cells.nonEmpty, timeoutMs = 2000)
        .map: _ =>
          val texts = List("""C:\logs""", "one two", "a | b")
          same(view.cells.map(_._1), texts :+ "—", "the rows")
          same(view.cells.map(_._2), texts :+ "", "the tooltips")
          val cells   = view.state.recordCells
          val choices = cells.cellChoicesIn(view.state.fullGraphNow(), NodeId("nd"))
          same(choices.map(_.text).toList, texts :+ "", "the choices")
          // The Edit Cell dialog edits the escapes, thus its text keeps them.
          same(
            cells.cellBoxes(NodeId("nd")).map(b => cells.cellDisplayText(SelectedCell(NodeId("nd"), b.path))).toList,
            List("""C:\\logs""", """one\ltwo\l""", "a | b", ""),
            "the texts of the dialog"
          )

  test("the row of a group and the label of an arrow show the drawn text"):
    withLists("""digraph Gr { subgraph cluster_g { label="G:\\new\lz\l"; nd }; nd -> t [label="up\rdown\r"] }"""): view =>
      Future:
        same(view.rows.take(1), List("""G:\new z"""), "the group")
        same(view.ids.filter(_.contains("up")), List("up down", "up down"), "the label of the arrow, below each of its two nodes")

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
