package org.jpablo.graphexplorer.library

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.gxcore.model.DiagramLayout
import org.jpablo.graphexplorer.viewer.backends.DiagramLanguages
import org.jpablo.graphexplorer.viewer.models.DiagramId
import org.jpablo.graphexplorer.viewer.state.{DiagramSnapshot, ThumbnailView}

/** What the home page and the list of the title bar show about the library (D7.3).
  *
  * Two libraries exist, because the platforms are different. A browser has no
  * files, so the browser library ([[BrowserLibrary]], `localStorage`) keeps the
  * source of each diagram. On the desktop, a diagram is a file, and the
  * library ([[DesktopLibrary]]) is the set of metadata entries that the
  * desktop and `gx` share (ADR 0001).
  *
  * This interface is the part that the two have in common: the list, and what
  * a card shows. It is the one that `BrowserLibrary` already had. Thus the
  * callers use one set of names, and the `localStorage` path runs the same
  * code as before. `BrowserLibrary` satisfies this interface without a change.
  *
  * Every read is SYNCHRONOUS. The desktop's disk access is not, so it keeps an
  * in-memory mirror.
  */
trait LibraryListing:

  def index: Signal[LibraryIndex]

  def indexNow(): LibraryIndex

  /** The source of a diagram, for its thumbnail. */
  def diagramSource(id: DiagramId): Signal[String]

  /** What the thumbnail of a diagram draws besides its source: the parts of its metadata and its layout that change
    * the drawing of the view (ADR 0004). A diagram with no layout, or with a layout that does not load, has the
    * automatic layout.
    */
  def diagramView(id: DiagramId): Signal[ThumbnailView]

  def diagramCardInfo(id: DiagramId, languages: DiagramLanguages): Option[DiagramCardInfo]

  def diagramExists(id: DiagramId): Boolean

  /** Take the diagram out of the library. In the browser, the library is the
    * only copy, so this deletes the diagram. On the desktop, the file stays.
    */
  def deleteDiagram(id: DiagramId): Unit

/** A library that keeps the source of each diagram: the browser library.
  *
  * Only the web app has such a library. The desktop app keeps the source in
  * the file of each diagram.
  */
trait DiagramLibrary extends LibraryListing:

  /** The stored state of one diagram as a `Var`. Each change of the `Var` is
    * written while `syncOwner` lives.
    */
  def createDiagramPersistence(id: DiagramId, initialSource: Option[String])(using syncOwner: Owner): Var[DiagramSnapshot]

  def createEmptyDiagram(name: String): DiagramId

  /** Make a new diagram with its name, its source and its layout (ADR 0004), and write them at once. */
  def createDiagram(name: String, source: String, layout: DiagramLayout = DiagramLayout.empty): DiagramId

  /** A diagram with the source `dot`. With `layout`, the diagram must also have that layout. */
  def findDiagramBySource(dot: String, layout: Option[DiagramLayout] = None): Option[DiagramId]
