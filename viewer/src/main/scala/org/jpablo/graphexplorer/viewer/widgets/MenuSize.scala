package org.jpablo.graphexplorer.viewer.widgets

/** The size of a long menu panel: the toolbar menus Add, Select and Actions, and the ⌘K palette.
  *
  * All of them use the same width and the same maximum height. A longer list scrolls. The maximum height also keeps
  * the panel inside a small window: `100dvh - 5rem` leaves space for the toolbar above the panel.
  *
  * Tailwind finds the classes in the source text, so each class is a full literal here.
  */
object MenuSize:

  /** The width. With `w-48`, many rows used two lines, and the shortcut keys went past the right edge. */
  val width = "w-72"

  /** The maximum height: 28rem, or less in a small window. */
  val maxHeight = "max-h-[min(28rem,calc(100dvh-5rem))]"

  /** The classes of a panel that holds a menu. */
  val panel = s"$width $maxHeight overflow-y-auto"

  /** The classes of a panel that is the daisyUI `menu` itself. A `menu` is a flex container that can wrap. With a
    * maximum height, it put the rows that did not fit into a second column. `flex-nowrap` keeps one column.
    */
  val menu = s"$panel flex-nowrap"

  /** The classes of a menu that opens above the bar at the bottom of the canvas. Its height leaves space for that bar
    * and for the title bar.
    */
  val menuAbove = s"$width max-h-[min(28rem,calc(100dvh-8rem))] overflow-y-auto flex-nowrap"
