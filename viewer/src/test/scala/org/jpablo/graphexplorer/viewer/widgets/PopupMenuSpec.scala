package org.jpablo.graphexplorer.viewer.widgets

import com.raquo.laminar.api.L.*
import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.components.daisyThemes
import org.jpablo.graphexplorer.viewer.utils.{AppStyles, Menus}
import org.jpablo.graphexplorer.viewer.utils.KeyEvents.keyDown
import org.jpablo.graphexplorer.viewer.widgets.MenuEntry.{Heading, MenuOption, Sep}
import org.scalajs.dom

import scala.collection.mutable
import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** A button with a menu ([[Dropdown]]), as a person uses it with the mouse and with the keys.
  *
  * The daisyUI menu before it opened on the focus alone, Escape did not close it, and the arrow keys did nothing. A box
  * with `overflow` or a bar with `backdrop-filter` could cut it.
  */
class PopupMenuSpec extends FunSuite with LoggedChecks:

  def checkPrefix = "PopupMenuSpec"

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  private final class Page(val box: dom.html.Element, val field: dom.html.Input):
    val picked = mutable.Buffer.empty[String]

    /** The keys that came to the document. The canvas reads its keys there. */
    val leaked = mutable.Buffer.empty[String]

    def button: dom.html.Button = Menus.buttonsIn(box).head

    def highlighted: Option[String] =
      Menus.opened.flatMap(m => Option(m.querySelector(".gx-menu-row-active"))).map(Menus.labelOf)

    /** Press a key at the element with the focus. */
    def press(key: String, meta: Boolean = false): dom.KeyboardEvent =
      val event = keyDown(key, meta = meta)
      dom.document.activeElement.dispatchEvent(event)
      event

  private val entries: Seq[MenuEntry[String]] =
    Seq(
      Heading("First"),
      MenuOption("Group", "group", shortcut = Some("G")),
      MenuOption("Hide selection", "hide"),
      Sep,
      MenuOption("Show all", "show", icon = Some("bi-eye"))
    )

  private def withMenu(
      entries:     Signal[Seq[MenuEntry[String]]] = Val(entries),
      place:       MenuPlace = MenuPlace.below,
      closeOnPick: Boolean = true,
      onPicked:    Page => String => Unit = _ => _ => ()
  )(body: Page => Unit): Unit =
    val box   = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    val field = dom.document.createElement("input").asInstanceOf[dom.html.Input]
    dom.document.body.appendChild(box)
    dom.document.body.appendChild(field)
    val page = Page(box, field)
    val listener: scala.scalajs.js.Function1[dom.KeyboardEvent, Unit] = e => { page.leaked += e.key; () }
    dom.document.addEventListener("keydown", listener)
    val root = render(
      box,
      Dropdown[String](
        title = "Actions",
        options = entries,
        onPick = _ --> { value =>
          page.picked += value
          onPicked(page)(value)
        },
        place = place,
        closeOnPick = closeOnPick
      )
    )
    try body(page)
    finally
      root.unmount()
      box.remove()
      field.remove()
      dom.document.removeEventListener("keydown", listener)

  private def pressMouseAt(target: dom.Element): Unit =
    target.dispatchEvent(
      dom.PointerEvent("pointerdown", new dom.PointerEventInit { bubbles = true; cancelable = true })
    )

  /** A click of the mouse. `click()` makes a click with `detail` 0, as the keys and a screen reader do. */
  private def clickMouseAt(target: dom.Element): Unit =
    target.dispatchEvent(
      dom.MouseEvent("click", new dom.MouseEventInit { bubbles = true; cancelable = true; detail = 1 })
    )

  test("a click opens the menu, and a second click closes it"):
    withMenu(): page =>
      check(Menus.opened.isEmpty, "a closed menu is in the page")
      same(page.button.getAttribute("aria-expanded"), "false")
      page.button.click()
      check(Menus.opened.exists(_.getAttribute("role") == "menu"), "the click opened no menu")
      same(page.button.getAttribute("aria-expanded"), "true")
      same(Menus.opened.toSeq.flatMap(Menus.rowsOf(_).map(Menus.labelOf)), Seq("Group", "Hide selection", "Show all"))
      page.button.click()
      check(Menus.opened.isEmpty, "the second click did not close the menu")

  test("the focus alone does not open the menu"):
    withMenu(): page =>
      page.button.focus()
      check(dom.document.activeElement eq page.button, "precondition: the button has no focus")
      check(Menus.opened.isEmpty, "the focus opened the menu")

  test("a mouse press on the button does not take the focus from the part that has it"):
    withMenu(): page =>
      val press = dom.MouseEvent("mousedown", new dom.MouseEventInit { bubbles = true; cancelable = true })
      page.button.dispatchEvent(press)
      check(press.defaultPrevented, "the button takes the focus at a mouse press")

  test("Escape closes the menu, and the focus goes back to the part that had it"):
    withMenu(): page =>
      page.field.focus()
      page.button.click()
      check(Menus.opened.exists(_ eq dom.document.activeElement), "the open menu has no focus")
      page.press("Escape")
      check(Menus.opened.isEmpty, "Escape did not close the menu")
      check(dom.document.activeElement eq page.field, s"the focus is on ${dom.document.activeElement.tagName}")

  // The desktop app showed the focus frame at the last menu button, also after Escape in the menu of a different button.
  test("with no focus before a mouse click, the button does not get the focus at the close"):
    withMenu(): page =>
      check(dom.document.activeElement eq dom.document.body, "precondition: a part of the page has the focus")
      clickMouseAt(page.button)
      check(Menus.opened.exists(_ eq dom.document.activeElement), "the open menu has no focus")
      page.press("Escape")
      check(Menus.opened.isEmpty, "Escape did not close the menu")
      check(dom.document.activeElement eq dom.document.body, s"the focus is on ${dom.document.activeElement.tagName}")

  // A screen reader clicks with no mouse. Its place in the page is the focus.
  test("with no focus before a click with no mouse, the button gets the focus at the close"):
    withMenu(): page =>
      page.button.click()
      page.press("Escape")
      check(dom.document.activeElement eq page.button, s"the focus is on ${dom.document.activeElement.tagName}")

  test("the arrow keys move the highlight, and Enter selects the row"):
    withMenu(): page =>
      page.button.focus()
      page.press("ArrowDown")
      same(page.highlighted, Some("Group"), "ArrowDown on the button")
      page.press("ArrowDown")
      page.press("ArrowDown")
      same(page.highlighted, Some("Show all"), "two more steps")
      page.press("ArrowUp")
      same(page.highlighted, Some("Hide selection"), "one step back")
      page.press("Enter")
      same(page.picked.toList, List("hide"))
      check(Menus.opened.isEmpty, "Enter did not close the menu")

  test("ArrowUp on the button opens the menu with the last row"):
    withMenu(): page =>
      page.button.focus()
      page.press("ArrowUp")
      same(page.highlighted, Some("Show all"))

  test("the first letter goes to its row"):
    withMenu(): page =>
      page.button.click()
      page.press("s")
      same(page.highlighted, Some("Show all"))

  test("the keys of an open menu do not go to the canvas, and the command key does"):
    withMenu(): page =>
      page.button.click()
      page.leaked.clear()
      for key <- Seq("h", "ArrowDown", "Backspace", "Enter") do page.press(key)
      same(page.leaked.toList, Nil, "a key of the menu came to the document")
      page.button.click()
      page.press("k", meta = true)
      same(page.leaked.toList, List("k"), "the command key + K did not come to the document")

  test("the action of a row runs after the menu closed and the focus went back"):
    var atPick = Option.empty[(Boolean, Boolean)]
    withMenu(onPicked = page => _ => atPick = Some((Menus.opened.isEmpty, dom.document.activeElement eq page.field))): page =>
      page.field.focus()
      check(Menus.pick(page.button, "Group"), "the menu has no row Group")
      same(page.picked.toList, List("group"))
      same(atPick, Some((true, true)), "at the action: (the menu is closed, the focus is back)")

  test("a menu that stays open keeps its highlight after a pick"):
    withMenu(closeOnPick = false): page =>
      page.button.click()
      page.press("End")
      page.press("Enter")
      page.press("ArrowUp")
      page.press("Enter")
      same(page.picked.toList, List("show", "hide"))
      check(Menus.opened.isDefined, "the menu closed")

  test("a press outside closes the menu, and a press on its row does not"):
    withMenu(): page =>
      page.button.click()
      Menus.opened.foreach(menu => pressMouseAt(Menus.rowsOf(menu).head))
      check(Menus.opened.isDefined, "a press on a row closed the menu before the click")
      pressMouseAt(page.field)
      check(Menus.opened.isEmpty, "a press outside did not close the menu")

  test("the menu closes when a different part gets the focus, and that part keeps it"):
    withMenu(): page =>
      page.button.click()
      page.field.focus()
      check(Menus.opened.isEmpty, "the menu stays open with no focus")
      check(dom.document.activeElement eq page.field, "the menu took the focus back")

  test("the button of an empty menu is disabled"):
    val rows = Var(Seq.empty[MenuEntry[String]])
    withMenu(entries = rows.signal): page =>
      check(page.button.disabled, "the button of an empty menu is enabled")
      rows.set(Seq(MenuOption("Group", "group")))
      check(!page.button.disabled, "the button of a menu with a row is disabled")

  test("a highlight past the last row goes away when the rows change"):
    val rows = Var(entries)
    withMenu(entries = rows.signal): page =>
      page.button.click()
      page.press("End")
      rows.set(Seq(MenuOption("Group", "group")))
      same(page.highlighted, None)
      page.press("Enter")
      same(page.picked.toList, Nil, "Enter ran a row that is gone")

  test("a group with no rows gives no title and no line"):
    val lines = MenuEntry.grouped(
      Seq(
        MenuEntry.Group(None, Seq.empty[MenuOption[String]]),
        MenuEntry.Group(None, Seq(MenuOption("a", "a"))),
        MenuEntry.Group(Some("Empty"), Seq.empty[MenuOption[String]]),
        MenuEntry.Group(None, Seq(MenuOption("b", "b"))),
        MenuEntry.Group(Some("Last"), Seq(MenuOption("c", "c")))
      )
    )
    val shown = lines.map:
      case option: MenuOption[String] => option.value
      case Heading(text)              => s"[$text]"
      case Sep                        => "-"
    same(shown, Seq("a", "-", "b", "[Last]", "c"))

  // ------------------------------------------------------------------ with the styles of the app

  private val long = "A very long name of a command that does not fit in the largest width of a menu"

  test("a menu is in the window and above all other parts, also in a small bar that cuts and has a blur"):
    AppStyles.withTheme(Some("islands")):
      Future:
        withMenu(entries = Val(entries :+ MenuOption(long, "long", shortcut = Some("⇧⌘Z"))), place = MenuPlace.belowEnd): page =>
          page.box.style.cssText =
            "position: fixed; right: 4px; bottom: 4px; width: 90px; height: 30px; overflow: hidden; " +
              "backdrop-filter: blur(4px); transform: translateX(-2px)"
          page.button.click()
          val menu = Menus.opened.get.getBoundingClientRect()
          val button = page.button.getBoundingClientRect()
          check(menu.left >= 0 && menu.right <= dom.window.innerWidth, s"the menu is from ${menu.left} to ${menu.right}")
          check(menu.top >= 0 && menu.bottom <= button.top, s"the menu ends at ${menu.bottom}, the button starts at ${button.top}")
          for row <- Menus.rowsOf(Menus.opened.get) do
            val r   = row.getBoundingClientRect()
            val hit = dom.document.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2)
            check(hit != null && row.contains(hit), s"a click on '${Menus.labelOf(row)}' goes to a different part")
          // The text of a long row ends with an ellipsis, and its keys stay visible.
          val keys = Menus.opened.get.querySelectorAll(".gx-keys").toSeq.last.getBoundingClientRect()
          check(keys.width > 0 && keys.right <= menu.right, s"the keys end at ${keys.right}, the menu ends at ${menu.right}")

  test("a menu with many rows scrolls, and the highlight stays visible"):
    AppStyles.withTheme(Some("light")):
      Future:
        val many = (1 to 60).map(n => MenuOption(s"Row $n", s"$n"))
        withMenu(entries = Val(many)): page =>
          page.button.click()
          val menu = Menus.opened.get
          check(menu.offsetHeight <= MenuPlacement.tallest, s"the menu has a height of ${menu.offsetHeight}")
          check(menu.scrollHeight > menu.clientHeight, "the menu does not scroll")
          page.press("End")
          val row  = Menus.rowsOf(menu).last.getBoundingClientRect()
          val area = menu.getBoundingClientRect()
          check(row.bottom <= area.bottom + 1, s"the last row ends at ${row.bottom}, the menu ends at ${area.bottom}")

  // The board reads its diagrams when the menu opens, so the rows come after the first place of the menu. The menu went
  // past the right edge of the window. Found on 2026-12-30.
  test("a menu that gets longer rows while it is open stays in the window"):
    AppStyles.withTheme(Some("islands")):
      Future:
        val rows = Var(Seq[MenuEntry[String]](MenuOption("a", "a")))
        withMenu(entries = rows.signal): page =>
          page.box.style.cssText = "position: fixed; right: 4px; top: 4px"
          page.button.click()
          rows.set(Seq(MenuOption("Type hierarchy of the Java collections", "b")))
          val menu = Menus.opened.get.getBoundingClientRect()
          check(menu.width > 200, s"precondition: the menu did not get wider: ${menu.width}")
          check(menu.right <= dom.window.innerWidth, s"the menu ends at ${menu.right}, the window at ${dom.window.innerWidth}")

  /** The contrast of two CSS colors, from 1 to 21 (WCAG). */
  private def contrast(a: String, b: String): Double =
    val canvas = dom.document.createElement("canvas").asInstanceOf[dom.html.Canvas]
    val draw   = canvas.getContext("2d").asInstanceOf[dom.CanvasRenderingContext2D]
    def luminance(color: String): Double =
      draw.fillStyle = color
      draw.fillRect(0, 0, 1, 1)
      val Seq(red, green, blue) = draw.getImageData(0, 0, 1, 1).data.take(3).toSeq.map: part =>
        val c = part / 255.0
        if c <= 0.03928 then c / 12.92 else math.pow((c + 0.055) / 1.055, 2.4)
      : @unchecked
      0.2126 * red + 0.7152 * green + 0.0722 * blue
    val (x, y) = (luminance(a), luminance(b))
    (x.max(y) + 0.05) / (x.min(y) + 0.05)

  // The color of an open button was the light color of a plain button, so the arrow of the Create Diagram button was
  // white on white. Found on 2026-12-30.
  for theme <- daisyThemes do
    test(s"$theme: the arrow of a split button stays visible while its menu is open"):
      AppStyles.withTheme(Some(theme)):
        Future:
          val box = dom.document.createElement("div")
          dom.document.body.appendChild(box)
          val root =
            render(box, SplitButton[String]("More", Seq(MenuOption("a", "a")), _ => (), "split-menu")("Create"))
          try
            val button = Menus.buttonsIn(box).head
            // The colors change with a transition.
            button.style.setProperty("transition", "none")
            def now =
              val style = dom.window.getComputedStyle(button)
              contrast(style.color, style.backgroundColor)
            val closed = now
            button.click()
            val open = now
            check(Menus.opened.isDefined, "precondition: the menu is not open")
            check(open >= closed.min(3), s"the contrast is $open while the menu is open, and $closed while it is closed")
          finally
            root.unmount()
            box.remove()
