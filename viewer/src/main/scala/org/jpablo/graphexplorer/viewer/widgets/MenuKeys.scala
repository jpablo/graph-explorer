package org.jpablo.graphexplorer.viewer.widgets

import org.scalajs.dom.KeyValue

/** The keys of an open menu, and of the list of the command window. The functions only decide: they give the row that
  * gets the highlight.
  */
object MenuKeys:

  /** One line of a menu.
    *
    * @param count   the number of rows on it
    * @param columns the number of rows that have a place on it. It is larger than `count` when the line is not full.
    */
  final case class Line(count: Int, columns: Int) derives CanEqual

  /** The lines of a menu with `count` rows, when each line has `columns` places. */
  def lines(count: Int, columns: Int): Vector[Line] =
    if count <= 0 then Vector.empty
    else Vector.fill(count / columns)(Line(columns, columns)) ++ Option.when(count % columns > 0)(Line(count % columns, columns))

  /** [[move]] in a menu whose lines all have `columns` places. */
  def move(key: String, active: Option[Int], count: Int, columns: Int = 1): Option[Int] =
    move(key, active, lines(count, columns))

  /** The row after a key that moves the highlight, or None for a different key or for no rows.
    *
    * In a menu with one column, the highlight goes from the last row to the first row, and back. In a grid, the arrow
    * keys up and down go to the place above or below, also when the two lines have a different number of places.
    *
    * @param active the row with the highlight
    */
  def move(key: String, active: Option[Int], lines: Vector[Line]): Option[Int] =
    val count  = lines.map(_.count).sum
    val isGrid = lines.exists(_.columns > 1)
    // With no highlight, a step forward gives the first row, and a step back gives the last row.
    def start(by: Int): Int = if by > 0 then 0 else count - 1
    def step(by: Int): Int  = active.fold(start(by))(row => (row + by + count) % count)
    def stepLine(by: Int): Int =
      active.fold(start(by)): row =>
        val starts = lines.scanLeft(0)(_ + _.count)
        val at     = starts.lastIndexWhere(_ <= row).min(lines.size - 1)
        lines.lift(at + by).fold(row): next =>
          // The place whose center is nearest to the center of this one.
          val place = (2 * (row - starts(at)) + 1) * next.columns / (2 * lines(at).columns)
          if place < next.count then starts(at + by) + place else row
    if count <= 0 then None
    else
      key match
        case KeyValue.ArrowDown            => Some(if isGrid then stepLine(1) else step(1))
        case KeyValue.ArrowUp              => Some(if isGrid then stepLine(-1) else step(-1))
        case KeyValue.ArrowRight if isGrid => Some(step(1))
        case KeyValue.ArrowLeft if isGrid  => Some(step(-1))
        case KeyValue.Home                 => Some(0)
        case KeyValue.End                  => Some(count - 1)
        case _                             => None

  /** The letters that a person typed in an open menu, and the time of the last one. */
  final case class Typed(text: String, at: Double) derives CanEqual:

    def isCurrent(now: Double): Boolean = text.nonEmpty && now - at <= Typed.pause

    /** One more letter. A letter after a pause starts a new word. */
    def add(letter: String, now: Double): Typed =
      Typed(if isCurrent(now) then text + letter else letter, now)

  object Typed:
    val none = Typed("", 0)

    /** The pause that ends a word, in milliseconds. */
    val pause = 600.0

  /** The next row whose text starts with the typed letters.
    *
    * The same letter again goes to the next row with that letter. A longer word can stay on the row of now.
    *
    * @param texts the text of each row, or None for a row with only a picture
    */
  def typed(texts: IndexedSeq[Option[String]], active: Option[Int], word: String): Option[Int] =
    val letters  = word.toLowerCase
    val repeated = letters.nonEmpty && letters.forall(_ == letters.head)
    val start    = active.fold(0)(row => if repeated then row + 1 else row)
    def find(prefix: String): Option[Int] =
      texts.indices.map(i => (start + i) % texts.size).find(i => texts(i).exists(_.toLowerCase.startsWith(prefix)))
    if letters.isEmpty then None
    else if repeated then find(letters.take(1))
    else find(letters)
