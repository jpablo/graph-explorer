package org.jpablo.graphexplorer.library

import munit.FunSuite
import org.jpablo.graphexplorer.board.BoardState
import org.jpablo.graphexplorer.gxcore.model.BoardItem
import org.jpablo.graphexplorer.library.BoardPreview.Box

/** The picture of a board on its card: each item has the place and the size of the board page. */
class BoardPreviewSpec extends FunSuite:

  test("an item has the size of its drawing, and the title bar is above the drawing"):
    assertEquals(BoardPreview.boxOf(BoardItem("a", "a", 10, 20), Some((400, 200))), Box(10, 20, 400, 228))

  test("a width of the item scales the drawing"):
    assertEquals(BoardPreview.boxOf(BoardItem("a", "a", 0, 0, width = Some(100)), Some((400, 200))), Box(0, 0, 100, 78))

  test("an item with no drawing has the default size of the board page"):
    val (width, height) = BoardState.DefaultSize
    assertEquals(BoardPreview.boxOf(BoardItem("a", "a", 0, 0), None), Box(0, 0, width, height + 28))

  test("the frame holds each box, also at a negative place, and no boxes give no frame"):
    assertEquals(BoardPreview.frameOf(Nil), None)
    val boxes = Seq(Box(-100, -50, 80, 40), Box(300, 200, 100, 60))
    val frame = BoardPreview.frameOf(boxes).getOrElse(fail("no frame"))
    boxes.foreach: b =>
      assert(frame.x < b.x && frame.y < b.y, s"$frame does not hold the start of $b")
      assert(frame.x + frame.width > b.x + b.width && frame.y + frame.height > b.y + b.height, s"$frame does not hold the end of $b")
