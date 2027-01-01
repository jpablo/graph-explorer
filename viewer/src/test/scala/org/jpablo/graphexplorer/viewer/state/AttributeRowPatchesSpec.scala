package org.jpablo.graphexplorer.viewer.state

import com.raquo.airstream.state.Var
import com.raquo.laminar.api.L.EventBus
import munit.FunSuite
import org.jpablo.graphexplorer.viewer.components.attributes.rows.RowBuilder
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.models.{ArrowId, AttrStatus, AttributeId, AttributeUpdates, ElementId, ElementIds, NodeId}
import org.jpablo.graphexplorer.viewer.utils.TestHelpers

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** An attribute row write on a DOT source changes only the text of the statements that the edit touches (design D2,
  * second slice). The planner of `gx set` (`DotPatches`) makes the patch.
  *
  * The source is a file that a person wrote: it has comments, an order of statements that the printer does not use,
  * quotes where the printer puts none, and spaces around `=`. Before this slice, each row write printed the whole
  * source again: the web app removed the comments, and the desktop app refused the edit for the comments.
  *
  * When the planner gives no patch, the row write uses the print of the whole text, with the rule of lossy edits (PR
  * #92): the refusal, and the offer "Apply and reformat".
  */
class AttributeRowPatchesSpec extends FunSuite with TestHelpers:

  override def munitFixtures = List(mockStorageFixture())

  private val handWritten =
    """// Payments, written by hand.
      |digraph "payments" {
      |    "api" -> db [color = "gray50"];   /* the main path */
      |    web -> "api"
      |    node [fontname="Helvetica"]
      |    rankdir=LR
      |    web [label="Web app", shape=box]; // the front end
      |    t [shape=plain, label=<<table border="0" cellborder="0"><tr><td port="p1">A</td><td>B</td></tr></table>>]
      |    subgraph cluster_back {
      |        label = "Back end"
      |        db [shape = cylinder]
      |    }
      |}
      |""".stripMargin

  /** A text with a `node [...]` statement (ADR 0007). */
  private val withDefaults =
    """// Payments, written by hand.
      |digraph G {
      |  node [color=blue];
      |  t [color=red]; // the front end
      |  u;
      |}
      |""".stripMargin

  /** The line of the table node `t`. */
  private val tableLine =
    """    t [shape=plain, label=<<table border="0" cellborder="0"><tr><td port="p1">A</td><td>B</td></tr></table>>]"""

  // ------------------------------------------------------------------ helpers

  /** A row write of `value` to `attribute`, as the UI does it. */
  private def write(rows: Var[AttributeUpdates], attribute: String, value: String): Unit =
    RowBuilder.simpleInputVar(AttributeId(attribute), rows).set(AttrStatus.Single(AttrValue(value)))

  /** A row remove of `attribute`, as the trash button of a row does it. */
  private def remove(rows: Var[AttributeUpdates], attribute: String): Unit =
    RowBuilder.simpleInputVar(AttributeId(attribute), rows).set(AttrStatus.Missing)

  /** The rows of the selection toolbar for the element `id`. */
  private def rowsOf(state: ViewerState, id: ElementId) =
    state.elementAttributesUpdates(ElementIds(Set(id)))

  /** The arrow from `source` to `target`. */
  private def arrow(state: ViewerState, source: String, target: String): ArrowId =
    state.fullGraphNow().arrows.values.find(a => a.source == NodeId(source) && a.target == NodeId(target)) match
      case Some(a) => a.id
      case None    => fail(s"no arrow $source -> $target in ${state.fullGraphNow().arrowIds}")

  private def collect(bus: EventBus[String]): () => List[String] =
    var messages = List.empty[String]
    bus.events.foreach(message => messages = message :: messages)(using com.raquo.laminar.api.L.unsafeWindowOwner)
    () => messages

  /** The text between the same start and the same end of `before` and `after`, as a range of `before`. */
  private def changedRange(before: String, after: String): (Int, Int) =
    val max   = math.min(before.length, after.length)
    val start = (0 until max).find(i => before(i) != after(i)).getOrElse(max)
    val end   = (0 until max - start).find(i => before(before.length - 1 - i) != after(after.length - 1 - i)).getOrElse(max - start)
    (start, before.length - end)

  /** A view of `source`, after the parse of the source. `body` gets the view and the messages of the error bus. */
  private def withSource(id: String, source: String)(
      body: (ViewerState, () => List[String]) => Future[Unit]
  ): Future[Unit] =
    withGraphvizAsync: graphviz =>
      val errors   = EventBus[String]()
      val messages = collect(errors)
      val state    = ViewerState(ViewTarget.diagram(id), graphviz, errorBus = errors, initialSource = Some(source))
      afterMicrotasks:
        assertEquals(state.sourceText.now(), source, "precondition: the viewer shows the document")
        assert(state.fullGraphNow().nodeIds.contains(NodeId("t")), s"precondition: the graph parsed: ${state.fullGraphNow().nodeIds}")
      .flatMap(_ => body(state, messages))

  /** A row write on the hand-written source gives the text `expected`, with no refusal, no offer and no message. One
    * undo gives back the bytes of the source (law L5).
    */
  private def patches(name: String, id: String)(edit: ViewerState => Unit)(expected: String => String)(using
      munit.Location
  ): Unit =
    test(s"$name: a row write changes only the text of its statement, and one undo gives back the bytes"):
      withSource(id, handWritten): (state, messages) =>
        afterMicrotasks:
          state.history.markGesture()
          edit(state)
        .flatMap: _ =>
          afterMicrotasks:
            assertEquals(messages(), Nil)
            assertEquals(state.reformatOffer.now(), None, "a patch removes no content, so there is no offer")
            assertEquals(state.sourceText.now(), expected(handWritten))
            state.history.undo()
            assertEquals(state.sourceText.now(), handWritten, "one undo did not give back the bytes of the source")

  // ------------------------------------------------------------ the selection toolbar

  patches("a new value of a node", "patch-node-new")(s => write(rowsOf(s, NodeId("web")), "color", "red")):
    _.replace(
      """    web [label="Web app", shape=box]; // the front end""",
      """    web [label="Web app", shape=box, color=red]; // the front end"""
    )

  patches("a changed value of a node in a group, with spaces around =", "patch-node-changed")(s =>
    write(rowsOf(s, NodeId("db")), "shape", "box")
  ):
    _.replace("db [shape = cylinder]", "db [shape = box]")

  patches("a changed value of an arrow in quotes", "patch-arrow")(s => write(rowsOf(s, arrow(s, "api", "db")), "color", "red")):
    _.replace("""[color = "gray50"]""", """[color = "red"]""")

  patches("a removed value of a node", "patch-node-remove")(s => remove(rowsOf(s, NodeId("web")), "shape")):
    _.replace("""web [label="Web app", shape=box];""", """web [label="Web app"];""")

  // ------------------------------------------------------------ the Diagram panel

  patches("a changed value of the diagram", "patch-diagram")(s => write(s.diagramAttributesUpdates, "rankdir", "TB")):
    _.replace("    rankdir=LR\n", "    rankdir=TB\n")

  // ------------------------------------------------------------ the rows of a table cell

  test("a table cell: a row write changes only the text of the label of the table, and one undo gives back the bytes"):
    withSource("patch-cell", handWritten): (state, messages) =>
      afterMicrotasks:
        state.history.markGesture()
        write(state.recordCells.cellAttributeUpdates(SelectedCell(NodeId("t"), List(0, 1))), "bgcolor", "red")
      .flatMap: _ =>
        afterMicrotasks:
          assertEquals(messages(), Nil)
          assertEquals(state.reformatOffer.now(), None)
          val text = state.sourceText.now()
          val (start, end) = changedRange(handWritten, text)
          val labelStart   = handWritten.indexOf("label=<") + "label=".length
          val labelEnd     = handWritten.indexOf(tableLine) + tableLine.length - "]".length
          assert(
            labelStart <= start && end <= labelEnd,
            s"the change ($start, $end) is not in the label of the table ($labelStart, $labelEnd):\n$text"
          )
          assert(text.contains("""bgcolor="red""""), s"the cell has no new value:\n$text")
          state.history.undo()
          assertEquals(state.sourceText.now(), handWritten, "one undo did not give back the bytes of the source")

  // ------------------------------------------------------------ no patch: the print, with the rule of lossy edits

  /** The value of `attribute` of the node `id`. */
  private def valueOf(state: ViewerState, id: String, attribute: String): Option[String] =
    state.fullGraphNow().nodes(NodeId(id)).attributes.get(AttributeId(attribute)).map(_.toString)

  test("a remove of a value that a node list gives has no patch: the print is refused for the comments, and Apply and reformat applies it"):
    // `t, u [color=red]` also gives the color to `u`, so the planner gives no patch (`shared-statement`). The print of the
    // whole text removes the comments, so the viewer refuses the edit and offers "Apply and reformat" (PR #92).
    val nodeList = "// Payments, written by hand.\ndigraph G {\n  t, u [color=red];\n}\n"
    withSource("patch-fallback", nodeList): (state, messages) =>
      afterMicrotasks:
        assertEquals(valueOf(state, "t", "color"), Some("red"), "precondition: t gets the color of the node list")
        state.history.markGesture()
        remove(rowsOf(state, NodeId("t")), "color")
      .flatMap: _ =>
        afterMicrotasks:
          assertEquals(state.sourceText.now(), nodeList, "the edit with no patch changed the text before the offer")
          val offer = state.reformatOffer.now()
          assert(offer.exists(_.message.contains("the comments")), s"the offer does not name the comments: $offer")
          offer.foreach(_.accept())
          val text = state.sourceText.now()
          assert(!text.contains("// Payments"), s"Apply and reformat did not print the whole text:\n$text")
          assertEquals(valueOf(state, "t", "color"), None, "Apply and reformat did not apply the remove")
          assertEquals(messages(), Nil)
          state.history.undo()
          assertEquals(state.sourceText.now(), nodeList, "one undo did not give back the text with the comments")

  // ------------------------------------------------------------ the node statements (ADR 0007)

  test("a reset gives the value of the node statement, and the statement and the comments stay"):
    withSource("patch-default", withDefaults): (state, messages) =>
      afterMicrotasks:
        remove(rowsOf(state, NodeId("t")), "color")
        assertEquals(state.sourceText.now(), withDefaults.replace("t [color=red];", "t;"))
        assertEquals(valueOf(state, "t", "color"), Some("blue"))
        remove(rowsOf(state, NodeId("u")), "color")
        assertEquals(state.sourceText.now(), withDefaults.replace("t [color=red];", "t;"))
        assertEquals(state.reformatOffer.now(), None)
        assertEquals(messages(), Nil)

  test("a print of the whole text keeps the node statement, and a later reset gives its value"):
    val noComments = withDefaults.linesIterator.map(_.takeWhile(_ != '/')).filter(_.nonEmpty).mkString("\n")
    withSource("print-default", noComments): (state, messages) =>
      afterMicrotasks:
        state.createGroupWithLabel(ElementIds(Set(NodeId("u"))), AttrValue("Front"))
        assert(state.sourceText.now().contains("node ["), s"the print lost the node statement:\n${state.sourceText.now()}")
        assertEquals(valueOf(state, "u", "color"), Some("blue"), "the print keeps the values")
        assertEquals(valueOf(state, "t", "color"), Some("red"), "the print keeps the values")
        val printed = state.sourceText.now()
        remove(rowsOf(state, NodeId("t")), "color")
        assertEquals(valueOf(state, "t", "color"), Some("blue"))
        assert(!state.sourceText.now().contains("red"), state.sourceText.now())
        remove(rowsOf(state, NodeId("u")), "color")
        assertEquals(valueOf(state, "u", "color"), Some("blue"))
        assertNotEquals(state.sourceText.now(), printed)
        assertEquals(messages(), Nil)

  // ------------------------------------------------------------ the patch for the source editor

  test("the viewer gives the source editor the patch of an attribute edit, and no patch for a print"):
    withSource("patch-for-editor", handWritten): (state, _) =>
      afterMicrotasks:
        write(rowsOf(state, NodeId("web")), "color", "red")
        val patched = state.sourceText.now()
        val patch   = state.phases.textPatch(handWritten, patched)
        assert(patch.isDefined, "the viewer gives no patch for an attribute edit")
        assertEquals(patch.get.apply(handWritten), patched)
        assertEquals(patch.get.edits.size, 1, s"the patch is not one edit: ${patch.get}")
        assertEquals(state.phases.textPatch(handWritten, handWritten + " "), None, "a patch for other texts")
        // A group is not an attribute edit: the viewer prints the whole text, and it gives no patch.
        state.createGroupWithLabel(ElementIds(Set(NodeId("web"))), AttrValue("Front"))
        val offer = state.reformatOffer.now()
        assert(offer.isDefined, "precondition: the group edit gets the offer to reformat")
        offer.foreach(_.accept())
        val printed = state.sourceText.now()
        assertNotEquals(printed, patched, "precondition: Apply and reformat did not print the text")
        assertEquals(state.phases.textPatch(patched, printed), None)

  test("a source with no comments also gets a patch, not the print of the whole text"):
    val noComments =
      """digraph G {
        |  b; a
        |  a -> b [label = "x"]
        |  t [shape=plain, label=<<table><tr><td>A</td></tr></table>>]
        |}
        |""".stripMargin
    withSource("patch-no-comments", noComments): (state, messages) =>
      afterMicrotasks:
        write(rowsOf(state, NodeId("a")), "color", "red")
        assertEquals(messages(), Nil)
        assertEquals(state.sourceText.now(), noComments.replace("  b; a\n", "  b; a [color=red]\n"))
