package org.jpablo.graphexplorer.viewer.components

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.{div, render}
import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.backends.DiagramFormat
import org.jpablo.graphexplorer.viewer.components.codeMirror.{ChangeSpec, EditorView, TransactionSpec}
import org.jpablo.graphexplorer.viewer.components.labelEditor.FormattedEditor
import org.jpablo.graphexplorer.viewer.formats.dot.DotText
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{Label, Shape}
import org.jpablo.graphexplorer.viewer.models.{ArrowDirection, Attributes, NodeId}
import org.jpablo.graphexplorer.viewer.state.{ViewerState, ViewTarget}
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js

/** The Edit Label dialog of a record node shows its whole label as record syntax.
  *
  * Found on 2026-12-29: the dialog used the escapes of a plain label. The record escape `\<` then became `\\<` in the
  * preview and in the source, and the record parser read a port in place of the text `<`. Thus an edit removed text.
  *
  * The expected drawing comes from Graphviz: the test draws the source, and compares its node with the preview.
  */
class EditRecordLabelDialogSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "EditRecordLabelDialogSpec"

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  override def munitFixtures = List(mockStorageFixture())

  private val r = NodeId("r")

  /** What a drawing of a record shows: its texts, and the number of the lines between its fields. */
  final case class Drawn(texts: Seq[String], fieldLines: Int) derives CanEqual

  private def drawn(node: dom.Element): Drawn =
    Drawn(
      node.querySelectorAll("text").toSeq.map(_.textContent.trim),
      node.querySelectorAll("polyline").length
    )

  /** The tabs of the label editor. */
  enum Tab(val name: String) derives CanEqual:
    case Formatted extends Tab("formatted")
    case Source    extends Tab("source")

  final class Dialog(val state: ViewerState, val box: dom.html.Element):
    def find(selector: String): Option[dom.html.Element] =
      Option(box.querySelector(selector)).map(_.asInstanceOf[dom.html.Element])

    def isOpen: Boolean = find("dialog").isDefined

    def preview: Option[Drawn] = find(".gx-label-preview svg").map(drawn)

    /** The node `r` as Graphviz draws the current source. None when Graphviz refuses the source. */
    def canvas: Option[Drawn] =
      state.graphviz
        .textToSvgOnly(DotText(state.sourceText.now()))
        .toOption
        .flatMap(svg => svg.querySelectorAll("g.node").toSeq.find(_.querySelector("title").textContent == r.value))
        .map(drawn)

    def label: Option[String] =
      state.fullGraphNow().getNode(r).flatMap(_.attributes.get(Label.attrId)).map(_.toString)

    def show(tab: Tab): Future[Unit] =
      find(s"[data-gx-tab=${tab.name}]").foreach(_.click())
      val editor = tab match
        case Tab.Formatted => ".ProseMirror"
        case Tab.Source    => ".cm-content"
      Waits
        .settle(find(editor).isDefined)
        .map(_ => check(find(editor).isDefined, s"precondition: the tab $tab has no editor"))

    private def formatted = FormattedEditor.viewOf(box)
    private def source    = find(".cm-editor").map(EditorView.findFromDOM)

    /** The text of the open tab, one line for each line of the editor. */
    def text: String =
      formatted match
        case Some(view) =>
          val doc = view.state.doc
          (0 until doc.childCount).map(i => doc.child(i).textContent).mkString("\n")
        case None => source.fold("")(_.state.doc.toString)

    /** Type `added` at the end of the text of the open tab. */
    def append(added: String): Unit =
      formatted match
        case Some(view) => view.dispatch(view.state.tr.insertText(added))
        case None =>
          source.foreach: view =>
            view.dispatch(new TransactionSpec {
              changes = new ChangeSpec {
                from   = view.state.doc.length
                insert = added
              }
            })

    /** Press `key` in the open editor. Enter is the same action as the button Ok. */
    def press(name: String, shift: Boolean = false): Unit =
      val init = js.Dynamic.literal(key = name, shiftKey = shift, bubbles = true, cancelable = true)
      find(".ProseMirror, .cm-content").foreach:
        _.dispatchEvent(new dom.KeyboardEvent("keydown", init.asInstanceOf[dom.KeyboardEventInit]))

  /** Load `source`, mount the dialogs, run `open`, and give the open dialog to `body`. */
  private def withState(source: String)(open: ViewerState => Unit)(body: Dialog => Future[Unit]): Future[Unit] =
    val owner = ManualOwner()
    val box   = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    dom.document.body.appendChild(box)
    TestHelpers.sharedGraphviz
      .flatMap: graphviz =>
        val state = ViewerState(ViewTarget.diagram("edit-record-label-spec"), graphviz, initialSource = Some(source))(using owner)
        Waits
          .settle(state.fullGraphNow().nodeIds.nonEmpty, timeoutMs = 10000)
          .flatMap: _ =>
            check(state.fullGraphNow().nodeIds.nonEmpty, "precondition: the diagram did not load")
            val root   = render(box, div(EditLabelDialog(state), NewNodeLabelDialog(state)))
            val dialog = Dialog(state, box)
            open(state)
            Waits
              .settle(dialog.find("[data-gx-tab=source]").isDefined)
              .flatMap: _ =>
                check(dialog.isOpen, "precondition: the dialog did not open")
                body(dialog)
              .transform(outcome => { root.unmount(); outcome })
      .transform: outcome =>
        box.remove()
        owner.killSubscriptions()
        outcome

  /** Open the Edit Label dialog of the node `r`. */
  private def withDialog(source: String)(body: Dialog => Future[Unit]): Future[Unit] =
    withState(source)(_.editingElementV.set(Some(r)))(body)

  /** A DOT source with the record `r` and the label `label`, in the form of the DOT text. */
  private def record(label: String): String = s"""digraph G { r [shape=record, label="$label"] }"""

  private def previewIsTheCanvas(d: Dialog): Future[Unit] =
    val canvas = d.canvas
    check(canvas.isDefined, s"precondition: Graphviz refuses the source:\n${d.state.sourceText.now()}")
    Waits
      .settle(d.preview == canvas, timeoutMs = 2000)
      .map(_ => check(d.preview == canvas, s"the preview draws ${d.preview}, and the canvas draws $canvas"))

  /** The two tabs show `text`, the preview draws what the canvas draws, and Ok with no change writes nothing. */
  private def shows(source: String, text: String): Future[Unit] =
    withDialog(source): d =>
      val before = d.state.sourceText.now()
      previewIsTheCanvas(d)
        .flatMap(_ => d.show(Tab.Formatted))
        .flatMap: _ =>
          check(d.text == text, s"the tab Formatted shows '${d.text}', not '$text'")
          d.show(Tab.Source)
        .flatMap: _ =>
          check(d.text == text, s"the tab Source shows '${d.text}', not '$text'")
          d.press("Enter")
          // A write goes to the source after the turn of the key.
          Waits.after(100)
        .map: _ =>
          check(!d.isOpen, "Ok did not close the dialog")
          val after = d.state.sourceText.now()
          check(after == before, s"Ok with no change wrote the source:\n$after")

  /** Type `typed` at the end of the label in `tab`, and press Enter. The label becomes `label`, and the canvas draws
    * what the preview showed.
    */
  private def edits(source: String, tab: Tab, typed: String, label: String): Future[Unit] =
    withDialog(source): d =>
      val before = d.preview
      d.show(tab)
        .flatMap: _ =>
          d.append(typed)
          // The preview draws after a pause of the person.
          Waits.settle(d.preview != before && d.preview.isDefined, timeoutMs = 1000).flatMap(_ => Waits.after(250))
        .flatMap: _ =>
          val preview = d.preview
          d.press("Enter")
          Waits
            .settle(d.label.contains(label), timeoutMs = 1000)
            .map: _ =>
              check(d.label.contains(label), s"the label is ${d.label}, not '$label'")
              check(d.canvas == preview, s"the preview drew $preview, and the canvas draws ${d.canvas}")

  // ---- the label in the dialog ---------------------------------------------------------------

  for
    (what, label) <- List(
      "\\< and \\>"        -> """a\<b\>""",
      "\\{ and \\}"        -> """\{x\}""",
      "\\|"                -> """p\|q""",
      "\\ (a hard space)"  -> """a\ \ b""",
      "\\N"                -> """name \N""",
      "\\G"                -> """graph \G""",
      "\\l and \\r"        -> """left\lright\r""",
      "\\\\"               -> """a\\b""",
      "\\\\ before n"      -> """a\\nb""",
      "fields and ports"   -> """<f0> a\|b | {c | <p> d\<e}"""
    )
  do
    test(s"a record label with $what shows as record syntax, and the preview is the canvas"):
      shows(record(label), label)

  test("a record label shows \\n as a line break"):
    shows(record("""a\nb\<c"""), "a\nb\\<c")

  test("a record label with quotes shows the quotes"):
    shows(record("""say \"a\<b\""""), """say "a\<b"""")

  test("a node with the shape Mrecord from the `node` statement is a record"):
    shows("""digraph G { node [shape=Mrecord]; r [label="a\<b\>"] }""", """a\<b\>""")

  // Graphviz ignores a real line break in a record label: only `\n` starts a line there. Many sources have the fields
  // on their own lines.
  test("the line breaks of the source in a record label are not line breaks of the text"):
    withDialog(record("{\n  a |\n  b\\l\n  c\n}")): d =>
      previewIsTheCanvas(d)
        .flatMap(_ => d.show(Tab.Source))
        .map(_ => check(!d.text.contains("\n"), s"the editor shows a line break: '${d.text}'"))

  // ---- an edit -------------------------------------------------------------------------------

  for tab <- List(Tab.Formatted, Tab.Source) do
    test(s"an edit in the tab $tab keeps each escape of the record"):
      edits(record("""a\<b\> \{c\} d\|e f\ \ g \N h\\i"""), tab, " X", """a\<b\> \{c\} d\|e f\ \ g \N h\\i X""")

    test(s"typed record syntax in the tab $tab is record syntax"):
      edits(record("a"), tab, """ | <p> b\|c""", """a | <p> b\|c""")

    test(s"a typed line break in the tab $tab is a line break of the record"):
      withDialog(record("""a\<b""")): d =>
        d.show(tab)
          .flatMap: _ =>
            d.press("Enter", shift = true)
            d.append("second")
            d.press("Enter")
            Waits.settle(d.label.contains("""a\<b\nsecond"""), timeoutMs = 1000)
          .map(_ => check(d.label.contains("""a\<b\nsecond"""), s"the label is ${d.label}"))

  // `\` before a quote or at the end must not escape the quote that closes the DOT string.
  test("a typed \\\" is a quote, and the source stays correct"):
    edits(record("a"), Tab.Source, """ \"b\"""", """a "b"""")

  test("a typed backslash at the end is a backslash, and the source stays correct"):
    edits(record("a"), Tab.Source, """b\""", """ab\\""")

  test("the source of an edited record has the escapes of the record"):
    withDialog(record("""a\<b\>""")): d =>
      d.show(Tab.Source)
        .flatMap: _ =>
          d.append(" X")
          d.press("Enter")
          Waits.settle(d.state.sourceText.now().contains("X"), timeoutMs = 1000)
        .map: _ =>
          val source = d.state.sourceText.now()
          check(source.contains("""label="a\<b\> X""""), s"the source is:\n$source")
          check(d.canvas.map(_.texts).contains(Seq("a<b> X")), s"the canvas draws ${d.canvas}")

  // ---- the other labels ----------------------------------------------------------------------

  test("a typed `\\<` in a label that is not a record is a pair, and the canvas draws `<`"):
    withDialog("""digraph G { r [shape=box, label="a"] }"""): d =>
      d.show(Tab.Source)
        .flatMap: _ =>
          d.append("""\<b""")
          d.press("Enter")
          Waits.settle(d.label.exists(_ != "a"), timeoutMs = 1000)
        .map: _ =>
          check(d.label.contains("""a\<b"""), s"the label is ${d.label}")
          check(d.canvas.map(_.texts).contains(Seq("a<b")), s"the canvas draws ${d.canvas}")

  test("a new record node uses the rule of a record label"):
    withState("digraph G { a }")(state =>
      state.pendingNewNodeV.set(
        Some(state.PendingNewNode(Attributes.of(Shape.attrId.value -> "record"), ArrowDirection.forward))
      )
    ): d =>
      def newLabel =
        d.state.fullGraphNow().nodes.values.find(_.id != NodeId("a")).flatMap(_.attributes.get(Label.attrId)).map(_.toString)
      d.show(Tab.Source)
        .flatMap: _ =>
          d.append("""x\<y | z""")
          Waits.settle(d.preview.exists(_.texts == Seq("x<y", "z")), timeoutMs = 2000)
        .flatMap: _ =>
          check(d.preview.exists(_.texts == Seq("x<y", "z")), s"the preview draws ${d.preview}")
          d.press("Enter")
          Waits.settle(newLabel.isDefined, timeoutMs = 1000)
        .map(_ => check(newLabel.contains("""x\<y | z"""), s"the label of the new node is $newLabel"))

  // Mermaid keeps the DOT shape `record` in a class (`gx-shape-record`), but it draws the label as plain text in a box.
  test("a Mermaid node with the shape record keeps the rule of a plain label"):
    withDialog("flowchart TD\n  r[\"a\\|b\"]\n  class r gx-shape-record\n"): d =>
      check(d.state.currentFormatNow() == DiagramFormat.Mermaid, s"precondition: the format is ${d.state.currentFormatNow()}")
      check(d.state.fullGraphNow().isRecordNode(r), "precondition: the node is not a record")
      d.show(Tab.Source)
        .flatMap: _ =>
          check(d.text == """a\|b""", s"the editor shows '${d.text}'")
          d.append("""\|c""")
          d.press("Enter")
          Waits.settle(d.label.exists(_.contains("c")), timeoutMs = 1000)
        .map: _ =>
          check(d.label.contains("""a\\|b\\|c"""), s"the label is ${d.label}")
          check(d.state.sourceText.now().contains("""a\|b\|c"""), s"the source is:\n${d.state.sourceText.now()}")

  test("a new Mermaid node with the shape record keeps the rule of a plain label"):
    withState("flowchart TD\n  a\n")(state =>
      state.pendingNewNodeV.set(
        Some(state.PendingNewNode(Attributes.of(Shape.attrId.value -> "record"), ArrowDirection.forward))
      )
    ): d =>
      check(d.state.currentFormatNow() == DiagramFormat.Mermaid, s"precondition: the format is ${d.state.currentFormatNow()}")
      def newLabel =
        d.state.fullGraphNow().nodes.values.find(_.id != NodeId("a")).flatMap(_.attributes.get(Label.attrId)).map(_.toString)
      d.show(Tab.Source)
        .flatMap: _ =>
          d.append("""x\|y""")
          d.press("Enter")
          Waits.settle(newLabel.isDefined, timeoutMs = 1000)
        .map(_ => check(newLabel.contains("""x\\|y"""), s"the label of the new node is $newLabel"))

end EditRecordLabelDialogSpec
