package org.jpablo.graphexplorer.viewer.utils

import org.scalajs.dom

/** Mouse events for the specs. */
object MouseEvents:

  /** A press of the mouse at `target`. */
  def pressAt(target: dom.EventTarget): Unit =
    target.dispatchEvent(
      dom.PointerEvent("pointerdown", new dom.PointerEventInit { bubbles = true; cancelable = true })
    ): Unit

  /** A click of the mouse. `click()` makes a click with `detail` 0, as the keys and a screen reader do. */
  def clickAt(target: dom.EventTarget): Unit =
    target.dispatchEvent(
      dom.MouseEvent("click", new dom.MouseEventInit { bubbles = true; cancelable = true; detail = 1 })
    ): Unit

  /** A press and its click. */
  def pressAndClick(target: dom.EventTarget): Unit =
    pressAt(target)
    clickAt(target)
