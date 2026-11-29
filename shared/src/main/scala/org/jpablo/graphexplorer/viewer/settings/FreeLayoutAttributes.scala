package org.jpablo.graphexplorer.viewer.settings

import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Layout

/** The graph attributes that the free layout changes in the text for the render (ADR 0004).
  *
  * `FreeLayout` (gx-core) reads these lists when it draws a diagram in the Manual mode, and the rules of the Manual
  * mode (ADR 0005) read the same lists. Thus the list that changes the drawing is the list that drives the UI. See
  * `FreeLayout` for the reason of each value.
  */
object FreeLayoutAttributes:

  /** The engine of the free layout. */
  val engine: Layout = Layout.neato

  /** The graph attributes of the free layout. They replace the same attributes of the source. */
  val replaced: Vector[(String, String)] =
    Vector("layout" -> engine.toString, "inputscale" -> "72", "splines" -> "true", "overlap" -> "true")

  /** The graph attributes of the source that the free layout drops. They move the pinned nodes, or they turn the
    * drawing.
    */
  val dropped: Set[String] =
    Set("ratio", "normalize", "scale", "mode", "dimen", "dim", "rotate", "landscape", "orientation")

  /** The reason of a setting that the free layout replaces (ADR 0005). */
  def replacedReason(id: String): String = id match
    case "layout"  => "The Manual mode uses its own engine."
    case "splines" => "The Manual mode routes each arrow around the nodes."
    case _         => "The Manual mode replaces this setting with its own value."

  /** The reason of a setting that the free layout drops. */
  val droppedReason: String = "The Manual mode ignores this setting, because it moves the placed nodes."

  /** The graph attributes of the text for the render, from the graph attributes of the source. */
  def forRender(source: Seq[(String, String)]): Seq[(String, String)] =
    val replacedKeys = replaced.map(_._1).toSet
    source.filterNot((k, _) => dropped.contains(k) || replacedKeys.contains(k)) ++ replaced
