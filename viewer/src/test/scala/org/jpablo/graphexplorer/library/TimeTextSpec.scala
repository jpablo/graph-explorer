package org.jpablo.graphexplorer.library

import munit.FunSuite

import scala.scalajs.js

/** The time of a card: words for the last week, and a date for an earlier time. */
class TimeTextSpec extends FunSuite:
  private val now    = new js.Date(2026, 11, 30, 12, 0).getTime().toLong
  private val minute = 60_000L
  private val hour   = 60 * minute
  private val day    = 24 * hour

  private def check(passed: Long, expected: String): Unit =
    assertEquals(TimeText.since(now - passed, now), expected)

  test("the last week shows as words"):
    check(0, "just now")
    check(minute - 1, "just now")
    check(minute, "1 minute ago")
    check(59 * minute, "59 minutes ago")
    check(hour, "1 hour ago")
    check(day - 1, "23 hours ago")
    check(day, "1 day ago")
    check(7 * day - 1, "6 days ago")

  test("a time after now shows as just now, because the clock of a different computer can be ahead"):
    check(-5 * minute, "just now")

  test("an earlier time shows as a date, with the year only for a different year"):
    check(7 * day, "Dec 23")
    assertEquals(TimeText.since(new js.Date(2025, 10, 12, 9, 0).getTime().toLong, now), "Nov 12, 2025")
