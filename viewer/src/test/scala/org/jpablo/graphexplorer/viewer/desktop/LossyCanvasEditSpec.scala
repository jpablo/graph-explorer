package org.jpablo.graphexplorer.viewer.desktop

import com.raquo.laminar.api.L.EventBus
import munit.FunSuite
import org.jpablo.graphexplorer.gxcore.command.SourceCommand
import org.jpablo.graphexplorer.viewer.backends.DiagramFormat
import org.jpablo.graphexplorer.viewer.models.{ElementId, NodeId}
import org.jpablo.graphexplorer.viewer.state.{DiagramLoadStatus, InternalPhases, ViewerState, ViewTarget}
import org.jpablo.graphexplorer.viewer.utils.TestHelpers

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.{Future, Promise}
import scala.scalajs.js

/** A canvas edit must not remove content from the source with no choice of the
  * person.
  *
  * A canvas edit (a toolbar attribute, group, combine, delete) prints the WHOLE
  * graph again, and the new text replaces the old text. The graph does not
  * model comments, the DOT `strict` keyword, or Mermaid directives and `click`
  * lines. Thus the new text does not have them. On the desktop, the next Save
  * writes the new text over the file.
  *
  * The decision of 2026-12-03 gives one rule to the web app and to the desktop
  * app: refuse the edit, keep the text, and tell the person what the edit
  * removes. The person can then select "Apply and reformat" (as
  * `gx --reformat`). It applies the edit with a print of the whole source, as
  * one undo step. A locked source gets no offer to reformat.
  *
  * Each test first asserts that the graph parsed. If it does not, a refused
  * edit and an edit that found no `node:api` look the same. Then the test can
  * pass for the wrong reason.
  */
class LossyCanvasEditSpec extends FunSuite with TestHelpers:

  override def munitFixtures = List(mockStorageFixture())

  override def beforeEach(context: BeforeEach): Unit =
    DesktopDocumentRegistry.reset()
    DesktopBridge.reset()

  override def afterEach(context: AfterEach): Unit =
    DesktopDocumentRegistry.reset()
    DesktopBridge.reset()
    js.Dynamic.global.window.__TAURI__ = null

  /** The shell calls that a viewer makes while it shows a file. Each call
    * succeeds and changes nothing, because the tests read the viewer, not the
    * shell.
    */
  private def installShell(): Unit =
    val invoke: js.Function2[String, js.Any, js.Promise[js.Any]] = (command, args) =>
      val a = args.asInstanceOf[js.Dynamic]
      command match
        case "hash_text" =>
          val text = a.selectDynamic("text").asInstanceOf[String]
          js.Promise.resolve[js.Any](f"${text.hashCode & 0xffffffffL}%08x")
        case "open_document" =>
          js.Promise.resolve[js.Any](js.Dynamic.literal(path = a.selectDynamic("path"), revision = "seed", text = ""))
        case "library_write" | "library_list" => js.Promise.resolve[js.Any](js.Array())
        case other                            => js.Promise.reject(js.JavaScriptException(s"unexpected command $other"))
    js.Dynamic.global.window.__TAURI__ = js.Dynamic.literal(core = js.Dynamic.literal(invoke = invoke))

  /** The message of the pending offer of "Apply and reformat", or "" when the
    * viewer has no offer.
    */
  private def offerMessage(state: ViewerState): String =
    state.reformatOffer.now().fold("")(_.message)

  /** What the error alert would show, newest first. */
  private def collect(bus: EventBus[String]): () => List[String] =
    var messages = List.empty[String]
    bus.events.foreach(message => messages = message :: messages)(using com.raquo.laminar.api.L.unsafeWindowOwner)
    () => messages

  private def colorApiRed(state: ViewerState): Unit =
    state.runSourceCommand(SourceCommand.SetAttribute(Set[ElementId](NodeId("api")), "color", "red"))

  /** `assert`, with a message that reaches the log. In the Playwright runner a
    * failure arrives with an empty message, so a failure does not say which
    * check failed. The console does reach the log.
    */
  private def check(condition: Boolean, clue: => String): Unit =
    if !condition then println(s"[LossyCanvasEditSpec] $clue")
    assert(condition, clue)

  /** `assertEquals`, with the same log message as [[check]]. */
  private def same[A](obtained: A, expected: A, clue: String = "the values differ")(using CanEqual[A, A]): Unit =
    check(obtained == expected, s"$clue\n  obtained: $obtained\n  expected: $expected")

  private def assertParsed(state: ViewerState, text: String): Unit =
    same(state.sourceText.now(), text, "precondition: the viewer shows the document")
    check(
      state.phases.fullGraphV.now().nodeIds.contains(NodeId("api")),
      s"precondition: the graph parsed and has node:api, but has ${state.phases.fullGraphV.now().nodeIds}"
    )

  private def waitFor(condition: => Boolean, description: => String, timeoutMs: Int = 5000): Future[Unit] =
    val p     = Promise[Unit]()
    val start = js.Date.now()
    def loop(): Unit =
      if condition then p.trySuccess(())
      else if js.Date.now() - start >= timeoutMs then
        val message = s"Timed out after ${timeoutMs}ms waiting for $description"
        println(s"[LossyCanvasEditSpec] $message")
        p.tryFailure(new RuntimeException(message))
      else js.timers.setTimeout(20)(loop())
    loop()
    p.future

  private val withComments =
    """// generated by hand
      |digraph Deps {
      |  /* the API layer */
      |  api -> db  // reads
      |  web -> api
      |}""".stripMargin

  // ----------------------------------------------------------------- files

  test("a canvas edit on a file keeps its comments"):
    installShell()
    withGraphvizAsync: graphviz =>
      val open     = DesktopDocumentRegistry.record("/tmp/lossy-loose.dot", "rev-1", withComments)
      val errors   = EventBus[String]()
      val messages = collect(errors)
      val state    = ViewerState(ViewTarget.File(open.id), graphviz, errorBus = errors)
      afterMicrotasks:
        assertParsed(state, withComments)
        colorApiRed(state)
      .flatMap: _ =>
        afterMicrotasks:
          same(state.sourceText.now(), withComments, "the canvas edit replaced the text and dropped its comments")
          same(state.documentIsDirty, false, "a refused edit left an edit for Save to write")
          check(
            offerMessage(state).toLowerCase.contains("comment"),
            s"the refusal does not name the comments: ${state.reformatOffer.now()}"
          )
          same(messages(), Nil, "the refusal went to the error alert, and not to the offer")

  test("Apply and reformat on a file applies the edit as an unsaved edit, and one undo puts back the file text"):
    installShell()
    withGraphvizAsync: graphviz =>
      val open     = DesktopDocumentRegistry.record("/tmp/lossy-reformat.dot", "rev-1", withComments)
      val errors   = EventBus[String]()
      val messages = collect(errors)
      val state    = ViewerState(ViewTarget.File(open.id), graphviz, errorBus = errors)
      afterMicrotasks:
        assertParsed(state, withComments)
        colorApiRed(state)
      .flatMap: _ =>
        afterMicrotasks:
          same(state.sourceText.now(), withComments, "precondition: the viewer refused the canvas edit")
          val offer = state.reformatOffer.now()
          check(offer.isDefined, "the refusal gave no offer to reformat")
          offer.foreach(_.accept())
          val text = state.sourceText.now()
          check(text.contains("color=\"red\""), s"Apply and reformat did not apply the edit:\n$text")
          check(state.documentIsDirty, "the reformat is not an unsaved edit of the file")
          check(state.reformatOffer.now().isEmpty, s"the offer stayed after Apply and reformat: ${state.reformatOffer.now()}")
          same(messages(), Nil)
          state.history.undo()
          same(state.sourceText.now(), withComments, "one undo did not put back the text of the file")
          same(state.documentIsDirty, false, "after the undo, the view has an edit for Save to write")

  test("a canvas edit on a Mermaid file keeps its directive and its click line"):
    // The printer drops a directive of a type other than `init`. It writes an init directive back, so that
    // directive does not stop a canvas edit (see RoundTripLossSpec). The graph keeps the link of a `click` line, but
    // not a callback (see MermaidNodeLinkSpec).
    val mermaid =
      """%%{wrap}%%
        |flowchart LR
        |  api[API] --> db[(DB)]
        |  click api call openDocs()""".stripMargin
    installShell()
    withGraphvizAsync: graphviz =>
      val open     = DesktopDocumentRegistry.record("/tmp/lossy-loose.mmd", "rev-1", mermaid)
      val errors   = EventBus[String]()
      val messages = collect(errors)
      val state    = ViewerState(ViewTarget.File(open.id), graphviz, errorBus = errors)
      waitFor(state.loadStatus.now() == DiagramLoadStatus.Ready, "the Mermaid parse")
        .map: _ =>
          same(state.formatSelection.now(), DiagramFormat.Mermaid, "precondition: the document is Mermaid")
          assertParsed(state, mermaid)
          colorApiRed(state)
        .flatMap: _ =>
          afterMicrotasks:
            same(state.sourceText.now(), mermaid, "the canvas edit dropped the directive or the click line")
            val message = offerMessage(state).toLowerCase
            check(message.contains("directive"), s"the refusal does not name the directive: ${state.reformatOffer.now()}")
            check(message.contains("click"), s"the refusal does not name the click line: ${state.reformatOffer.now()}")
            same(messages(), Nil, "the refusal went to the error alert, and not to the offer")

  test("a canvas edit on a file keeps `strict`"):
    val strict = "strict digraph S {\n  api -> db\n  api -> db\n}"
    installShell()
    withGraphvizAsync: graphviz =>
      val open     = DesktopDocumentRegistry.record("/tmp/lossy-strict.dot", "rev-1", strict)
      val errors   = EventBus[String]()
      val messages = collect(errors)
      val state    = ViewerState(ViewTarget.File(open.id), graphviz, errorBus = errors)
      afterMicrotasks:
        assertParsed(state, strict)
        colorApiRed(state)
      .flatMap: _ =>
        afterMicrotasks:
          same(state.sourceText.now(), strict, "the canvas edit dropped `strict`")
          check(offerMessage(state).contains("strict"), s"the refusal does not name `strict`: ${state.reformatOffer.now()}")
          same(messages(), Nil, "the refusal went to the error alert, and not to the offer")

  test("a canvas edit on a file with nothing to drop still applies"):
    // No false alarm: a document the printer can reproduce edits as before.
    val plain = "digraph Deps {\n  api -> db\n}"
    installShell()
    withGraphvizAsync: graphviz =>
      val open     = DesktopDocumentRegistry.record("/tmp/lossy-plain.dot", "rev-1", plain)
      val errors   = EventBus[String]()
      val messages = collect(errors)
      val state    = ViewerState(ViewTarget.File(open.id), graphviz, errorBus = errors)
      afterMicrotasks:
        assertParsed(state, plain)
        colorApiRed(state)
      .flatMap: _ =>
        afterMicrotasks:
          check(state.sourceText.now().contains("color=\"red\""), s"the edit did not apply: ${state.sourceText.now()}")
          check(state.documentIsDirty, "the applied edit is not an unsaved edit of the file")
          same(messages(), Nil)
          same(offerMessage(state), "", "an edit that applies gives an offer to reformat")

  test("a canvas edit on a Mermaid flowchart file keeps its comments and the direction of its subgraphs"):
    // Bug: a canvas edit on a Mermaid file with `%%` comments or a `direction` line in a subgraph was refused. The
    // printer dropped them. It must write them back, so the edit applies and the file keeps them.
    val mermaid =
      """%% Browser tool architecture.
        |%% Main evidence:
        |%% - rust/genesis/src/tools/builtin/browser/
        |
        |flowchart LR
        |    user["User"]
        |    model["Model / provider"]
        |
        |    subgraph desktop["Desktop host"]
        |        direction TB
        |        %% the API layer
        |        api["API"]
        |        ui["UI"]
        |    end
        |
        |    subgraph native["Native process"]
        |        direction TB
        |        db["DB"]
        |    end
        |
        |    %% the main path
        |    user --> api
        |    api --> db
        |    model --> ui""".stripMargin
    installShell()
    withGraphvizAsync: graphviz =>
      val open     = DesktopDocumentRegistry.record("/tmp/lossy-comments.mmd", "rev-1", mermaid)
      val errors   = EventBus[String]()
      val messages = collect(errors)
      val state    = ViewerState(ViewTarget.File(open.id), graphviz, errorBus = errors)
      waitFor(state.loadStatus.now() == DiagramLoadStatus.Ready, "the Mermaid parse")
        .map: _ =>
          same(state.formatSelection.now(), DiagramFormat.Mermaid, "precondition: the document is Mermaid")
          assertParsed(state, mermaid)
          colorApiRed(state)
        .flatMap: _ =>
          afterMicrotasks:
            val text  = state.sourceText.now()
            val lines = text.linesIterator.map(_.trim).toVector
            same(messages(), Nil, "the canvas edit was refused")
            same(offerMessage(state), "", "the canvas edit was refused")
            check(text != mermaid && text.contains("red"), s"the edit did not apply:\n$text")
            check(state.documentIsDirty, "the applied edit is not an unsaved edit of the file")
            // The comments at the top stay at the top, in their order.
            val header = List("%% Browser tool architecture.", "%% Main evidence:", "%% - rust/genesis/src/tools/builtin/browser/")
            same(lines.filter(_.nonEmpty).take(3).toList, header, s"the comments at the top changed:\n$text")
            // The other comments stay, in their order.
            val comments = lines.filter(_.startsWith("%%")).toList
            same(comments, header ++ List("%% the API layer", "%% the main path"), s"the comments changed:\n$text")
            // Each `direction` line stays inside its subgraph, and a comment inside a subgraph stays in it.
            def block(name: String): Vector[String] =
              val start = lines.indexWhere(_.startsWith(s"subgraph $name"))
              check(start >= 0, s"the text has no subgraph $name:\n$text")
              lines.drop(start + 1).takeWhile(_ != "end")
            check(block("desktop").contains("direction TB"), s"the subgraph desktop lost its direction:\n$text")
            check(block("native").contains("direction TB"), s"the subgraph native lost its direction:\n$text")
            check(block("desktop").contains("%% the API layer"), s"the comment left the subgraph desktop:\n$text")

  // ------------------------------------------------------ the web app

  test("a canvas edit on a diagram of the browser library keeps its comments, and tells why"):
    // Bug: a diagram of the browser library has no file. The viewer applied the
    // edit, and the new text did not have the comments. The person got no
    // message. The decision of 2026-12-03 (M.15, question 6) gives one rule to
    // the web app and the desktop app: refuse the edit, and tell the person.
    withGraphvizAsync: graphviz =>
      val errors   = EventBus[String]()
      val messages = collect(errors)
      val state    = ViewerState(ViewTarget.diagram("local"), graphviz, errorBus = errors, initialSource = Some(withComments))
      afterMicrotasks:
        assertParsed(state, withComments)
        colorApiRed(state)
      .flatMap: _ =>
        afterMicrotasks:
          same(state.sourceText.now(), withComments, "the canvas edit replaced the text and dropped its comments")
          check(
            offerMessage(state).toLowerCase.contains("comment"),
            s"the refusal does not name the comments: ${state.reformatOffer.now()}"
          )

  // ------------------------------------------------- Apply and reformat

  test("Apply and reformat on a diagram of the browser library applies the edit, and one undo puts back the comments"):
    withGraphvizAsync: graphviz =>
      val errors   = EventBus[String]()
      val messages = collect(errors)
      val state =
        ViewerState(ViewTarget.diagram("lossy-reformat"), graphviz, errorBus = errors, initialSource = Some(withComments))
      afterMicrotasks:
        assertParsed(state, withComments)
        colorApiRed(state)
      .flatMap: _ =>
        afterMicrotasks:
          same(state.sourceText.now(), withComments, "precondition: the viewer refused the canvas edit")
          val offer = state.reformatOffer.now()
          check(offer.exists(_.message.contains("the comments")), s"the offer does not name the comments: $offer")
          check(offer.exists(_.message.contains("Apply and reformat")), s"the offer does not name its action: $offer")
          offer.foreach(_.accept())
          val text = state.sourceText.now()
          check(text.contains("color=\"red\""), s"Apply and reformat did not apply the edit:\n$text")
          check(!text.contains("//") && !text.contains("/*"), s"the reprint kept a comment:\n$text")
          check(state.reformatOffer.now().isEmpty, s"the offer stayed after Apply and reformat: ${state.reformatOffer.now()}")
          check(state.history.canUndoNow, "Apply and reformat is not an undo step")
          same(messages(), Nil)
          state.history.undo()
          same(state.sourceText.now(), withComments, "one undo did not put back the text with the comments")

  test("Apply and reformat after a change of the source does not reprint the source, and tells why"):
    val changed = withComments.replace("web -> api", "web -> api\n  web -> db")
    withGraphvizAsync: graphviz =>
      val errors   = EventBus[String]()
      val messages = collect(errors)
      val state =
        ViewerState(ViewTarget.diagram("lossy-stale"), graphviz, errorBus = errors, initialSource = Some(withComments))
      afterMicrotasks:
        assertParsed(state, withComments)
        colorApiRed(state)
        val offer = state.reformatOffer.now()
        check(offer.isDefined, "precondition: the refusal gave an offer to reformat")
        state.sourceText.set(changed)
        check(state.reformatOffer.now().isEmpty, s"a change of the source kept the offer: ${state.reformatOffer.now()}")
        offer
      .flatMap: offer =>
        afterMicrotasks:
          offer.foreach(_.accept())
          same(state.sourceText.now(), changed, "the stale offer reprinted the source")
          same(messages(), List(InternalPhases.staleReformat), "the stale offer did not tell why")

  test("a canvas edit on a locked diagram gives the lock message and no offer to reformat"):
    withGraphvizAsync: graphviz =>
      val errors   = EventBus[String]()
      val messages = collect(errors)
      val state =
        ViewerState(ViewTarget.diagram("lossy-locked"), graphviz, errorBus = errors, initialSource = Some(withComments))
      afterMicrotasks:
        assertParsed(state, withComments)
        state.metadata.locked.set(true)
        colorApiRed(state)
      .flatMap: _ =>
        afterMicrotasks:
          same(state.sourceText.now(), withComments, "the canvas edit changed a locked source")
          same(messages(), List(InternalPhases.lockedCanvasEdit), "the refusal is not the lock message")
          check(state.reformatOffer.now().isEmpty, s"a locked source got an offer to reformat: ${state.reformatOffer.now()}")

  test("Apply and reformat after a lock does not change the source, and gives the lock message"):
    withGraphvizAsync: graphviz =>
      val errors   = EventBus[String]()
      val messages = collect(errors)
      val state =
        ViewerState(ViewTarget.diagram("lossy-lock-later"), graphviz, errorBus = errors, initialSource = Some(withComments))
      afterMicrotasks:
        assertParsed(state, withComments)
        colorApiRed(state)
      .flatMap: _ =>
        afterMicrotasks:
          val offer = state.reformatOffer.now()
          check(offer.isDefined, "precondition: the refusal gave an offer to reformat")
          state.metadata.locked.set(true)
          offer.foreach(_.accept())
          same(state.sourceText.now(), withComments, "Apply and reformat changed a locked source")
          same(messages(), List(InternalPhases.lockedCanvasEdit), "the refusal is not the lock message")
