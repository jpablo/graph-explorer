package org.jpablo.graphexplorer.viewer.components

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.library.Library
import org.jpablo.graphexplorer.viewer.state.ViewerSettings
import org.jpablo.graphexplorer.viewer.utils.Platform
import org.scalajs.dom

/** Preferences on a page that has no diagram of its own: the library page, a board, and a page for an address that shows
  * nothing. The page puts it on its root element.
  *
  * Such a page has no ViewerState, so the window changes the stored settings. It has the same settings as the window on
  * the page of a diagram, also the settings that have an effect only on a diagram. The theme and the canvas pattern
  * belong to the document, so they change here. The page follows the other settings that it shows.
  *
  * @param settings the stored settings of the window. Each control changes one field.
  * @param open     true while the window shows. A page with a settings menu gives its own Var.
  */
def StoredPreferences(
    settings: Var[ViewerSettings],
    setTheme: String => Unit,
    open:     Var[Boolean] = Var(false)
): Modifier[HtmlElement] =
  val canvasPattern: Var[CanvasPattern] =
    settings.zoomLazy(s => CanvasPattern.fromStored(s.canvasPattern))((s, p) =>
      s.copy(canvasPattern = Option.when(p != CanvasPattern.Theme)(p.toString))
    )
  Seq[Modifier[HtmlElement]](
    canvasPattern.signal --> (pattern => CanvasPattern.applyTo(dom.document.documentElement, pattern)),
    // The page of a diagram persists settings through its own Var, so the one we
    // were handed can be stale by now (e.g. a theme picked while viewing a
    // diagram). Refresh from storage so the selector shows the truth and a
    // write from here cannot clobber other settings with stale values.
    onMountCallback(_ => settings.set(Library.readViewerSettings())),
    PreferencesEntry.onRequest(Val(()), Platform.isMac)(_ => open.set(true)),
    PreferencesDialog(
      open = open,
      currentTheme = settings.signal.map(_.currentTheme),
      onSelectTheme = theme =>
        settings.update(_.copy(currentTheme = theme))
        setTheme(resolveTheme(theme, SystemScheme.isDark.now()))
      ,
      promptLabelBeforeNewNode = settings.zoomLazy(_.promptLabelBeforeNewNode)((s, b) => s.copy(promptLabelBeforeNewNode = b)),
      wrapSourceLines = settings.zoomLazy(_.wrapSourceLines)((s, b) => s.copy(wrapSourceLines = b)),
      enable3D = settings.zoomLazy(_.enable3D)((s, b) => s.copy(enable3D = b)),
      mermaidSheet = settings.zoomLazy(_.mermaidSheet)((s, b) => s.copy(mermaidSheet = b)),
      diagramDarkColors = settings.zoomLazy(_.diagramDarkColors)((s, b) => s.copy(diagramDarkColors = b)),
      canvasPattern = canvasPattern
    )
  )
