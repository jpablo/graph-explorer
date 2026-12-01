package org.jpablo.graphexplorer.viewer.models

/** The port of one arrow end. A port has two parts:
  *
  *   - the cell: a field of a record (`<f1>`) or the `port` of an HTML table cell,
  *   - the compass point: `n`, `ne`, `e`, `se`, `s`, `sw`, `w`, `nw`, `c` or `_`.
  *
  * Each part is optional. The DOT text of a port is `cell:compass`, `cell` or `compass`. Graphviz cuts the text at the
  * first `:` (`chkPort` in `lib/common/utils.c`). A text with no `:` is one token: it is a compass point when it is a
  * compass name, else it is a cell.
  */
final case class ArrowPort(cell: Option[String], compass: Option[String]) derives CanEqual:

  /** The DOT text of the port, or `None` when the port has no part. */
  def render: Option[String] =
    (cell, compass) match
      case (Some(c), Some(cp)) => Some(s"$c:$cp")
      case (Some(c), None)     => Some(c)
      case (None, Some(cp))    => Some(cp)
      case (None, None)        => None

  def isEmpty: Boolean = cell.isEmpty && compass.isEmpty

  /** True when an arrow end at this port has its tip at the port, and not on the border of its node. A bare `c` is
    * the center: Graphviz then cuts the arrow at the border, as with no port.
    */
  def holdsTip: Boolean = !isEmpty && this != ArrowPort(None, Some("c"))

object ArrowPort:

  val none: ArrowPort = ArrowPort(None, None)

  /** The compass names that Graphviz knows (`compassPort` in `lib/common/shapes.c`). */
  val compassNames: Set[String] = Set("n", "ne", "e", "se", "s", "sw", "w", "nw", "c", "_")

  def isCompass(token: String): Boolean = compassNames.contains(token)

  /** The port of a DOT port text. An empty part is no part. */
  def parse(text: String): ArrowPort =
    text.indexOf(':') match
      case -1 =>
        if isCompass(text) then ArrowPort(None, Some(text))
        else ArrowPort(Some(text).filter(_.nonEmpty), None)
      case i =>
        ArrowPort(Some(text.take(i)).filter(_.nonEmpty), Some(text.drop(i + 1)).filter(_.nonEmpty))

  def parse(text: Option[String]): ArrowPort = text.fold(none)(parse)
