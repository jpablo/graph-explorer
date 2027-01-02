package org.jpablo.graphexplorer.viewer.backends.mermaid

import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.backends.mermaid.RealMermaid.withWarnings

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js

/** The source texts of a state diagram: which text wins, and what happens when Mermaid does not give the expected data.
  *
  * StateDiagramSourceTextSpec shows the texts of the graph.
  */
class MermaidStateSourceSpec extends FunSuite with LoggedChecks:

  def checkPrefix = "MermaidStateSourceSpec"

  private val Source =
    """stateDiagram-v2
      |  [*] --> A : e<1>
      |  A : a<T>
      |  A : b<T>
      |  note right of A : note <N>
      |  state "c<T>" as C {
      |    D --> E : e<2>
      |    --
      |    F
      |  }
      |  A --> C
      |""".stripMargin

  private val SourceTexts = StateDiagramTexts(
    Map(
      "root_start" -> Vector("root_start"),
      "A"          -> Vector("a<T>", "b<T>"),
      "C"          -> Vector("c<T>"),
      "D"          -> Vector("D"),
      "E"          -> Vector("E"),
      "F"          -> Vector("F")
    ),
    Vector("e<1>", "e<2>", "")
  )

  /** The texts that `StateDB` stores for `Source`. */
  private val Cleaned = StateDiagramTexts(
    SourceTexts.states + ("A" -> Vector("a", "b")) + ("C" -> Vector("c")),
    Vector("e&lt;1&gt;", "e&lt;2&gt;", "")
  )

  // ---- which text wins ----------------------------------------------------------------------------------------------

  /** A clean step that removes each tag. */
  private def clean(text: String): String = text.replaceAll("<[^>]*>", "")

  private def label(text:       String) = StateDiagramTexts(Map("A" -> Vector(text)), Vector.empty)
  private def description(text: String) = StateDiagramTexts(Map("A" -> Vector("first", text, "last")), Vector.empty)
  private def transition(text:  String) = StateDiagramTexts(Map.empty, Vector("first", text, "last"))

  for (kind, texts) <- List("label" -> label, "description" -> description, "transition" -> transition) do
    test(s"a $kind is the source text only when the clean step makes the cleaned text from it"):
      def chosen(cleaned: String, source: String) = MermaidStateSource.choose(texts(cleaned), texts(source), clean)
      assertEquals(chosen(cleaned = "v", source = "v<T>"), Some(texts("v<T>")))
      assertEquals(chosen(cleaned = "", source = "<T>"), Some(texts("<T>")))
      // The source text does not agree with the cleaned text.
      assertEquals(chosen(cleaned = "x", source = "v<T>"), Some(texts("x")))
      assertEquals(chosen(cleaned = "x", source = "<T> x"), Some(texts("x")))

  test("a text that does not agree does not change the choice of the other texts"):
    val cleaned = StateDiagramTexts(Map("A" -> Vector("a", "b"), "B" -> Vector("c")), Vector("d", "e"))
    val source  = StateDiagramTexts(Map("A" -> Vector("a<T>", "other"), "B" -> Vector("c<T>")), Vector("other", "e<T>"))
    assertEquals(
      MermaidStateSource.choose(cleaned, source, clean),
      Some(StateDiagramTexts(Map("A" -> Vector("a<T>", "b"), "B" -> Vector("c<T>")), Vector("d", "e<T>")))
    )

  test("no source text is used when the source does not have the same elements"):
    val cleaned = StateDiagramTexts(Map("A" -> Vector("a", "b"), "B" -> Vector("c")), Vector("d"))
    val source  = StateDiagramTexts(Map("A" -> Vector("a<T>", "b<T>"), "B" -> Vector("c<T>")), Vector("d<T>"))
    val others = List(
      source.copy(states = source.states - "B"),
      source.copy(states = source.states + ("B" -> Vector.empty)),
      source.copy(states = source.states + ("B" -> Vector("c<T>", "more"))),
      source.copy(transitions = Vector.empty),
      source.copy(transitions = source.transitions :+ "e")
    )
    assertEquals(MermaidStateSource.choose(cleaned, source, clean), Some(source))
    for other <- others do assertEquals(MermaidStateSource.choose(cleaned, other, clean), None)

  // The layout does not have a state with the id `</choice>` or `</join></fork>` (`insertOrUpdateNode`).
  test("a state that only the source has does not stop the choice"):
    val cleaned = StateDiagramTexts(Map("A" -> Vector("a")), Vector("d"))
    val source  = StateDiagramTexts(Map("A" -> Vector("a<T>"), "</choice>" -> Vector("</choice>")), Vector("d<T>"))
    assertEquals(
      MermaidStateSource.choose(cleaned, source, clean),
      Some(StateDiagramTexts(Map("A" -> Vector("a<T>")), Vector("d<T>")))
    )

  // ---- the data of Mermaid ------------------------------------------------------------------------------------------

  private def withDatabase[A](body: StateDiagramDB => A): Future[A] =
    MermaidBackend.ensureInitialized()
    MermaidBackend.enqueue:
      MermaidJS.mermaidAPI.getDiagramFromText(Source).toFuture.map(diagram => body(diagram.db.get.asInstanceOf[StateDiagramDB]))

  /** A view of `db` with a different `rootDoc`. */
  private def withRootDoc(db: StateDiagramDB, rootDoc: js.Any): StateDiagramDB =
    val view = js.Dynamic.global.Object.create(db)
    view.rootDoc = rootDoc
    view.asInstanceOf[StateDiagramDB]

  private def rootDocOf(db: StateDiagramDB): js.Array[js.Any] = db.asInstanceOf[js.Dynamic].rootDoc.asInstanceOf[js.Array[js.Any]]

  test("the texts are the source texts, and the database of the diagram does not change"):
    withDatabase: db =>
      val data              = db.getData()
      def content           = js.JSON.stringify(js.Array(db.getData().nodes, db.getData().edges, rootDocOf(db)))
      val before            = content
      val (texts, warnings) = withWarnings(MermaidStateSource.textsOf(db, data))
      same(texts, SourceTexts, "the texts")
      same(warnings, Vector.empty, "the warnings")
      same(content, before, "the database")

  for (what, rootDoc) <- List[(String, StateDiagramDB => js.Any)](
      "no statements"          -> (_ => js.undefined),
      "one transition less"    -> (db => rootDocOf(db).filterNot(statement => js.JSON.stringify(statement).contains("e<1>"))),
      "statements of a new kind" -> (_ => js.Array("A : a<T>"))
    )
  do
    test(s"a database with $what gives the cleaned texts and a warning"):
      withDatabase: db =>
        val (texts, warnings) = withWarnings(MermaidStateSource.textsOf(withRootDoc(db, rootDoc(db)), db.getData()))
        same(texts, Cleaned, "the texts")
        check(warnings.size == 1, s"the warnings are $warnings")
