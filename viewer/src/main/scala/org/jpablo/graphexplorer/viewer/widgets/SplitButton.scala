package org.jpablo.graphexplorer.viewer.widgets

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.Mods
import org.scalajs.dom

/** A small primary button with a menu at its right side (a split button).
  *
  * The button does the usual action. The narrow button at its right side opens a menu of related actions. Both parts
  * are one DaisyUI `join`. DaisyUI opens the menu while the focus is in the dropdown. A click on an entry removes the
  * focus, so the menu closes also when the action ends later (a new file on the desktop).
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
    menuId:    String,
    menuCls:   String = "w-48"
)(mods: Mods*): Div =
  div(
    cls := "join",
    Button(cls := "h-8 join-item", mods).primary.small,
    div(
      cls := "dropdown dropdown-end join-item",
      div(
        tabIndex   := 0,
        role       := "button",
        idAttr     := menuId,
        cls        := "btn btn-primary btn-sm h-8 join-item px-2 border-l-base-100/40",
        aria.label := menuTitle,
        title      := menuTitle,
        i(cls := "bi bi-chevron-down")
      ),
      Menu(
        Val(entries),
        onClickHandler = _ --> { value =>
          dom.document.activeElement match
            case focused: dom.HTMLElement => focused.blur()
            case _                        => ()
          onSelect(value)
        }
      ).amend(cls := s"dropdown-content $menuCls mt-1")
    )
  )
