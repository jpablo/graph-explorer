package org.jpablo.graphexplorer.library

import org.jpablo.graphexplorer.gxcore.model.LibraryEntry

/** The folders that make a path short, as the desktop shell gives them (`diagrams_folder`). The web app has none.
  *
  * The shell gives each path and each folder in its canonical spelling, so a comparison of the text is sufficient.
  *
  * @param diagrams the folder for new diagrams
  * @param home     the home folder of the person
  */
final case class KnownFolders(diagrams: Option[String], home: Option[String]) derives CanEqual

object KnownFolders:
  val none: KnownFolders = KnownFolders(None, None)

/** A file, as the app shows it to a person: the folder and the name of the file.
  *
  * @param path     the full path
  * @param folder   the short text of the folder, with its last separator. It is empty for a file in the folder for new
  *                 diagrams.
  * @param fileName the name of the file, with its extension
  */
final case class ShownFile private (path: String, folder: String, fileName: String) derives CanEqual:

  /** For example `sales/orders.dot`. */
  def text: String = folder + fileName

  /** What the app shows beside `name`, the name of the diagram or of the board. */
  def beside(name: String): FileNote =
    if name == LibraryEntry.nameOf(fileName) then FileNote.NameIsFile(folder, fileName.drop(name.length))
    else FileNote.OtherName(folder, fileName)

object ShownFile:

  /** A path in the folder for new diagrams is relative to that folder. A different path in the home folder starts with
    * `~`. Each other path stays as it is.
    */
  def of(path: String, folders: KnownFolders): ShownFile =
    val short = folders.diagrams
      .flatMap(inside(path, _))
      .orElse(folders.home.flatMap(inside(path, _)).map(rest => s"~${path.charAt(path.length - rest.length - 1)}$rest"))
      .getOrElse(path)
    val (folder, fileName) = short.splitAt(short.lastIndexWhere(isSeparator) + 1)
    ShownFile(path, folder, fileName)

  /** The part of `path` after `folder`, or None for a path that is not in the folder. */
  private def inside(path: String, folder: String): Option[String] =
    val base = folder.reverse.dropWhile(isSeparator).reverse
    Option.when(base.nonEmpty && path.length > base.length + 1 && path.startsWith(base) && isSeparator(path.charAt(base.length)))(
      path.drop(base.length + 1)
    )

  /** The separator is a property of the path that the shell sends, and not of the machine that runs this page. */
  private def isSeparator(c: Char): Boolean = c == '/' || c == '\\'

/** What the app shows beside the name of a diagram or a board, so that the person sees its file.
  *
  * The name and the note together always give the full text of the [[ShownFile]]. Thus two files with the same name
  * look different. The note does not repeat the name.
  */
enum FileNote derives CanEqual:

  /** The name is the name of the file. The note has the two parts that the name does not have. Each one can be empty. */
  case NameIsFile(folder: String, extension: String)

  /** The diagram has a title of its own. The note is the folder and the full name of the file. */
  case OtherName(folder: String, fileName: String)
