package org.jpablo.graphexplorer.viewer.backends.mermaid

import munit.FunSuite
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.backends.mermaid.MermaidAttrKeys.{MermaidClassDefPrefix, MermaidClassDefTextPrefix}
import org.jpablo.graphexplorer.viewer.backends.mermaid.RealMermaid.*
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future
import scala.scalajs.js

/** The graph of the app has the class definitions (`classDef`) of real Mermaid, and no others.
  *
  * A canvas edit prints the whole text from the graph. Thus a definition that real Mermaid does not give goes into the
  * source of the user, and it changes the style of each element that has the class.
  */
class MermaidClassDefinitionsSpec extends FunSuite with LoggedChecks:

  def checkPrefix = "MermaidClassDefinitionsSpec"

  /** The declarations of one class. When a property comes two times, the last value has priority, as in CSS. The order of
    * the properties is not here, because the printer can change it.
    */
  private case class Definition(styles: Map[String, String], textStyles: Map[String, String]) derives CanEqual

  private type Definitions = Map[String, Definition]

  private def declarations(styles: Iterable[String]): Map[String, String] =
    styles.map { style =>
      val (property, value) = style.span(_ != ':')
      property.trim.toLowerCase -> value.stripPrefix(":").trim
    }.toMap

  private def source(statements: String*): String = ("flowchart LR" +: statements).mkString("", "\n", "\n")

  /** The definitions that the parser of real Mermaid gives (`FlowDB.getClasses`), with no code of the app in the path. */
  private def mermaidDefinitions(text: String): Future[Definitions] =
    MermaidBackend.ensureInitialized()
    MermaidBackend.enqueue:
      MermaidJS.mermaidAPI.getDiagramFromText(text).toFuture.map: diagram =>
        val db = diagram.asInstanceOf[js.Dynamic].db
        db.getClasses().asInstanceOf[js.Map[String, js.Dynamic]].toMap.map: (name, definition) =>
          name -> Definition(
            styles = declarations(definition.styles.asInstanceOf[js.Array[String]]),
            textStyles = declarations(definition.textStyles.asInstanceOf[js.Array[String]])
          )

  /** The definitions in the graph of the app. */
  private def appDefinitions(graph: ViewerGraph): Definitions =
    def withPrefix(prefix: String): Map[String, Map[String, String]] =
      graph.elements.graphAttributes.values.toMap.collect:
        case (id, value) if id.value.startsWith(prefix) =>
          id.value.stripPrefix(prefix) -> declarations(value.toString.split(","))
    val styles     = withPrefix(MermaidClassDefPrefix)
    val textStyles = withPrefix(MermaidClassDefTextPrefix)
    (styles.keySet ++ textStyles.keySet).map { name =>
      name -> Definition(styles.getOrElse(name, Map.empty), textStyles.getOrElse(name, Map.empty))
    }.toMap

  /** The faults of the graph of the app for `text`, or `None`. Real Mermaid must give the same definitions before and
    * after a canvas edit, and the graph must have the same definitions.
    */
  private def faults(text: String): Future[Option[String]] =
    for
      mermaid <- mermaidDefinitions(text)
      graph   <- readWithMermaid(text).map(_.get)
      app      = appDefinitions(graph)
      printed  = MermaidPrinter.graphToText(graph, omitInternal = false)
      after   <- mermaidDefinitions(printed)
    yield Option.unless(app == mermaid && after == mermaid):
      s"real Mermaid gives $mermaid, the app gives $app, and after an edit real Mermaid gives $after. The text:\n$text\n" +
        s"The text after an edit:\n$printed"

  /** Real Mermaid, the graph of the app, and the text after a canvas edit have only the definitions `expected`. Each
    * definition is the name of the class and its declarations.
    */
  private def definitionsOf(name: String, text: String)(expected: (String, Map[String, String])*)(using
      munit.Location
  ): Unit =
    test(name):
      for
        mermaid <- mermaidDefinitions(text)
        fault   <- faults(text)
      yield
        same(mermaid.view.mapValues(_.styles).toMap, expected.toMap, "setup: the definitions of real Mermaid")
        check(fault.isEmpty, fault.getOrElse(""))

  private val Red = "classDef c fill:#f00"

  // ------------------------------------------------------------------ a text that is not a `classDef` statement

  definitionsOf("a line of a label is not a definition", source("A:::c", "B[\"first", Red, "last\"]"))()
  definitionsOf("a line of a Markdown label is not a definition", source("A:::c", "B[\"`first", Red, "last`\"]"))()
  definitionsOf("a line of a label in the shape data is not a definition", source("A:::c", "B@{ label: \"first", Red, "last\" }"))()
  definitionsOf("a line of an arrow label is not a definition", source("A:::c", "A -->|\"first", Red, "last\"| B"))()
  definitionsOf("a line of a subgraph title is not a definition", source("subgraph S [\"first", Red, "last\"]", "A:::c", "end"))()
  definitionsOf("a line of a tooltip is not a definition", source("A:::c", "click A href \"u\" \"first", Red, "last\""))()
  definitionsOf("a line of an `accDescr` block is not a definition", source("A:::c", "accDescr {", Red, "}"))()
  definitionsOf("a line of the frontmatter is not a definition", "---\ntitle: |\n  first\n  " + Red + "\n---\n" + source("A:::c"))()
  definitionsOf("a comment is not a definition", source("A:::c", "%% " + Red))()
  definitionsOf("a line of a label gives no style to all the nodes", source("A", "B[\"first", "classDef default fill:#f00", "last\"]"))()
  definitionsOf("a word of a label that starts with `ClassDef` is not a definition", source("A[\"first", "ClassDefinition of: x", "last\"]"))()

  // ------------------------------------------------------------------ the forms of a `classDef` statement

  // Real Mermaid gives each of these definitions. Thus the app does not read the source text to find them.

  definitionsOf("`classDef default`", source("A", "classDef default fill:#f00,stroke:#000"))(
    "default" -> Map("fill" -> "#f00", "stroke" -> "#000")
  )
  definitionsOf("a list of names", source("A", "classDef default,b fill:#fff"))(
    "default" -> Map("fill" -> "#fff"),
    "b"       -> Map("fill" -> "#fff")
  )
  definitionsOf("two definitions of one class", source("A", "classDef c fill:#fff", "classDef c fill:#000,stroke:#111"))(
    "c" -> Map("fill" -> "#000", "stroke" -> "#111")
  )
  definitionsOf("a definition with a text color", source("A", "classDef c color:#fff,fill:#000"))(
    "c" -> Map("color" -> "#fff", "fill" -> "#000")
  )
  definitionsOf("a definition in a subgraph", source("subgraph S", "A", "classDef default fill:#f00", "end"))(
    "default" -> Map("fill" -> "#f00")
  )
  definitionsOf("a definition after a `;`", source("A; classDef c fill:#fff;"))("c" -> Map("fill" -> "#fff"))
  definitionsOf("a definition on the line of the header", "flowchart LR; classDef c fill:#fff\nA\n")("c" -> Map("fill" -> "#fff"))
  definitionsOf("a definition before the first node", source(Red, "A:::c"))("c" -> Map("fill" -> "#f00"))
  definitionsOf("a definition on a last line with no line break", source("A", Red).stripLineEnd)("c" -> Map("fill" -> "#f00"))
  definitionsOf("a definition after an `accDescr` block", source("A:::c", "accDescr {", Red, "}", "classDef c stroke:#0f0"))(
    "c" -> Map("stroke" -> "#0f0")
  )
  definitionsOf("a definition after a frontmatter", "---\ntitle: T\n---\n" + source("A:::c", Red))("c" -> Map("fill" -> "#f00"))

  // ------------------------------------------------------------------ all the combinations

  test("each pair of statements gives the definitions of real Mermaid"):
    val statements = Vector(
      "A", "A:::c", "A:::d --> B", "class A c", Red, "classDef c stroke:#111", "classDef d color:#fff,fill:#000",
      "classDef default fill:#fff", "classDef c,default stroke-width:2px", "A; classDef d fill:#0f0;",
      "subgraph S\nclassDef d fill:#00f\nA\nend", s"B[\"first\n$Red\nlast\"]", "A -->|\"first\nclassDef default fill:#f00\nlast\"| B",
      s"accDescr {\n$Red\n}"
    )
    val texts =
      for
        first  <- statements
        second <- statements
        // Two subgraphs with one id are not part of this law.
        if Seq(first, second).count(_.startsWith("subgraph S")) <= 1
        text <- Seq(source(first, second), source("subgraph W", first, second, "end"))
      yield text
    oneByOne(texts)(text => attempt(faults(text)).map(text -> _)).map: results =>
      val found = results.flatMap((text, result) => result.fold(e => Some(s"${firstLine(e)}\n$text"), identity))
      check(found.isEmpty, s"${found.size} of ${texts.size} texts have a fault. The first ones:\n${found.take(5).mkString("\n")}")
