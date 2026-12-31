package org.jpablo.graphexplorer.viewer.widgets

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.Mods

/** A small primary button with a menu at its right side (a split button).
  *
  * The button does the usual action. The narrow button at its right side opens a menu of related actions. Both parts
  * are one DaisyUI `join`.
  *
  * @param menuTitle the accessible name and the tooltip of the menu button
  * @param entries   the entries of the menu
  * @param onSelect  the action of an entry
  * @param menuId    the id of the menu button
  * @param mods      the content and the click action of the main button
  */
def SplitButton[A](
    menuTitle: String,
    entries:   Seq[MenuEntry[A]],
    onSelect:  A => Unit,
    menuId:    String
)(mods: Mods*): Div =
  div(
    cls := "join",
    Button(cls := "h-8 join-item", mods).primary.small,
    MenuButton[A](
      Val(entries),
      onPick = _ --> onSelect,
      menuCls = "",
      optionKey = None,
      place = MenuPlace.belowEnd,
      columns = 1,
      closeOnPick = true,
      onOpen = () => ()
    )(
      idAttr     := menuId,
      cls        := "btn btn-primary btn-sm h-8 join-item px-2 border-l-base-100/40",
      aria.label := menuTitle,
      title      := menuTitle,
      i(cls := "bi bi-chevron-down")
    ).amend(cls := "join-item")
  )

/** A small primary button that opens a menu.
  *
  * @param options  the entries of the menu
  * @param onSelect the action of an entry
  * @param onOpen   runs at each open, before the menu shows
  */
def PrimaryDropdown[A](
    label:    String,
    options:  Signal[Seq[MenuEntry[A]]],
    onSelect: A => Unit,
    onOpen:   () => Unit
): Div =
  MenuButton[A](
    options,
    onPick = _ --> onSelect,
    menuCls = "",
    optionKey = None,
    place = MenuPlace.below,
    columns = 1,
    closeOnPick = true,
    onOpen = onOpen
  )(cls := "btn btn-primary btn-sm", label, i(cls := "bi bi-chevron-down"))
