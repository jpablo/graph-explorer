package org.jpablo.graphexplorer.viewer.widgets

import munit.FunSuite
import org.jpablo.graphexplorer.viewer.widgets.MenuKeys.Typed

/** The keys of an open menu ([[MenuKeys]]). */
class MenuKeysSpec extends FunSuite:

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message.
  private def same[A](obtained: A, expected: A, clue: String)(using CanEqual[A, A]): Unit =
    if obtained != expected then throw AssertionError(s"[MenuKeysSpec] $clue: obtained $obtained, expected $expected")

  test("the arrow keys go around in a menu with one column"):
    same(MenuKeys.move("ArrowDown", None, 3), Some(0), "down with no highlight")
    same(MenuKeys.move("ArrowUp", None, 3), Some(2), "up with no highlight")
    same(MenuKeys.move("ArrowDown", Some(1), 3), Some(2), "down")
    same(MenuKeys.move("ArrowDown", Some(2), 3), Some(0), "down on the last row")
    same(MenuKeys.move("ArrowUp", Some(0), 3), Some(2), "up on the first row")
    same(MenuKeys.move("Home", Some(2), 3), Some(0), "Home")
    same(MenuKeys.move("End", None, 3), Some(2), "End")

  test("a key that moves nothing gives None"):
    same(MenuKeys.move("ArrowRight", Some(0), 3), None, "right in one column")
    same(MenuKeys.move("a", Some(0), 3), None, "a letter")
    same(MenuKeys.move("ArrowDown", None, 0), None, "a menu with no rows")

  test("in a grid, up and down stay in their column"):
    same(MenuKeys.move("ArrowDown", Some(1), 8, columns = 5), Some(6), "down")
    same(MenuKeys.move("ArrowDown", Some(4), 8, columns = 5), Some(4), "down with no row below")
    same(MenuKeys.move("ArrowUp", Some(6), 8, columns = 5), Some(1), "up")
    same(MenuKeys.move("ArrowRight", Some(4), 8, columns = 5), Some(5), "right at the end of a line")
    same(MenuKeys.move("ArrowLeft", Some(0), 8, columns = 5), Some(7), "left on the first row")

  // A palette: one line with 3 suggested colors, and lines with 6 hues.
  private val palette = MenuKeys.lines(3, 3) ++ MenuKeys.lines(12, 6)

  test("between two lines with different columns, up and down go to the row at the same place of the line"):
    same((0 to 2).map(i => MenuKeys.move("ArrowDown", Some(i), palette)).flatten, IndexedSeq(4, 6, 8), "down from the short line")
    same((3 to 8).map(i => MenuKeys.move("ArrowUp", Some(i), palette)).flatten, IndexedSeq(0, 0, 1, 1, 2, 2), "up from the long line")
    same(MenuKeys.move("ArrowDown", Some(4), palette), Some(10), "down in the long lines")
    same(MenuKeys.move("ArrowDown", Some(14), palette), Some(14), "down on the last line")
    same(MenuKeys.move("ArrowRight", Some(2), palette), Some(3), "right at the end of the short line")
    same(MenuKeys.move("End", Some(2), palette), Some(14), "End")

  private val texts = Vector(Some("Hide selection"), Some("Hide all"), None, Some("Show all"), Some("Select all"))

  test("the first letters go to the next row that starts with them"):
    same(MenuKeys.typed(texts, None, "s"), Some(3), "one letter")
    same(MenuKeys.typed(texts, Some(3), "s"), Some(4), "the same letter again")
    same(MenuKeys.typed(texts, Some(4), "s"), Some(3), "the same letter after the last row")
    same(MenuKeys.typed(texts, Some(3), "se"), Some(4), "a longer word")
    same(MenuKeys.typed(texts, Some(0), "hide a"), Some(1), "a word with a space")
    same(MenuKeys.typed(texts, Some(0), "x"), None, "no row")

  test("a longer word stays on the row that it matches"):
    same(MenuKeys.typed(texts, Some(0), "hi"), Some(0), "hi")

  test("a letter after a pause starts a new word"):
    val first = Typed.none.add("s", 1000)
    same(first.add("e", 1300).text, "se", "a quick letter")
    same(first.add("e", 2000).text, "e", "a letter after the pause")
