package org.jpablo.graphexplorer.viewer.state

import com.raquo.airstream.state.Var
import org.jpablo.graphexplorer.gxcore.command.{SourceCommand, SourceCommands, SourceResult}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.AttributeUpdates

/** The UI's door into the command vocabulary (D7.1).
  *
  * D7.1 is blunt about why this exists: *"The UI must not keep calling `Ops`
  * functions directly while RPC goes through a parallel path."* Two paths to the
  * same operation are two implementations, and they drift — the menu item and
  * the socket request stop agreeing about what "ungroup" means. Undo/redo, the
  * audit log and replay all fall out of a named, serializable command set, and
  * none of them are cheap to retrofit onto closures.
  *
  * What stays in the UI is what is genuinely about the VIEW: which elements to
  * select after a record is split, what to tell the user when a command is
  * refused. The command produces the new graph; the UI decides what to look at.
  * That line is the same one D7.2 draws between the source and live view tiers,
  * and keeping it here is what lets the identical command run headless in `gx`.
  */
trait SourceCommandRunner:
  this: ViewerState =>

  /** Run a source command against the current graph.
    *
    * `onApplied` receives the graph before and after, which is how the UI does
    * its view-level follow-up — selecting the record node that `combine` just
    * created, for instance — without that follow-up leaking into the command.
    * It runs only when the edit applies. The viewer refuses an edit that would
    * remove content from the source (see `InternalPhases.fullGraphV`). Then
    * "Apply and reformat" applies the edit and runs `onApplied` after it (see
    * `InternalPhases.withFollowUp`).
    *
    * A refusal reaches the user rather than vanishing. The UI mostly cannot
    * produce one (a menu item is greyed out when it does not apply), but
    * "mostly" is the interesting part: a selection can go stale between the
    * click and the update, and silently doing nothing is how that becomes a bug
    * report about the app "ignoring" a keystroke.
    */
  def runSourceCommand(
      command:   SourceCommand,
      onApplied: (before: ViewerGraph, after: ViewerGraph) => Unit = (_, _) => ()
  ): Unit =
    // The setter of `fullGraphV` can refuse the edit. Then the follow-up must
    // not run now, for example to select a record that does not exist. The
    // offer to reformat keeps it for "Apply and reformat".
    val applies = phases.graphEditApplies
    phases.fullGraphV.update: graph =>
      SourceCommands.run(graph, command) match
        case Right(SourceResult.Updated(next)) =>
          phases.withFollowUp(next, applies)(onApplied(graph, next))

        case Right(SourceResult.Answered(_)) =>
          // A query changes nothing. The UI has no caller for one yet — it reads
          // the graph directly — but the vocabulary is one set, so running a
          // query here has to be harmless rather than an error.
          graph

        case Left(error) =>
          errorBus.emit(error.message)
          graph

  /** A form of attribute rows whose writes are source commands (D1): the rows of the selection toolbar, of the
    * Diagram panel, and of a table cell.
    *
    * The rows read the map `read` of the graph, as they did through a lens. A row write gives a new map, and `edit`
    * gives the commands of the change (see `AttributeForms`). The form runs the commands in one update of the graph.
    * Thus the edit is one undo step. A refused command changes nothing, and its message goes to the person.
    *
    * The commands of a form change only the values of attributes. Thus the edit is an attribute edit
    * (`InternalPhases.asAttributeEdit`): the source gets a text patch (design D2), and only the text of the statements
    * that the edit touches changes. When the patcher gives no patch, the rule for a lossy edit applies, as to each
    * canvas edit: the viewer refuses an edit that removes content from the source, with the offer "Apply and
    * reformat".
    */
  def commandForm(read: ViewerGraph => AttributeUpdates)(
      edit: (ViewerGraph, AttributeUpdates) => Seq[SourceCommand]
  ): Var[AttributeUpdates] =
    phases.fullGraphV.zoomLazy(read): (graph, next) =>
      val updated = runInUpdate(graph, edit(graph, next))
      // The same graph is no edit, and the setter of `fullGraphV` does not run for it.
      if updated eq graph then updated else phases.asAttributeEdit(updated)

  /** Run `command`, a command that changes only the values of attributes (for example `ResetAttributes`), as an
    * attribute edit: the source gets a text patch (design D2), as for a row write of [[commandForm]]. A refused command
    * changes nothing, and its message goes to the person.
    */
  def runAttributeCommand(command: SourceCommand): Unit =
    phases.fullGraphV.update: graph =>
      val updated = runInUpdate(graph, Seq(command))
      if updated eq graph then updated else phases.asAttributeEdit(updated)

  /** The graph after `commands`, in order, for a caller that is inside an update of the graph. A query changes
    * nothing. The first refusal stops the edit: its message goes to the person, and the graph stays as it was.
    */
  private def runInUpdate(graph: ViewerGraph, commands: Seq[SourceCommand]): ViewerGraph =
    val result = commands.foldLeft[Either[String, ViewerGraph]](Right(graph)): (current, command) =>
      current.flatMap: g =>
        SourceCommands.run(g, command) match
          case Right(SourceResult.Updated(next)) => Right(next)
          case Right(SourceResult.Answered(_))   => Right(g)
          case Left(error)                       => Left(error.message)
    result match
      case Right(next) => next
      case Left(message) =>
        errorBus.emit(message)
        graph

