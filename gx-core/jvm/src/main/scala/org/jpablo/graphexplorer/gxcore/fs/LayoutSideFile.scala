package org.jpablo.graphexplorer.gxcore.fs

import org.jpablo.graphexplorer.gxcore.model.DiagramLayout

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*
import scala.util.Using
import scala.util.control.NonFatal

/** The layout side file of a diagram file (ADR 0004), as the desktop finds it (`side_file_of` in
  * `desktop/src-tauri/src/local_files.rs`):
  *
  *   - The file of this build has the full name of the diagram: `arch.dot` has `arch.dot.layout.json`.
  *   - Else the file of an older build has the name of the diagram with no extension: `arch.layout.json`. The desktop
  *     reads it only when no other diagram file in the folder has the same stem, because it can belong to each of them.
  */
object LayoutSideFile:

  /** The extensions of a diagram file (`DIAGRAM_EXTENSIONS` of the desktop). */
  val DiagramExtensions: Set[String] = Set("dot", "gv", "mmd", "mermaid")

  /** The largest side file that the desktop reads (`MAX_LAYOUT_BYTES`). */
  val MaxBytes: Long = 16L * 1024 * 1024

  /** The side file of this build for the diagram at `diagram`. */
  def pathOf(diagram: Path): Path =
    diagram.resolveSibling(diagram.getFileName.toString + DiagramLayout.Suffix)

  /** The side file of an older build for the diagram at `diagram`, when no other diagram file of the folder has the
    * same stem.
    */
  def oldPathOf(diagram: Path): Option[Path] =
    val name = diagram.getFileName.toString
    val stem = stemOf(name)
    val dir  = Option(diagram.getParent).getOrElse(diagram.toAbsolutePath.getParent)
    val shared =
      try
        Using.resource(Files.list(dir)): entries =>
          entries.iterator.asScala.exists: other =>
            val otherName = other.getFileName.toString
            otherName != name && stemOf(otherName) == stem &&
              extensionOf(otherName).exists(DiagramExtensions.contains) && Files.isRegularFile(other)
      catch case NonFatal(_) => true
    Option.unless(shared)(dir.resolve(stem + DiagramLayout.Suffix))

  /** The side file that holds the layout of the diagram at `diagram` now: the file of this build, else the file of an
    * older build. `allowed` checks each path before the read.
    */
  def find(diagram: Path, allowed: Path => Boolean): Option[Path] =
    (Some(pathOf(diagram)) ++ oldPathOf(diagram)).find(p => allowed(p) && Files.isRegularFile(p))

  /** The layout of the diagram at `diagram`. None when it has no side file. A side file that the reader refuses gives
    * the reason.
    */
  def read(diagram: Path, allowed: Path => Boolean): Option[Either[String, DiagramLayout]] =
    find(diagram, allowed).map: file =>
      try
        if Files.size(file) > MaxBytes then Left(s"$file has more than $MaxBytes bytes")
        else DiagramLayout.parse(new String(Files.readAllBytes(file), StandardCharsets.UTF_8)).left.map(why => s"$file: $why")
      catch case NonFatal(e) => Left(s"$file: ${e.getMessage}")

  /** The name with no extension: `arch` for `arch.dot`, and the name itself when it has no dot. */
  private def stemOf(name: String): String =
    val i = name.lastIndexOf('.')
    if i <= 0 then name else name.substring(0, i)

  private def extensionOf(name: String): Option[String] =
    val i = name.lastIndexOf('.')
    Option.when(i > 0 && i < name.length - 1)(name.substring(i + 1).toLowerCase)
