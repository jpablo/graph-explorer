package org.jpablo.graphexplorer.viewer.utils

import org.scalajs.dom

/** The app menu of macOS, for the specs. The desktop shell sends each item to the page as an event of the window. The
  * names of the events are the names in `desktop/src-tauri/src/menu.rs`.
  */
object AppMenu:

  /** A click on "Settings…", or its key when the page does not take the key. */
  def settings(): Unit = dom.window.dispatchEvent(dom.Event("ge:menu.settings")): Unit
