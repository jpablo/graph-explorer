package org.jpablo.graphexplorer.viewer.hub

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path, Paths}
import scala.jdk.CollectionConverters.*

/** The corpus of real class diagrams for the hub spike. The tests run from the root of the repository. */
object HubCorpus:
  val root: Path = Paths.get("shared/.jvm/src/test/resources/hub/corpus")

  /** The files of `lang` (`mermaid` or `plantuml`) with the extension `ext`, by name. */
  def files(lang: String, ext: String, sub: String = ""): Vector[Path] =
    val dir = root.resolve(lang).resolve(sub)
    if !Files.isDirectory(dir) then Vector.empty
    else
      Files.list(dir).iterator.asScala.filter(_.getFileName.toString.endsWith(ext)).toVector.sortBy(_.getFileName.toString)

  def read(p: Path): String = String(Files.readAllBytes(p), UTF_8)

  def write(p: Path, text: String): Unit =
    Files.createDirectories(p.getParent)
    Files.write(p, text.getBytes(UTF_8))

  def name(p: Path): String = p.getFileName.toString.replaceAll("""\.[^.]+$""", "")

  /** The file next to `p` with the extension `ext` in place of its extension. */
  def sibling(p: Path, ext: String): Path = p.resolveSibling(name(p) + ext)

  /** A file in the target folder, for the actual output of a golden test. */
  def actual(name: String): Path = Paths.get("shared/.jvm/target/hub").resolve(name)
