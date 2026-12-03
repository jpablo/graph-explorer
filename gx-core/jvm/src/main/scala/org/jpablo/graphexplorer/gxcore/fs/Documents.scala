package org.jpablo.graphexplorer.gxcore.fs

import org.jpablo.graphexplorer.gxcore.model.ContentHash

import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import scala.util.control.NonFatal

/** A document as it exists on disk right now. */
final case class Document(
    path:       Path,
    text:       String,
    hash:       ContentHash,
    lineEnding: LineEnding
)

enum DocumentError derives CanEqual:
  case NotFound(path: String)
  case NotAFile(path: String)

  /** The write was refused because the caller's baseline is stale. Carries both
    * hashes so the caller can report what changed underneath it, and — the part
    * that matters — the file has NOT been modified (V-01).
    */
  case Conflict(path: String, expected: ContentHash, actual: ContentHash)
  case AlreadyExists(path: String)

  /** `detail` is the text of the exception. */
  case Io(path: String, detail: String)

  /** The error as a text for a message to a person. */
  def message: String = this match
    case NotFound(p)       => s"no such file: $p"
    case NotAFile(p)       => s"not a regular file: $p"
    case AlreadyExists(p)  => s"already exists: $p"
    case Io(p, detail)     => s"$p: $detail"
    case Conflict(p, _, _) => s"conflict on $p"

/** Reading and writing diagram files.
  *
  * Every read and write names UTF-8 explicitly (V-16). Windows reports
  * `windows-1252` as its default charset, so a platform-default decode changes
  * the bytes — and under D1 the bytes are the revision, which would make an
  * accented label look permanently Diverged between a Windows machine and a Mac
  * with nobody having edited anything. P0 confirmed the charset difference on a
  * real runner; this is the guard.
  */
object Documents:

  def read(path: Path): Either[DocumentError, Document] =
    if !Files.exists(path) then Left(DocumentError.NotFound(path.toString))
    else if !Files.isRegularFile(path) then Left(DocumentError.NotAFile(path.toString))
    else
      attempt(path):
        val bytes = Files.readAllBytes(path)
        val text  = String(bytes, StandardCharsets.UTF_8)
        Document(path, text, Hashing.ofBytes(bytes), LineEnding.detect(text))

  /** Hash what is on disk without decoding it. */
  def hashOf(path: Path): Option[ContentHash] =
    try Option.when(Files.isRegularFile(path))(Hashing.ofBytes(Files.readAllBytes(path)))
    catch case NonFatal(_) => None

  /** Conditional write: replace the contents only if the file still hashes to
    * `base`. This is D1's compare-and-swap, and it is the whole of the conflict
    * protocol — no locks, no coordination, and it works between processes that
    * have never heard of each other.
    *
    * The check-then-write window is real but small, and it is strictly better
    * than v1, whose in-memory counter could disagree with the disk indefinitely.
    */
  def write(path: Path, text: String, base: ContentHash): Either[DocumentError, Document] =
    replace(path, base): current =>
      // The EXISTING file's convention, not the incoming text's: preserving it
      // is what keeps a save from changing the document's identity (V-04).
      // The same rule keeps the end of the file: a final newline, or none.
      encode(path, LineEnding.savedOver(current.text, text), current.lineEnding)

  /** [[write]] with no change to the line endings or to the end of the file:
    * the file gets the characters of `text`. A text patch (design D2) uses it,
    * because each character outside the patch must stay the same (law L3),
    * also in a file with mixed line endings.
    */
  def writeExact(path: Path, text: String, base: ContentHash): Either[DocumentError, Document] =
    replace(path, base)(_ => encode(path, text, LineEnding.detect(text)))

  private def replace(path: Path, base: ContentHash)(
      contents: Document => (Document, Array[Byte])
  ): Either[DocumentError, Document] =
    read(path).flatMap: current =>
      if current.hash != base then
        Left(DocumentError.Conflict(path.toString, expected = base, actual = current.hash))
      else
        val (doc, bytes) = contents(current)
        attempt(path)(AtomicFiles.write(path, bytes)).map(_ => doc)

  /** Create a file that does not exist yet. Separate from [[write]] because
    * "I expect nothing here" and "I expect exactly these bytes" are different
    * claims, and conflating them makes an overwrite look like a create.
    *
    * The create never replaces a file. This is also true when a different
    * writer makes the same file at the same time: [[AtomicFiles.create]] does
    * the check and the write in one atomic step. The create that loses gets
    * `AlreadyExists`, and it changes nothing.
    */
  def create(path: Path, text: String, lineEnding: LineEnding = LineEnding.Lf)
      : Either[DocumentError, Document] =
    // This check only makes the usual refusal fast. AtomicFiles.create does
    // the check that closes the race.
    if Files.exists(path) then Left(DocumentError.AlreadyExists(path.toString))
    else
      val (doc, bytes) = encode(path, lineEnding.applyTo(text), lineEnding)
      attempt(path)(AtomicFiles.create(path, bytes)).flatMap: created =>
        Either.cond(created, doc, DocumentError.AlreadyExists(path.toString))

  /** The document of `text`, and its bytes. `text` must already use
    * `lineEnding`. A second `applyTo` can change it: `Lf.applyTo` makes
    * `"\r\r\n"` into `"\r\n"`, and again into `"\n"`.
    */
  private def encode(path: Path, text: String, lineEnding: LineEnding): (Document, Array[Byte]) =
    val bytes = text.getBytes(StandardCharsets.UTF_8) // V-16
    (Document(path, text, Hashing.ofBytes(bytes), lineEnding), bytes)

  private def attempt[A](path: Path)(body: => A): Either[DocumentError, A] =
    try Right(body)
    catch case NonFatal(e) => Left(DocumentError.Io(path.toString, e.toString))
