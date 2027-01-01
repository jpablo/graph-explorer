package org.jpablo.graphexplorer.viewer.widgets

import com.raquo.laminar.api.L.Signal
import org.jpablo.graphexplorer.viewer.formats.dot.LabelSyntax

enum MenuDirection derives CanEqual:
  case start, end // , center, top, bottom, left, right

enum InputType derives CanEqual:
  case select, dropdown, text, color, checkbox, radio, file, hidden, password, submit, reset, button, image,
    datetime, datetimeLocal, date, month, time, week, url, email, search, tel
  /** The text of a label. A row lives longer than one format of the diagram, thus the syntax is a signal. */
  case multiText(syntax: Signal[LabelSyntax], setFocus: Boolean = false)
  case number(start: Option[Double] = None, end: Option[Double] = None, step: Option[Double] = None)
  case range(start: Option[Double] = None, end: Option[Double] = None, step: Option[Double] = None)
  case menuWithExtra(initial: Int, dir: MenuDirection = MenuDirection.start, cardClass: Option[String] = None)
  case currentValueWithSelector(dir: MenuDirection = MenuDirection.start, cardClass: Option[String] = None, open: Boolean = false)
  case borderPanel

  /** True when the field of this type says in words that the selection has different values (`AttributeRow.mixedName`). The
    * other fields cannot say it, so their rows have a mark.
    */
  def saysMixed: Boolean = this match
    case _: (InputType.currentValueWithSelector | InputType.number | InputType.range) => true
    case InputType.dropdown                                                           => true
    case _                                                                            => false
