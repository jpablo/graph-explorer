package org.jpablo.graphexplorer.viewer.widgets

import com.raquo.laminar.api.L.Signal
import org.jpablo.graphexplorer.viewer.formats.dot.LabelSyntax

enum InputType derives CanEqual:
  case select, text, color, checkbox, radio, file, hidden, password, submit, reset, button, image,
    datetime, datetimeLocal, date, month, time, week, url, email, search, tel
  /** The text of a label. A row lives longer than one format of the diagram, thus the syntax is a signal. */
  case multiText(syntax: Signal[LabelSyntax], setFocus: Boolean = false)
  case number(start: Option[Double] = None, end: Option[Double] = None, step: Option[Double] = None)
  case range(start: Option[Double] = None, end: Option[Double] = None, step: Option[Double] = None)
  /** The first `initial` options in the row, and a picker with the others ([[OptionTrack]]). */
  case menuWithExtra(initial: Int, more: MenuLayout = MenuLayout.Rows)
  /** The current value, and a list of all options that opens from it ([[RowPicker]]). */
  case picker(layout: MenuLayout = MenuLayout.Rows)
  case borderPanel

  /** True when the field of this type says in words that the selection has different values (`AttributeRow.mixedName`). The
    * other fields cannot say it, so their rows have a mark.
    */
  def saysMixed: Boolean = this match
    case _: (InputType.picker | InputType.number | InputType.range) => true
    case _                                                          => false
