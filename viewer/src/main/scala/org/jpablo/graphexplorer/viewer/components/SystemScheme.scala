package org.jpablo.graphexplorer.viewer.components

import com.raquo.laminar.api.L.*
import org.scalajs.dom

/** The color scheme of the system: light or dark. Only a person who chose no theme gets a theme from it (see
  * [[resolveTheme]]).
  *
  * The page has one value of the scheme for its full life, so the listener has no end.
  */
object SystemScheme:

  private val query   = dom.window.matchMedia("(prefers-color-scheme: dark)")
  private val current = Var(query.matches)

  query.addEventListener("change", (_: dom.Event) => current.set(query.matches))

  /** True on a dark system. The system can change it while the app runs, for example in the evening. */
  val isDark: StrictSignal[Boolean] = current.signal
