package org.jpablo.graphexplorer.viewer.components

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.{div, render}
import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.components.codeMirror.{ChangeSpec, EditorView, TransactionSpec}
import org.jpablo.graphexplorer.viewer.components.labelEditor.FormattedEditor
import org.jpablo.graphexplorer.viewer.formats.dot.DotText
import org.jpablo.graphexplorer.viewer.models.NodeId
import org.jpablo.graphexplorer.viewer.state.{ViewerState, ViewTarget}
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js

/** The Edit Label dialog of a record with a port that has the name of an HTML tag (`<b>`, `<i>`).
  *
  * Found on 2026-12-30: the dialog read `<a> x | <b> y` as HTML-like markup. The preview was wrong, and an edit wrote
  * `label=<<a> x | <b> y X>`. An arrow to `r:b` then lost its port.
  *
  * The expected drawing comes from Graphviz: the test draws the source, and compares its node with the preview.
  */
class RecordPortTagDialogSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "RecordPortTagDialogSpec"

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  override def munitFixtures = List(mockStorageFixture())

  private val r = NodeId("r")

  /** The texts of a drawn node, and the number of the lines between its fields. */
  private def drawn(node: dom.Element): (Seq[String], Int) =
    (node.querySelectorAll("text").toSeq.map(_.textContent.trim), node.querySelectorAll("polyline").length)

  final class Opened(val state: ViewerState, val box: dom.html.Element):
    def find(selector: String): Option[dom.html.Element] =
      Option(box.querySelector(selector)).map(_.asInstanceOf[dom.html.Element])

    def source: String = state.sourceText.now()

    def preview: Option[(Seq[String], Int)] = find(".gx-label-preview svg").map(drawn)

    /** The node `r` as Graphviz draws the current source. None when Graphviz refuses the source. */
    def canvas: Option[(Seq[String], Int)] =
      state.graphviz
        .textToSvgOnly(DotText(source))
        .toOption
        .flatMap(svg => svg.querySelectorAll("g.node").toSeq.find(_.querySelector("title").textContent == r.value))
        .map(drawn)

    /** Open the tab `name`, add `added` at the end of its text, and press Enter (the action of the button Ok). */
    def append(name: String, added: String): Future[Unit] =
      find(s"[data-gx-tab=$name]").foreach(_.click())
      val editor = if name == "source" then ".cm-content" else ".ProseMirror"
      Waits
        .settle(find(editor).isDefined)
        .map: _ =>
          check(find(editor).isDefined, s"the tab $name has no editor")
          FormattedEditor.viewOf(box) match
            case Some(view) => view.dispatch(view.state.tr.insertText(added))
            case None =>
              find(".cm-editor").map(EditorView.findFromDOM).foreach: view =>
                view.dispatch(new TransactionSpec {
                  changes = new ChangeSpec {
                    from   = view.state.doc.length
                    insert = added
                  }
                })
          val init = js.Dynamic.literal(key = "Enter", bubbles = true, cancelable = true)
          find(editor).foreach(_.dispatchEvent(new dom.KeyboardEvent("keydown", init.asInstanceOf[dom.KeyboardEventInit])))

  private def withDialog(source: String)(body: Opened => Future[Unit]): Future[Unit] =
    val owner = ManualOwner()
    val box   = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    dom.document.body.appendChild(box)
    TestHelpers.sharedGraphviz
      .flatMap: graphviz =>
        val state = ViewerState(ViewTarget.diagram("record-port-tag-spec"), graphviz, initialSource = Some(source))(using owner)
        Waits
          .settle(state.fullGraphNow().nodeIds.contains(r), timeoutMs = 10000)
          .flatMap: _ =>
            check(state.fullGraphNow().nodeIds.contains(r), "precondition: the diagram did not load")
            val root   = render(box, div(EditLabelDialog(state)))
            val opened = Opened(state, box)
            state.editingElementV.set(Some(r))
            Waits
              .settle(opened.find("[data-gx-tab=source]").isDefined)
              .flatMap: _ =>
                check(opened.find("dialog").isDefined, "precondition: the dialog did not open")
                body(opened)
              .transform(outcome => { root.unmount(); outcome })
      .transform: outcome =>
        box.remove()
        owner.killSubscriptions()
        outcome

  private def wrote(d: Opened, expected: String): Future[Unit] =
    Waits
      .settle(d.source.contains(expected), timeoutMs = 1000)
      .map(_ => check(d.source.contains(expected), s"the source does not have $expected\n${d.source}"))

  for port <- List("b", "i") do
    val dot = s"""digraph G { r [shape=record, label="<a> x | <$port> y"]; s -> r:$port }"""

    test(s"the preview of a record with the port <$port> is the canvas"):
      withDialog(dot): d =>
        val canvas = d.canvas
        check(canvas.contains((Seq("x", "y"), 1)), s"precondition: the canvas draws $canvas")
        Waits
          .settle(d.preview == canvas, timeoutMs = 2000)
          .map(_ => check(d.preview == canvas, s"the preview draws ${d.preview}, and the canvas draws $canvas"))

    for tab <- List("formatted", "source") do
      test(s"an edit in the tab $tab of a record with the port <$port> keeps the string and the ports"):
        withDialog(dot): d =>
          d.append(tab, " X")
            .flatMap(_ => wrote(d, s"""label="<a> x | <$port> y X""""))
            .map(_ => check(d.canvas.contains((Seq("x", "y X"), 1)), s"the canvas draws ${d.canvas}"))

  // The label has no tag when the dialog opens. A typed port has the name of a tag.
  for tab <- List("formatted", "source") do
    test(s"a port <b> that the person types in the tab $tab is a port"):
      withDialog("""digraph G { r [shape=record, label="<a> x"] }"""): d =>
        d.append(tab, " | <b> y")
          .flatMap(_ => wrote(d, """label="<a> x | <b> y""""))
          .map(_ => check(d.canvas.contains((Seq("x", "y"), 1)), s"the canvas draws ${d.canvas}"))

  test("markup that the person types in a record makes an HTML-like label"):
    withDialog("""digraph G { r [shape=record, label="x"] }"""): d =>
      d.append("source", " <b>y</b>").flatMap(_ => wrote(d, "label=<x <b>y</b>>"))

  test("an edit of an HTML-like label of a record keeps the HTML form"):
    withDialog("""digraph G { r [shape=record, label=<<b>x</b> | y>] }"""): d =>
      d.append("source", " X").flatMap(_ => wrote(d, "label=<<b>x</b> | y X>"))

  test("an edit of an HTML-like label keeps the HTML form"):
    withDialog("""digraph G { r [shape=box, label=<<b>x</b>>] }"""): d =>
      d.append("source", " X").flatMap(_ => wrote(d, "label=<<b>x</b> X>"))
