package org.jpablo.graphexplorer.library

import munit.FunSuite
import org.jpablo.graphexplorer.gxcore.model.{DiagramLayout, DiagramMetadata, LayoutPoint, LibraryEntry, NodePlace}
import org.jpablo.graphexplorer.viewer.desktop.DesktopDocumentRegistry
import org.jpablo.graphexplorer.viewer.models.{DiagramId, GroupId, NodeId}
import org.jpablo.graphexplorer.viewer.state.{SaveResult, ViewerState, ViewTarget}
import org.jpablo.graphexplorer.viewer.utils.{TestHelpers, Waits}

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js

/** The metadata of a file on the screen: it loads from the entry of the file,
  * each change goes to the entry, and an outside change to the entry shows
  * (ADR 0001, plan §5 phase 3a).
  *
  * A different writer, for example `gx hide <file> a`, can change the entry
  * while the file is open. Before, the viewer adopted only the source. The
  * change did not show, and the viewer kept its old hidden set. The next edit
  * in the viewer then wrote that old set back, and the change from `gx` was
  * lost with no message.
  *
  * The source is different: it saves only with an explicit Save.
  */
class FollowMetadataSpec extends FunSuite with TestHelpers with LoggedChecks:

  def checkPrefix = "FollowMetadataSpec"

  override def munitFixtures = List(mockStorageFixture())

  override def beforeEach(context: BeforeEach): Unit = DesktopDocumentRegistry.reset()

  override def afterEach(context: AfterEach): Unit =
    Library.restoreDefault()
    DesktopDocumentRegistry.reset()
    js.Dynamic.global.window.__TAURI__ = null

  private val path = "/w/a.dot"
  private val text = "digraph G {\n  a -> b\n}"

  /** Open `path` with an entry of `metadata`, and run `body` on the viewer. */
  private def onOpenFile(
      metadata:  DiagramMetadata = DiagramMetadata(),
      inLibrary: Boolean = true,
      other:     Vector[(String, String)] = Vector.empty,
      layout:    Option[String] = None
  )(
      body: (FakeDesktopShell, DesktopLibrary, ViewerState) => Future[Unit]
  ): Future[Unit] =
    val shell = FakeDesktopShell()
    shell.install()
    shell.files(path) = text
    layout.foreach(shell.layouts(path) = _)
    if inLibrary then shell.putEntry(LibraryEntry(path, metadata, createdAt = 1, updatedAt = 1, other = other))
    DesktopLibrary
      .load()
      .flatMap: library =>
        Library.install(library)
        val opened =
          if inLibrary then library.open(DiagramId(shell.keyOf(path))).map(_ => ())
          else Future.successful(DesktopDocumentRegistry.record(path, shell.hash(text), text)).map(_ => ())
        opened.flatMap: _ =>
          val session = DesktopDocumentRegistry.find(path).getOrElse(fail("no session"))
          withGraphvizAsync: graphviz =>
            val state = ViewerState(ViewTarget.File(session.id), graphviz)
            afterMicrotasks(check(state.sourceText.now() == text, s"precondition: the viewer shows the file: ${state.sourceText.now()}"))
              .flatMap(_ => body(shell, library, state))
      .transform: result =>
        Library.restoreDefault()
        shell.uninstall()
        result

  /** `gx` changes the entry of `path`, from a different process. */
  private def gxChanges(shell: FakeDesktopShell, library: DesktopLibrary)(change: DiagramMetadata => DiagramMetadata): Future[Unit] =
    val current = shell.entryOf(path).getOrElse(fail("precondition: the file has an entry"))
    shell.putEntry(current.copy(metadata = change(current.metadata), updatedAt = 2))
    library.refresh().flatMap(_ => afterMicrotasks(()))

  private def writesOf(shell: FakeDesktopShell) = shell.callsOf("library_write").size

  // ------------------------------------------------------------- load

  test("the metadata of a file loads from its entry"):
    onOpenFile(DiagramMetadata(hiddenElements = Set("node:a"), collapsedGroups = Set("group:g"))): (shell, _, state) =>
      Future:
        same(state.hiddenElements.now().nodeIds, Set(NodeId("a")), "the hidden elements of the entry")
        same(state.metadata.now().collapsedGroups, Set("group:g"), "the collapsed groups of the entry")
        same(writesOf(shell), 0, "an open must write nothing")

  // ----------------------------------------------------------- follow

  test("a hide from gx shows in an open viewer of the file"):
    onOpenFile(): (shell, library, state) =>
      gxChanges(shell, library)(_.copy(hiddenElements = Set("node:a"))).map: _ =>
        same(state.hiddenElements.now().nodeIds, Set(NodeId("a")), "the viewer does not show the hide from gx")

  test("a hide from gx survives the next edit of the source in the viewer"):
    onOpenFile(): (shell, library, state) =>
      gxChanges(shell, library)(_.copy(hiddenElements = Set("node:a"))).flatMap: _ =>
        state.replaceSourceDetectingFormat("digraph G {\n  a -> b -> c\n}")
        afterMicrotasks:
          same(shell.entryOf(path).map(_.metadata.hiddenElements), Some(Set("node:a")), "the edit in the viewer reverted the hide from gx")
          same(shell.files.get(path), Some(text), "an edit of the source must not reach the file before a Save")

  test("a tag from gx survives the next hide in the viewer"):
    onOpenFile(): (shell, library, state) =>
      gxChanges(shell, library)(_.copy(tags = List("infra"))).flatMap: _ =>
        state.hiddenElements.add(Set(NodeId("b")))
        afterMicrotasks:
          val saved = shell.entryOf(path).getOrElse(fail("no entry"))
          same(saved.metadata.hiddenElements, Set("node:b"), "the hide of the viewer was not saved")
          same(saved.metadata.tags, List("infra"), "the hide of the viewer erased the tag from gx")

  // Finding 11. `gx tag` writes the entry on the disk, and the mirror does not
  // know it yet: the shell polls each 400 ms, and the refresh needs one more
  // round trip. A hide in the viewer in that window merges onto the OLD entry
  // of the mirror, and `library_write` writes the whole entry. The tag from
  // gx goes away with no message.
  test("a tag from gx that the mirror does not know yet survives the next hide in the viewer"):
    onOpenFile(): (shell, _, state) =>
      val current = shell.entryOf(path).getOrElse(fail("precondition: the file has an entry"))
      // `gx tag` writes the disk. No refresh follows: the poll did not see it.
      shell.putEntry(current.copy(metadata = current.metadata.copy(tags = List("infra")), updatedAt = 2))
      state.hiddenElements.add(Set(NodeId("b")))
      afterMicrotasks(()).flatMap(_ => afterMicrotasks(())).map: _ =>
        val saved = shell.entryOf(path).getOrElse(fail("no entry"))
        same(saved.metadata.hiddenElements, Set("node:b"), "the hide of the viewer was not saved")
        same(saved.metadata.tags, List("infra"), "the hide of the viewer erased the tag that gx wrote on the disk")

  // The same window as above, for a field that the viewer owns. The retry
  // after LIBRARY_CONFLICT read the fresh entry, and then it wrote ALL the
  // owned fields of the viewer onto it. The old hidden set of the viewer
  // removed the hide from gx.
  test("a hide from gx that the mirror does not know yet survives the next collapse in the viewer"):
    onOpenFile(): (shell, _, state) =>
      val current = shell.entryOf(path).getOrElse(fail("precondition: the file has an entry"))
      // `gx hide` writes the disk. No refresh follows: the poll did not see it.
      shell.putEntry(current.copy(metadata = current.metadata.copy(hiddenElements = Set("node:a")), updatedAt = 2))
      state.metadata.collapsedGroups.set(Set(GroupId("g")))
      afterMicrotasks(()).flatMap(_ => afterMicrotasks(())).map: _ =>
        val saved = shell.entryOf(path).getOrElse(fail("no entry"))
        same(saved.metadata.collapsedGroups, Set("group:g"), "the collapse of the viewer was not saved")
        same(saved.metadata.hiddenElements, Set("node:a"), "the collapse of the viewer removed the hide that gx wrote on the disk")

  test("a hide from gx that the mirror does not know yet survives the next hide in the viewer"):
    onOpenFile(): (shell, _, state) =>
      val current = shell.entryOf(path).getOrElse(fail("precondition: the file has an entry"))
      // `gx hide` writes the disk. No refresh follows: the poll did not see it.
      shell.putEntry(current.copy(metadata = current.metadata.copy(hiddenElements = Set("node:a")), updatedAt = 2))
      state.hiddenElements.add(Set(NodeId("b")))
      afterMicrotasks(()).flatMap(_ => afterMicrotasks(())).map: _ =>
        val saved = shell.entryOf(path).getOrElse(fail("no entry"))
        same(saved.metadata.hiddenElements, Set("node:a", "node:b"), "the hide of the viewer removed the hide that gx wrote on the disk")

  test("control: a hide in the viewer with no change from gx writes the entry"):
    // Proof that the tests above do not pass because the viewer writes nothing.
    onOpenFile(): (shell, _, state) =>
      state.hiddenElements.add(Set(NodeId("b")))
      afterMicrotasks:
        same(writesOf(shell), 1, "one hide gives one write")
        same(shell.entryOf(path).map(_.metadata.hiddenElements), Some(Set("node:b")))

  test("a stack that the viewer opens reaches the entry, and a stack that gx opened stays open"):
    onOpenFile(DiagramMetadata(openStacks = Set("node:old"))): (shell, _, state) =>
      val current = shell.entryOf(path).getOrElse(fail("precondition: the file has an entry"))
      shell.putEntry(current.copy(metadata = current.metadata.copy(openStacks = Set("node:old", "node:gx")), updatedAt = 2))
      state.metadata.openStacks.update(_ - NodeId("old") + NodeId("mine"))
      afterMicrotasks(()).flatMap(_ => afterMicrotasks(())).map: _ =>
        same(shell.entryOf(path).map(_.metadata.openStacks), Some(Set("node:gx", "node:mine")))

  test("the columns that the viewer turns on reach the entry, and a later change from gx stays"):
    onOpenFile(): (shell, _, state) =>
      state.metadata.columns.set(true)
      afterMicrotasks(()).flatMap(_ => afterMicrotasks(())).flatMap: _ =>
        same(shell.entryOf(path).map(_.metadata.columns), Some(true))
        val current = shell.entryOf(path).getOrElse(fail("the file has no entry"))
        shell.putEntry(current.copy(metadata = current.metadata.copy(columns = false), updatedAt = 9))
        state.hiddenElements.add(Set(NodeId("b")))
        afterMicrotasks(()).flatMap(_ => afterMicrotasks(())).map: _ =>
          same(shell.entryOf(path).map(_.metadata.columns), Some(false), "a hide in the viewer wrote the old columns again")

  // Review finding. Each change in the viewer made a NEW entry from the path,
  // the metadata, and the times of the old entry. Thus a hide removed each key
  // of the entry that this build does not know, for example a key of a later
  // build. An older build removed `locked` in exactly this way.
  test("a hide in the viewer keeps a key of the entry that this build does not know"):
    val later = Vector("pinned" -> "true", "rev" -> "9007199254740993")
    onOpenFile(other = later): (shell, _, state) =>
      state.hiddenElements.add(Set(NodeId("b")))
      afterMicrotasks:
        same(writesOf(shell), 1, "one hide gives one write")
        val saved = shell.entryOf(path).getOrElse(fail("no entry"))
        same(saved.metadata.hiddenElements, Set("node:b"), "the hide of the viewer was not saved")
        same(saved.other, later, "the hide of the viewer removed the keys of a later build")

  // -------------------------------------- tags and notes from the viewer

  // The About section of the Diagram panel edits the tags and the notes. Before
  // it, the entry owned them, and `applyChange` dropped a change of the viewer.

  test("a tag and a note from the viewer reach the entry, and a new load of the library reads them"):
    onOpenFile(DiagramMetadata(hiddenElements = Set("node:a"))): (shell, _, state) =>
      state.metadata.addTag("infra")
      state.metadata.notes.set("Generated by the build.")
      afterMicrotasks(())
        .flatMap(_ => afterMicrotasks(()))
        .flatMap: _ =>
          val saved = shell.entryOf(path).getOrElse(fail("no entry"))
          same(saved.metadata.tags, List("infra"), "the tag of the viewer did not reach the entry")
          same(saved.metadata.notes, "Generated by the build.", "the note of the viewer did not reach the entry")
          same(saved.metadata.hiddenElements, Set("node:a"), "the tag of the viewer changed the hidden elements")
          // A reload of the app: a new mirror reads the entry from the disk.
          DesktopLibrary.load()
        .map: reloaded =>
          val back = reloaded.metadataOf(path).getOrElse(fail("no entry after a reload"))
          same((back.tags, back.notes), (List("infra"), "Generated by the build."), "the reload lost the tag or the note")

  test("a tag from gx that the mirror does not know yet survives a tag and a note from the viewer"):
    onOpenFile(DiagramMetadata(tags = List("old"))): (shell, _, state) =>
      val current = shell.entryOf(path).getOrElse(fail("precondition: the file has an entry"))
      // `gx tag` writes the disk. No refresh follows: the poll did not see it.
      shell.putEntry(current.copy(metadata = current.metadata.copy(tags = List("old", "gx")), updatedAt = 2))
      state.metadata.addTag("viewer")
      afterMicrotasks(()).flatMap(_ => afterMicrotasks(())).map: _ =>
        val saved = shell.entryOf(path).getOrElse(fail("no entry"))
        same(saved.metadata.tags, List("old", "gx", "viewer"), "the tag of the viewer removed the tag that gx wrote on the disk")

  test("a tag that the viewer removes goes, and a tag from gx stays"):
    onOpenFile(DiagramMetadata(tags = List("a", "b"))): (shell, library, state) =>
      gxChanges(shell, library)(m => m.copy(tags = m.tags :+ "gx")).flatMap: _ =>
        same(state.metadata.tags.now(), List("a", "b", "gx"), "the viewer does not show the tag from gx")
        state.metadata.removeTag("a")
        afterMicrotasks:
          same(shell.entryOf(path).map(_.metadata.tags), Some(List("b", "gx")))

  test("a note from gx shows in the viewer, and a hide in the viewer keeps it"):
    onOpenFile(): (shell, library, state) =>
      gxChanges(shell, library)(_.copy(notes = "from gx")).flatMap: _ =>
        same(state.metadata.notes.now(), "from gx", "the viewer does not show the note from gx")
        state.hiddenElements.add(Set(NodeId("b")))
        afterMicrotasks:
          same(shell.entryOf(path).map(_.metadata.notes), Some("from gx"), "the hide of the viewer erased the note from gx")

  // ------------------------------------------------- a file with no entry

  test("a file with no entry gets one on its first change, and an open alone writes nothing"):
    onOpenFile(inLibrary = false): (shell, library, state) =>
      afterMicrotasks(same(writesOf(shell), 0, "an open of a file must not put it in the library"))
        .flatMap: _ =>
          state.hiddenElements.add(Set(NodeId("b")))
          // The key of the path comes from the shell, so the write is async.
          afterMicrotasks(()).flatMap(_ => afterMicrotasks(()))
        .map: _ =>
          same(shell.entryOf(path).map(_.metadata.hiddenElements), Some(Set("node:b")), "the first change did not make the entry")
          check(library.diagramExists(DiagramId(shell.keyOf(path))), "the file is not in the library after its first change")

  // Finding 10. `gx remove` of a file that is open. The mirror drops the
  // entry, and `external` sends nothing (it takes only `Some`), so the viewer
  // keeps its hidden set. The next keystroke goes through the sync to
  // `writeMetadata`. `putMetadata` finds no entry and a hidden set that is not
  // empty, and it writes a new entry: the file is in the library again.
  test("a gx remove of an open file is not undone by the next edit of the source"):
    onOpenFile(DiagramMetadata(hiddenElements = Set("node:a"))): (shell, library, state) =>
      // `gx remove` deletes the entry, and the poll of the shell sees it.
      shell.entries.remove(shell.entryNameOf(path))
      library
        .refresh()
        .flatMap(_ => afterMicrotasks(()))
        .flatMap: _ =>
          check(!library.diagramExists(DiagramId(shell.keyOf(path))), "precondition: the mirror dropped the entry")
          state.replaceSourceDetectingFormat("digraph G {\n  a -> b -> c\n}")
          afterMicrotasks(()).flatMap(_ => afterMicrotasks(()))
        .map: _ =>
          same(shell.entryOf(path).map(_.metadata.hiddenElements), None, "an edit of the source put the removed file back in the library")
          same(writesOf(shell), 0, "an edit of the source wrote an entry")

  // Related to finding 12. An old entry has a path that is not canonical:
  // `/tmp/...`, which macOS spells `/private/tmp/...`. The session of the file
  // has the canonical path, and `openPath` gave that path the key of the OLD
  // path in the `keys` cache. The viewer then writes its metadata to the old
  // entry, and not to the entry that gx uses for the file.
  test("a viewer of an entry with a non-canonical path writes to the key of the canonical path"):
    val shell = FakeDesktopShell()
    shell.install()
    shell.canonical = p => if p.startsWith("/tmp/") then "/private" + p else p
    val oldPath   = "/tmp/w/a.dot"
    val canonical = "/private/tmp/w/a.dot"
    shell.files(canonical) = text
    shell.putEntry(LibraryEntry(oldPath, DiagramMetadata(tags = List("infra"), hiddenElements = Set("node:a")), createdAt = 1, updatedAt = 1))
    DesktopLibrary
      .load()
      .flatMap: library =>
        Library.install(library)
        library.open(DiagramId(shell.keyOf(oldPath))).flatMap: _ =>
          val session = DesktopDocumentRegistry.find(canonical).getOrElse(fail("no session for the canonical path"))
          withGraphvizAsync: graphviz =>
            val state = ViewerState(ViewTarget.File(session.id), graphviz)
            afterMicrotasks(())
              .flatMap: _ =>
                same(state.hiddenElements.now().nodeIds, Set(NodeId("a")), "the viewer did not get the metadata of the old entry")
                state.hiddenElements.add(Set(NodeId("b")))
                afterMicrotasks(()).flatMap(_ => afterMicrotasks(()))
              .map: _ =>
                val saved = shell.entryOf(canonical)
                same(
                  saved.map(_.metadata.hiddenElements),
                  Some(Set("node:a", "node:b")),
                  s"the hide of the viewer did not go to the key of the canonical path. The old entry: ${shell.entryOf(oldPath)}"
                )
                same(saved.map(_.metadata.tags), Some(List("infra")), "the entry of the canonical path lost the tag of the old entry")
                same(shell.entryOf(oldPath), None, "the old entry is still there")
      .transform: result =>
        Library.restoreDefault()
        shell.uninstall()
        result

  // ------------------------------------------------------------- rename

  test("a rename in the viewer moves the file and its metadata, and the next hide goes to the new entry"):
    onOpenFile(DiagramMetadata(hiddenElements = Set("node:a"))): (shell, _, state) =>
      val title = state.displayTitle.observe(using state.owner)
      state
        .rename("b")
        .flatMap(_ => afterMicrotasks(()))
        .map: _ =>
          same(title.now(), "b", "the title does not follow the new file name")
          same(state.hiddenElements.now().nodeIds, Set(NodeId("a")), "the rename lost the metadata on the screen")
          state.hiddenElements.add(Set(NodeId("b")))
        .flatMap(_ => afterMicrotasks(()))
        .map: _ =>
          same(shell.entryOf("/w/b.dot").map(_.metadata.hiddenElements), Some(Set("node:a", "node:b")))
          same(shell.entryOf(path), None, "the old entry is still there")

  test("a rename in the viewer to a name that exists is refused, and the person sees why"):
    onOpenFile(): (shell, _, state) =>
      shell.files("/w/b.dot") = "digraph { b }"
      val errors = scala.collection.mutable.Buffer.empty[String]
      state.errorBus.events.foreach(errors += _)(using state.owner)
      state.rename("b").map: _ =>
        check(errors.exists(_.contains("exists")), s"no refusal for the person: $errors")
        same(shell.files.get(path), Some(text))
        same(shell.files.get("/w/b.dot"), Some("digraph { b }"))

  // B1, found on 2026-11-28. A rename moved only the diagram file. The side file of the layout stayed under the old
  // name, so the renamed diagram opened with no layout, and a later file with the old name took the layout.
  test("a rename in the viewer moves the side file of the layout, and a later save of the layout has no conflict"):
    val stored = DiagramLayout(nodes = Map("a" -> NodePlace(0, 0), "b" -> NodePlace(100, 50)))
    val onDisk = DiagramLayout.render(stored)
    onOpenFile(layout = Some(onDisk)): (shell, _, state) =>
      val errors = scala.collection.mutable.Buffer.empty[String]
      state.errorBus.events.foreach(errors += _)(using state.owner)
      for
        _ <- Waits.settle(state.layout.now() == stored, 5000)
        _ = same(state.layout.now(), stored, "precondition: the view did not read the side file")
        _ <- state.rename("b").flatMap(_ => afterMicrotasks(()))
        _ = same(errors.toList, Nil, "the rename gave an error")
        _ = same(shell.layouts.get("/w/b.dot"), Some(onDisk), "the side file did not move with the diagram")
        _ = same(shell.layouts.get(path), None, "the side file stays under the old name")
        _ = same(state.layoutIsDirty, false, "the rename made the layout dirty")
        _ = state.history.markGesture()
        _ = state.placeNodes(Map(NodeId("a") -> LayoutPoint(9, 9)))
        result <- state.save()
      yield
        same(result, SaveResult.Saved, "the save of the layout after the rename")
        same(
          shell.layouts.get("/w/b.dot").map(DiagramLayout.parse),
          Some(Right(state.layout.now())),
          "the save did not write the side file of the new name"
        )
        same(shell.layouts.get(path), None, "the save wrote a side file under the old name")

  test("a rename in the viewer to a name with a side file is refused, and the person sees why"):
    onOpenFile(layout = Some("{\"version\": 1}")): (shell, _, state) =>
      shell.layouts("/w/b.dot") = "{\"version\": 1, \"manual\": true}"
      val errors = scala.collection.mutable.Buffer.empty[String]
      state.errorBus.events.foreach(errors += _)(using state.owner)
      state.rename("b").map: _ =>
        check(errors.exists(_.contains("layout file")), s"no refusal for the person: $errors")
        same(shell.files.get(path), Some(text), "the refused rename moved the diagram")
        same(shell.files.get("/w/b.dot"), None, "the refused rename made the new file")
        same(shell.layouts.get(path), Some("{\"version\": 1}"), "the refused rename moved the side file")

  // ------------------------------------------------------------- source

  test("the source of a file saves only with an explicit Save"):
    onOpenFile(): (shell, _, state) =>
      state.replaceSourceDetectingFormat("digraph G {\n  a -> c\n}")
      afterMicrotasks(())
        .flatMap: _ =>
          same(shell.callsOf("save_document").size, 0, "an edit wrote the file")
          state.save()
        .map: result =>
          same(result, SaveResult.Saved)
          same(shell.files.get(path), Some("digraph G {\n  a -> c\n}"), "Save did not write the file")
