package org.jpablo.graphexplorer.library

import com.raquo.laminar.api.L.*

/** The elements that show a [[FileNote]]. A card, a row, the title of the editor and the bar of a board use them, so a
  * file looks the same in each place.
  *
  * The styles cut a long path at the start of its folder. Thus the name of the file stays readable, and also the folder
  * next to it.
  */
private[graphexplorer] object FileText:

  /** The quiet line under a name, or None when the name already says all. The full path shows under the pointer. */
  def line(file: ShownFile, name: String): Option[HtmlElement] =
    file.beside(name) match
      case FileNote.NameIsFile("", _)           => None
      case FileNote.NameIsFile(folder, _)       => Some(path(file, folder, ""))
      case FileNote.OtherName(folder, fileName) => Some(path(file, folder, fileName))

  /** The quiet text at the end of a name that is the name of the file: the extension. */
  def afterName(file: ShownFile, name: String): Option[HtmlElement] =
    file.beside(name) match
      case FileNote.NameIsFile(_, extension) => Option.when(extension.nonEmpty)(span(cls := "gx-path-extension", extension))
      case _: FileNote.OtherName             => None

  /** For a name with its file on the same line: the folder before a name that is the name of the file. */
  def beforeTitle(file: ShownFile, name: String): Option[HtmlElement] =
    file.beside(name) match
      case FileNote.NameIsFile(folder, _) => Option.when(folder.nonEmpty)(path(file, folder, ""))
      case _: FileNote.OtherName          => None

  /** For a name with its file on the same line: the path after a name that is a title. */
  def afterTitle(file: ShownFile, name: String): Option[HtmlElement] =
    file.beside(name) match
      case FileNote.OtherName(folder, fileName) => Some(path(file, folder, fileName))
      case _: FileNote.NameIsFile               => None

  private def path(file: ShownFile, folder: String, fileName: String): HtmlElement =
    span(
      cls   := "gx-path",
      title := file.path,
      Option.when(folder.nonEmpty)(span(cls := "gx-path-folder", folder)),
      Option.when(fileName.nonEmpty)(span(cls := "gx-path-file", fileName))
    )
