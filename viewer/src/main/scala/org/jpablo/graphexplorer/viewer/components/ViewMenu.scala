package org.jpablo.graphexplorer.viewer.components

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.viewer.widgets.MenuEntry
import org.jpablo.graphexplorer.viewer.widgets.MenuEntry.MenuOption

/** The menus of the bars that the diagram workspace mounts one time: the title bar and the bar of the canvas. The
  * options come from the current view, and a click runs the action on the view at the time of the click.
  */
private[components] object ViewMenu:

  /** An action on the view at the time of the event. */
  type ViewAction = DiagramView => Unit

  /** The action of a row runs on the view at the time of the click. */
  def onCurrentView(views: Signal[DiagramView])(picks: EventStream[ViewAction]): Modifier[HtmlElement] =
    picks.withCurrentValueOf(views) --> ((action, view) => action(view))

  /** The rows of a menu for the current view, its selection and the
    * context of its commands (ADR 0005, "Commands"). The view comes through one
    * `flatMapSwitch`, so the rows never mix the commands of one view with
    * the selection of a different view.
    *
    * The rows recompute when the selection or the context changes: after
    * Freeze, the menu offers Arrange with no new selection. `distinct` keeps
    * the DOM when the offered commands stay the same.
    */
  def offered(views: Signal[DiagramView])(groups: Commands => Seq[CommandGroup]): Signal[Seq[MenuEntry[ViewAction]]] =
    views.flatMapSwitch: view =>
      view.commands.offerInputs
        .map: (selection, context) =>
          groups(view.commands).map(g => g.copy(commands = g.commands.filter(_.offered(selection, context))))
        .distinct
        .map(groups => MenuEntry.grouped(groups.map(g => MenuEntry.Group(g.title, g.commands.map(rowOf)))))

  private def rowOf(cmd: Command[Any]): MenuOption[ViewAction] =
    MenuOption(
      elem = cmd.shortLabel,
      value = (_: DiagramView) => cmd.execute(),
      description = Some(cmd.description.getOrElse(cmd.shortLabel)),
      shortcut = cmd.shortcut.map(_.text()),
      icon = cmd.icon
    )
