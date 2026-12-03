package org.jpablo.graphexplorer.viewer.state

import com.raquo.laminar.api.L.EventBus
import munit.FunSuite
import org.jpablo.graphexplorer.viewer.components.attributes.rows.RowBuilder
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.models.{AttrStatus, AttributeId, AttributeUpdates, ElementIds, NodeId}
import org.jpablo.graphexplorer.viewer.utils.TestHelpers

import scala.concurrent.ExecutionContext.Implicits.global

/** The attribute rows of the selection toolbar, of the Diagram panel and of a table cell send source commands (D1).
  *
  * `AttributeFormsSpec` (gx-core) shows that the commands give the same graph as the old write through a lens. These
  * tests show the viewer side: a row write changes the source as one undo step, a write on a source with comments
  * keeps the comments, and a refused command tells the person why.
  *
  * A row write gets a text patch (design D2). `AttributeRowPatchesSpec` shows the patches, and the rule of lossy edits
  * (the refusal, the offer "Apply and reformat") for a row write with no patch.
  */
class AttributeRowCommandsSpec extends FunSuite with TestHelpers:

  override def munitFixtures = List(mockStorageFixture())

  private val plain = """digraph G {
                        |  api -> db
                        |  t [shape=plain, label=<<table border="0" cellborder="0"><tr><td port="p1">A</td><td>B</td></tr></table>>]
                        |}""".stripMargin

  private val withComments = "// a note\n" + plain

  /** The rows of the selection toolbar for `api`. */
  private def apiRows(state: ViewerState) = state.elementAttributesUpdates(ElementIds(Set(NodeId("api"))))

  /** The rows of the second cell of the table of `t`. */
  private def cellRows(state: ViewerState, path: List[Int] = List(0, 1)) =
    state.recordCells.cellAttributeUpdates(SelectedCell(NodeId("t"), path))

  /** A row write of `value` to `attribute`, as the UI does it. */
  private def write(rows: com.raquo.airstream.state.Var[AttributeUpdates], attribute: String, value: String): Unit =
    RowBuilder.simpleInputVar(AttributeId(attribute), rows).set(AttrStatus.Single(AttrValue(value)))

  private def collect(bus: EventBus[String]): () => List[String] =
    var messages = List.empty[String]
    bus.events.foreach(message => messages = message :: messages)(using com.raquo.laminar.api.L.unsafeWindowOwner)
    () => messages

  private def assertParsed(state: ViewerState, text: String): Unit =
    assertEquals(state.sourceText.now(), text, "precondition: the viewer shows the document")
    assert(state.fullGraphNow().nodeIds.contains(NodeId("t")), s"precondition: the graph parsed: ${state.fullGraphNow().nodeIds}")

  /** A row write on the plain source changes the source. One undo puts back the text. */
  private def applies(name: String, id: String)(edit: ViewerState => Unit)(expected: String)(using munit.Location): Unit =
    test(s"$name: a row write changes the source, as one undo step"):
      withGraphvizAsync: graphviz =>
        val errors   = EventBus[String]()
        val messages = collect(errors)
        val state    = ViewerState(ViewTarget.diagram(id), graphviz, errorBus = errors, initialSource = Some(plain))
        afterMicrotasks:
          assertParsed(state, plain)
          // The press on the row starts a new undo step (`UndoOps`).
          state.history.markGesture()
          edit(state)
        .flatMap: _ =>
          afterMicrotasks:
            val text = state.sourceText.now()
            assert(text.contains(expected), s"the row write did not reach the source:\n$text")
            assertEquals(messages(), Nil)
            assertEquals(state.reformatOffer.now(), None)
            state.history.undo()
            assertEquals(state.sourceText.now(), plain, "one undo did not put back the text")

  /** A row write on a source with comments gets a text patch (design D2): the comments stay, and there is no offer to
    * reformat. Before D2, the viewer refused the write, and "Apply and reformat" removed the comments (PR #92).
    */
  private def keepsComments(name: String, id: String)(edit: ViewerState => Unit)(expected: String)(using
      munit.Location
  ): Unit =
    test(s"$name: a row write on a source with comments keeps the comments, as one undo step"):
      withGraphvizAsync: graphviz =>
        val errors   = EventBus[String]()
        val messages = collect(errors)
        val state    = ViewerState(ViewTarget.diagram(id), graphviz, errorBus = errors, initialSource = Some(withComments))
        afterMicrotasks:
          assertParsed(state, withComments)
          state.history.markGesture()
          edit(state)
        .flatMap: _ =>
          afterMicrotasks:
            val text = state.sourceText.now()
            assert(text.startsWith("// a note\n"), s"the row write removed the comments:\n$text")
            assert(text.contains(expected), s"the row write did not reach the source:\n$text")
            assertEquals(state.reformatOffer.now(), None)
            assertEquals(messages(), Nil)
            state.history.undo()
            assertEquals(state.sourceText.now(), withComments, "one undo did not put back the text with the comments")

  // ------------------------------------------------------------ the selection toolbar

  applies("the selection toolbar", "rows-toolbar")(s => write(apiRows(s), "color", "red"))("api [color=red]")
  keepsComments("the selection toolbar", "rows-toolbar-lossy")(s => write(apiRows(s), "color", "red"))("api [color=red]")

  // ------------------------------------------------------------ the Diagram panel

  applies("the Diagram panel", "rows-diagram")(s => write(s.diagramAttributesUpdates, "rankdir", "LR"))("rankdir=LR")
  keepsComments("the Diagram panel", "rows-diagram-lossy")(s => write(s.diagramAttributesUpdates, "rankdir", "LR"))(
    "rankdir=LR"
  )

  // ------------------------------------------------------------ the rows of a table cell

  applies("a table cell", "rows-cell")(s => write(cellRows(s), "bgcolor", "red"))("bgcolor=\"red\"")
  keepsComments("a table cell", "rows-cell-lossy")(s => write(cellRows(s), "bgcolor", "red"))("bgcolor=\"red\"")

  test("a row write of a cell that is not in the table tells why, and the source stays"):
    // The cell rows read no attribute of a missing cell. Before D1, a write then changed nothing, with no message.
    // Now the command refuses it, and the message reaches the error alert.
    withGraphvizAsync: graphviz =>
      val errors   = EventBus[String]()
      val messages = collect(errors)
      val state    = ViewerState(ViewTarget.diagram("rows-cell-missing"), graphviz, errorBus = errors, initialSource = Some(plain))
      afterMicrotasks:
        assertParsed(state, plain)
        write(cellRows(state, List(5, 0)), "bgcolor", "red")
      .flatMap: _ =>
        afterMicrotasks:
          assertEquals(state.sourceText.now(), plain)
          assert(messages().exists(_.startsWith("set-cell-attribute:")), s"no message names the command: ${messages()}")
