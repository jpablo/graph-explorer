package org.jpablo.graphexplorer.viewer.state

import munit.ScalaCheckSuite
import org.jpablo.graphexplorer.viewer.state.CanvasTransform.{CardGapPx, FitMarginsPx, MinClearZoom, fit, fitClearOf, onScreen}
import org.jpablo.graphexplorer.viewer.utils.BBox
import org.scalacheck.{Gen, Prop}
import org.scalacheck.Prop.{forAll, propBoolean}

/** A fit keeps the drawing clear of the open legend card, at the bottom-right corner of the canvas. */
class FitClearOfCardSpec extends ScalaCheckSuite:

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  private def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[FitClearOfCardSpec] $clue")

  private given CanEqual[BBox, BBox] = CanEqual.derived

  /** The canvas of the app at a window of 1520 px with the right panel open, and the card of the call graph. */
  private val boxW = 943.0
  private val boxH = 900.0
  private val card = BBox(boxW - 8 - 288, boxH - 56 - 250, 288, 250)

  /** The gap between the two boxes on the axis that separates them. It is negative when they overlap. */
  private def gapBetween(a: BBox, b: BBox): Double =
    Seq(b.x - (a.x + a.width), a.x - (b.x + b.width), b.y - (a.y + a.height), a.y - (b.y + b.height)).max

  private def isClear(drawn: BBox, card: BBox): Boolean = gapBetween(drawn, card) >= CardGapPx - 0.1

  /** The box on the screen of a drawing of `w` x `h` user units that fills its viewBox. */
  private def shown(w: Double, h: Double, card: Option[BBox], mode: FitMode = FitMode.Page, maxZoom: Double = Double.PositiveInfinity) =
    val d = BBox(0, 0, w, h)
    onScreen(fitClearOf(card, mode, boxW, boxH, d, d, maxZoom), boxW, boxH, d, d)

  private def isNear(a: Double, b: Double): Boolean = (a - b).abs < 0.1

  test("onScreen gives the place of a plain fit: a wide drawing touches the left margin and the right margin"):
    val s = shown(2000, 500, card = None)
    check(isNear(s.x, FitMarginsPx.left) && isNear(s.x + s.width, boxW - FitMarginsPx.right), s"the drawing is at $s")
    val centerY = (FitMarginsPx.top + boxH - FitMarginsPx.bottom) / 2
    check(isNear(s.y + s.height / 2, centerY), s"the center of the drawing is not at $centerY: $s")

  test("a drawing that the card does not touch keeps the plain fit"):
    check(shown(2000, 500, Some(card)) == shown(2000, 500, None), "a wide, low drawing moved")

  test("a tall drawing goes to the left of the card with no smaller scale"):
    val (plain, s) = (shown(700, 1000, None), shown(700, 1000, Some(card)))
    check(!isClear(plain, card), s"precondition: the plain fit is clear: $plain")
    check(isClear(s, card), s"the drawing is under the card: $s")
    check(s.x + s.width <= card.x, s"the drawing is not at the left of the card: $s")

  test("a wide drawing goes above the card, because that space gives the larger scale"):
    val (plain, s) = (shown(1000, 800, None), shown(1000, 800, Some(card)))
    check(!isClear(plain, card), s"precondition: the plain fit is clear: $plain")
    check(isClear(s, card), s"the drawing is under the card: $s")
    check(s.y + s.height <= card.y, s"the drawing is not above the card: $s")
    // The space at the left of the card gives a smaller scale.
    val leftScale = (card.x - CardGapPx - FitMarginsPx.left) / 1000
    check(s.width / 1000 > leftScale, s"the scale ${s.width / 1000} is not larger than $leftScale")

  test("Fit width of a drawing that is higher than the canvas uses the width at the left of the card"):
    val s = shown(1000, 3000, Some(card), FitMode.Width)
    check(isNear(s.x, FitMarginsPx.left) && isNear(s.x + s.width, card.x - CardGapPx), s"the drawing is at $s")

  test("Fit height of a drawing that is wider than the canvas uses the height above the card"):
    val s = shown(3000, 1000, Some(card), FitMode.Height)
    check(isNear(s.y, FitMarginsPx.top) && isNear(s.y + s.height, card.y - CardGapPx), s"the drawing is at $s")

  test("Fit height keeps the plain fit when the space above the card makes the drawing smaller than Fit does"):
    val high = BBox(card.x, 330, card.width, boxH - 56 - 330)
    val (fit, plain, s) = (shown(1200, 1000, Some(high)), shown(1200, 1000, None, FitMode.Height), shown(1200, 1000, Some(high), FitMode.Height))
    check(fit.height > high.y - FitMarginsPx.top - CardGapPx, s"precondition: Fit is smaller than the space above the card: $fit")
    check(s == plain, s"the drawing is at $s, not at $plain")

  test("a drawing at the left of the card can have less than half of the scale on a narrow canvas"):
    val narrow = BBox(277, 68, 288, 513)
    val d      = BBox(0, 0, 1000, 750)
    val s      = onScreen(fitClearOf(Some(narrow), FitMode.Page, 573, 681, d, d), 573, 681, d, d)
    check(isClear(s, narrow), s"the drawing is under the card: $s")

  test("a card that leaves almost no space does not change the fit"):
    val large = BBox(60, 60, boxW - 68, boxH - 116)
    check(shown(1000, 800, Some(large)) == shown(1000, 800, None), "the drawing got very small")

  // The boxes of real pages, and some very small ones.
  private val genCase =
    for
      w     <- Gen.choose(200.0, 2500.0)
      h     <- Gen.choose(150.0, 1500.0)
      cardW <- Gen.choose(50.0, 288.0)
      cardH <- Gen.choose(40.0, 800.0)
      dw    <- Gen.choose(1.0, 5000.0)
      dh    <- Gen.choose(1.0, 5000.0)
      pad   <- Gen.choose(0.0, 100.0)
      mode  <- Gen.oneOf(FitMode.values.toSeq)
      max   <- Gen.oneOf(Gen.const(Double.PositiveInfinity), Gen.choose(0.1, 5.0))
    yield (w, h, BBox(w - 8 - cardW, h - 56 - cardH, cardW, cardH), BBox(-pad, -pad, dw + 2 * pad, dh + 2 * pad), BBox(0, 0, dw, dh), mode, max)

  /** The law of [[fitClearOf]] with a card: the fit is clear of the card, or it is the plain fit. */
  private def clearOrPlain(w: Double, h: Double, card: BBox, viewBox: BBox, drawing: BBox, mode: FitMode, max: Double): Prop =
    val plain  = fit(mode, w, h, viewBox, drawing, maxZoom = max)
    val result = fitClearOf(Some(card), mode, w, h, viewBox, drawing, max)
    val drawn  = onScreen(result, w, h, viewBox, drawing)
    (result == plain || isClear(drawn, card)) :| s"the drawing is at $drawn" &&
    (result.zoom <= plain.zoom * (1 + 1e-9)) :| "the fit is larger than the plain fit" &&
    (result.zoom >= plain.zoom * MinClearZoom * (1 - 1e-6)) :| "the drawing is too small" &&
    (result.zoom >= fitClearOf(Some(card), FitMode.Page, w, h, viewBox, drawing, max).zoom * (1 - 1e-6)) :| "the drawing is smaller than after Fit" &&
    // This clause does not use `isClear`. Its tolerance of 0.1 px is larger than the tolerance of `fitClearOf`.
    // Thus `isClear` accepts a plain fit that `fitClearOf` correctly moves. A plain fit with the full gap stays.
    (gapBetween(onScreen(plain, w, h, viewBox, drawing), card) < CardGapPx || result == plain) :| "a clear drawing moved"

  property("the fit is clear of the card, or it is the plain fit"):
    forAll(genCase): (w, h, card, viewBox, drawing, mode, max) =>
      clearOrPlain(w, h, card, viewBox, drawing, mode, max)

  // A random run found this input. Its plain fit is 15.9 px to 15.99 px from the card.
  test("the law of the fit holds for a plain fit with a gap a little smaller than the full gap"):
    val (w, h)  = (962.9297645584429, 361.87975584619187)
    val card    = BBox(868.3552113557314, -300.3183761937606, 86.57455320271148, 606.1981320399525)
    val viewBox = BBox(-25.154487996358366, -25.154487996358366, 2124.240777665041, 3236.2770101723754)
    val drawing = BBox(0, 0, 2073.9318016723246, 3185.968034179659)
    val max     = 3.1992010739671177
    val gap     = gapBetween(onScreen(fit(FitMode.Width, w, h, viewBox, drawing, maxZoom = max), w, h, viewBox, drawing), card)
    check(gap > CardGapPx - 0.1 && gap < CardGapPx - 0.01, s"precondition: the gap of the plain fit is $gap")
    val result = clearOrPlain(w, h, card, viewBox, drawing, FitMode.Width, max)(Gen.Parameters.default)
    check(result.success, s"the law does not hold: ${result.labels.mkString(", ")}")

  property("a drawing after Fit ends above the bottom margin of the bars, with a card and with no card"):
    forAll(genCase, Gen.choose(56.0, 140.0), Gen.oneOf(true, false)): (c, bottom, open) =>
      val (w, h, card, viewBox, drawing, _, max) = c
      val margins = FitMarginsPx.copy(bottom = bottom)
      val result  = fitClearOf(Option.when(open)(card), FitMode.Page, w, h, viewBox, drawing, max, margins)
      val drawn   = onScreen(result, w, h, viewBox, drawing)
      // A canvas that is lower than its margins has no space for a drawing.
      (h > FitMarginsPx.top + bottom + 1) ==> ((drawn.y + drawn.height <= h - bottom + 0.1) :| s"the drawing is at $drawn")

  property("with no card, the fit is the plain fit"):
    forAll(genCase): (w, h, _, viewBox, drawing, mode, max) =>
      fitClearOf(None, mode, w, h, viewBox, drawing, max) == fit(mode, w, h, viewBox, drawing, maxZoom = max)
