package org.jpablo.graphexplorer.viewer.components

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.{HtmlElement, render}
import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.components.codeMirror.{ChangeSpec, EditorView, TransactionSpec}
import org.jpablo.graphexplorer.viewer.components.labelEditor.FormattedEditor
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{Label, Shape}
import org.jpablo.graphexplorer.viewer.models.{ArrowDirection, Attributes, ElementIds, NodeId}
import org.jpablo.graphexplorer.viewer.state.{ViewerState, ViewTarget}
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js

/** The label of a new node and of a new group, from the label dialogs.
  *
  * The dialogs must use the rule of the Edit Label dialog: HTML-like markup
  * stays as it is, and plain text gets the escapes of a DOT string.
  *
  * Before the fix, the new-node dialog and the new-group dialog escaped each
  * text. A line break in markup then became the two characters `\n` in the
  * HTML-like label, and Graphviz showed them as text or refused the label.
  *
  * The test types the label in the editor of the dialog and presses Enter.
  */
class LabelDialogsSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "LabelDialogsSpec"

  override def munitFixtures = List(mockStorageFixture())

  private val dot = "digraph G { a; b }"

  private val markup = "<B>first</B><BR/>\n<I>second</I>"

  /** The tabs of the label editor. */
  private enum Tab(val name: String, val editor: String) derives CanEqual:
    case Formatted extends Tab("formatted", ".ProseMirror")
    case Source    extends Tab("source", ".cm-content")

  /** Mount `dialog` for a new diagram with the text `source`, run `open`, type `label` in the
    * editor of `tab`, and press Enter. The result is the state after the save.
    */
  private def saveLabel(name: String, label: String, tab: Tab = Tab.Source, source: String = dot)(dialog: ViewerState => HtmlElement)(
      open: ViewerState => Unit
  ): Future[ViewerState] =
    val owner = ManualOwner()
    val box   = dom.document.createElement("div")
    dom.document.body.appendChild(box)
    val result =
      TestHelpers.sharedGraphviz.flatMap: graphviz =>
        val state = ViewerState(ViewTarget.diagram(name), graphviz, initialSource = Some(source))(using owner)
        Waits
          .settle(state.fullGraphNow().nodeIds.contains(NodeId("b")))
          .flatMap: _ =>
            val root = render(box, dialog(state))
            open(state)
            // The label opens in the tab "Formatted".
            Waits
              .settle(box.querySelector("[data-gx-tab=source]") != null)
              .flatMap: _ =>
                box.querySelector(s"[data-gx-tab=${tab.name}]").asInstanceOf[dom.html.Element].click()
                Waits.settle(box.querySelector(tab.editor) != null)
              .map: _ =>
                tab match
                  case Tab.Source =>
                    EditorView
                      .findFromDOM(box.querySelector(".cm-editor"))
                      .dispatch(new TransactionSpec {
                        changes = new ChangeSpec {
                          from   = 0
                          insert = label
                        }
                      })
                  case Tab.Formatted =>
                    FormattedEditor.viewOf(box).foreach(view => view.dispatch(view.state.tr.insertText(label)))
                val init = js.Dynamic.literal(key = "Enter", bubbles = true, cancelable = true)
                box.querySelector(tab.editor).dispatchEvent(new dom.KeyboardEvent("keydown", init.asInstanceOf[dom.KeyboardEventInit]))
                root.unmount()
                state
    result.transform: outcome =>
      box.parentNode.removeChild(box)
      owner.killSubscriptions()
      outcome

  /** The label of the one new node, or of the one new group. */
  private def newNodeLabel(state: ViewerState): Option[String] =
    val graph = state.fullGraphNow()
    (graph.nodeIds -- Set(NodeId("a"), NodeId("b"))).headOption.flatMap(id => graph.nodes(id).attributes.get(Label.attrId)).map(_.toString)

  private def newGroupLabel(state: ViewerState): Option[String] =
    val graph = state.fullGraphNow()
    graph.groups.values.headOption.flatMap(_.attributes.get(Label.attrId)).map(_.toString)

  private def newNode(
      label:      String,
      tab:        Tab = Tab.Source,
      attributes: Attributes = Attributes.empty,
      source:     String = dot
  ) =
    saveLabel("label-dialogs-node", label, tab, source)(NewNodeLabelDialog(_)): state =>
      state.pendingNewNodeV.set(Some(state.PendingNewNode(attributes, ArrowDirection.forward)))

  private def newGroup(label: String, tab: Tab = Tab.Source, source: String = dot) =
    saveLabel("label-dialogs-group", label, tab, source)(NewGroupLabelDialog(_)): state =>
      state.pendingNewGroupV.set(Some(state.PendingNewGroup(ElementIds(Set(NodeId("a"))))))

  test("the new-node dialog keeps HTML-like markup, with its line breaks"):
    newNode(markup).flatMap: state =>
      Waits.settle(newNodeLabel(state).isDefined).map: _ =>
        check(newNodeLabel(state).contains(markup), s"the label of the new node is ${newNodeLabel(state).map(pprint.apply(_))}")

  test("the new-node dialog escapes a plain label"):
    newNode("one\ntwo").flatMap: state =>
      Waits.settle(newNodeLabel(state).isDefined).map: _ =>
        check(newNodeLabel(state).contains("one\\ntwo"), s"the label of the new node is ${newNodeLabel(state).map(pprint.apply(_))}")

  test("the new-group dialog keeps HTML-like markup, with its line breaks"):
    newGroup(markup).flatMap: state =>
      Waits.settle(newGroupLabel(state).isDefined).map: _ =>
        check(newGroupLabel(state).contains(markup), s"the label of the new group is ${newGroupLabel(state).map(pprint.apply(_))}")

  test("the new-group dialog escapes a plain label"):
    newGroup("one\ntwo").flatMap: state =>
      Waits.settle(newGroupLabel(state).isDefined).map: _ =>
        check(newGroupLabel(state).contains("one\\ntwo"), s"the label of the new group is ${newGroupLabel(state).map(pprint.apply(_))}")

  // ---- a new node with no typed label ----

  /** Ok with no text makes a node with no label. The text of the diagram then has the line `line` for it. */
  private def hasNoLabel(saved: Future[ViewerState], line: String): Future[Unit] =
    saved.flatMap: state =>
      Waits.settle(state.fullGraphNow().nodeIds.size == 3).map: _ =>
        val source = state.sourceText.now()
        check(state.fullGraphNow().nodeIds.size == 3, s"there is no new node:\n$source")
        check(newNodeLabel(state).isEmpty, s"the label of the new node is ${newNodeLabel(state).map(pprint.apply(_))}")
        check(source.linesIterator.map(_.trim).contains(line), s"the source has no line $line:\n$source")

  for tab <- Tab.values do
    test(s"a new node with no text in the tab $tab has no label, and the canvas shows its id"):
      hasNoLabel(newNode("", tab), "\"c\";")

  test("a new record node with no text has no label"):
    hasNoLabel(newNode("", attributes = Attributes.of(Shape -> Shape.record)), "\"c\" [shape=\"record\"];")

  test("a new Mermaid node with no text has no label, and the canvas shows its id"):
    hasNoLabel(newNode("", source = "flowchart LR\n  a --> b\n"), "c")

  // A space is a text that the person typed.
  test("a new node with a space as its text keeps the space"):
    writes(newNode(" "), """"c" [label=" "]""")

  // ---- a new group with no typed title ----

  // A DOT cluster with no label shows the title of the diagram. Thus the new group has an empty label.
  test("a new group with no text has an empty label in DOT, and the canvas shows no title"):
    newGroup("", source = "digraph G { label=\"Title\"; a; b }").flatMap: state =>
      Waits.settle(state.fullGraphNow().groupIds.nonEmpty).map: _ =>
        check(newGroupLabel(state).contains(""), s"the label of the new group is ${newGroupLabel(state)}")
        check(state.sourceText.now().contains("label=\"\""), s"the source has no empty label:\n${state.sourceText.now()}")

  // The owner decided on 2027-01-01: the new group shows its id, as a new node does.
  test("a new Mermaid group with no text has no label, and the canvas shows its id"):
    newGroup("", source = "flowchart LR\n  a --> b\n").flatMap: state =>
      Waits.settle(state.fullGraphNow().groupIds.nonEmpty).map: _ =>
        val source = state.sourceText.now()
        val lines  = source.linesIterator.map(_.trim).filter(_.startsWith("subgraph")).toList
        check(newGroupLabel(state).isEmpty, s"the label of the new group is ${newGroupLabel(state).map(pprint.apply(_))}")
        check(lines == state.fullGraphNow().groupIds.toList.map(id => s"subgraph ${id.value}"), s"the source is:\n$source")

  // ---- the form of the label: a string or an HTML-like label ----

  private def writes(saved: Future[ViewerState], label: String): Future[Unit] =
    saved.flatMap: state =>
      Waits.settle(state.sourceText.now().contains(label)).map: _ =>
        check(state.sourceText.now().contains(label), s"the source has no $label:\n${state.sourceText.now()}")

  for tab <- Tab.values do
    test(s"a new record node with a port <b> that the person types in the tab $tab has a string"):
      writes(newNode("<a> x | <b> y", tab, Attributes.of(Shape -> Shape.record)), """label="<a> x | <b> y"""")

  test("a new node with a tag that the person types in the tab Formatted has a string"):
    writes(newNode("Map<b> k", Tab.Formatted), """label="Map<b> k"""")

  test("a new group with a tag that the person types in the tab Formatted has a string"):
    writes(newGroup("Map<b> k", Tab.Formatted), """label="Map<b> k"""")

  test("a new group with markup that the person types in the tab Source has an HTML-like label"):
    writes(newGroup("x <b>y</b>"), "label=<x <b>y</b>>")

  // The Edit Label dialog keeps its element, and mounts it again at each open.
  // The dialog sets the text after the mount of the editor. The preview must
  // then draw the label of the second node, not the label of the first node.
  // (During the work, the app once showed the drawing of the first label
  // after a second open. This test did not fail with that code, so it only
  // guards the flow.)
  test("a second open of the Edit Label dialog draws the label of the second node"):
    val owner = ManualOwner()
    val box   = dom.document.createElement("div")
    dom.document.body.appendChild(box)
    def previewText = Option(box.querySelector(".gx-label-preview svg")).map(_.textContent).getOrElse("")
    def escape(): Unit =
      val init = js.Dynamic.literal(key = "Escape", bubbles = true, cancelable = true)
      // The editor of the open tab: Formatted (ProseMirror) or Source (CodeMirror).
      box.querySelector(".ProseMirror, .cm-content").dispatchEvent(new dom.KeyboardEvent("keydown", init.asInstanceOf[dom.KeyboardEventInit]))
    TestHelpers.sharedGraphviz
      .flatMap: graphviz =>
        val source = """digraph G { a [label="First"]; b [label="Second"] }"""
        val state  = ViewerState(ViewTarget.diagram("label-dialogs-reopen"), graphviz, initialSource = Some(source))(using owner)
        Waits
          .settle(state.fullGraphNow().nodeIds.contains(NodeId("b")))
          .flatMap: _ =>
            render(box, EditLabelDialog(state))
            state.editingElementV.set(Some(NodeId("a")))
            Waits.settle(previewText.contains("First"))
          .flatMap: _ =>
            escape()
            check(state.editingElementV.now().isEmpty, "precondition: Escape did not close the dialog")
            state.editingElementV.set(Some(NodeId("b")))
            Waits.settle(previewText.contains("Second"), timeoutMs = 2000)
      .transform: outcome =>
        if outcome.isFailure then println(s"[LabelDialogsSpec] the preview after the second open: '$previewText'")
        box.parentNode.removeChild(box)
        owner.killSubscriptions()
        outcome
