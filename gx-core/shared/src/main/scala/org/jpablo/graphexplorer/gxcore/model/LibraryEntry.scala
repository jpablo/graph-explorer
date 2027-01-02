package org.jpablo.graphexplorer.gxcore.model

import scala.deriving.Mirror

import upickle.core.{BufferedValue, Visitor}
import upickle.default.ReadWriter

/** The metadata of one diagram file, in the library (ADR 0001).
  *
  * The file is the only copy of the source. Thus an entry holds no text and no
  * binding. It holds only the canonical path of the file and what Graph
  * Explorer keeps about the file. The library is the set of these entries.
  *
  * `path` is the canonical path of the file, as `FileOrigins.canonicalize`
  * gives it. The store uses it as the key of the entry.
  *
  * `other` holds each key of the entry file that this build does not know,
  * with its value as JSON text. A write gives them back, after the known
  * keys. Thus an older build does not remove the metadata of a later build.
  * A change to an entry must keep `other`: use `copy` on the entry.
  */
final case class LibraryEntry(
    path:      String,
    metadata:  DiagramMetadata,
    createdAt: Long,
    updatedAt: Long,
    other:     Vector[(String, String)] = Vector.empty
) derives CanEqual:

  /** The location of the data source of this diagram: its canonical URI
    * (ADR 0002). The key of the entry is the hash of this text.
    *
    * Each entry is for a file now, so the stored form holds the path, and
    * this value comes from it.
    */
  def location: OriginUri = OriginUri.fromCanonicalPath(path)

object LibraryEntry:

  /** The name of a diagram that has no title: the base name of its file,
    * without the last extension. A name that starts with its only dot (for
    * example `.hidden`) keeps the dot.
    */
  def nameOf(path: String): String =
    val base = path.substring(path.lastIndexWhere(c => c == '/' || c == '\\') + 1)
    base.lastIndexOf('.') match
      case i if i > 0 => base.substring(0, i)
      case _          => base

  /** The text whose SHA-256 is the key of an entry: the canonical `file:` URI
    * of the path.
    *
    * The URI and not the path, because the URI has one spelling for each
    * file. On Windows, `C:\x\a.dot` and `C:/x/a.dot` are the same file, and
    * they give the same URI.
    *
    * The JVM hashes the UTF-8 bytes of this text with `Hashing.ofBytes`. The
    * desktop app does the same (`DesktopIpc.entryNameOf`): its shell gives the
    * canonical path (V-13, `local-protocol/fixtures/canonicalization.json`),
    * this shared function gives the URI, and the shell command `hash_text`
    * gives the SHA-256 (`content-hashes.json`).
    */
  def keySource(canonicalPath: String): String =
    OriginUri.fromCanonicalPath(canonicalPath).value

  /** The shape of an entry on the disk.
    *
    * The shape is an API, because the desktop app reads the same files. The
    * stored form has no defaults, so that upickle writes each key each time.
    * The sets are sorted vectors, so that one entry always gives the same
    * bytes.
    *
    * `renderer`, `extractor`, `locked`, `openStacks`, and `columns` are the
    * fields with a default. An entry from before a field has no key for it, and upickle reads a key
    * that is not there only when the field has a default. Thus the writer
    * leaves a key out when its value is the default, and such an entry has
    * the bytes of before.
    *
    * The stored form has no `name` and no `folder`, because a diagram has
    * neither in the library (CONTEXT.md).
    */
  private final case class Stored(
      path:             String,
      tags:             List[String],
      notes:            String,
      hiddenElements:   Vector[String],
      collapsedGroups:  Vector[String],
      autoDetectFormat: Option[Boolean],
      createdAt:        Long,
      updatedAt:        Long,
      renderer:         Option[String] = None,
      extractor:        Option[String] = None,
      locked:           Boolean = false,
      openStacks:       Vector[String] = Vector.empty,
      columns:          Boolean = false
  ) derives ReadWriter

  /** The keys of [[Stored]]. A read keeps each other key in `other`. */
  private val StoredKeys: Set[String] =
    val m = summon[Mirror.ProductOf[Stored]]
    compiletime.constValueTuple[m.MirroredElemLabels].toList.map(_.toString).toSet

  /** The keys of an older shape. A read drops them, and a write does not give them back. */
  private val LegacyKeys = Set("name", "folder")

  /** The reader reads the whole entry as a `BufferedValue`. Thus each value
    * of an unknown key keeps its exact text, also each digit of a number.
    */
  given ReadWriter[LibraryEntry] =
    // A visitor that builds a `BufferedValue` accepts each sub-value, so the
    // cast to `Any` for the sub-values is safe. upickle does the same.
    val reader = BufferedValue.Builder.map(fromBuffered).asInstanceOf[Visitor[Any, LibraryEntry]]
    new ReadWriter.Delegate[LibraryEntry](reader):
      def write0[V](out: Visitor[?, V], entry: LibraryEntry): V =
        BufferedValue.transform(toBuffered(entry), out)

  private def fromBuffered(value: BufferedValue): LibraryEntry =
    value match
      case obj: BufferedValue.Obj =>
        val fields = JsonText.fields(obj)
        val known  = fields.filter((key, _) => StoredKeys.contains(key))
        val other  = fields.filter((key, _) => !StoredKeys.contains(key) && !LegacyKeys.contains(key))
        val stored = BufferedValue.transform(JsonText.obj(known, Nil), upickle.default.reader[Stored])
        fromStored(stored).copy(other = other.toVector.map((key, json) => key -> JsonText.render(json)))
      // upickle gives the error for a value that is not an object.
      case _ => fromStored(BufferedValue.transform(value, upickle.default.reader[Stored]))

  private def toBuffered(entry: LibraryEntry): BufferedValue =
    upickle.default.writer[Stored].write(BufferedValue.Builder, toStored(entry)) match
      case obj: BufferedValue.Obj => JsonText.obj(JsonText.fields(obj), entry.other)
      case value                  => value

  private def toStored(e: LibraryEntry): Stored =
    val m = e.metadata
    Stored(
      path = e.path,
      tags = m.tags,
      notes = m.notes,
      hiddenElements = m.hiddenElements.toVector.sorted,
      collapsedGroups = m.collapsedGroups.toVector.sorted,
      autoDetectFormat = m.autoDetectFormat,
      createdAt = e.createdAt,
      updatedAt = e.updatedAt,
      renderer = m.renderer,
      extractor = m.extractor,
      locked = m.locked,
      openStacks = m.openStacks.toVector.sorted,
      columns = m.columns
    )

  private def fromStored(s: Stored): LibraryEntry =
    LibraryEntry(
      path = s.path,
      metadata = DiagramMetadata(
        hiddenElements = s.hiddenElements.toSet,
        collapsedGroups = s.collapsedGroups.toSet,
        tags = s.tags,
        notes = s.notes,
        autoDetectFormat = s.autoDetectFormat,
        renderer = s.renderer,
        extractor = s.extractor,
        locked = s.locked,
        openStacks = s.openStacks.toSet,
        columns = s.columns
      ),
      createdAt = s.createdAt,
      updatedAt = s.updatedAt
    )
