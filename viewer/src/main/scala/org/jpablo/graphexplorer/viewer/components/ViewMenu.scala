package org.jpablo.graphexplorer.viewer.components

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.viewer.widgets.MenuEntry
import org.jpablo.graphexplorer.viewer.widgets.MenuEntry.{MenuOption, Sep}
import org.scalajs.dom

/** The menus of the bars that the diagram workspace mounts one time: the title bar and the bar of the canvas. The
  * options come from the current view, and a click runs the action on the view at the time of the click.
  */
private[components] object ViewMenu:

  /** An action on the view at the time of the event. */
  type ViewAction = DiagramView => Unit

  /** A menu handler that runs the action of the option on the current view. */
  def onCurrentView(views: Signal[DiagramView])(ep: EventProcessor[dom.MouseEvent, ViewAction]): Modifier[Anchor] =
    ep.compose(_.withCurrentValueOf(views)) --> ((action, view) => action(view))

  /** The options of a menu for the current view, its selection and the
    * context of its commands (ADR 0005, "Commands"). The view comes through one
    * `flatMapSwitch`, so the options never mix the commands of one view with
    * the selection of a different view. A switch renders the options again,
    * inside the dropdown. The dropdown button stays.
    *
    * The options recompute when the selection or the context changes: after
    * Freeze, the menu offers Arrange with no new selection. `distinct` keeps
    * the DOM when the offered commands stay the same.
    */
  def offered(views: Signal[DiagramView])(
      cmds: Commands => Seq[Command[?] | Sep.type]
  ): Signal[Seq[MenuEntry[ViewAction]]] =
    views.flatMapSwitch: view =>
      view.commands.offerInputs
        .map: (selection, context) =>
          cmds(view.commands).filter:
            case cmd: Command[?] => cmd.offered(selection, context)
            case _               => true
        .distinct
        .map:
          _.map:
            case cmd: Command[?] =>
              MenuOption(
                elem = cmd.shortLabel,
                value = (_: DiagramView) => cmd.execute(),
                description = Some(cmd.description.getOrElse(cmd.shortLabel)),
                shortcut = cmd.shortcut.map(_.toList)
              )
            case _ => Sep
