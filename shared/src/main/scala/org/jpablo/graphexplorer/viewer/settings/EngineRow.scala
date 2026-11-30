package org.jpablo.graphexplorer.viewer.settings

import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Layout

/** The Engine row of the Diagram panel (ADR 0004, ADR 0005).
  *
  * The row always offers "Manual". After it, the row offers the engines of Graphviz, or "Automatic" (the layout of
  * the drawer). The rule of `layout` in the registry decides:
  *   - The engines show when the rule applies, or when only the Manual mode suspends it. A pick of an engine then
  *     leaves the Manual mode (Arrange), so the pick has an effect.
  *   - Else "Automatic" shows: Mermaid draws, the 3D view shows, or the source is a Mermaid flowchart, which does not
  *     keep an engine.
  *
  * The row hides only for a diagram with no graph (a structural reason).
  */
object EngineRow:

  /** True when the row offers the engines of Graphviz to the Diagram contexts `contexts`. */
  def offersEngines(contexts: Seq[Context]): Boolean =
    Settings.effect(Kind.Diagram, Layout, contexts).effect match
      case Effect.Applies                  => true
      case Effect.Inactive(_, Fix.Arrange) => true
      case _                               => false

  /** True when the row shows for the Diagram contexts `contexts`. */
  def shows(contexts: Seq[Context]): Boolean =
    !Settings.effect(Kind.Diagram, Layout, contexts).effect.structural

  /** The effect of the row: `Applies` when the row shows, else the structural effect of `layout`. */
  def effect(contexts: Seq[Context]): SelectionEffect =
    if shows(contexts) then SelectionEffect.applies else Settings.effect(Kind.Diagram, Layout, contexts)
