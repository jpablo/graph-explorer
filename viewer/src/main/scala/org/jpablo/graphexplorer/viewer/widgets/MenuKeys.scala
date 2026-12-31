package org.jpablo.graphexplorer.viewer.widgets

import org.scalajs.dom.KeyValue

/** The keys of an open menu, and of the list of the command window. The functions only decide: they give the row that
  * gets the highlight.
  */
object MenuKeys:

  /** The row after a key that moves the highlight, or None for a different key or for no rows.
    *
    * In a menu with one column, the highlight goes from the last row to the first row, and back. In a grid, the arrow
    * keys up and down stay in their column.
    *
    * @param active  the row with the highlight
    * @param count   the number of rows that a person can select
    * @param columns the number of columns of the menu
    */
  def move(key: String, active: Option[Int], count: Int, columns: Int = 1): Option[Int] =
    def wrap(row: Int): Int = ((row % count) + count) % count
    // With no highlight, a step forward gives the first row, and a step back gives the last row.
    def step(by: Int): Int =
      active match
        case Some(row) if by.abs == 1 => wrap(row + by)
        case Some(row)                => if row + by >= 0 && row + by < count then row + by else row
        case None                     => if by > 0 then 0 else count - 1
    if count <= 0 then None
    else
      key match
        case KeyValue.ArrowDown                 => Some(step(columns))
        case KeyValue.ArrowUp                   => Some(step(-columns))
        case KeyValue.ArrowRight if columns > 1 => Some(step(1))
        case KeyValue.ArrowLeft if columns > 1  => Some(step(-1))
        case KeyValue.Home                      => Some(0)
        case KeyValue.End                       => Some(count - 1)
        case _                                  => None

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
