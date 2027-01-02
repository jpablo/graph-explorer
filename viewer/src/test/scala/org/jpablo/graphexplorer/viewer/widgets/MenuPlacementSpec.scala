package org.jpablo.graphexplorer.viewer.widgets

import munit.ScalaCheckSuite
import org.jpablo.graphexplorer.viewer.widgets.MenuPlacement.*
import org.scalacheck.Gen
import org.scalacheck.Prop.{forAll, propBoolean}

/** The place of a menu ([[MenuPlacement]]). */
class MenuPlacementSpec extends ScalaCheckSuite:

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message.
  private def same(obtained: Placed, expected: Placed): Unit =
    if obtained != expected then throw AssertionError(s"[MenuPlacementSpec] obtained $obtained, expected $expected")

  private val window = Size(1000, 700)

  test("a menu below its button starts at the left edge of the button"):
    same(
      MenuPlacement(Rect(100, 10, 180, 40), Size(200, 300), window, MenuPlace.below),
      Placed(100, Anchor.FromTop(46), 480)
    )

  test("the end of a menu can follow the right edge of the button"):
    same(
      MenuPlacement(Rect(800, 10, 830, 40), Size(200, 300), window, MenuPlace.belowEnd),
      Placed(630, Anchor.FromTop(46), 480)
    )

  test("a menu that does not fit below goes above, and it keeps its bottom edge at the button"):
    same(
      MenuPlacement(Rect(100, 600, 180, 630), Size(200, 300), window, MenuPlace.below),
      Placed(100, Anchor.FromBottom(111), 480)
    )

  test("a menu that fits on no side goes to the side with more space, and it scrolls"):
    same(
      MenuPlacement(Rect(100, 260, 180, 290), Size(200, 900), Size(1000, 600), MenuPlace.above),
      Placed(100, Anchor.FromTop(296), 296)
    )

  test("a menu near the right edge of the window moves to the left"):
    same(
      MenuPlacement(Rect(900, 10, 980, 40), Size(300, 100), window, MenuPlace.below),
      Placed(692, Anchor.FromTop(46), 480)
    )

  test("a list that starts at its button goes to the right edge of the button when it does not fit"):
    same(
      MenuPlacement(Rect(100, 10, 180, 40), Size(300, 100), window, MenuPlace.belowFit),
      Placed(100, Anchor.FromTop(46), 480)
    )
    same(
      MenuPlacement(Rect(800, 10, 940, 40), Size(300, 100), window, MenuPlace.belowFit),
      Placed(640, Anchor.FromTop(46), 480)
    )

  private val cases =
    for
      width  <- Gen.choose(320.0, 2000.0)
      height <- Gen.choose(240.0, 1400.0)
      left   <- Gen.choose(0.0, width - 30)
      top    <- Gen.choose(0.0, height - 30)
      menuW  <- Gen.choose(40.0, 300.0)
      menuH  <- Gen.choose(20.0, 1600.0)
      side   <- Gen.oneOf(MenuSide.values.toSeq)
      align  <- Gen.oneOf(MenuAlign.values.toSeq)
    yield (Size(width, height), Rect(left, top, left + 30, top + 30), Size(menuW, menuH), MenuPlace(side, align))

  property("a menu stays in the window, and it does not cover its button"):
    forAll(cases): (window, button, menu, place) =>
      val placed = MenuPlacement(button, menu, window, place)
      val height = menu.height.min(placed.maxHeight)
      val (top, bottom) = placed.anchor match
        case Anchor.FromTop(distance)    => (distance, distance + height)
        case Anchor.FromBottom(distance) => (window.height - distance - height, window.height - distance)
      val inside  = placed.left >= margin && placed.left + menu.width <= window.width - margin + 0.001
      val visible = top >= margin - 0.001 && bottom <= window.height - margin + 0.001
      val clear   = top >= button.bottom || bottom <= button.top
      (inside && visible && clear) :| s"$placed for $button, $menu in $window at $place"
