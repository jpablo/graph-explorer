package org.jpablo.graphexplorer.viewer.state

import munit.FunSuite
import org.jpablo.graphexplorer.library.{Library, SortOption}
import org.jpablo.graphexplorer.viewer.backends.DiagramFormat
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.utils.TestHelpers
import org.jpablo.graphexplorer.viewer.models.DiagramId
import upickle.default.{read, write}

import scala.concurrent.ExecutionContext.Implicits.global

class PersistenceSpec extends FunSuite with TestHelpers:

  override def munitFixtures = List(mockStorageFixture())

  def storedDiagramKey(diagramId: DiagramId): String =
    s"[StoredString]graph-explorer.project.${diagramId.value}"

  test("Adding a node with smart connection should store the diagram in localStorage") {
    withGraphvizAsync { graphviz =>

      val diagramName = "my diagram"
      val diagramId   = DiagramId("test")
      val viewerState = ViewerState(ViewTarget.Diagram(diagramId), graphviz)

      afterMicrotasks {
        // sanity check
        assertEquals(viewerState.fullGraphNow(), ViewerGraph.minimal)

        assertEquals(dom.window.localStorage.length, 0)

        viewerState.storedName.set(diagramName)
        viewerState.addNodeWithSmartConnection()

        // Only the payload. The library index has no entry for this id, so the
        // index does not change, and `updateIndex` does not write it.
        assertEquals(
          obtained = dom.window.localStorage.length,
          expected = 1,
          "Should have one item in localStorage: the payload of the diagram"
        )

        val storedDiagramStr = dom.window.localStorage.getItem(storedDiagramKey(diagramId))

        assertEquals(
          storedDiagramStr,
          s"""{"projectName":"$diagramName","source":"digraph \\"G\\" {\\n  \\"a\\";\\n}","format":"DOT","autoDetectFormat":true}"""
        )

        // ---- verify ---
        assertEquals(viewerState.allNodeIds().size, 1)
        assertEquals(viewerState.allArrowIds().size, 0)
      }
    }
  }

  /** Settings written before a field existed must still load as that field's default. */
  test("settings JSON missing the newer keys loads their defaults, not zeros"):
    val settings = read[ViewerSettings]("""{"rightPanelTabIndex":3}""")
    assertEquals(settings.rightPanelWidth, None)
    assertEquals(settings.rightPanelWidth.getOrElse(ViewerSettings.defaultRightPanelWidth), 320)
    assertEquals(settings.wrapSourceLines, false)
    assertEquals(settings.promptLabelBeforeNewNode, true)

  /** The sheet behind a Mermaid drawing is on by default. Settings that were
    * stored before the field existed must load with the sheet on, and must keep
    * each other field. A failed read would reset each setting to `empty`.
    */
  test("settings stored before mermaidSheet existed load with the sheet on and keep the other fields"):
    val old = read[ViewerSettings](
      """{"leftPanelVisible":false,"rightPanelTabIndex":2,"currentTheme":"drafting","enable3D":true,"schemaVersion":2}"""
    )
    assertEquals(old.mermaidSheet, true)
    assertEquals(old.leftPanelVisible, false)
    assertEquals(old.rightPanelTabIndex, 2)
    assertEquals(old.currentTheme, Some("drafting"))
    assertEquals(old.enable3D, true)
    assertEquals(old.schemaVersion, ViewerSettings.currentSchemaVersion)

  test("the sheet setting off round-trips"):
    val settings = read[ViewerSettings](write(ViewerSettings(mermaidSheet = false)))
    assertEquals(settings.mermaidSheet, false)

  test("settings stored before legendOpen existed load with the legend open and keep the other fields"):
    val old = read[ViewerSettings]("""{"currentTheme":"drafting","mermaidSheet":false,"schemaVersion":2}""")
    assertEquals(old.legendOpen, true)
    assertEquals(old.currentTheme, Some("drafting"))
    assertEquals(old.mermaidSheet, false)

  test("the choice to close the legend goes to the stored settings, and the next diagram starts with it"):
    withGraphvizAsync: graphviz =>
      val first = ViewerState(ViewTarget.diagram("legend-first"), graphviz)
      afterMicrotasks:
        try
          assertEquals(first.legendOpen.now(), true, "the legend is open at the first visit")
          first.legendOpen.set(false)
          assertEquals(Library.readViewerSettings().legendOpen, false)
          val second = ViewerState(ViewTarget.diagram("legend-second"), graphviz)
          assertEquals(second.legendOpen.now(), false, "the next diagram opened the legend again")
        finally
          // The specs share the stored settings, and the next spec must find the legend open.
          Library.loadViewerSettings().update(_.copy(legendOpen = true))

  /** M.19 removed the pin of the Elements palette and the toggle of the inspector. M.20 removed the divider under the
    * Elements list. Settings that have their keys must still load, and must keep each other field. A failed read resets
    * each setting to `empty`.
    */
  test("settings stored with the keys of the pin, the inspector toggle and the divider load and keep the other fields"):
    val old = read[ViewerSettings](
      """{"leftPanelVisible":false,"rightPanelTabIndex":2,"wrapSourceLines":true,"inspectorVisible":false,"elementsPinned":true,"elementsListShare":0.3,"schemaVersion":2}"""
    )
    assertEquals(old.leftPanelVisible, false)
    assertEquals(old.rightPanelTabIndex, 2)
    assertEquals(old.wrapSourceLines, true)

  /** The settings store the section of the right panel as a number. A change of the cases of the enum must not change
    * the meaning of a stored number (M.19).
    */
  test("each section of the right panel keeps its stored number, and the old Diagram panel opens the inspector"):
    assertEquals(RightPanelSection.values.map(s => s -> s.stored).toList,
      List(RightPanelSection.none -> 0, RightPanelSection.inspector -> 2, RightPanelSection.sources -> 3))
    RightPanelSection.values.foreach(s => assertEquals(RightPanelSection.fromStored(s.stored), s))
    assertEquals(RightPanelSection.fromStored(1), RightPanelSection.inspector, "the number of the old Diagram panel")
    assertEquals(RightPanelSection.fromStored(4), RightPanelSection.none, "an unknown number")
    assertEquals(RightPanelSection.fromStored(-1), RightPanelSection.none, "an unknown number")

  /** An older build stored the section of the left panel. The panel has no sections now. */
  test("settings with a stored section of the left panel still load"):
    val settings = read[ViewerSettings]("""{"leftPanelVisible": false, "leftPanelSection": "library", "rightPanelWidth": 512}""")
    assertEquals((settings.leftPanelVisible, settings.rightPanelWidth), (false, Some(512)))

  test("a stored width round-trips"):
    val settings = read[ViewerSettings](write(ViewerSettings(rightPanelWidth = Some(512))))
    assertEquals(settings.rightPanelWidth, Some(512))

  /** The page applies the limits, so the settings keep each number as it is. */
  test("the width of the left panel round-trips, and settings with no width give the default width"):
    val settings = read[ViewerSettings](write(ViewerSettings(leftPanelWidth = Some(431))))
    assertEquals(settings.chosenLeftPanelWidth, 431)
    // An older build wrote these settings.
    val old = read[ViewerSettings]("""{"leftPanelVisible":true,"rightPanelWidth":512,"currentTheme":"drafting","schemaVersion":2}""")
    assertEquals(old.leftPanelWidth, None)
    assertEquals(old.chosenLeftPanelWidth, 272)
    assertEquals(old.currentTheme, Some("drafting"), "the other settings stay")

  test("the library's sort and kind filter round-trip"):
    val stored = ViewerSettings(
      librarySort = Some(SortOption.Title.toString),
      libraryFormatFilter = Some(DiagramFormat.Mermaid.toString),
      libraryListMode = true
    )
    val settings = read[ViewerSettings](write(stored))
    assertEquals(SortOption.parse(settings.librarySort), SortOption.Title)
    assertEquals(settings.libraryFormatFilter, Some("Mermaid"))
    assertEquals(settings.libraryListMode, true)

  /** The library controls must degrade to their defaults rather than throwing:
    * `read[ViewerSettings]` failing anywhere resets EVERY setting to `empty`,
    * and the settings sync then writes that back over the user's theme and
    * panel width.
    */
  test("an unrecognised sort name falls back to the default, it does not throw"):
    assertEquals(SortOption.parse(Some("ByVibes")), SortOption.default)
    assertEquals(SortOption.parse(None), SortOption.default)
    assertEquals(SortOption.parse(Some("")), SortOption.default)
    // settings written before these fields existed
    val old = read[ViewerSettings]("""{"rightPanelTabIndex":3}""")
    assertEquals(old.librarySort, None)
    assertEquals(old.libraryFormatFilter, None)
    assertEquals(SortOption.parse(old.librarySort), SortOption.CreationDate)

  test("panel width clamps to the minimum and to a share of the viewport"):
    import ViewerSettings.{clampRightPanelWidth, defaultRightPanelWidth, minRightPanelWidth}
    // dragged past the left edge of the world
    assertEquals(clampRightPanelWidth(-500, 1280), minRightPanelWidth)
    // dragged over the canvas: capped at 60% of the window
    assertEquals(clampRightPanelWidth(2000, 1280), 768)
    // an ordinary width is untouched
    assertEquals(clampRightPanelWidth(defaultRightPanelWidth, 1280), defaultRightPanelWidth)
    // a window narrower than the minimum still yields a usable panel
    assertEquals(clampRightPanelWidth(300, 200), minRightPanelWidth)

  /** A window that reports no width must not be treated as a window 0px wide.
    *
    * This is the bug this pair of tests exists for: restoring while the tab was backgrounded
    * (innerWidth == 0) capped the width at max(min, 0) — every panel snapped to the minimum,
    * and because the settings sync writes whatever the state holds, the shrunken value was
    * persisted over the width the user had dragged.
    */
  test("a viewport reporting zero width caps nothing"):
    import ViewerSettings.clampRightPanelWidth
    assertEquals(clampRightPanelWidth(480, 0), 480)
    assertEquals(clampRightPanelWidth(480, -1), 480)
    // the minimum still holds, since it does not depend on the viewport
    assertEquals(clampRightPanelWidth(10, 0), ViewerSettings.minRightPanelWidth)
