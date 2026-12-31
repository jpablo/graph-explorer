package org.jpablo.graphexplorer.viewer.components

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.{div, render}
import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.backends.DiagramFormat
import org.jpablo.graphexplorer.viewer.components.codeMirror.{ChangeSpec, EditorView, TransactionSpec}
import org.jpablo.graphexplorer.viewer.components.labelEditor.FormattedEditor
import org.jpablo.graphexplorer.viewer.formats.dot.{DotText, HtmlLabels}
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Label
import org.jpablo.graphexplorer.viewer.models.{ArrowDirection, Attributes, ElementIds, NodeId}
import org.jpablo.graphexplorer.viewer.state.{ViewerState, ViewTarget}
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js

/** The label dialogs show each escape of a Graphviz label as it is in the source, and an edit keeps it.
  *
  * Found on 2026-12-30: for `label="a\lb"`, the preview showed the text `a\lb`, and the canvas showed two lines. An
  * edit then wrote `a\\lb`, and the alignment was lost. Each other escape except `\n` had the same fault, and so had
  * each kind of label.
  *
  * EditRecordLabelDialogSpec has the rules of a record label. The expected drawing comes from Graphviz: the test draws
  * the source, and compares its label with the preview.
  */
class EditEscapedLabelDialogSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "EditEscapedLabelDialogSpec"

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  override def munitFixtures = List(mockStorageFixture())

  /** A line of a drawing: its text, and its alignment (`start` is left, `end` is right). */
  final case class Line(text: String, anchor: String) derives CanEqual

  private def linesOf(texts: Iterable[dom.Element]): Seq[Line] =
    texts.toSeq.map(t => Line(t.textContent.trim, t.getAttribute("text-anchor")))

  /** A kind of label.
    *
    * @param source the DOT source for a label value: `"text"` or `<markup>`
    * @param canvas selects the lines of the label in the drawing of the source
    * @param open   opens the dialog of the label
    */
  enum Kind(val source: String => String, val canvas: String, val open: ViewerState => Unit) derives CanEqual:
    case Node extends Kind(
          l => s"""digraph Gr { nd [label=$l] }""",
          "g.node text",
          s => s.editingElementV.set(Some(NodeId("nd")))
        )
    case Arrow extends Kind(
          l => s"""digraph Gr { t1 -> h1 [label=$l] }""",
          "g.edge text",
          s => s.editingElementV.set(s.fullGraphNow().arrows.keys.headOption)
        )
    case Group extends Kind(
          l => s"""digraph Gr { subgraph cluster_c { label=$l; t1 } }""",
          "g.cluster text",
          s => s.editingElementV.set(s.fullGraphNow().groups.keys.headOption)
        )
    case Title extends Kind(
          l => s"""digraph Gr { label=$l; t1 }""",
          "g.graph > text",
          s => s.editingTitleV.set(true)
        )
    case NodeXLabel extends Kind(
          l => s"""digraph Gr { nd [label="", xlabel=$l] }""",
          "g.node text",
          s => s.editingXLabelV.set(Some(NodeId("nd")))
        )
    case ArrowXLabel extends Kind(
          l => s"""digraph Gr { t1 -> h1 [xlabel=$l] }""",
          "g.edge text",
          s => s.editingXLabelV.set(s.fullGraphNow().arrows.keys.headOption)
        )

  /** The tabs of the label editor. */
  enum Tab(val name: String, val editor: String) derives CanEqual:
    case Formatted extends Tab("formatted", ".ProseMirror")
    case Source    extends Tab("source", ".cm-content")

  final class Dialog(val state: ViewerState, box: dom.html.Element):
    def find(selector: String): Option[dom.html.Element] =
      Option(box.querySelector(selector)).map(_.asInstanceOf[dom.html.Element])

    def isOpen: Boolean = find("dialog").isDefined

    def source: String = state.sourceText.now()

    /** The lines of the preview, or None when the dialog has no drawing. */
    def preview: Option[Seq[Line]] = find(".gx-label-preview svg").map(svg => linesOf(svg.querySelectorAll("text")))

    /** The lines of the label as Graphviz draws the current source. */
    def canvas(kind: Kind): Option[Seq[Line]] =
      state.graphviz.textToSvgOnly(DotText(source)).toOption.map(svg => linesOf(svg.querySelectorAll(kind.canvas)))

    def show(tab: Tab): Future[Unit] =
      find(s"[data-gx-tab=${tab.name}]").foreach(_.click())
      Waits
        .settle(find(tab.editor).isDefined)
        .map(_ => check(find(tab.editor).isDefined, s"precondition: the tab $tab has no editor"))

    /** The text of the open tab, one line for each line of the editor. */
    def text: String =
      FormattedEditor.viewOf(box) match
        case Some(view) =>
          val doc = view.state.doc
          (0 until doc.childCount).map(i => doc.child(i).textContent).mkString("\n")
        case None => codeMirror.fold("")(_.state.doc.toString)

    private def codeMirror = find(".cm-editor").map(EditorView.findFromDOM)

    /** Type `added` at the end of the text of the open tab. */
    def append(added: String): Unit =
      FormattedEditor.viewOf(box) match
        case Some(view) => view.dispatch(view.state.tr.insertText(added, view.state.doc.content.size - 1))
        case None =>
          codeMirror.foreach: view =>
            view.dispatch(new TransactionSpec {
              changes = new ChangeSpec {
                from   = view.state.doc.length
                insert = added
              }
            })

    /** Press Enter in the open editor: the same action as the button Ok. */
    def ok(): Unit =
      val init = js.Dynamic.literal(key = "Enter", bubbles = true, cancelable = true)
      find(".ProseMirror, .cm-content").foreach:
        _.dispatchEvent(new dom.KeyboardEvent("keydown", init.asInstanceOf[dom.KeyboardEventInit]))

  /** Load `source`, mount the dialogs, run `open`, and give the open dialog to `body`. */
  private def withDialog(source: String, format: DiagramFormat = DiagramFormat.DOT)(open: ViewerState => Unit)(
      body: Dialog => Future[Unit]
  ): Future[Unit] =
    val owner = ManualOwner()
    val box   = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    dom.document.body.appendChild(box)
    TestHelpers.sharedGraphviz
      .flatMap: graphviz =>
        val state = ViewerState(ViewTarget.diagram("edit-escaped-label-spec"), graphviz, initialSource = Some(source))(using owner)
        Waits
          .settle(state.fullGraphNow().nodeIds.nonEmpty, timeoutMs = 10000)
          .flatMap: _ =>
            check(state.fullGraphNow().nodeIds.nonEmpty, "precondition: the diagram did not load")
            check(state.currentFormatNow() == format, s"precondition: the format is ${state.currentFormatNow()}")
            val editDialogs = div(EditLabelDialog(state), EditXLabelDialog(state), EditTitleDialog(state))
            val newDialogs  = div(NewNodeLabelDialog(state), NewGroupLabelDialog(state))
            val root        = render(box, div(editDialogs, newDialogs))
            val dialog      = Dialog(state, box)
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

  /** The two tabs show `text`, the preview draws what the canvas draws, and Ok with no change writes nothing. */
  private def shows(kind: Kind, value: String, text: String, tabs: List[Tab] = Tab.values.toList): Future[Unit] =
    withDialog(kind.source(value))(kind.open): d =>
      val before = d.source
      val canvas = d.canvas(kind)
      check(canvas.exists(_.nonEmpty), s"precondition: the canvas has no label:\n$before")
      Waits
        .settle(d.preview == canvas, timeoutMs = 2000)
        .flatMap: _ =>
          check(d.preview == canvas, s"the preview draws ${d.preview}, and the canvas draws $canvas")
          tabs.foldLeft(Future.unit): (done, tab) =>
            done
              .flatMap(_ => d.show(tab))
              .map(_ => check(d.text == text, s"the tab $tab shows '${d.text}', not '$text'"))
        .flatMap: _ =>
          d.ok()
          // A write goes to the source after the turn of the key.
          Waits.after(100)
        .map: _ =>
          check(!d.isOpen, "Ok did not close the dialog")
          check(d.source == before, s"Ok with no change wrote the source:\n${d.source}")

  /** Type `typed` at the end of the label in `tab`, and press Enter. The source then has the label value `saved`, and the
    * canvas draws what the preview showed.
    */
  private def edits(kind: Kind, value: String, tab: Tab, typed: String, saved: String): Future[Unit] =
    withDialog(kind.source(value))(kind.open): d =>
      d.show(tab)
        .flatMap: _ =>
          val before = d.preview
          d.append(typed)
          // The preview draws after a pause of the person.
          Waits.settle(d.preview.isDefined && d.preview != before, timeoutMs = 1000).flatMap(_ => Waits.after(250))
        .flatMap: _ =>
          val preview = d.preview
          d.ok()
          Waits
            .settle(d.source.contains(s"label=$saved"), timeoutMs = 1000)
            .map: _ =>
              check(d.source.contains(s"label=$saved"), s"the source has no label $saved:\n${d.source}")
              check(d.canvas(kind) == preview, s"the preview drew $preview, and the canvas draws ${d.canvas(kind)}")

  private def quoted(label: String) = s""""$label""""

  // ---- each kind of label --------------------------------------------------------------------

  for kind <- Kind.values do
    test(s"$kind: `\\l` and `\\r` show as they are, and the preview has the lines of the canvas"):
      shows(kind, quoted("""left\lright\rmiddle"""), """left\lright\rmiddle""")

    // The preview has the names of the canvas: `\N` is the name of a node, and `\G` in the label of a group is the name
    // of the group.
    test(s"$kind: each other escape shows as it is, and the preview has the texts of the canvas"):
      shows(kind, quoted("""\N, \G, \E, \T, \H, \L, \x, \\l, \\N"""), """\N, \G, \E, \T, \H, \L, \x, \\l, \\N""")

    test(s"$kind: markup keeps `\\N` and `\\G`, and the preview has the texts of the canvas"):
      shows(kind, """<<B>\N</B>, \G, \\N>""", """<B>\N</B>, \G, \\N""", tabs = List(Tab.Source))

    for tab <- Tab.values do
      test(s"$kind: an edit in the tab $tab keeps each escape"):
        edits(kind, quoted("""a\lb\rc \N \G \E \x \\l"""), tab, " X", quoted("""a\lb\rc \N \G \E \x \\l X"""))

  test("a label with `\\n` shows a line break"):
    shows(Kind.Node, quoted("""a\nb\lc"""), "a\nb\\lc")

  test("a typed `\\l` ends a left-aligned line"):
    edits(Kind.Node, quoted("a"), Tab.Source, """\lb""", quoted("""a\lb"""))

  test("a typed `\\\\l` is a backslash and an `l`"):
    edits(Kind.Node, quoted("a"), Tab.Source, """\\lb""", quoted("""a\\lb"""))

  test("a typed backslash at the end is a backslash, and the source stays correct"):
    edits(Kind.Node, quoted("a"), Tab.Source, """b\""", quoted("""ab\\"""))

  test("a typed quote is a quote, and the source stays correct"):
    edits(Kind.Node, quoted("a"), Tab.Source, """ "b" \"c\"""", quoted("""a \"b\" \"c\""""))

  // ---- the form of the label: a string or an HTML-like label ---------------------------------
  //
  // Graphviz draws the tags of a string as text. The dialog guessed the form from the content: it wrote
  // `label=<Map<b> k X>`, and Graphviz refuses that label.

  for kind <- Kind.values do
    test(s"$kind: a string with a tag shows as it is, and the preview has the texts of the canvas"):
      shows(kind, quoted("Map<b> k"), "Map<b> k")

    test(s"$kind: an HTML-like label with no tag shows as it is, and the preview has the texts of the canvas"):
      shows(kind, "<hello>", "hello")

    for tab <- Tab.values do
      test(s"$kind: an edit in the tab $tab of a string with a tag keeps the string"):
        edits(kind, quoted("Map<b> k"), tab, " X", quoted("Map<b> k X"))

      test(s"$kind: an edit in the tab $tab of an HTML-like label with no tag keeps the HTML form"):
        edits(kind, "<hello>", tab, " X", "<hello X>")

  test("a string with a `<br/>` stays a string"):
    edits(Kind.Node, quoted("a<br/>b"), Tab.Source, " X", quoted("a<br/>b X"))

  test("typed markup in a plain label makes an HTML-like label"):
    edits(Kind.Node, quoted("x"), Tab.Source, " <b>y</b>", "<x <b>y</b>>")

  // ---- a new element -------------------------------------------------------------------------

  private def creates(open: ViewerState => Unit): Future[Unit] =
    withDialog("digraph Gr { a }")(open): d =>
      val lines = Some(Seq(Line("left", "start"), Line("right", "end")))
      d.show(Tab.Source)
        .flatMap: _ =>
          d.append("""left\lright\r""")
          Waits.settle(d.preview == lines, timeoutMs = 2000)
        .flatMap: _ =>
          check(d.preview == lines, s"the preview draws ${d.preview}")
          d.ok()
          Waits.settle(d.source.contains("left"), timeoutMs = 1000)
        .map(_ => check(d.source.contains("""label="left\lright\r""""), s"the source is:\n${d.source}"))

  private def newNode(s: ViewerState): Unit =
    s.pendingNewNodeV.set(Some(s.PendingNewNode(Attributes.empty, ArrowDirection.forward)))

  private def newGroup(s: ViewerState): Unit =
    s.pendingNewGroupV.set(Some(s.PendingNewGroup(ElementIds(Set(NodeId("a"))))))

  test("a new node keeps a typed `\\l` and `\\r`")(creates(newNode))
  test("a new group keeps a typed `\\l` and `\\r`")(creates(newGroup))

  // ---- Mermaid: a backslash is a character of the text, and `\l` is not an escape -------------

  private def mermaid(what: String, source: String, text: String, saved: String)(open: ViewerState => Unit): Unit =
    test(s"Mermaid: a backslash in $what is a character"):
      withDialog(source, DiagramFormat.Mermaid)(open): d =>
        d.show(Tab.Source)
          .flatMap: _ =>
            check(d.text == text, s"the editor shows '${d.text}', not '$text'")
            d.append("""\lX""")
            d.ok()
            Waits.settle(d.source.contains("X"), timeoutMs = 1000)
          .map(_ => check(d.source.contains(saved), s"the source has no $saved:\n${d.source}"))

  mermaid("the label of a node", "flowchart TD\n  a[\"C:\\logs\"]\n", """C:\logs""", """C:\logs\lX"""):
    _.editingElementV.set(Some(NodeId("a")))

  mermaid("a node label with markup", "flowchart TD\n  a[\"<b>C:\\logs</b>\"]\n", """<b>C:\logs</b>""", """<b>C:\logs</b>\lX"""):
    _.editingElementV.set(Some(NodeId("a")))

  mermaid("a node label with markup and a line break", "flowchart TD\n  a[\"<b>C:\\logs</b><br/>x\"]\n", "<b>C:\\logs</b>\nx",
    """<b>C:\logs</b><br/>x\lX"""):
    _.editingElementV.set(Some(NodeId("a")))

  // The state keeps the edited graph, thus the edit must give the form that the Mermaid reader gives. The lists and the
  // Graphviz drawing use this form.
  for (what, label, typed, saved) <- List(
      ("a label with markup", "<b>a</b>", "\nx", HtmlLabels.labelValue("<b>a</b><br/>x", html = true)),
      ("a string", "a", "<br/>x", HtmlLabels.labelValue("""a\nx""", html = false))
    )
  do
    test(s"Mermaid: a typed line break in $what gives the label of the reader"):
      withDialog(s"flowchart TD\n  a[\"$label\"]\n", DiagramFormat.Mermaid)(_.editingElementV.set(Some(NodeId("a")))): d =>
        def stored = d.state.fullGraphNow().nodes(NodeId("a")).label
        d.show(Tab.Source)
          .flatMap: _ =>
            d.append(typed)
            d.ok()
            Waits.settle(d.source.contains("x"), timeoutMs = 1000)
          .map: _ =>
            check(d.source.contains(s"$label<br/>x"), s"the source is:\n${d.source}")
            check(stored.toString == saved.toString, s"the label is $stored, not $saved")
            check(HtmlLabels.isHtml(stored) == HtmlLabels.isHtml(saved), s"HTML-like: ${HtmlLabels.isHtml(stored)}")

  mermaid("the label of an arrow", "flowchart TD\n  a -->|\"C:\\logs\"| b\n", """C:\logs""", """C:\logs\lX"""): s =>
    s.editingElementV.set(s.fullGraphNow().arrows.keys.headOption)

  mermaid("the label of a group", "flowchart TD\n  subgraph g [\"C:\\logs\"]\n    a\n  end\n", """C:\logs""", """C:\logs\lX"""): s =>
    s.editingElementV.set(s.fullGraphNow().groups.keys.headOption)

  // The title is in the YAML front matter, where `\\` is one backslash.
  for diagram <- List("flowchart TD\n  a\n", "stateDiagram-v2\n  a --> b\n") do
    val kind     = diagram.takeWhile(_.isLetter)
    val yaml     = """title: "C:\\logs""""
    val source   = s"---\n$yaml\n---\n$diagram"
    def openTitle(s: ViewerState) = s.editingTitleV.set(true)

    mermaid(s"the title of a $kind", source, """C:\logs""", """title: "C:\\logs\\lX"""")(openTitle)

    // Mermaid draws `<br/>` in a title as text.
    val markup = source.replace("logs", "logs<br/>x")
    mermaid(s"a title with markup of a $kind", markup, """C:\logs<br/>x""", """title: "C:\\logs<br/>x\\lX"""")(openTitle)

    // The state keeps the edited graph, and does not read the source again. Thus the edit must give the form that the
    // reader gives. Else the heading and the Title row change with the next read.
    test(s"Mermaid: an edit of a title with markup of a $kind gives the title of the reader"):
      withDialog(markup, DiagramFormat.Mermaid)(openTitle): d =>
        def title = d.state.fullGraphNow().elements.graphAttributes.get(Label)
        d.show(Tab.Source)
          .flatMap: _ =>
            d.append("X")
            d.ok()
            Waits.settle(d.source.contains("X"), timeoutMs = 1000)
          .map: _ =>
            val want = Some(HtmlLabels.labelValue("""C:\\logs<br/>xX""", html = false))
            check(title == want, s"the title is $title, not $want. HTML-like: ${title.map(HtmlLabels.isHtml)}")

    test(s"Mermaid: Ok with no change in the title of a $kind writes nothing"):
      withDialog(source, DiagramFormat.Mermaid)(openTitle): d =>
        d.show(Tab.Source)
          .flatMap: _ =>
            d.ok()
            Waits.settle(!d.isOpen, timeoutMs = 1000)
          .flatMap(_ => Waits.after(100))
          .map(_ => check(d.source == source, s"the source changed:\n${d.source}"))

  mermaid("a new node", "flowchart TD\n  a\n", "", """\lX""")(newNode)
  mermaid("a new group", "flowchart TD\n  a\n", "", """\lX""")(newGroup)

end EditEscapedLabelDialogSpec
