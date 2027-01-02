package org.jpablo.graphexplorer.graphviz.html

/** Parsed HTML-like label (Graphviz `htmllabel_t`, lib/common/htmltable.h).
  *
  * A label is EITHER a text block (paragraphs of styled runs) OR a table.
  * Modelled: text with `<b>/<i>/<u>/<o>/<s>/<sub>/<sup>/<font>` styling, `<br/>`
  * line breaks, `<table>/<tr>/<td>` with colspan/rowspan and nesting, cell
  * ports (incl. compass), `<img>`, `<hr/>`/`<vr/>` rules, and bgcolor
  * (incl. gradients, rendered by Svg).
  */
enum HtmlLabel derives CanEqual:
  case Text(block: HtmlText)
  case Table(tbl: HtmlTable)
  /** An `<IMG SRC="…" SCALE="…"/>` (Graphviz `htmlimg_t`). The image's natural
    * size is not in the markup — it comes from the external image-dimension
    * table ([[ImageDim]], mirroring viz-js's `images` render option). */
  case Image(src: String, scale: Option[String])

  /** This label with `f` applied to the text of each run, also in the cells
    * of a table and in a nested table. The markup, the fonts and the
    * attributes do not change. */
  def mapText(f: String => String): HtmlLabel = this match
    case Text(block) =>
      Text(HtmlText(block.spans.map(s => s.copy(items = s.items.map(it => it.copy(str = f(it.str)))))))
    case Table(tbl)  =>
      Table(tbl.copy(rows = tbl.rows.map(_.map(c => c.copy(content = c.content.mapText(f))))))
    case img: Image  => img

/** Natural size (points) of a referenced image, keyed by `src` in an
  * [[HtmlImages]] map. Mirrors the dimensions viz-js's `images` option supplies:
  * graphviz can't read the file, so the caller states the size. The *drawn* box
  * is this size × 72/96 (`gvusershape_size` DPI scaling). */
final case class ImageDim(w: Double, h: Double) derives CanEqual:
  /** Drawn box size (points): natural size × 72/96, truncated to whole points.
    * `size_html_img` stores the result in an integer `box`, so `(int)(50×0.75)`
    * = 37 — the truncation is load-bearing for byte-exact layout. */
  def drawn: (Double, Double) = ((w * ImageDim.Scale).toInt.toDouble, (h * ImageDim.Scale).toInt.toDouble)

object ImageDim:
  val Scale = 72.0 / 96.0 // 0.75 — gvusershape_size point↔px DPI conversion
  type Table = Map[String, ImageDim]
  val empty: Table = Map.empty

/** Font/style context carried down the tag tree (Graphviz `textfont_t` +
  * HTML flags). `None` fields inherit from the enclosing environment. */
final case class HtmlFont(
    size:      Option[Double] = None,
    name:      Option[String] = None,
    color:     Option[String] = None,
    bold:      Boolean = false,
    italic:    Boolean = false,
    underline: Boolean = false,
    strike:    Boolean = false,
    sub:       Boolean = false,
    sup:       Boolean = false,
    overline:  Boolean = false
) derives CanEqual

/** One styled text run within a line. `size`/`yoffset` filled during sizing. */
final case class HtmlItem(str: String, font: HtmlFont) derives CanEqual

/** One line (Graphviz `textspan_t`): a list of runs + optional horizontal
  * alignment. `None` inherits the enclosing default (cell `align`, else the
  * label default = centre). */
final case class HtmlSpan(items: List[HtmlItem], align: Option[HtmlAlign]) derives CanEqual

/** A text block = paragraphs/lines separated by `<br/>` (Graphviz `htmltxt_t`). */
final case class HtmlText(spans: List[HtmlSpan]) derives CanEqual

enum HtmlAlign derives CanEqual:
  case Left, Center, Right, Text_

/** A `<table>` with its attributes + rows of cells.
  * @param hrAfter the rows that end at an `<hr/>`: `n` is the boundary below the
  *   first `n` rows. A `<vr/>` belongs to one cell ([[HtmlCell.vruled]]). */
final case class HtmlTable(
    rows:        List[List[HtmlCell]],
    border:      Int,
    cellborder:  Option[Int],
    cellspacing: Int,
    cellpadding: Int,
    align:       HtmlAlign,
    attrs:       Map[String, String],
    hrAfter:     Set[Int] = Set.empty
) derives CanEqual:

  /** The border width of a cell with the attributes `cellAttrs` (size_html_cell,
    * htmltable.c): the BORDER of the cell, else the CELLBORDER of the table, else
    * the BORDER of the table. */
  def cellBorderOf(cellAttrs: Map[String, String]): Int =
    HtmlIntAttr.Border.in(cellAttrs).orElse(cellborder).getOrElse(border)

object HtmlTable:
  /** Graphviz `htmltable_t` defaults (htmltable.c): the values of a table that has
    * no such attribute, or an attribute that gv ignores ([[HtmlIntAttr]]). */
  val DefaultBorder      = 1
  val DefaultCellSpacing = 2
  val DefaultCellPadding = 2

/** A `<td>` cell: contents (text or nested table) + attributes.
  * @param vruled a `<vr/>` comes after this cell, in the same row */
final case class HtmlCell(
    content: HtmlLabel,
    attrs:   Map[String, String],
    vruled:  Boolean = false
) derives CanEqual
