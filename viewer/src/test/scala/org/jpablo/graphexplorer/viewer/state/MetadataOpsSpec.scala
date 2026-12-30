package org.jpablo.graphexplorer.viewer.state

import com.raquo.airstream.ownership.Owner
import com.raquo.airstream.state.Var
import com.raquo.laminar.api.L.unsafeWindowOwner
import munit.FunSuite
import org.jpablo.graphexplorer.gxcore.model.DiagramMetadata
import org.jpablo.graphexplorer.viewer.models.{ArrowId, ElementIds, GroupId, NodeId}

/** The typed views of `MetadataOps` over ONE `Var[DiagramMetadata]`.
  *
  * A view parses the `ElementRef` strings, and its setter renders them again.
  * A setter must KEEP each string that the view does not show. A newer `gx` can
  * write a ref kind that this build does not know, and a setter that drops it
  * deletes it on the next edit.
  */
class MetadataOpsSpec extends FunSuite:

  private given Owner = unsafeWindowOwner

  private def opsOver(metadata: DiagramMetadata): MetadataOps = MetadataOps(Var(metadata))

  test("hiddenElements parses each ref kind"):
    val ops = opsOver(DiagramMetadata(hiddenElements = Set("node:a", "arrow:e1", "group:g")))
    assertEquals(ops.hiddenElements.now(), ElementIds(Set(NodeId("a"), ArrowId("e1"), GroupId("g"))))

  test("hiddenElements renders in the ElementRef spelling"):
    val ops = opsOver(DiagramMetadata())
    ops.hiddenElements.set(ElementIds(Set(NodeId("n1"), GroupId("n1"))))
    assertEquals(ops.now().hiddenElements, Set("node:n1", "group:n1"))

  test("hiddenElements keeps a ref that it cannot parse, through an add and a clear"):
    val ops = opsOver(DiagramMetadata(hiddenElements = Set("node:a", "future:x", "node:")))
    assertEquals(ops.hiddenElements.now(), ElementIds(Set(NodeId("a"))), "the view shows only what it parses")
    ops.hiddenElements.update(_ + NodeId("b"))
    assertEquals(ops.now().hiddenElements, Set("node:a", "node:b", "future:x", "node:"))
    ops.hiddenElements.set(ElementIds())
    assertEquals(ops.now().hiddenElements, Set("future:x", "node:"), "a clear removes only what the view shows")

  test("collapsedGroups shows only groups"):
    val ops = opsOver(DiagramMetadata(collapsedGroups = Set("group:g1", "node:a", "future:x")))
    assertEquals(ops.collapsedGroups.now(), Set(GroupId("g1")))

  test("collapsedGroups keeps a non-group ref and an unknown ref through a collapse and an expand"):
    val ops = opsOver(DiagramMetadata(collapsedGroups = Set("group:g1", "node:a", "future:x")))
    ops.collapsedGroups.update(_ + GroupId("g2"))
    assertEquals(ops.now().collapsedGroups, Set("group:g1", "group:g2", "node:a", "future:x"))
    ops.collapsedGroups.set(Set.empty)
    assertEquals(ops.now().collapsedGroups, Set("node:a", "future:x"))

  test("openStacks shows only nodes, and it keeps each other ref"):
    val ops = opsOver(DiagramMetadata(openStacks = Set("node:a", "group:g", "future:x")))
    assertEquals(ops.openStacks.now(), Set(NodeId("a")))
    ops.openStacks.update(_ + NodeId("b"))
    assertEquals(ops.now().openStacks, Set("node:a", "node:b", "group:g", "future:x"))
    ops.openStacks.set(Set.empty)
    assertEquals(ops.now().openStacks, Set("group:g", "future:x"))

  test("autoDetectFormat reads None as on, and a setter writes Some"):
    val ops = opsOver(DiagramMetadata())
    assert(ops.autoDetectFormat.now())
    ops.autoDetectFormat.set(false)
    assertEquals(ops.now().autoDetectFormat, Some(false))
    ops.autoDetectFormat.set(true)
    assertEquals(ops.now().autoDetectFormat, Some(true))

  test("renderer reads None as no selection, and a setter writes the id or None"):
    val ops = opsOver(DiagramMetadata(tags = List("t")))
    assertEquals(ops.renderer.now(), None)
    ops.renderer.set(Some("mermaid"))
    assertEquals(ops.now(), DiagramMetadata(tags = List("t"), renderer = Some("mermaid")))
    ops.renderer.set(None)
    assertEquals(ops.now(), DiagramMetadata(tags = List("t")))

  test("a view writes only its own field"):
    val start = DiagramMetadata(
      hiddenElements = Set("node:a"),
      collapsedGroups = Set("group:g"),
      tags = List("t"),
      notes = "n",
      autoDetectFormat = Some(false)
    )
    val ops = opsOver(start)
    ops.hiddenElements.update(_ + NodeId("b"))
    assertEquals(
      ops.now(),
      start.copy(hiddenElements = Set("node:a", "node:b"))
    )

  test("each view follows a replacement of the whole metadata"):
    val ops = opsOver(DiagramMetadata())
    ops.set(DiagramMetadata(hiddenElements = Set("node:x"), collapsedGroups = Set("group:y"), autoDetectFormat = Some(false)))
    assertEquals(ops.hiddenElements.now(), ElementIds(Set(NodeId("x"))))
    assertEquals(ops.collapsedGroups.now(), Set(GroupId("y")))
    assertEquals(ops.autoDetectFormat.now(), false)

  test("a set of the value that a view already shows changes nothing"):
    // `None` reads as on. A set of `true` must not write `Some(true)`: the
    // write would make a visit look like an edit.
    val ops = opsOver(DiagramMetadata(hiddenElements = Set("node:a")))
    ops.autoDetectFormat.set(true)
    ops.hiddenElements.set(ElementIds(Set(NodeId("a"))))
    assertEquals(ops.now(), DiagramMetadata(hiddenElements = Set("node:a")))

  test("a view reads a replacement of the whole metadata, with no reader of its own"):
    // A `distinct` view whose signal does not run keeps the value of its last
    // read. Thus a replacement from a different writer did not show, and an
    // update then built on the old value and reverted that replacement.
    val ops = opsOver(DiagramMetadata())
    assertEquals(ops.hiddenElements.now(), ElementIds(), "a first read, before the replacement")
    ops.set(DiagramMetadata(hiddenElements = Set("node:a")))
    assertEquals(ops.hiddenElements.now(), ElementIds(Set(NodeId("a"))))
    ops.hiddenElements.update(_ + NodeId("b"))
    assertEquals(ops.now().hiddenElements, Set("node:a", "node:b"), "the update keeps the replacement")

  // ---- tags and notes (the About section of the Diagram panel) ----------------------------

  test("addTag trims the text, and adds it at the end"):
    val ops = opsOver(DiagramMetadata(tags = List("infra")))
    ops.addTag("  draft ")
    assertEquals(ops.now().tags, List("infra", "draft"))

  test("addTag ignores an empty text and a tag that the diagram has"):
    val ops = opsOver(DiagramMetadata(tags = List("infra")))
    ops.addTag("   ")
    ops.addTag(" infra")
    assertEquals(ops.now().tags, List("infra"))

  test("removeTag removes only that tag"):
    val ops = opsOver(DiagramMetadata(tags = List("a", "b", "c")))
    ops.removeTag("b")
    assertEquals(ops.now().tags, List("a", "c"))

  test("notes writes only the notes"):
    val start = DiagramMetadata(hiddenElements = Set("node:a"), tags = List("t"))
    val ops   = opsOver(start)
    ops.notes.set("line 1\nline 2")
    assertEquals(ops.now(), start.copy(notes = "line 1\nline 2"))

  test("the tags and the notes follow a replacement of the whole metadata"):
    val ops = opsOver(DiagramMetadata())
    assertEquals((ops.tags.now(), ops.notes.now()), (Nil, ""), "a first read, before the replacement")
    ops.set(DiagramMetadata(tags = List("gx"), notes = "from gx"))
    assertEquals((ops.tags.now(), ops.notes.now()), (List("gx"), "from gx"))
    ops.addTag("viewer")
    assertEquals(ops.now().tags, List("gx", "viewer"), "the add keeps the replacement")
