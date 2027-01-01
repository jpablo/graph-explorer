package org.jpablo.graphexplorer.viewer.desktop

import com.raquo.airstream.ownership.Subscription
import com.raquo.airstream.state.Var
import com.raquo.laminar.api.L.unsafeWindowOwner
import org.jpablo.graphexplorer.library.Library
import org.jpablo.graphexplorer.viewer.state.{DocumentSessionId, SaveResult, ViewerState}
import org.scalajs.dom

import scala.concurrent.{ExecutionContext, Future}
import scala.scalajs.js
import scala.util.control.NonFatal

/** The window closing while an edit is not on disk (§7.4).
  *
  * The close of the window is the only time when the app asks about unsaved work. A navigation does not ask: the work of
  * a file stays with its session ([[Draft]]).
  *
  * The shell refuses that close and asks the page, because it cannot ask during
  * teardown: §7.4 rules out doing the work in `pagehide`, since IPC completion
  * is not guaranteed once the window is going. `beforeunload` cannot serve here
  * either — it offers one generic prompt, and this question has three answers.
  *
  * The page therefore keeps the shell's flag CURRENT as it types, rather than
  * being asked at the last moment. A close with nothing unsaved then costs no
  * round trip at all, and a close with something unsaved is refused by the
  * shell before anything is lost.
  */
object DesktopClose:

  private val CloseRequestedEvent = "ge:close.requested"
  private val SetUnsaved          = "set_unsaved"
  private val ConfirmClose        = "confirm_close"

  /** A file with unsaved work: the file of the view on the screen, or a file with a [[Draft]]. */
  final class UnsavedFile(
      val id:      DocumentSessionId,
      val path:    String,
      val name:    String,
      val save:    () => Future[SaveResult],
      val discard: () => Unit
  )

  /** The question for the person. `failures` has the reason for each file that a save did not write. */
  final case class Question(files: List[UnsavedFile], failures: Map[DocumentSessionId, String] = Map.empty)

  /** The question that waits for an answer. `UnsavedChangesDialog` shows it. */
  val question: Var[Option[Question]] = Var(None)

  /** The view on the screen. */
  private var target: Option[ViewerState] = None

  /** The value that the shell has. */
  private var reported: Option[Boolean] = None

  /** Kept so [[reset]] can REMOVE it. A flag alone would leave the listener
    * registered, and a second install would add another beside it — every one
    * of them answering the same close request.
    */
  private var listener: Option[js.Function1[dom.Event, Unit]] = None

  /** Follows the drafts of all the files. */
  private var drafts: Option[Subscription] = None

  private[graphexplorer] def reset(): Unit =
    listener.foreach(dom.window.removeEventListener(CloseRequestedEvent, _))
    listener = None
    drafts.foreach(_.kill())
    drafts = None
    target = None
    reported = None
    question.set(None)

  /** Follow this view's unsaved state, and answer the shell's question.
    *
    * The listener is process-global, like the other desktop listeners, while
    * the target moves with navigation. Before the first view, no file can have
    * unsaved work, so the first view starts the listener.
    *
    * The subscription lives on the owner of the VIEW (`state.owner`). Thus it
    * stops when the view unmounts, and it does not keep the view in memory.
    * Before, it lived on the window owner. A view that went away then still
    * reported for its file, and an outside change of that file put the flag
    * to false while the view on the screen held an edit.
    */
  def install(state: ViewerState)(using ExecutionContext): Unit =
    target = Some(state)

    // Report as it changes. A flag the shell already holds is what lets a
    // close decide synchronously. The first value is the value of this view
    // now. Only the view on the screen counts: Laminar mounts the new view
    // before it unmounts the old view, and the old view must not change the
    // flag in that time.
    state.documentDirty.foreach(_ => refresh())(using state.owner)
    if drafts.isEmpty then
      drafts = Some(DesktopDocumentRegistry.allSignal.foreach(_ => refresh())(using unsafeWindowOwner))

    if listener.isEmpty then
      val handler: js.Function1[dom.Event, Unit] = _ =>
        unsavedFiles match
          // Nothing to lose. This is the belt for a flag that went stale —
          // the shell should not have asked at all.
          case Nil   => confirm()
          case files => question.set(Some(Question(files)))
      dom.window.addEventListener(CloseRequestedEvent, handler)
      listener = Some(handler)

  /** Release a view that is going away. Its unsaved work is then a draft of
    * its session, and the flag stays true.
    *
    * A view that is not the target changes nothing: the new view has reported
    * already.
    */
  def detach(state: ViewerState)(using ExecutionContext): Unit =
    if target.exists(_ eq state) then
      target = None
      refresh()

  /** True while a close of this window loses work. */
  def hasUnsavedWork: Boolean = unsaved.nonEmpty

  /** The files with unsaved work: the file of the view on the screen, and the files with a [[Draft]]. */
  def unsaved: List[DesktopDocumentRegistry.Session] =
    dirtyTarget.flatMap(_.documentSessionNow).toList ++ DesktopDocumentRegistry.all.filter(_.draft.isDefined)

  private def dirtyTarget: Option[ViewerState] = target.filter(_.documentIsDirty)

  private def unsavedFiles(using ExecutionContext): List[UnsavedFile] =
    unsaved
      .map: open =>
        val (save, discard) = dirtyTarget.filter(_.documentSessionNow.exists(_.id == open.id)) match
          case Some(state) => (() => state.save(), () => state.discardEdit())
          case None =>
            (() => FilePersistence.saveDraft(open.id, Library.desktop), () => DesktopDocumentRegistry.dropDraft(open.id))
        UnsavedFile(open.id, open.path, open.baseName, save, discard)
      .sortBy(_.name)

  /** Tell the shell when the answer of [[hasUnsavedWork]] changes.
    *
    * The value true goes at once. The value false waits for the end of the
    * current task: in a switch, the work of a file goes between its view and
    * its draft in more than one step, and a false value between the steps
    * would let a close through.
    */
  private def refresh()(using ExecutionContext): Unit =
    if hasUnsavedWork then report(true)
    else js.Promise.resolve[Unit](()).`then`[Unit](_ => if !hasUnsavedWork then report(false)): Unit

  private def report(unsaved: Boolean)(using ExecutionContext): Unit =
    if !reported.contains(unsaved) then
      reported = Some(unsaved)
      DesktopIpc
        .invoke(SetUnsaved, js.Dynamic.literal(unsaved = unsaved))
        .failed
        .foreach(_ => ()) // outside the shell there is nothing to tell

  /** "Cancel": the window stays, and the work stays. */
  def cancel(): Unit = question.set(None)

  /** "Discard": drop the work of `files`, and close the window. */
  def discardAndClose(files: List[UnsavedFile])(using ExecutionContext): Unit =
    files.foreach(_.discard())
    question.set(None)
    confirm()

  /** "Save": write `files`, and close the window when no unsaved work stays.
    *
    * A file that the save did not write keeps the question open, with the
    * reason: its work is the only copy, and a close now would lose it. A
    * person who answers "Cancel" during the save keeps the window.
    */
  def saveAndClose(files: List[UnsavedFile])(using ExecutionContext): Future[Unit] =
    Future
      .traverse(files): file =>
        file.save().recover { case NonFatal(error) => SaveResult.Failed(error.getMessage) }.map(file.id -> _)
      .map: results =>
        val failures = results.collect:
          case (id, SaveResult.Conflict(reason))    => id -> reason
          case (id, SaveResult.Failed(reason))      => id -> s"The save failed: $reason"
          case (id, SaveResult.Unsupported(reason)) => id -> reason
        if question.now().isDefined then
          unsavedFiles match
            case Nil =>
              question.set(None)
              confirm()
            case left => question.set(Some(Question(left, failures.toMap)))

  /** The person answered. Let the window go. */
  private def confirm()(using ExecutionContext): Unit =
    DesktopIpc
      .invoke(ConfirmClose, js.Dynamic.literal())
      .failed
      .foreach(error => dom.console.warn(s"could not close the window: ${error.getMessage}"))
