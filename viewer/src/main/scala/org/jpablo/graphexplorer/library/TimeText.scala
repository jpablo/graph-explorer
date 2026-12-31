package org.jpablo.graphexplorer.library

import scala.scalajs.js

/** The text of a time on a card of the library. */
private[library] object TimeText:
  private val Minute = 60_000L
  private val Hour   = 60 * Minute
  private val Day    = 24 * Hour
  private val Week   = 7 * Day

  /** The time since `time`, for example "5 minutes ago". A time of more than a week ago is a date, for example "Nov 12".
    *
    * A time after `now` is "just now": the clock of a different computer can be ahead of this one.
    */
  def since(time: Long, now: Long): String =
    val passed = now - time
    if passed < Minute then "just now"
    else if passed < Hour then ago(passed / Minute, "minute")
    else if passed < Day then ago(passed / Hour, "hour")
    else if passed < Week then ago(passed / Day, "day")
    else date(time, now)

  /** The date and the time, in the format of the browser. */
  def full(time: Long): String = new js.Date(time.toDouble).toLocaleString()

  private def ago(count: Long, unit: String): String =
    if count == 1 then s"1 $unit ago" else s"$count ${unit}s ago"

  // The texts of the app are in English, so the name of the month is also in English.
  private def date(time: Long, now: Long): String =
    val day      = new js.Date(time.toDouble)
    val sameYear = day.getFullYear() == new js.Date(now.toDouble).getFullYear()
    val parts    = js.Dynamic.literal(month = "short", day = "numeric")
    if !sameYear then parts.year = "numeric"
    day.asInstanceOf[js.Dynamic].toLocaleDateString("en-US", parts).asInstanceOf[String]
