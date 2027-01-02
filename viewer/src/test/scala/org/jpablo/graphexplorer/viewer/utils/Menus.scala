package org.jpablo.graphexplorer.viewer.utils

import org.jpablo.graphexplorer.viewer.utils.KeyEvents.keyDown
import org.scalajs.dom

/** Use the menus of the app as a person does. A menu is in the page only while it is open. */
object Menus:

  /** The open menu, if there is one. */
  def opened: Option[dom.html.Element] =
    Option(dom.document.querySelector(".gx-menu")).collect { case menu: dom.html.Element => menu }

  def rowsOf(menu: dom.Element): Seq[dom.html.Element] =
    menu.querySelectorAll(".gx-menu-row").toSeq.collect { case row: dom.html.Element => row }

  def labelOf(row: dom.Element): String =
    Option(row.querySelector(".gx-menu-text")).getOrElse(row).textContent.trim

  /** The buttons with a menu in `box`. */
  def buttonsIn(box: dom.Element): Seq[dom.html.Button] =
    box.querySelectorAll(".gx-dropdown > button").toSeq.collect { case b: dom.html.Button => b }

  /** Open the menu of `button`, read it with `read`, and close it. The button of an empty menu is disabled, so an empty
    * menu gives None.
    */
  def withOpen[A](button: dom.html.Button)(read: dom.html.Element => A): Option[A] =
    if button.disabled then None
    else
      button.click()
      val menu = opened.getOrElse(throw AssertionError(s"a click on '${button.textContent.trim}' opened no menu"))
      try Some(read(menu))
      finally opened.foreach(_ => button.click())

  /** Put the focus on the trigger of each picker in `box`, as a click or the Tab key does. The card of a picker opens
    * while the focus is in it (`:focus-within`), and it makes its options then.
    */
  def openCards(box: dom.Element): Unit =
    box.querySelectorAll(".dropdown > [role='button']").toSeq.collect { case t: dom.html.Element => t }.foreach(_.focus())

  /** The labels of the rows of the menu of `button`. */
  def labels(button: dom.html.Button): Seq[String] =
    withOpen(button)(rowsOf(_).map(labelOf)).getOrElse(Seq.empty)

  /** Open the menu of `button`, and click the row with the label `label`. False when the menu has no such row. */
  def pick(button: dom.html.Button, label: String): Boolean =
    if button.disabled then false
    else
      button.click()
      opened.flatMap(rowsOf(_).find(labelOf(_) == label)) match
        case Some(row) => row.click(); true
        case None      => opened.foreach(_ => button.click()); false

/** Use the command window (⌘K) as a person does. */
object CommandWindows:

  def field: Option[dom.html.Input] =
    Option(dom.document.querySelector("#command-search-field")).collect { case i: dom.html.Input => i }

  def rows: Seq[dom.html.Element] =
    dom.document.querySelectorAll("#gx-search-results [role=option]").toSeq.collect { case row: dom.html.Element => row }

  /** Open the window with the button in `box`, read the labels of the rows, and close it with Escape. */
  def labels(box: dom.Element): Seq[String] =
    box.querySelector("#command-search").asInstanceOf[dom.html.Button].click()
    val found = rows.map(Menus.labelOf)
    field.foreach(_.dispatchEvent(keyDown("Escape")))
    found

/** Use the list of the diagrams as a person does. The title of the title bar opens it. */
object DiagramLists:

  /** The title in `box`. */
  def button(box: dom.Element): dom.html.Button =
    box.querySelector("#diagram-switcher").asInstanceOf[dom.html.Button]

  def opened: Option[dom.html.Element] =
    Option(dom.document.querySelector(".gx-switcher")).collect { case list: dom.html.Element => list }

  def field: dom.html.Input =
    dom.document.querySelector(".gx-switcher-field input").asInstanceOf[dom.html.Input]

  /** The cards of the section "My diagrams". */
  def rows: Seq[dom.html.Element] = cards("My diagrams")

  /** The cards of the section "Examples". */
  def examples: Seq[dom.html.Element] = cards("Examples")

  private def cards(section: String): Seq[dom.html.Element] =
    dom.document
      .querySelectorAll(s".gx-switcher-section[aria-label='$section']:not([hidden]) [role=option]")
      .toSeq
      .collect { case card: dom.html.Element => card }

  def names: Seq[String] = rows.map(Menus.labelOf)

  def row(name: String): Option[dom.html.Element] = rows.find(Menus.labelOf(_) == name)

  /** The name of the card that shows the mark of the open diagram. */
  def marked: Seq[String] = (rows ++ examples).filter(_.querySelector(".bi-check2") != null).map(Menus.labelOf)

  /** Open the list, read it with `read`, and close it. */
  def withOpen[A](box: dom.Element)(read: => A): A =
    button(box).click()
    try read
    finally if opened.isDefined then button(box).click()

  /** Open the list, and click the row with the name `name`. False when no row has it. */
  def pick(box: dom.Element, name: String): Boolean =
    button(box).click()
    row(name) match
      case Some(row) => row.click(); true
      case None      => button(box).click(); false
