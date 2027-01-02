package org.jpablo.graphexplorer.viewer.widgets

/** The side of its button where a menu opens. */
enum MenuSide derives CanEqual:
  case Below, Above

/** The edge of its button that a menu follows. `Fit` is the start, or the end when the menu does not fit at the start. */
enum MenuAlign derives CanEqual:
  case Start, Center, End, Fit

/** The place that a menu wants. The menu goes to the other side when it does not fit there. */
final case class MenuPlace(side: MenuSide, align: MenuAlign) derives CanEqual

object MenuPlace:
  val below       = MenuPlace(MenuSide.Below, MenuAlign.Start)
  val belowEnd    = MenuPlace(MenuSide.Below, MenuAlign.End)
  val above       = MenuPlace(MenuSide.Above, MenuAlign.Start)
  val aboveCenter = MenuPlace(MenuSide.Above, MenuAlign.Center)
  val belowFit    = MenuPlace(MenuSide.Below, MenuAlign.Fit)

/** Where a menu goes in the window. The browser gives the sizes, and this object decides. All values are CSS pixels. */
object MenuPlacement:

  /** The space between the button and the menu. A bar at the bottom has a frame around its buttons, so a menu above its
    * button needs more space.
    */
  def gap(side: MenuSide): Double =
    side match
      case MenuSide.Below => 6
      case MenuSide.Above => 11

  /** The smallest space between the menu and an edge of the window. */
  val margin = 8.0

  /** The largest height of a menu. A longer menu scrolls. A box that is not a menu can have a different one. */
  val tallest = 480.0

  final case class Size(width: Double, height: Double) derives CanEqual

  final case class Rect(left: Double, top: Double, right: Double, bottom: Double) derives CanEqual

  /** The edge of the window that holds the menu. The edge of the menu at the button stays there when the rows change. */
  enum Anchor derives CanEqual:
    case FromTop(distance: Double)
    case FromBottom(distance: Double)

  final case class Placed(left: Double, anchor: Anchor, maxHeight: Double) derives CanEqual

  /** The place of a menu.
    *
    * The menu goes to the side that it wants, if it fits there. Else it goes to the side with more space, and it
    * scrolls. In a window that is too narrow, the start of the menu stays visible.
    *
    * @param button the button of the menu, in the window
    * @param menu   the size of the menu with all its rows
    */
  def apply(button: Rect, menu: Size, window: Size, place: MenuPlace, tallest: Double = tallest): Placed =
    def spaceAt(side: MenuSide): Double =
      val space = side match
        case MenuSide.Below => window.height - button.bottom - gap(side) - margin
        case MenuSide.Above => button.top - gap(side) - margin
      space.max(0)

    val other = place.side match
      case MenuSide.Below => MenuSide.Above
      case MenuSide.Above => MenuSide.Below

    val wanted = menu.height.min(tallest)
    val side   = if spaceAt(place.side) >= wanted || spaceAt(place.side) >= spaceAt(other) then place.side else other

    val atEnd = button.right - menu.width
    val left = place.align match
      case MenuAlign.Start  => button.left
      case MenuAlign.Center => (button.left + button.right - menu.width) / 2
      case MenuAlign.End    => atEnd
      case MenuAlign.Fit    => if button.left + menu.width <= window.width - margin then button.left else atEnd

    Placed(
      left = left.min(window.width - margin - menu.width).max(margin),
      anchor = side match
        case MenuSide.Below => Anchor.FromTop(button.bottom + gap(side))
        case MenuSide.Above => Anchor.FromBottom(window.height - button.top + gap(side))
      ,
      maxHeight = spaceAt(side).min(tallest)
    )
