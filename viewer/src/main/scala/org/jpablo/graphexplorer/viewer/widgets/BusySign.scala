package org.jpablo.graphexplorer.viewer.widgets

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.Mods

/** The time in milliseconds that a task runs before [[BusySign]] shows. A shorter task shows no sign. */
val BusySignDelayMs = 150

/** True when `busy` was true for [[BusySignDelayMs]] milliseconds with no break. */
def delayedBusy(busy: Signal[Boolean], delayMs: Int = BusySignDelayMs): Signal[Boolean] =
  busy.distinct.flatMapSwitch: now =>
    if now then EventStream.delay(delayMs, true).toSignal(false) else Val(false)

/** A small daisyUI spinner that shows while a long task runs, for example a layout. It shows only after the task ran
  * for [[BusySignDelayMs]] milliseconds, so a short task does not make it blink. It takes no pointer events. The
  * caller gives its place.
  *
  * @param label the text for a screen reader and for the tooltip of the browser.
  */
def BusySign(busy: Signal[Boolean], label: String, mods: Mods*) =
  div(
    role       := "status",
    aria.label := label,
    title      := label,
    cls("hidden") <-- delayedBusy(busy).map(!_),
    span(cls := "loading loading-spinner loading-xs"),
    mods
  )
