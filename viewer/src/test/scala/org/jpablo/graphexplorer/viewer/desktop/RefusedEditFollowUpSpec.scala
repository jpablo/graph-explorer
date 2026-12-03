package org.jpablo.graphexplorer.viewer.desktop

import com.raquo.laminar.api.L.EventBus
import munit.FunSuite
import org.jpablo.graphexplorer.gxcore.model.{DiagramLayout, LayoutPoint, NodePlace}
import org.jpablo.graphexplorer.viewer.models.{GroupId, NodeId}
import org.jpablo.graphexplorer.viewer.state.{ViewerState, ViewTarget}
import org.jpablo.graphexplorer.viewer.utils.TestHelpers
import org.jpablo.graphexplorer.viewer.widgets.ConfirmDialog

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js

/** A refused canvas edit must not do the view follow-up of an applied edit.
  * "Apply and reformat" applies the edit, and then it must do that follow-up.
  *
  * The follow-up is, for example, a new selection, the removal of a fold, or
  * the places of new nodes in a free layout. A canvas action gives it to
  * `InternalPhases.withFollowUp` inside the update, before the setter of
  * `fullGraphV` decides. For a document with comments, the setter refuses the
  * edit, and the viewer gets one offer to reformat. Then `combine` must not
  * select a record node that the graph does not have. The offer keeps the
  * follow-up, and its accept selects the new record node.
  */
class RefusedEditFollowUpSpec extends FunSuite with TestHelpers:

  override def munitFixtures = List(mockStorageFixture())

  override def beforeEach(context: BeforeEach): Unit =
    DesktopDocumentRegistry.reset()
    DesktopBridge.reset()

  override def afterEach(context: AfterEach): Unit =
    DesktopDocumentRegistry.reset()
    DesktopBridge.reset()
    js.Dynamic.global.window.__TAURI__ = null

  /** The shell calls a viewer makes while it shows a file. Each one
    * succeeds and changes nothing.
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

  /** `assert`, with a message that reaches the log. In the Playwright runner a
    * failure arrives with an empty message. The console does reach the log.
    */
  private def check(condition: Boolean, clue: => String): Unit =
    if !condition then println(s"[RefusedEditFollowUpSpec] $clue")
    assert(condition, clue)

  private def collect(bus: EventBus[String]): () => List[String] =
    var messages = List.empty[String]
    bus.events.foreach(message => messages = message :: messages)(using com.raquo.laminar.api.L.unsafeWindowOwner)
    () => messages

  private val api = NodeId("api")
  private val db  = NodeId("db")

  /** Open `text` as a file, select `api` and `db`, and combine them. */
  private def combineApiAndDb(text: String)(verify: (ViewerState, List[String]) => Unit): Future[Unit] =
    installShell()
    withGraphvizAsync: graphviz =>
      val open     = DesktopDocumentRegistry.record("/tmp/refused-follow-up.dot", "rev-1", text)
      val errors   = EventBus[String]()
      val messages = collect(errors)
      val state    = ViewerState(ViewTarget.File(open.id), graphviz, errorBus = errors)
      afterMicrotasks:
        check(state.sourceText.now() == text, s"precondition: the viewer shows the document: ${state.sourceText.now()}")
        val nodes = state.phases.fullGraphV.now().nodeIds
        check(Set(api, db).subsetOf(nodes), s"precondition: the graph has node:api and node:db, but has $nodes")
        state.selection.set2(api, db)
        state.selection.combineIntoRecord()
      .flatMap: _ =>
        afterMicrotasks:
          verify(state, messages())

  test("a refused combine does not select a record node that the graph does not have"):
    val withComments = "digraph Deps {\n  // reads\n  api -> db\n  web -> api\n}"
    combineApiAndDb(withComments): (state, messages) =>
      check(state.sourceText.now() == withComments, s"the refused combine replaced the text: ${state.sourceText.now()}")
      check(
        state.selection.now().nodeIds == Set(api, db),
        s"the refused combine changed the selection: ${state.selection.now().nodeIds}"
      )
      check(state.reformatOffer.now().isDefined, "the refused edit gave no offer to reformat")
      check(messages.isEmpty, s"the refused edit sent a message to the error alert: $messages")

  test("control: a combine that applies selects the new record node"):
    // Proof that the test above does not pass because combine does nothing here.
    val plain = "digraph Deps {\n  api -> db\n  web -> api\n}"
    combineApiAndDb(plain): (state, messages) =>
      val selected = state.selection.now().nodeIds
      check(state.sourceText.now() != plain, "the combine did not apply")
      check(selected.size == 1 && !selected.exists(Set(api, db)), s"the new record node is not selected: $selected")
      check(state.phases.fullGraphV.now().nodeIds.contains(selected.head), s"the selection names no node: $selected")
      check(messages.isEmpty, s"an edit that applies sends no message: $messages")

  // ------------------------------------------ the other canvas actions

  private val commentedCluster =
    "digraph G {\n  // note\n  subgraph cluster_s { label=\"S\"; api; db }\n  web -> api\n}"
  private val plainCluster =
    "digraph G {\n  subgraph cluster_s { label=\"S\"; api; db }\n  web -> api\n}"
  private val group = GroupId("s")

  /** Open `text` as a file, run `act` after the parse, and then `verify`.
    * `verify` receives the viewer, the error messages and the info messages.
    */
  private def onFile(text: String)(act: ViewerState => Unit)(
      verify: (ViewerState, List[String], List[String]) => Unit
  ): Future[Unit] =
    installShell()
    withGraphvizAsync: graphviz =>
      val open   = DesktopDocumentRegistry.record("/tmp/refused-follow-up.dot", "rev-1", text)
      val errors = EventBus[String]()
      val infos  = EventBus[String]()
      val errorMessages = collect(errors)
      val infoMessages  = collect(infos)
      val state  = ViewerState(ViewTarget.File(open.id), graphviz, errorBus = errors, infoBus = infos)
      afterMicrotasks:
        check(state.sourceText.now() == text, s"precondition: the viewer shows the document: ${state.sourceText.now()}")
        val nodes = state.phases.fullGraphV.now().nodeIds
        check(Set(api, db).subsetOf(nodes), s"precondition: the graph has node:api and node:db, but has $nodes")
        act(state)
      .flatMap: _ =>
        afterMicrotasks:
          verify(state, errorMessages(), infoMessages())

  /** Run `body`, and answer yes to the question that it puts in the app's dialog. */
  private def confirmingYes(body: => Unit): Unit =
    body
    val request = ConfirmDialog.pending.now()
    check(request.isDefined, "the body asked no question in the app's dialog")
    // As a click on the yes button: clear the request, then run it.
    ConfirmDialog.pending.set(None)
    request.get.onConfirm()

  private def foldAndDelete(state: ViewerState): Unit =
    val groups = state.phases.fullGraphV.now().groupIds
    check(groups.contains(group), s"precondition: the graph has $group, but has $groups")
    state.metadata.collapsedGroups.set(Set(group))
    state.selection.set2(group)
    state.selection.deleteSelection()

  test("a refused delete keeps the selected groups folded"):
    // The fold is metadata, not part of the source. A delete that did not
    // happen must not unfold a group that is still there.
    onFile(commentedCluster)(foldAndDelete): (state, errors, _) =>
      check(state.sourceText.now() == commentedCluster, s"the refused delete replaced the text: ${state.sourceText.now()}")
      check(
        state.metadata.collapsedGroups.now() == Set(group),
        s"the refused delete unfolded the group: ${state.metadata.collapsedGroups.now()}"
      )
      check(state.reformatOffer.now().isDefined, "the refused edit gave no offer to reformat")
      check(errors.isEmpty, s"the refused edit sent a message to the error alert: $errors")

  test("control: a delete that applies removes the fold of the deleted group"):
    onFile(plainCluster)(foldAndDelete): (state, errors, _) =>
      check(state.sourceText.now() != plainCluster, "the delete did not apply")
      check(
        state.metadata.collapsedGroups.now().isEmpty,
        s"the deleted group is still folded: ${state.metadata.collapsedGroups.now()}"
      )
      check(errors.isEmpty, s"an edit that applies sends no message: $errors")

  private def hideDbAndDeleteHidden(state: ViewerState): Unit =
    state.hiddenElements.add(Set(db))
    confirmingYes(state.deleteHiddenElements())

  test("a refused delete of the hidden elements keeps them hidden and does not report a deletion"):
    val withComments = "digraph G {\n  // note\n  api -> db\n  web -> api\n}"
    onFile(withComments)(hideDbAndDeleteHidden): (state, errors, infos) =>
      check(state.sourceText.now() == withComments, s"the refused delete replaced the text: ${state.sourceText.now()}")
      check(
        state.hiddenElements.now().nodeIds.contains(db),
        s"the refused delete showed the hidden elements again: ${state.hiddenElements.now()}"
      )
      check(!infos.contains("Hidden elements deleted"), s"the viewer reported a deletion that did not happen: $infos")
      check(state.reformatOffer.now().isDefined, "the refused edit gave no offer to reformat")
      check(errors.isEmpty, s"the refused edit sent a message to the error alert: $errors")

  test("control: a delete of the hidden elements that applies clears them and reports it"):
    val plain = "digraph G {\n  api -> db\n  web -> api\n}"
    onFile(plain)(hideDbAndDeleteHidden): (state, errors, infos) =>
      check(!state.phases.fullGraphV.now().nodeIds.contains(db), "the delete did not apply")
      check(state.hiddenElements.now().isEmpty, s"the hidden set is not empty: ${state.hiddenElements.now()}")
      check(infos.contains("Hidden elements deleted"), s"the deletion was not reported: $infos")
      check(errors.isEmpty, s"an edit that applies sends no message: $errors")

  private val commentedPair = "digraph G {\n  // note\n  api -> db\n}"

  private def selectApiAndDuplicate(state: ViewerState): Unit =
    state.selection.set2(api)
    state.selection.duplicateSelection()

  private def selectApiAndAddNode(state: ViewerState): Unit =
    state.selection.set2(api)
    state.addNodeWithSmartConnection()

  test("a refused duplicate keeps the selection"):
    onFile(commentedPair)(selectApiAndDuplicate): (state, errors, _) =>
      check(state.selection.now().nodeIds == Set(api), s"the refused duplicate changed the selection: ${state.selection.now()}")
      check(state.reformatOffer.now().isDefined, "the refused edit gave no offer to reformat")
      check(errors.isEmpty, s"the refused edit sent a message to the error alert: $errors")

  test("a refused new node keeps the selection"):
    onFile(commentedPair)(selectApiAndAddNode): (state, errors, _) =>
      check(state.selection.now().nodeIds == Set(api), s"the refused new node changed the selection: ${state.selection.now()}")
      check(state.reformatOffer.now().isDefined, "the refused edit gave no offer to reformat")
      check(errors.isEmpty, s"the refused edit sent a message to the error alert: $errors")

  // ------------------------------------------ Apply and reformat

  /** Accept the offer to reformat, as a click on "Apply and reformat" does. */
  private def acceptOffer(state: ViewerState): Unit =
    val offer = state.reformatOffer.now()
    check(offer.isDefined, "precondition: the refused edit gave no offer to reformat")
    offer.foreach(_.accept())

  /** A free layout with a place for each of `api` and `db` (ADR 0004). */
  private val pinnedPair =
    DiagramLayout(nodes = Map("api" -> NodePlace(0, 0), "db" -> NodePlace(0, -90)), manual = true)

  private val commentedDeps = "digraph Deps {\n  // reads\n  api -> db\n  web -> api\n}"

  test("Apply and reformat of a combine selects the new record node, as an applied combine does"):
    val act: ViewerState => Unit = state =>
      state.selection.set2(api, db)
      state.selection.combineIntoRecord()
      acceptOffer(state)
    onFile(commentedDeps)(act): (state, errors, _) =>
      val selected = state.selection.now().nodeIds
      check(!state.sourceText.now().contains("// reads"), s"Apply and reformat did not apply the combine: ${state.sourceText.now()}")
      check(selected.size == 1 && !selected.exists(Set(api, db)), s"the new record node is not selected: $selected")
      check(state.phases.fullGraphV.now().nodeIds.contains(selected.head), s"the selection names no node: $selected")
      check(errors.isEmpty, s"Apply and reformat sent a message to the error alert: $errors")

  test("Apply and reformat of a delete removes the fold of the deleted group"):
    val act: ViewerState => Unit = state =>
      foldAndDelete(state)
      acceptOffer(state)
    onFile(commentedCluster)(act): (state, errors, _) =>
      check(!state.phases.fullGraphV.now().groupIds.contains(group), "Apply and reformat did not delete the group")
      check(
        state.metadata.collapsedGroups.now().isEmpty,
        s"the deleted group is still folded: ${state.metadata.collapsedGroups.now()}"
      )
      check(errors.isEmpty, s"Apply and reformat sent a message to the error alert: $errors")

  test("Apply and reformat of a delete of the hidden elements clears them and reports it"):
    val withComments = "digraph G {\n  // note\n  api -> db\n  web -> api\n}"
    val act: ViewerState => Unit = state =>
      hideDbAndDeleteHidden(state)
      acceptOffer(state)
    onFile(withComments)(act): (state, errors, infos) =>
      check(!state.phases.fullGraphV.now().nodeIds.contains(db), "Apply and reformat did not delete the hidden node")
      check(state.hiddenElements.now().isEmpty, s"the hidden set is not empty: ${state.hiddenElements.now()}")
      check(infos.contains("Hidden elements deleted"), s"the deletion was not reported: $infos")
      check(errors.isEmpty, s"Apply and reformat sent a message to the error alert: $errors")

  test("Apply and reformat of a duplicate selects the copy"):
    val act: ViewerState => Unit = state =>
      selectApiAndDuplicate(state)
      acceptOffer(state)
    onFile(commentedPair)(act): (state, errors, _) =>
      val nodes    = state.phases.fullGraphV.now().nodeIds
      val selected = state.selection.now().nodeIds
      check(nodes.size == 3, s"Apply and reformat did not duplicate the node: $nodes")
      check(selected.nonEmpty && !selected.contains(api), s"the copy is not selected: $selected")
      check(selected.subsetOf(nodes), s"the selection names a node that the graph does not have: $selected")
      check(errors.isEmpty, s"Apply and reformat sent a message to the error alert: $errors")

  test("Apply and reformat of a new node selects the new node"):
    val act: ViewerState => Unit = state =>
      selectApiAndAddNode(state)
      acceptOffer(state)
    onFile(commentedPair)(act): (state, errors, _) =>
      val nodes    = state.phases.fullGraphV.now().nodeIds
      val selected = state.selection.now().nodeIds
      check(nodes.size == 3, s"Apply and reformat did not add the node: $nodes")
      check(selected.size == 1 && !selected.contains(api), s"the new node is not selected: $selected")
      check(selected.subsetOf(nodes), s"the selection names a node that the graph does not have: $selected")
      check(errors.isEmpty, s"Apply and reformat sent a message to the error alert: $errors")

  test("Apply and reformat of a new node at a point of a free layout stores its place, as one undo step"):
    var added = Set.empty[NodeId]
    val act: ViewerState => Unit = state =>
      state.history.adoptLayout(pinnedPair)
      state.selection.clear()
      val before = state.phases.fullGraphV.now().nodeIds
      state.addNodeWithSmartConnection(at = Some(LayoutPoint(270, 0)))
      acceptOffer(state)
      added = state.phases.fullGraphV.now().nodeIds -- before
    onFile(commentedPair)(act): (state, errors, _) =>
      check(added.size == 1, s"Apply and reformat did not add the node: $added")
      val id = added.head
      // The place is the point of the click, or the nearest free place on the grid. A place that the render
      // computed is not near that point.
      val place = state.layout.now().nodes.get(id.value)
      check(
        place.exists(p => math.abs(p.x - 270) <= 54 && math.abs(p.y) <= 54),
        s"the new node is not at the point of the click (270, 0): $place"
      )
      check(state.selection.now().nodeIds == added, s"the new node is not selected: ${state.selection.now()}")
      check(errors.isEmpty, s"Apply and reformat sent a message to the error alert: $errors")
      state.history.undo()
      check(state.sourceText.now() == commentedPair, s"one undo did not give back the source: ${state.sourceText.now()}")
      check(state.layout.now() == pinnedPair, s"one undo did not give back the layout: ${state.layout.now()}")

  test("Apply and reformat of a delete in a free layout removes the place of the node"):
    val act: ViewerState => Unit = state =>
      state.history.adoptLayout(pinnedPair)
      state.selection.set2(db)
      state.selection.deleteSelection()
      acceptOffer(state)
    onFile(commentedPair)(act): (state, errors, _) =>
      check(!state.phases.fullGraphV.now().nodeIds.contains(db), "Apply and reformat did not delete the node")
      check(!state.layout.now().nodes.contains("db"), s"the layout keeps the place of the deleted node: ${state.layout.now().nodes}")
      check(errors.isEmpty, s"Apply and reformat sent a message to the error alert: $errors")
