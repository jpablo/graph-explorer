package org.jpablo.graphexplorer.viewer.components

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.render
import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.backends.DiagramFormat
import org.jpablo.graphexplorer.viewer.components.codeMirror.{ChangeSpec, EditorView, TransactionSpec}
import org.jpablo.graphexplorer.viewer.formats.dot.DotText
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Label
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.{ElementId, ElementIds, NodeId}
import org.jpablo.graphexplorer.viewer.state.{ViewerState, ViewTarget}
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js

/** The Edit Label dialog shows the label that the canvas shows.
  *
  * Found on 2026-12-29: the dialog and its preview were empty for a DOT node with no `label` attribute. The default
  * label of Graphviz is `\N`, the name of the node, so the canvas shows the name.
  *
  * The expected texts of the preview come from Graphviz: the test draws the source, and reads the texts of the node.
  */
class EditLabelDialogSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "EditLabelDialogSpec"

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  override def munitFixtures = List(mockStorageFixture())

  final class Dialog(val state: ViewerState, source: String, val box: dom.html.Element):
    def find(selector: String): Option[dom.html.Element] =
      Option(box.querySelector(selector)).map(_.asInstanceOf[dom.html.Element])
    def isOpen: Boolean      = find("#edit-label-dialog dialog").isDefined
    def view: EditorView     = EditorView.findFromDOM(box.querySelector(".cm-editor"))
    /** The text of the tab "Source". */
    def text: String         = view.state.doc.toString
    def preview: Seq[String] = texts(box.querySelector(".gx-label-preview svg"))
    /** The texts of the node `id` in the Graphviz drawing of the source. */
    def canvas(id: NodeId): Seq[String] =
      state.graphviz.textToSvgOnly(DotText(source)).get
        .querySelectorAll("g.node").toSeq
        .find(_.querySelector("title").textContent == id.value)
        .fold(Nil)(texts)
    def label(id: NodeId): Option[String] =
      state.fullGraphNow().getNode(id).flatMap(_.attributes.get(Label.attrId)).map(_.toString)

    /** Replace the text of the tab "Source" with `text`. */
    def replace(text: String): Unit =
      view.dispatch(new TransactionSpec {
        changes = new ChangeSpec {
          from   = 0
          to     = view.state.doc.length
          insert = text
        }
      })

    /** Press Enter in the editor: the same action as the button Ok. */
    def ok(): Unit =
      val init = js.Dynamic.literal(key = "Enter", bubbles = true, cancelable = true)
      box.querySelector(".cm-content").dispatchEvent(new dom.KeyboardEvent("keydown", init.asInstanceOf[dom.KeyboardEventInit]))

  private def texts(svg: dom.Element | Null): Seq[String] =
    Option(svg.asInstanceOf[dom.Element]).toSeq.flatMap(_.querySelectorAll("text").toSeq.map(_.textContent.trim))

  /** Open the dialog for the element `pick` of `source`, and show the tab "Source". `prepare` edits the diagram before
    * the dialog opens.
    */
  private def withDialog(source: String, format: DiagramFormat = DiagramFormat.DOT, prepare: ViewerState => Unit = _ => ())(
      pick: ViewerGraph => ElementId
  )(
      body: Dialog => Future[Unit]
  ): Future[Unit] =
    val owner = ManualOwner()
    val box   = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    dom.document.body.appendChild(box)
    TestHelpers.sharedGraphviz
      .flatMap: graphviz =>
        val state = ViewerState(ViewTarget.diagram("edit-label-spec"), graphviz, initialSource = Some(source))(using owner)
        Waits
          .settle(state.fullGraphNow().nodeIds.nonEmpty, timeoutMs = 10000)
          .flatMap: _ =>
            check(state.fullGraphNow().nodeIds.nonEmpty, "precondition: the diagram did not load")
            check(state.currentFormatNow() == format, s"precondition: the format is ${state.currentFormatNow()}")
            val root   = render(box, EditLabelDialog(state))
            val dialog = Dialog(state, source, box)
            prepare(state)
            state.editingElementV.set(Some(pick(state.fullGraphNow())))
            Waits
              .settle(dialog.find("[data-gx-tab=source]").isDefined)
              .flatMap: _ =>
                dialog.find("[data-gx-tab=source]").foreach(_.click())
                Waits.settle(dialog.find(".cm-content").isDefined)
              .flatMap: _ =>
                check(dialog.find(".cm-content").isDefined, "precondition: the dialog has no editor")
                body(dialog)
              .transform(outcome => { root.unmount(); outcome })
      .transform: outcome =>
        box.remove()
        owner.killSubscriptions()
        outcome

  private def node(id: String)(graph: ViewerGraph): ElementId = NodeId(id)

  /** The dialog of the node `id` shows `text`, the preview draws the texts of the canvas, and Ok changes nothing. */
  private def showsTheCanvasLabel(source: String, id: String, text: String): Future[Unit] =
    withDialog(source)(node(id)): d =>
      val before = d.state.sourceText.now()
      val canvas = d.canvas(NodeId(id))
      check(d.text == text, s"the editor shows '${d.text}', not '$text'")
      Waits
        .settle(d.find(".gx-label-preview svg").isDefined && d.preview == canvas)
        .flatMap: _ =>
          check(d.find(".gx-label-preview svg").isDefined, "the dialog has no preview")
          check(d.preview == canvas, s"the preview draws ${d.preview}, and the canvas draws $canvas")
          d.ok()
          // A write goes to the source after the turn of the key.
          Waits.after(100)
        .map: _ =>
          check(!d.isOpen, "Ok did not close the dialog")
          val after = d.state.sourceText.now()
          check(after == before, s"Ok with no change wrote the source:\n$after")

  test("a node with no label shows its name"):
    showsTheCanvasLabel(
      """digraph G { notation="type-hierarchy"; Collection [kind="trait"]; List [kind="trait"]; List -> Collection [kind="extends"] }""",
      id = "Collection",
      text = "Collection"
    )

  test("a node with no label and the name `a\\nb` shows two lines, as Graphviz draws it"):
    showsTheCanvasLabel("""digraph G { "a\nb" }""", id = """a\nb""", text = "a\nb")

  test("a node with no label shows the default label of the `node` statement"):
    showsTheCanvasLabel("""digraph G { node [label="Default"]; A }""", id = "A", text = "Default")

  // The dialog shows each escape as it is in the source, so that an edit keeps it. The preview draws the name.
  test("`\\N` in the default label stays, and the preview draws the name"):
    showsTheCanvasLabel("""digraph G { node [label="\N (type)"]; A }""", id = "A", text = """\N (type)""")

  test("`\\N` in an HTML-like default label stays, and the preview draws the name"):
    showsTheCanvasLabel("""digraph G { node [label=<<B>\N</B>>]; "a&b" }""", id = "a&b", text = """<B>\N</B>""")

  test("`\\N` in the label of the node stays, and the preview draws the name"):
    showsTheCanvasLabel("""digraph G { A [label="[\N]"] }""", id = "A", text = """[\N]""")

  test("`\\\\N` in a label is the text `\\N`, not the name"):
    showsTheCanvasLabel("""digraph G { A [label="\\N"] }""", id = "A", text = """\\N""")

  test("a record with no label shows its name in record syntax"):
    showsTheCanvasLabel(
      """digraph G { "List<a|b>" [shape=record] }""",
      id = "List<a|b>",
      text = """List\<a\|b\>"""
    )

  test("a record with a default label shows the default label, and keeps `\\N`"):
    showsTheCanvasLabel("""digraph G { node [shape=record, label="\N | c"]; A }""", id = "A", text = """\N | c""")

  test("a node with an empty label shows no text"):
    showsTheCanvasLabel("""digraph G { A [label=""] }""", id = "A", text = "")

  test("a node with a label shows its label"):
    showsTheCanvasLabel("""digraph G { node [label="Default"]; A [label="own"] }""", id = "A", text = "own")

  test("an arrow and a group with no label stay empty, and Ok changes nothing"):
    val source = """digraph G { subgraph cluster_g { A }; A -> B; A -> C [label="other"] }"""
    def staysEmpty(name: String)(pick: ViewerGraph => ElementId): Future[Unit] =
      withDialog(source)(pick): d =>
        val before = d.state.sourceText.now()
        check(d.text == "", s"the editor of $name shows '${d.text}'")
        d.ok()
        Waits.after(100).map: _ =>
          val after = d.state.sourceText.now()
          check(after == before, s"Ok with no change of $name wrote the source:\n$after")
    staysEmpty("the arrow")(_.arrows.values.find(_.target == NodeId("B")).get.id)
      .flatMap(_ => staysEmpty("the group")(_.groups.keys.head))

  test("the box of a collapsed group with no label stays empty, and an edit writes the label of the group"):
    withDialog("digraph G { subgraph cluster_g { A }; A -> B }")(_.groups.keys.head): d =>
      val group = d.state.fullGraphNow().groups.keys.head
      d.state.editingElementV.set(None)
      d.state.metadata.collapsedGroups.set(Set(group))
      // The canvas gives the id of the box, which is a node of the visible graph only.
      def box = d.state.visibleGraphNow().nodeIds.find(id => d.state.visibleGraphNow().proxyOrigin(id).isDefined)
      Waits
        .settle(box.isDefined)
        .flatMap: _ =>
          check(box.isDefined, "precondition: the group has no box")
          d.state.editingElementV.set(box)
          Waits.settle(d.find("[data-gx-tab=source]").isDefined)
        .flatMap: _ =>
          d.find("[data-gx-tab=source]").foreach(_.click())
          Waits.settle(d.find(".cm-content").isDefined)
        .flatMap: _ =>
          check(d.text == "", s"the editor of the box shows '${d.text}'")
          d.replace("title")
          d.ok()
          def label = d.state.fullGraphNow().groups(group).attributes.get(Label.attrId).map(_.toString)
          Waits.settle(label.contains("title")).map(_ => check(label.contains("title"), s"the label of the group is $label"))

  test("a change of the name writes the label of the node"):
    withDialog("digraph G { A }")(node("A")): d =>
      d.replace("other")
      d.ok()
      Waits
        .settle(d.label(NodeId("A")).contains("other"))
        .map(_ => check(d.label(NodeId("A")).contains("other"), s"the label is ${d.label(NodeId("A"))}"))

  test("an empty text writes an empty label, and the canvas shows no text"):
    withDialog("digraph G { A }")(node("A")): d =>
      d.replace("")
      d.ok()
      Waits
        .settle(d.label(NodeId("A")).contains(""))
        .map: _ =>
          check(d.label(NodeId("A")).contains(""), s"the label is ${d.label(NodeId("A"))}")
          check(d.state.sourceText.now().contains("label=\"\""), s"the source has no empty label:\n${d.state.sourceText.now()}")

  test("an empty text writes an empty label for a Mermaid node, and the canvas shows no text"):
    withDialog("flowchart TD\n  A --> B[text]\n", DiagramFormat.Mermaid)(node("B")): d =>
      d.replace("")
      d.ok()
      Waits
        .settle(d.label(NodeId("B")).contains(""))
        .map: _ =>
          check(d.label(NodeId("B")).contains(""), s"the label is ${d.label(NodeId("B"))}")
          check(d.state.sourceText.now().contains("B[\" \"]"), s"the source has no empty label:\n${d.state.sourceText.now()}")

  // ---- Mermaid: the title of a subgraph ----

  /** The dialog of the one group of the diagram shows `text`, and an OK with no text removes the title from the canvas. */
  private def clearsTheTitle(source: String, text: String, prepare: ViewerState => Unit = _ => ()): Future[Unit] =
    withDialog(source, DiagramFormat.Mermaid, prepare)(_.groups.keys.head): d =>
      val id = d.state.fullGraphNow().groups.keys.head.value
      check(d.text == text, s"the editor shows '${d.text}'. The source:\n${d.state.sourceText.now()}")
      d.replace("")
      d.ok()
      def source = d.state.sourceText.now()
      Waits
        .settle(source.contains(s"subgraph $id [\" \"]"))
        .map(_ => check(source.contains(s"subgraph $id [\" \"]"), s"the source has no empty title:\n$source"))

  test("an empty text writes an empty title for a Mermaid subgraph with a title"):
    clearsTheTitle("flowchart TD\n  subgraph S[\"Title\"]\n    A\n  end\n", "Title")

  test("an empty text writes an empty title for a Mermaid subgraph that shows its id"):
    clearsTheTitle("flowchart TD\n  subgraph S\n    A\n  end\n", "S")

  // The graph of an edit stays in memory, thus the new group has no label. The canvas shows its id.
  test("an empty text writes an empty title for a new Mermaid group that shows its id"):
    clearsTheTitle(
      "flowchart TD\n  A --> B\n",
      "g1",
      state => state.createGroupWithLabel(ElementIds(Set(NodeId("A"))), AttrValue.empty)
    )

  test("the dialog of a Mermaid subgraph with an empty title stays empty, and OK changes nothing"):
    withDialog("flowchart TD\n  subgraph S[\" \"]\n    A\n  end\n", DiagramFormat.Mermaid)(_.groups.keys.head): d =>
      val before = d.state.sourceText.now()
      check(d.text == "", s"the editor shows '${d.text}'")
      d.ok()
      Waits.after(100).map: _ =>
        check(d.state.sourceText.now() == before, s"Ok with no change wrote the source:\n${d.state.sourceText.now()}")

  // ---- Mermaid: the canvas shows the id of a node with no text, and no text on a start state ----

  test("a Mermaid node with no text shows its id"):
    withDialog("flowchart TD\n  A --> B[text]\n", DiagramFormat.Mermaid)(node("A")): d =>
      val before = d.state.sourceText.now()
      check(d.text == "A", s"the editor shows '${d.text}'")
      d.ok()
      Waits.after(100).map: _ =>
        check(d.state.sourceText.now() == before, s"Ok with no change wrote the source:\n${d.state.sourceText.now()}")

  test("the start state of a Mermaid state diagram has no text, so the dialog stays empty"):
    withDialog("stateDiagram-v2\n  [*] --> Idle\n", DiagramFormat.Mermaid)(_.nodeIds.find(_.value.contains("start")).get): d =>
      check(d.text == "", s"the editor shows '${d.text}'")
      Future.unit
