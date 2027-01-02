package org.jpablo.graphexplorer.viewer.state

import munit.ScalaCheckSuite
import org.scalacheck.Gen
import org.scalacheck.Prop.*

/** The width of the left panel on the page, for the width that the person chose. */
class LeftPanelWidthSpec extends ScalaCheckSuite:

  import LeftPanelWidth.{canvasRoom, default, min, shown}

  /** A drag can go outside the window, and a stored number can be wrong. */
  private val choices: Gen[Double] = Gen.oneOf(Gen.choose(-500.0, 3000.0), Gen.choose(-1e9, 1e9))
  private val windows: Gen[Double] = Gen.choose(1, 4000).map(_.toDouble)
  private val rights: Gen[Double]  = Gen.oneOf(Gen.const(0), Gen.choose(ViewerSettings.minRightPanelWidth, 2400)).map(_.toDouble)

  property("with no drag, the panel has the default width in each window and beside each right panel"):
    forAll(windows, rights)((window, right) => shown(default, window, right) == default)

  property("the width is never below the minimum"):
    forAll(choices, windows, rights)((px, window, right) => shown(px, window, right) >= min)

  property("a panel that is wider than the default leaves room for the canvas, and at most 40 % of the window is its own"):
    forAll(choices, windows, rights): (px, window, right) =>
      val width = shown(px, window, right)
      width <= default || (window - right - width >= canvasRoom && width <= window * 0.4)

  property("a width that fits stays as it is"):
    forAll(choices, windows, rights): (px, window, right) =>
      val width = shown(px, window, right)
      shown(width, window, right) == width

  property("a larger choice never gives a smaller panel"):
    forAll(choices, choices, windows, rights): (a, b, window, right) =>
      shown(a.min(b), window, right) <= shown(a.max(b), window, right)

  test("the limits in a usual window"):
    assertEquals(shown(-500, 1280, 0), min, "a drag past the left edge of the window")
    assertEquals(shown(2000, 1280, 0), 512, "a drag over the canvas: 40 % of the window")
    assertEquals(shown(400, 1280, 320), 400, "a usual width")
    assertEquals(shown(512, 1280, 480), 440, "the right panel is wide: 360 stay for the canvas")
    assertEquals(shown(512, 1280, 768), default, "the right panel is at its maximum")
    assertEquals(shown(512, 700, 0), 280, "a small window")

  /** A tab in the background has a window with no width. A limit from it made the right panel small for good. */
  test("a window with no width sets no limit"):
    assertEquals(shown(480, 0, 320), 480)
    assertEquals(shown(480, -1, 320), 480)
    assertEquals(shown(10, 0, 0), min)
