package org.jpablo.graphexplorer.graphviz.html

import scala.collection.mutable

/** Layout for HTML `<table>` labels (Graphviz `size_html_tbl` / `pos_html_tbl`,
  * htmltable.c). It computes the cell sizes, the column widths, the row heights and
  * the boxes of the cells. The label size and the drawing both use the result.
  *
  * The layout has two steps, as in gv. The first step gives each table and each cell
  * its size, from the inside to the outside ([[sizeTable]]). The second step gives
  * each of them its box, from the outside to the inside ([[placeTable]]).
  *
  * All the boxes are in the frame of the outer table, also the boxes of a nested
  * table: y goes up, and the origin is the centre of the outer table. Thus the caller
  * adds only the centre of the label. The order of the additions is the order of the
  * C code, because another order can give another last digit.
  */
object HtmlTableLayout:

  /** A box in y-up coordinates. The origin is the centre of the outer table. */
  final case class BoxLocal(llx: Double, lly: Double, urx: Double, ury: Double):
    def cx: Double = (llx + urx) / 2.0
    def cy: Double = (lly + ury) / 2.0

  /** The content of a placed cell. */
  enum PlacedContent:
    /** @param box the box of the text block. The first line starts at its top. It can
      *   be smaller than the text, when a FIXEDSIZE cell is too small.
      * @param align the place in `box` of a line that has no alignment (BALIGN) */
    case Text(block: HtmlText, box: BoxLocal, align: HtmlAlign)
    case Table(laid: Laid)
    /** @param box the space that the cell gives to the image */
    case Image(src: String, scale: Option[String], box: BoxLocal)

  /** A cell with its place.
    * @param box    the box of the border
    * @param border the width of the border
    * @param hruled an `<hr/>` comes below this cell
    * @param sides  the sides of the NODE that the cell touches, for a port ([[Sides]]) */
  final case class PlacedCell(box: BoxLocal, border: Int, cell: HtmlCell, content: PlacedContent,
                              row: Int, col: Int, rowspan: Int, colspan: Int,
                              hruled: Boolean, sides: Int)

  /** A table with its place. The cells are in the order of the markup. */
  final case class Laid(tbl: HtmlTable, box: BoxLocal, cells: Vector[PlacedCell], nrows: Int, ncols: Int)

  /** The bits of a `sides` mask (const.h). */
  private object Sides:
    val Bottom = 1
    val Right  = 2
    val Top    = 4
    val Left   = 8
    val All    = Bottom | Right | Top | Left

  /** Overall table box (points). */
  def size(tbl: HtmlTable, baseSize: Double, baseName: String,
           imgs: ImageDim.Table = ImageDim.empty): (Double, Double) =
    val sized = sizeTable(tbl, baseSize, baseName, imgs)
    (sized.width, sized.height)

  /** The place of each cell of `tbl`, as an outer table (make_html_label). */
  def layout(tbl: HtmlTable, baseSize: Double, baseName: String,
             imgs: ImageDim.Table = ImageDim.empty): Laid =
    val sized = sizeTable(tbl, baseSize, baseName, imgs)
    val w2    = sized.width / 2
    val h2    = sized.height / 2
    placeTable(sized, BoxLocal(-w2, -h2, w2, h2), Sides.All)

  /** The box of the cell whose `PORT` attribute is `port`. It also looks in the nested
    * tables. */
  def cellPortBox(tbl: HtmlTable, port: String, baseSize: Double, baseName: String,
                  imgs: ImageDim.Table = ImageDim.empty): Option[BoxLocal] =
    cellPortBoxSides(tbl, port, baseSize, baseName, imgs).map(_._1)

  /** Like [[cellPortBox]], but also the port `sides` bitmask of gv (const.h:
    * BOTTOM=1, RIGHT=2, TOP=4, LEFT=8): the sides of the NODE that the cell touches. */
  def cellPortBoxSides(tbl: HtmlTable, port: String, baseSize: Double, baseName: String,
                       imgs: ImageDim.Table = ImageDim.empty): Option[(BoxLocal, Int)] =
    def inTable(laid: Laid): Option[(BoxLocal, Int)] =
      laid.cells.iterator.flatMap { pc =>
        if pc.cell.attrs.get("port").contains(port) then Some((pc.box, pc.sides))
        else
          pc.content match
            case PlacedContent.Table(inner) => inTable(inner)
            case _                          => None
      }.nextOption()
    inTable(layout(tbl, baseSize, baseName, imgs))

  // ── step 1: the sizes ──────────────────────────────────────────────────

  private enum SizedContent:
    case Text(block: HtmlText, width: Double, height: Double)
    case Table(table: SizedTable)
    case Image(src: String, scale: Option[String], width: Double, height: Double)

    /** The size of the content, as (width, height). */
    def size: (Double, Double) = this match
      case Text(_, w, h)     => (w, h)
      case Table(t)          => (t.width, t.height)
      case Image(_, _, w, h) => (w, h)

  private final case class SizedCell(cell: HtmlCell, row: Int, col: Int, rowspan: Int, colspan: Int,
                                     border: Int, pad: Int, width: Double, height: Double,
                                     content: SizedContent)

  private final case class SizedTable(tbl: HtmlTable, cells: Vector[SizedCell],
                                      colW: Vector[Double], rowH: Vector[Double],
                                      width: Double, height: Double)

  /** fixedsizefn: only the value TRUE sets the flag. */
  private def isFixed(attrs: Map[String, String]): Boolean =
    attrs.get("fixedsize").exists(_.equalsIgnoreCase("true"))

  /** The size of the box of a cell or a table, from its attributes and the size that
    * its content needs (the end of size_html_cell and of size_html_tbl). WIDTH and
    * HEIGHT are the smallest size. With FIXEDSIZE and both of them, they are the
    * size, and the content has no effect. */
  private def boxSize(attrs: Map[String, String], needW: Double, needH: Double): (Double, Double) =
    val width  = HtmlIntAttr.Width.in(attrs)
    val height = HtmlIntAttr.Height.in(attrs)
    (width, height) match
      case (Some(w), Some(h)) if isFixed(attrs) => (w.toDouble, h.toDouble)
      case _ =>
        (math.max(needW, width.getOrElse(0).toDouble), math.max(needH, height.getOrElse(0).toDouble))

  /** size_html_tbl with processTbl. */
  private def sizeTable(tbl: HtmlTable, baseSize: Double, baseName: String, imgs: ImageDim.Table): SizedTable =
    // A negative CELLSPACING is legal: the cells then lie over each other.
    val space = tbl.cellspacing

    // Each cell takes the leftmost free columns of its row that hold its colspan
    // (findCol). A cell with a rowspan takes space in the rows below.
    val occupied = mutable.HashSet.empty[(Int, Int)] // (col, row)
    def findCol(row: Int, colHint: Int, colspan: Int): Int =
      var col = colHint
      var searching = true
      while searching do
        val lastc = col + colspan - 1
        var c     = lastc
        while c >= col && !occupied((c, row)) do c -= 1
        if c >= col then col = c + 1 else searching = false
      col
    val placed = Vector.newBuilder[SizedCell]
    var ncols  = 0
    var nrows  = 0
    tbl.rows.zipWithIndex.foreach { (row, r) =>
      var c = 0
      row.foreach { cell =>
        val cs = HtmlIntAttr.ColSpan.in(cell.attrs).getOrElse(1)
        val rs = HtmlIntAttr.RowSpan.in(cell.attrs).getOrElse(1)
        c = findCol(r, c, cs)
        for j <- c until c + cs; i <- r until r + rs do occupied += ((j, i))
        placed += sizeCell(tbl, cell, r, c, rs, cs, baseSize, baseName, imgs)
        c += cs
        ncols = math.max(c, ncols)
        nrows = math.max(r + rs, nrows)
      }
    }
    val cells0 = placed.result()

    // set_cell_widths and set_cell_heights
    val colW  = trackSizes(ncols, space, cells0.map(i => Extent(i.col, i.colspan, i.width)))
    val rowH  = trackSizes(nrows, space, cells0.map(i => Extent(i.row, i.rowspan, i.height)))
    val cells = cells0.map { i =>
      i.copy(width = grown(colW, space, Extent(i.col, i.colspan, i.width)),
             height = grown(rowH, space, Extent(i.row, i.rowspan, i.height)))
    }

    // C adds each column to the space and the borders. The sum of the columns first can
    // give another last bit. The columns and the rows do not grow with the WIDTH and the
    // HEIGHT of the table: the rest of the box stays empty, on the right and at the bottom.
    val (wd, ht) = boxSize(
      tbl.attrs,
      colW.foldLeft(((ncols + 1) * space + 2 * tbl.border).toDouble)(_ + _),
      rowH.foldLeft(((nrows + 1) * space + 2 * tbl.border).toDouble)(_ + _)
    )
    SizedTable(tbl, cells, colW, rowH, wd, ht)

  /** size_html_cell. The SIDES have no effect here: the border has its space on all
    * four sides. */
  private def sizeCell(tbl: HtmlTable, cell: HtmlCell, row: Int, col: Int, rowspan: Int, colspan: Int,
                       baseSize: Double, baseName: String, imgs: ImageDim.Table): SizedCell =
    val border  = tbl.cellBorderOf(cell.attrs)
    val pad     = HtmlIntAttr.CellPadding.in(cell.attrs).getOrElse(tbl.cellpadding)
    val content = cell.content match
      case HtmlLabel.Table(inner) => SizedContent.Table(sizeTable(inner, baseSize, baseName, imgs))
      case HtmlLabel.Text(block) =>
        val (w, h) = HtmlLayout.size(cell.content, baseSize, baseName, imgs)
        SizedContent.Text(block, w, h)
      case HtmlLabel.Image(src, scale) =>
        val (w, h) = HtmlLayout.size(cell.content, baseSize, baseName, imgs)
        SizedContent.Image(src, scale, w, h)
    val margin   = 2.0 * (pad + border)
    val (cw, ch) = content.size
    val (w, h)   = boxSize(cell.attrs, cw + margin, ch + margin)
    SizedCell(cell, row, col, rowspan, colspan, border, pad, w, h, content)

  /** The columns (or the rows) of one cell, and the size that the cell needs there. */
  private final case class Extent(start: Int, span: Int, size: Double):
    def tracks: Range = start until start + span

  /** The smallest column widths, or row heights. A cell of one column sets the minimum.
    * A cell that is larger than its columns makes each of them larger by the same size. */
  private def trackSizes(count: Int, space: Int, extents: Vector[Extent]): Vector[Double] =
    val sizes = Array.fill(count)(0.0)
    extents.filter(_.span == 1).foreach(e => sizes(e.start) = math.max(sizes(e.start), e.size))
    extents.filter(_.span > 1).foreach { e =>
      val spanSize = e.tracks.foldLeft(0.0)((sum, j) => sum + sizes(j))
      val spacing  = ((e.span - 1) * space).toDouble
      if spanSize + spacing < e.size then
        val more = (e.size - spacing - spanSize) / e.span
        e.tracks.foreach(j => sizes(j) += more)
    }
    sizes.toVector

  /** The last loop of set_cell_widths: a cell takes all the space of its columns. Thus a
    * FIXEDSIZE cell has free space later only when its table becomes larger. */
  private def grown(sizes: Vector[Double], space: Int, e: Extent): Double =
    val spacing = ((e.span - 1) * space).toDouble
    math.max(e.size, e.tracks.foldLeft(0.0)((sum, j) => sum + sizes(j)) + spacing)

  // ── step 2: the boxes ──────────────────────────────────────────────────

  private enum VAlign derives CanEqual:
    case Top, Middle, Bottom

  /** halignfn, cell_halignfn and balignfn. Only the ALIGN of a cell can be TEXT. */
  private def halignOf(attrs: Map[String, String], key: String = "align"): HtmlAlign =
    attrs.get(key).map(_.toLowerCase) match
      case Some("left")  => HtmlAlign.Left
      case Some("right") => HtmlAlign.Right
      case Some("text")  => HtmlAlign.Text_
      case _             => HtmlAlign.Center

  /** valignfn */
  private def valignOf(attrs: Map[String, String]): VAlign =
    attrs.get("valign").map(_.toLowerCase) match
      case Some("top")    => VAlign.Top
      case Some("bottom") => VAlign.Bottom
      case _              => VAlign.Middle

  /** The x range of a FIXEDSIZE element with the width `w` in the range `llx..urx`. For
    * RIGHT, gv moves both ends, so the box keeps the full width of the range. `leftW` is
    * the width for LEFT (see [[placeTable]]). */
  private def fixedX(llx: Double, urx: Double, w: Double, leftW: Double, align: HtmlAlign): (Double, Double) =
    val delx = urx - llx - w
    if delx <= 0 then (llx, urx)
    else
      align match
        case HtmlAlign.Left  => (llx, llx + leftW)
        case HtmlAlign.Right => (llx + delx, urx + delx)
        case _               => (llx + delx / 2, urx - delx / 2)

  /** As [[fixedX]], for the y range. For TOP, gv moves both ends of a cell, but a table
    * keeps its height `h`. */
  private def fixedY(lly: Double, ury: Double, h: Double, align: VAlign, isCell: Boolean): (Double, Double) =
    val dely = ury - lly - h
    if dely <= 0 then (lly, ury)
    else
      align match
        case VAlign.Bottom => (lly, lly + h)
        case VAlign.Top    => (lly + dely, if isCell then ury + dely else lly + dely + h)
        case VAlign.Middle => (lly + dely / 2, ury - dely / 2)

  /** pos_html_tbl: the table in the box `space`. A table with FIXEDSIZE keeps its size.
    * Another table takes the full box, and its columns and rows share the free space. */
  private def placeTable(t: SizedTable, space: BoxLocal, sides: Int): Laid =
    val tbl   = t.tbl
    val fixed = isFixed(tbl.attrs)
    val ncols = t.colW.length
    val nrows = t.rowH.length
    val pos =
      if !fixed then space
      else
        // pos_html_tbl has one variable, `oldsz`, for the width and then for the height.
        // For LEFT it reads `oldsz` too late. Thus the width of the box is the HEIGHT of
        // the table. The cells keep their correct places.
        val (llx, urx) = fixedX(space.llx, space.urx, t.width, leftW = t.height, halignOf(tbl.attrs))
        val (lly, ury) = fixedY(space.lly, space.ury, t.height, valignOf(tbl.attrs), isCell = false)
        BoxLocal(llx, lly, urx, ury)
    val delx = if fixed then 0.0 else math.max(space.urx - space.llx - t.width, 0.0)
    val dely = if fixed then 0.0 else math.max(space.ury - space.lly - t.height, 0.0)

    // colX(i) is the left side of column i, and rowY(i) is the top of row i.
    val colX = starts(t.colW, pos.llx + tbl.border + tbl.cellspacing, delx, tbl.cellspacing, 1.0)
    val rowY = starts(t.rowH, pos.ury - tbl.border - tbl.cellspacing, dely, tbl.cellspacing, -1.0)

    val cells = t.cells.map { c =>
      val atSides =
        (if c.col == 0 then Sides.Left else 0) |
          (if c.row == 0 then Sides.Top else 0) |
          (if c.col + c.colspan == ncols then Sides.Right else 0) |
          (if c.row + c.rowspan == nrows then Sides.Bottom else 0)
      val box = BoxLocal(
        llx = colX(c.col),
        lly = rowY(c.row + c.rowspan) + tbl.cellspacing,
        urx = colX(c.col + c.colspan) - tbl.cellspacing,
        ury = rowY(c.row)
      )
      placeCell(c, box, sides & atSides, hruled = tbl.hrAfter(c.row + c.rowspan))
    }
    Laid(tbl, pos, cells, nrows = nrows, ncols = ncols)

  /** The start of each column, or of each row, and the end of the last one. Each track
    * gets the same part of the free space `free`. `dir` is -1 for the rows, because y
    * goes up. */
  private def starts(sizes: Vector[Double], first: Double, free: Double, space: Int, dir: Double): Vector[Double] =
    if sizes.isEmpty then Vector(first)
    else
      val extra = free / sizes.length
      val rest  = free - extra * sizes.length
      val plus  = if rest >= 0 then (rest + 0.5).toInt else (rest - 0.5).toInt // ROUND
      sizes.zipWithIndex.scanLeft(first) { case (at, (s, i)) =>
        at + dir * (s + extra + (if i < plus then 1 else 0) + space)
      }

  /** pos_html_cell: the cell in the box `space`, and its content in the cell. */
  private def placeCell(c: SizedCell, space: BoxLocal, sides: Int, hruled: Boolean): PlacedCell =
    val attrs  = c.cell.attrs
    val align  = halignOf(attrs)
    val valign = valignOf(attrs)
    val pos =
      if !isFixed(attrs) then space
      else
        val (llx, urx) = fixedX(space.llx, space.urx, c.width, leftW = c.width, align)
        val (lly, ury) = fixedY(space.lly, space.ury, c.height, valign, isCell = true)
        BoxLocal(llx, lly, urx, ury)
    val inner = BoxLocal(pos.llx + c.border + c.pad, pos.lly + c.border + c.pad,
                         pos.urx - c.border - c.pad, pos.ury - c.border - c.pad)
    val content = c.content match
      case SizedContent.Table(t)                => PlacedContent.Table(placeTable(t, inner, sides))
      case SizedContent.Image(src, scale, _, _) => PlacedContent.Image(src, scale, inner)
      case SizedContent.Text(block, w, h)       =>
        PlacedContent.Text(block, textBox(inner, w, h, align, valign), halignOf(attrs, "balign"))
    PlacedCell(pos, c.border, c.cell, content, row = c.row, col = c.col,
               rowspan = c.rowspan, colspan = c.colspan, hruled = hruled, sides = sides)

  /** The box of a text block with the size `w` x `h` in the space `box`. ALIGN and VALIGN
    * give its place. With ALIGN=TEXT the block keeps the full width, and the lines use
    * it. A block that is larger than the space also keeps the box of the space. */
  private def textBox(box: BoxLocal, w: Double, h: Double, align: HtmlAlign, valign: VAlign): BoxLocal =
    val delx = box.urx - box.llx - w
    val (llx, urx) =
      if delx <= 0 || align == HtmlAlign.Text_ then (box.llx, box.urx)
      else
        align match
          case HtmlAlign.Left  => (box.llx, box.urx - delx)
          case HtmlAlign.Right => (box.llx + delx, box.urx)
          case _               => (box.llx + delx / 2, box.urx - delx / 2)
    val dely = box.ury - box.lly - h
    val (lly, ury) =
      if dely <= 0 then (box.lly, box.ury)
      else
        valign match
          case VAlign.Bottom => (box.lly, box.ury - dely)
          case VAlign.Top    => (box.lly + dely, box.ury)
          case VAlign.Middle => (box.lly + dely / 2, box.ury - dely / 2)
    BoxLocal(llx, lly, urx, ury)

end HtmlTableLayout
