package org.jpablo.graphexplorer.library

import com.raquo.laminar.api.L.*
import com.raquo.laminar.nodes.ReactiveSvgElement
import org.jpablo.graphexplorer.board.BoardState
import org.jpablo.graphexplorer.gxcore.model.{Board, BoardItem}
import org.scalajs.dom

/** A small picture of a board: each item at its place, with the drawing of its diagram. */
private[library] object BoardPreview:

  /** A drawing of a diagram. */
  type Drawing = ReactiveSvgElement[dom.svg.SVG]

  /** A box in the units of the board. */
  final case class Box(x: Double, y: Double, width: Double, height: Double) derives CanEqual

  /** The height of the title bar of an item on the board page. */
  private val TitleHeight = 28.0

  /** The box of an item. The width is the width of the item, or else the width of the drawing. The board page uses the
    * same rule. An item with no drawing gets the default size of the board page.
    */
  def boxOf(item: BoardItem, drawing: Option[(Double, Double)]): Box =
    val (naturalWidth, naturalHeight) = drawing.getOrElse(BoardState.DefaultSize)
    val width                         = item.width.getOrElse(naturalWidth)
    Box(item.x, item.y, width, naturalHeight * width / naturalWidth + TitleHeight)

  /** The box that holds all of `boxes`, with a margin. None for no boxes. */
  def frameOf(boxes: Seq[Box]): Option[Box] =
    Option.when(boxes.nonEmpty):
      val left   = boxes.map(_.x).min
      val top    = boxes.map(_.y).min
      val width  = boxes.map(b => b.x + b.width).max - left
      val height = boxes.map(b => b.y + b.height).max - top
      val margin = 0.04 * width.max(height)
      Box(left - margin, top - margin, width + 2 * margin, height + 2 * margin)

  /** The size of a drawing, from its `viewBox`. A drawing with no `viewBox` (a placeholder) has no size. */
  private def sizeOf(drawing: Drawing): Option[(Double, Double)] =
    Option(drawing.ref.viewBox.baseVal).filter(v => v.width > 0 && v.height > 0).map(v => (v.width, v.height))

  /** The picture of `board`. None for a board with no items.
    *
    * @param drawingOf the drawing of an item, or None for an item whose diagram is not in the library
    */
  def apply(board: Board, drawingOf: BoardItem => Signal[Option[Drawing]]): Signal[Option[SvgElement]] =
    Signal
      .combineSeq(board.items.map(item => drawingOf(item).map(item -> _)))
      .map: placed =>
        val tiles = placed.map((item, drawing) => (boxOf(item, drawing.flatMap(sizeOf)), drawing))
        frameOf(tiles.map(_._1)).map(picture(_, tiles))

  private def picture(frame: Box, tiles: Seq[(Box, Option[Drawing])]): SvgElement =
    import com.raquo.laminar.api.L.svg.*
    svg(
      cls                 := "board-preview",
      viewBox             := s"${frame.x} ${frame.y} ${frame.width} ${frame.height}",
      preserveAspectRatio := "xMidYMid meet",
      width               := "100%",
      height              := "100%",
      tiles.map: (box, drawing) =>
        g(
          tileRect("board-preview-tile", box),
          tileRect("board-preview-title", box.copy(height = TitleHeight)),
          drawing.map(
            _.amend(
              x                   := box.x.toString,
              y                   := (box.y + TitleHeight).toString,
              width               := box.width.toString,
              height              := (box.height - TitleHeight).toString,
              preserveAspectRatio := "xMidYMid meet"
            )
          ),
          tileRect("board-preview-edge", box)
        )
    )

  private def tileRect(name: String, box: Box): SvgElement =
    svg.rect(
      svg.cls    := name,
      svg.x      := box.x.toString,
      svg.y      := box.y.toString,
      svg.width  := box.width.toString,
      svg.height := box.height.toString
    )
