package org.jpablo.graphexplorer.viewer.formats.dot

import scala.annotation.tailrec

/** The blanks that the DOT printer can change in an HTML-like label (`label=<...>`).
  *
  * A blank is a space or a control character, for example a line break. In a text, Graphviz ignores a line break, but
  * it draws each space. It also refuses a label with a blank next to an `<img>` in a cell, or before a `<font>` tag
  * that has a table. Thus a printer that indents each line changes the drawing.
  *
  * Graphviz ignores a run of blanks only in these places. Such a run is a gap:
  *   - In a table and not in a cell.
  *   - Directly before a `<table>` tag, or directly after a `</table>` tag.
  *
  * [[parts]] finds the gaps. [[oneLine]] and [[multiLine]] change only the gaps. The rule comes from measurements with
  * viz-js 13.0.1 and dot 14.1.5.
  */
object HtmlLabelGaps:

  /** A part of the text of a label. Only a gap can change. */
  enum Part derives CanEqual:
    case Gap(text: String)
    case Fixed(text: String)
    def text: String

  import Part.{Fixed, Gap}

  /** The label for one line. The gap at its start and the gap at its end go away. */
  def oneLine(label: String): String = layout(label, start = "", end = "")(identity)

  /** The label for many lines. Each gap with a line break becomes a line break and `indent`.
    *
    * A label that starts with a table gets a new line at its start. A label that ends with a table gets a new line and
    * `endIndent` at its end.
    */
  def multiLine(label: String, indent: String, endIndent: String): String =
    layout(label, start = s"\n$indent", end = s"\n$endIndent"): gap =>
      if gap.contains('\n') then s"\n$indent" else gap

  /** The label with a new text for each gap. A label starts with a gap only when a `<table>` tag is its first part that
    * is not a gap. It ends with a gap only when a `</table>` tag is the last such part.
    */
  private def layout(label: String, start: String, end: String)(between: String => String): String =
    val all = parts(label)
    all.zipWithIndex
      .map:
        case (Fixed(text), _)                 => text
        case (Gap(_), 0)                      => start
        case (Gap(_), i) if i == all.size - 1 => end
        case (Gap(text), _)                   => between(text)
      .mkString

  /** The parts of `label`. Their texts, joined, give `label`. A place for a gap with no blanks gives an empty gap.
    *
    * The label is one fixed part when the scan does not know a construct (for example `<![CDATA[`), or when a tag or a
    * table has no end.
    */
  def parts(label: String): Vector[Part] =
    @tailrec
    def scan(from: Int, place: Place, done: Vector[Part]): Option[Vector[Part]] =
      label.indexOf('<', from) match
        case -1 =>
          Option.when(place != Place.InTable)(done ++ textParts(label.substring(from), place, beforeTable = false))
        case start =>
          markupEnd(label, start) match
            case None => None
            case Some(end) =>
              val markup = label.substring(start, end)
              val text   = textParts(label.substring(from, start), place, beforeTable = startsTable(markup))
              scan(end, placeAfter(markup, place), done ++ text :+ Fixed(markup))
    scan(0, Place.Text, Vector.empty).getOrElse(Vector(Fixed(label)))

  /** The place of a text in a label. */
  private enum Place derives CanEqual:
    /** In a cell, or in no table. Graphviz draws the spaces. */
    case Text

    /** As `Text`, but directly after a `</table>` tag. */
    case AfterTable

    /** In a table and not in a cell. */
    case InTable

  /** The place directly after `markup`, a tag or a comment at `place`. As in `htmllex.c` of Graphviz, only the tags of
    * a table and of a cell start or stop the text.
    */
  private def placeAfter(markup: String, place: Place): Place =
    val ends = markup.startsWith("</") || markup.endsWith("/>")
    tagName(markup) match
      case "table"                     => if ends then Place.AfterTable else Place.InTable
      case "td"                        => if ends then Place.InTable else Place.Text
      case _ if place == Place.InTable => Place.InTable
      case _                           => Place.Text

  private def startsTable(markup: String): Boolean = tagName(markup) == "table" && !markup.startsWith("</")

  /** The name of a tag in small letters. A comment gives a text that is not the name of a tag. */
  private def tagName(markup: String): String =
    markup.dropWhile(c => c == '<' || c == '/').takeWhile(c => !isBlank(c) && c != '/' && c != '>').toLowerCase

  /** The parts of a text between two tags. The text can be empty. */
  private def textParts(text: String, place: Place, beforeTable: Boolean): Vector[Part] =
    val gapAtStart = place != Place.Text
    val gapAtEnd   = place == Place.InTable || beforeTable
    def blanks(run: String, isGap: Boolean): Part = if isGap then Gap(run) else Fixed(run)
    text.indexWhere(!isBlank(_)) match
      case -1 => Vector(blanks(text, gapAtStart || gapAtEnd))
      case start =>
        val end = text.lastIndexWhere(!isBlank(_)) + 1
        Vector(
          blanks(text.substring(0, start), gapAtStart),
          Fixed(text.substring(start, end)),
          blanks(text.substring(end), gapAtEnd)
        )

  private def isBlank(c: Char): Boolean = c <= ' '

  /** The index after the tag or the comment that starts at `start`. None when it has no end, or when it is a different
    * construct.
    */
  private def markupEnd(label: String, start: Int): Option[Int] =
    val name = if label.startsWith("</", start) then start + 2 else start + 1
    if label.startsWith("<!--", start) then
      Some(label.indexOf("-->", start + 4)).filter(_ >= 0).map(_ + 3)
    else if name < label.length && label.charAt(name).isLetter then tagEnd(label, name)
    else None

  /** The index after the `>` of a tag. A `>` in a quoted value does not end the tag. */
  @tailrec
  private def tagEnd(label: String, from: Int): Option[Int] =
    label.indexWhere(c => c == '>' || c == '<' || c == '"' || c == '\'', from) match
      case -1 => None
      case i =>
        label.charAt(i) match
          case '>' => Some(i + 1)
          case '<' => None
          case quote =>
            label.indexOf(quote, i + 1) match
              case -1    => None
              case close => tagEnd(label, close + 1)

end HtmlLabelGaps
