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

  // ---- The pickers and the option tracks of the rows ----

  /** The options of the row `row` that stand side by side in it. */
  private def track(row: dom.Element): Seq[dom.html.Element] =
    row.querySelectorAll("[role=radio]").toSeq.collect { case o: dom.html.Element if o.closest(".hidden") == null => o }

  /** Read the options of the row `row`: the ones in the row, and then the ones of its picker, which is open during the
    * read. Each option has its value in `data-gx-option` and its name in `title`.
    */
  def withOptions[A](row: dom.Element)(read: Seq[dom.html.Element] => A): A =
    buttonsIn(row).headOption
      .flatMap(withOpen(_)(menu => read(track(row) ++ rowsOf(menu))))
      .getOrElse(read(track(row)))

  /** Click the first option of the row `row` with `isWanted`. The result is its value, or None when no option has it. */
  def choose(row: dom.Element)(isWanted: dom.html.Element => Boolean): Option[String] =
    def click(option: dom.html.Element): String =
      option.click()
      option.getAttribute("data-gx-option")
    track(row).find(isWanted).map(click).orElse:
      buttonsIn(row).headOption.flatMap: button =>
        button.click()
        val found = opened.flatMap(rowsOf(_).find(isWanted)).map(click)
        if found.isEmpty then opened.foreach(_ => button.click())
        found

  // ---- The cards of the selection bar ----

  /** The open card, if there is one. */
  def openedCard: Option[dom.html.Element] =
    Option(dom.document.querySelector(".gx-popup-card")).collect { case card: dom.html.Element => card }

  /** The buttons with a card in `box`. */
  def cardButtonsIn(box: dom.Element): Seq[dom.html.Button] =
    buttonsIn(box).filter(_.getAttribute("aria-haspopup") == "dialog")

  /** Open the card with the name `name`, and keep it open. It does nothing when a card is open, or when `box` has no such
    * card.
    */
  def openCard(box: dom.Element, name: String): Unit =
    if openedCard.isEmpty then cardButtonsIn(box).find(_.title == name).foreach(_.click())

  /** Read the first element with `selector` in `box`. A card has its rows only while it is open. Thus, when `box` has no
    * such element, this opens the cards one after the other, and it closes each one again.
    */
  def inCards[A](box: dom.Element, selector: String)(read: dom.Element => A): Option[A] =
    def found = Option(box.querySelector(selector))
    if found.isDefined || openedCard.isDefined then found.map(read)
    else
      cardButtonsIn(box).iterator
        .map: button =>
          button.click()
          try found.map(read)
          finally if openedCard.isDefined then button.click()
        .collectFirst { case Some(result) => result }

  /** Read `box` with each card closed, and then with each card open, one after the other. A card has its rows only while
    * it is open, so a check that a row is not there must read the open cards.
    */
  def withEachCard[A](box: dom.Element)(read: => A): Seq[A] =
    read +: cardButtonsIn(box).map: button =>
      button.click()
      if openedCard.isEmpty then throw AssertionError(s"a click on '${button.title}' opened no card")
      try read
      finally if openedCard.isDefined then button.click()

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
