package org.jpablo.graphexplorer.library

import munit.ScalaCheckSuite
import org.jpablo.graphexplorer.viewer.backends.DiagramFormat
import org.jpablo.graphexplorer.viewer.backends.graphviz.DotExamples
import org.jpablo.graphexplorer.viewer.models.DiagramId
import org.scalacheck.Gen
import org.scalacheck.Prop.*

/** What the Library tab shows (`LibraryContent`).
  *
  * The rules:
  *   - The tab is never empty with no text: an empty tab has its cause.
  *   - "Nothing found" comes only from a search or a kind chip, and it names the ones in use.
  *   - The search reads the names of the diagrams and of the boards, and the short paths of their files. A kind chip
  *     leaves the boards out.
  */
class LibraryContentSpec extends ScalaCheckSuite:

  private def diagram(id: String, name: String, created: Long = 1, modified: Long = 1) =
    DiagramSummary(DiagramId(id), name, lastModified = modified, createdAt = created)
  private def board(id: String, name: String)                 = BoardSummary(id, name, lastModified = 1, createdAt = 1)
  private def info(format: DiagramFormat, shownName: String)  = DiagramCardInfo(format, shownName, None)
  private def query(term: String = "", kind: Option[DiagramFormat] = None, sort: SortOption = SortOption.default) =
    LibraryQuery(term, kind, sort)

  private val diagrams = List(
    diagram("a", "a", created = 1, modified = 30),
    diagram("b", "b", created = 2, modified = 20),
    diagram("c", "c", created = 3, modified = 10)
  )
  private val infos = Map(
    DiagramId("a") -> info(DiagramFormat.DOT, "Zoo"),
    DiagramId("b") -> info(DiagramFormat.Mermaid, "Checkout"),
    DiagramId("c") -> info(DiagramFormat.DOT, "Pipeline")
  )
  private val boards = List(board("x", "Plan"))

  private val inHome             = KnownFolders(Some("/home/me/Documents/Graph Explorer"), Some("/home/me"))
  private def file(path: String) = ShownFile.of(path, inHome)

  private def ids(content: LibraryContent) = content.shownDiagrams.map(_.id.value)

  test("a library with no diagram and no board is the first start, also with a filter that the settings keep"):
    assertEquals(LibraryContent.of(Nil, Nil, Map.empty, query()).emptyCause, Some(EmptyLibrary.FirstStart))
    assertEquals(
      LibraryContent.of(Nil, Nil, Map.empty, query("zebra", Some(DiagramFormat.DOT))).emptyCause,
      Some(EmptyLibrary.FirstStart)
    )

  test("a search that finds nothing gives the words and the kind in use"):
    assertEquals(
      LibraryContent.of(diagrams, boards, infos, query(" zebra ")).emptyCause,
      Some(EmptyLibrary.NothingFound("zebra", None))
    )
    assertEquals(
      LibraryContent.of(diagrams, boards, infos, query(kind = Some(DiagramFormat.PlantUML))).emptyCause,
      Some(EmptyLibrary.NothingFound("", Some(DiagramFormat.PlantUML)))
    )

  test("the search reads the shown name and the stored name of a diagram, and the name of a board"):
    assertEquals(ids(LibraryContent.of(diagrams, boards, infos, query("checkout"))), List("b"))
    assertEquals(ids(LibraryContent.of(diagrams, Nil, Map.empty, query("C"))), List("c"))
    val plan = LibraryContent.of(diagrams, boards, infos, query("plan"))
    assertEquals(plan.shownBoards.map(_.id), List("x"))
    assert(!plan.hasDiagramSection, "a search that finds only a board shows an empty section of diagrams")

  private def found(term: String, files: Map[String, String], boardFile: Option[String] = None) =
    val withFiles = infos.map((id, card) => id -> card.copy(file = files.get(id.value).map(file)))
    LibraryContent.of(diagrams, boards, withFiles, query(term), boardFile.map(path => "x" -> file(path)).toMap)

  test("the search reads the folder and the name of the file, as the card shows them"):
    val files = Map(
      "a" -> "/home/me/Documents/Graph Explorer/demo/orders.dot",
      "b" -> "/home/me/Documents/Graph Explorer/orders-v2.mmd",
      "c" -> "/home/me/work/demo/stock.gv"
    )
    def ids(term: String) = found(term, files).shownDiagrams.map(_.id.value).toSet
    assertEquals(ids("demo/orders"), Set("a"))
    assertEquals(ids(" Orders "), Set("a", "b"))
    assertEquals(ids("demo"), Set("a", "c"))
    assertEquals(ids(".gv"), Set("c"))
    assertEquals(ids("~/work"), Set("c"))
    assertEquals(ids("demo\\orders"), Set("a"), "the separator of Windows")
    // The names still match.
    assertEquals(ids("checkout"), Set("b"))
    assertEquals(ids("zoo"), Set("a"))
    // Each diagram has these folders, so a match there helps nobody.
    assertEquals(ids("graph explorer"), Set.empty[String])
    assertEquals(ids("/home/me"), Set.empty[String])

  test("the search reads the path of a board file"):
    val board = found("shop/", Map.empty, boardFile = Some("/home/me/Documents/Graph Explorer/shop/Plan.gxboard"))
    assertEquals(board.shownBoards.map(_.id), List("x"))
    assertEquals(found("shop/", Map.empty).emptyCause, Some(EmptyLibrary.NothingFound("shop/", None)))

  test("a kind chip leaves the boards out"):
    val dot = LibraryContent.of(diagrams, boards, infos, query(kind = Some(DiagramFormat.DOT), sort = SortOption.Title))
    assertEquals(ids(dot), List("c", "a"))
    assert(!dot.hasBoardSection)

  test("the order is the order of the sort"):
    def order(sort: SortOption) = ids(LibraryContent.of(diagrams, boards, infos, query(sort = sort)))
    assertEquals(order(SortOption.CreationDate), List("c", "b", "a"))
    assertEquals(order(SortOption.LastModified), List("a", "b", "c"))
    assertEquals(order(SortOption.Title), List("b", "c", "a"))

  test("with no filter, both sections show, also a section with nothing in it"):
    val onlyBoards = LibraryContent.of(Nil, boards, Map.empty, query())
    assert(onlyBoards.hasDiagramSection && onlyBoards.hasBoardSection)
    val onlyDiagrams = LibraryContent.of(diagrams, Nil, infos, query())
    assert(onlyDiagrams.hasDiagramSection && onlyDiagrams.hasBoardSection)

  property("the tab shows an object or a cause, and never none of the two"):
    val term = Gen.oneOf("", " ", "a", "plan", "zebra")
    val kind = Gen.option(Gen.oneOf(DiagramFormat.values.toSeq))
    forAll(Gen.someOf(diagrams), Gen.someOf(boards), term, kind): (some, someBoards, term, kind) =>
      val content = LibraryContent.of(some.toList, someBoards.toList, infos, query(term, kind))
      val shows   = content.shownDiagrams.nonEmpty || content.shownBoards.nonEmpty
      assertEquals(content.emptyCause.isEmpty, shows)
      content.emptyCause match
        case Some(EmptyLibrary.NothingFound(words, k)) => assert(words.nonEmpty || k.isDefined, "nothing found, with no filter")
        case Some(EmptyLibrary.FirstStart)             => assert(some.isEmpty && someBoards.isEmpty)
        case None                                      => assert(content.hasDiagramSection || content.hasBoardSection)

  test("each example of the first start is an example of the Examples tab"):
    val missing = firstExamples.filterNot(DotExamples.shownExamples.contains)
    assertEquals(missing, Seq.empty)
