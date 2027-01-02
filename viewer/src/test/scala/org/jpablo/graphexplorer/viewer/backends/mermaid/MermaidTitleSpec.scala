package org.jpablo.graphexplorer.viewer.backends.mermaid

import munit.FunSuite
import org.jpablo.graphexplorer.viewer.backends.mermaid.RealMermaid.{literal, oneByOne}
import org.jpablo.graphexplorer.viewer.backends.{DiagramFormat, RoundTripLoss, UnmodeledContent}
import org.jpablo.graphexplorer.viewer.formats.dot.LabelSyntax
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Label
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.NodeId
import org.jpablo.graphexplorer.viewer.state.{ViewerState, ViewTarget}
import org.jpablo.graphexplorer.viewer.utils.TestHelpers

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.{Future, Promise}
import scala.scalajs.js

/** A canvas edit keeps the title of a flowchart or a state diagram, and adds
  * no title.
  *
  * A canvas edit prints the whole graph again, and the new text replaces the
  * source. The printer writes the front-matter `title:` from the graph label.
  * Thus the label must be the title that Mermaid draws: no less, no more, and
  * in a form that the YAML of the front matter keeps.
  *
  * These tests use the real Mermaid backend in the browser.
  */
class MermaidTitleSpec extends FunSuite with TestHelpers:

  import com.raquo.laminar.api.L.unsafeWindowOwner
  given com.raquo.airstream.ownership.Owner = unsafeWindowOwner

  override def munitFixtures = List(mockStorageFixture())

  private val titled =
    """---
      |title: My chart
      |---
      |flowchart TD
      |  A --> B""".stripMargin

  /** The source of a flowchart A --> B, with `titleLine` as the front-matter line. */
  private def withTitleLine(titleLine: String): String =
    s"---\n$titleLine\n---\nflowchart TD\n  A --> B"

  /** The source of a state diagram A --> B, with `titleLine` as the front-matter line. */
  private def stateWithTitleLine(titleLine: String): String =
    s"---\n$titleLine\n---\nstateDiagram-v2\n  A --> B"

  /** A form of the front-matter title: its name, its lines, and the title that Mermaid reads from them. */
  private case class Form(name: String, yaml: String, title: String)

  /** The YAML forms of a title on two lines. */
  private val twoLineForms: Vector[Form] = Vector(
    Form("a literal block `|`", "title: |\n  first\n  second", "first\nsecond"),
    Form("a literal block `|-`", "title: |-\n  first\n  second", "first\nsecond"),
    Form("a folded block `>`", "title: >\n  first\n  second", "first second"),
    Form("a folded block `>-`", "title: >-\n  first\n  second", "first second"),
    Form("a plain title on two lines", "title: first\n  second", "first second"),
    Form("a double-quoted title on two lines", "title: \"first\n  second\"", "first second"),
    Form("a single-quoted title on two lines", "title: 'first\n  second'", "first second")
  )

  /** Less usual forms of the same YAML scalars. The app must read each one as Mermaid does. */
  private val otherForms: Vector[Form] = Vector(
    Form("a block `|+` with an empty line at its end", "title: |+\n  first\n  second\n\n", "first\nsecond"),
    Form("a block with an empty line", "title: |\n  first\n\n  second", "first\n\nsecond"),
    Form("a block with a line that has more spaces", "title: |\n  first\n    second\n  third", "first\n  second\nthird"),
    Form("a block with the indentation in its header", "title: |2-\n  first\n    second", "first\n  second"),
    Form("a block with a comment in its header", "title: | # note\n  first\n  second", "first\nsecond"),
    Form("a block with a `#` line", "title: |\n  first\n  # second", "first\n# second"),
    Form("a block with a `title:` line", "title: |\n  first\n  title: second", "first\ntitle: second"),
    Form("a block with a `---` line", "title: |\n  first\n  ---\n  second", "first\n---\nsecond"),
    Form("a block with lines that look like statements", "title: |\n  A --> C\n  C[Text]\n  style C fill:#f00", "A --> C\nC[Text]\nstyle C fill:#f00"),
    Form("a block with quotes and backslashes", "title: |\n  \"first\" C:\\new\n  it's", "\"first\" C:\\new\nit's"),
    Form("a folded block with an empty line", "title: >\n  first\n\n  second", "first\nsecond"),
    Form("a folded block with a line that has more spaces", "title: >\n  first\n    second\n  third", "first\n  second\nthird"),
    Form("a block that is empty", "title: |", ""),
    Form("a plain title with an empty line", "title: first\n\n  second", "first\nsecond"),
    Form("a plain title that starts on the next line", "title:\n  first\n  second", "first second"),
    Form("a plain title with a comment after its last line", "title: first\n  second # note", "first second"),
    Form("a quoted title that starts on the next line", "title:\n  \"first: second\"", "first: second"),
    Form("a double-quoted title with an empty line", "title: \"first\n\n  second\"", "first\nsecond"),
    Form("a double-quoted title with a `\\` at the end of a line", "title: \"first\\\n  second\"", "firstsecond"),
    Form("a double-quoted title with escapes", "title: \"say \\\"first\\\"\n  C:\\\\new\"", "say \"first\" C:\\new"),
    Form("a single-quoted title with a quote", "title: 'it''s\n  second'", "it's second"),
    Form("a quoted title with its last line at the left edge", "title: \"first\nsecond\"", "first second")
  )

  private val diagrams: Vector[(String, String => String)] =
    Vector("a flowchart" -> withTitleLine, "a state diagram" -> stateWithTitleLine)

  /** YAML forms that are not a simple text. The app does not read them. */
  private val unreadableForms: Vector[Form] = Vector(
    Form("a list", "title: [first, second]", "first,second"),
    Form("a list on two lines", "title:\n  - first\n  - second", "first,second"),
    Form("a title with a tag", "title: !!str first", "first"),
    Form("a title with an anchor", "title: &name first", "first"),
    Form("a block with an anchor", "title: &name |\n  first\n  second", "first\nsecond")
  )

  /** In the Playwright runner, a munit failure arrives with an empty message.
    * The console reaches the log, and an `AssertionError` keeps its message.
    */
  private def check(condition: Boolean, clue: => String): Unit =
    if !condition then
      println(s"[MermaidTitleSpec] $clue")
      throw new AssertionError(clue)

  private def waitFor(condition: => Boolean, description: => String, timeoutMs: Int = 15000): Future[Unit] =
    val p     = Promise[Unit]()
    val start = js.Date.now()
    def loop(): Unit =
      if condition then p.trySuccess(())
      else if js.Date.now() - start >= timeoutMs then
        val message = s"Timed out after ${timeoutMs}ms waiting for $description"
        println(s"[MermaidTitleSpec] $message")
        p.tryFailure(new AssertionError(message))
      else js.timers.setTimeout(20)(loop())
    loop()
    p.future

  /** The text of the title that Mermaid draws above the diagram, or `None`
    * when Mermaid draws no title. Mermaid reads the front matter as YAML here,
    * so this shows what the front matter means, not what our scan reads.
    */
  private def drawnTitle(text: String): Future[Option[String]] =
    MermaidRenderer()
      .textToSvg(text)
      .recover { case e => throw new AssertionError(s"Mermaid cannot draw this source: ${e.getMessage}\n$text") }
      .map: drawing =>
        Option(drawing.svg.ref.querySelector(".flowchartTitleText, .statediagramTitleText")).map(_.textContent.trim).filter(_.nonEmpty)

  /** Parse `source` in a viewer, add a node on the canvas, and give the new source.
    *
    * With `reformat`, the source has content that the print removes. Then the
    * viewer refuses the edit, and the test selects "Apply and reformat".
    */
  private def editOnCanvas(id: String, source: String, reformat: Boolean = false): Future[String] =
    TestHelpers.sharedGraphviz.flatMap: graphviz =>
      val state = ViewerState(ViewTarget.diagram(id), graphviz, initialSource = Some(source))
      waitFor(state.fullGraphNow().nodes.contains(NodeId("B")), "the Mermaid parse")
        .flatMap: _ =>
          afterMicrotasks:
            val nodes = state.fullGraphNow().nodes.keys
            check(nodes.size == 2, s"precondition: the graph has the nodes A and B only, but has $nodes")
            state.addNodeWithSmartConnection()
            val offer = state.reformatOffer.now()
            if !reformat then
              check(offer.isEmpty, s"the viewer refused the canvas edit: ${offer.map(_.message)}\n$source")
            if reformat then
              check(offer.isDefined, s"precondition: the viewer refused the canvas edit with an offer to reformat:\n$source")
              offer.foreach(_.accept())
        .flatMap: _ =>
          waitFor(state.sourceText.now() != source, "the canvas edit to replace the source")
        .flatMap: _ =>
          afterMicrotasks:
            val text = state.sourceText.now()
            check(state.fullGraphNow().nodes.size == 3, s"the canvas edit did not add a node:\n$text")
            text

  // ------------------------------------------------- the front-matter title

  test("the parsed graph has the front-matter title as its label"):
    MermaidExtractor()
      .textToGraph(titled)
      .map: graph =>
        val text = MermaidPrinter.graphToText(graph, omitInternal = false)
        check(text.contains("title: My chart"), s"the printed graph has no title:\n$text")

  test("a canvas edit on a flowchart keeps its front-matter title"):
    editOnCanvas("flowchart-title", titled).map: text =>
      check(text.contains("title: My chart"), s"the canvas edit removed the title:\n$text")

  // ------------------------------------------------- a title that needs quotes

  /** A title with `: ` or ` #` must stay in quotes. In plain YAML, `: ` makes
    * a second mapping, and ` #` starts a comment.
    */
  private def keepsQuotedTitle(id: String, title: String, diagram: String => String = withTitleLine): Future[Unit] =
    val source = diagram(s"title: \"$title\"")
    drawnTitle(source)
      .map: drawn =>
        check(drawn.contains(title), s"precondition: Mermaid draws the title '$title', but draws $drawn")
      .flatMap(_ => editOnCanvas(id, source))
      .flatMap: text =>
        drawnTitle(text).map: drawn =>
          check(drawn.contains(title), s"after the canvas edit, Mermaid draws $drawn, not '$title':\n$text")

  test("a canvas edit keeps a front-matter title that has a colon"):
    keepsQuotedTitle("flowchart-title-colon", "Deps: v2")

  test("a canvas edit keeps a front-matter title that has a hash sign"):
    keepsQuotedTitle("flowchart-title-hash", "Bug #1")

  test("a canvas edit on a state diagram keeps a front-matter title that has a colon"):
    keepsQuotedTitle("state-title-colon", "Deps: v2", stateWithTitleLine)

  test("a canvas edit on a state diagram keeps a front-matter title that has a hash sign"):
    keepsQuotedTitle("state-title-hash", "Bug #1", stateWithTitleLine)

  // ------------------------------------------------- a title on more than one line

  /** The title in the graph of the app, as the title dialog shows it. It has no space at its ends, as `drawnTitle`. */
  private def appTitle(graph: ViewerGraph): Option[String] =
    graph.elements.graphAttributes
      .get(Label.attrId)
      .map(stored => LabelSyntax.title(DiagramFormat.Mermaid).toText(stored).text.trim)
      .filter(_.nonEmpty)

  private def appTitleOf(text: String): Future[Option[String]] =
    MermaidExtractor().textToGraph(text).map(appTitle)

  private def shown(title: Option[String]): String = title.fold("no title")(literal)

  for
    (diagram, source) <- diagrams
    form              <- twoLineForms
  do
    test(s"a canvas edit on $diagram keeps ${form.name}"):
      val text = source(form.yaml)
      for
        drawn <- drawnTitle(text)
        _      = check(drawn.contains(form.title), s"precondition: Mermaid draws ${shown(drawn)}, not ${literal(form.title)}:\n$text")
        read  <- appTitleOf(text)
        _      = check(read == drawn, s"the app reads ${shown(read)}, but Mermaid draws ${shown(drawn)}:\n$text")
        lost   = RoundTripLoss.scan(text, DiagramFormat.Mermaid)
        _      = check(lost.isEmpty, s"the scan says that the edit removes ${UnmodeledContent.listed(lost)}:\n$text")
        edited    <- editOnCanvas(s"${diagram.replace(' ', '-')}-${twoLineForms.indexOf(form)}", text)
        drawnThen <- drawnTitle(edited)
        _          = check(drawnThen == drawn, s"after the canvas edit, Mermaid draws ${shown(drawnThen)}, not ${shown(drawn)}:\n$edited")
        readThen  <- appTitleOf(edited)
      yield check(readThen == drawn, s"after the canvas edit, the app reads ${shown(readThen)}, not ${shown(drawn)}:\n$edited")

  for (diagram, source) <- diagrams do
    test(s"the app reads and prints each form of the title of $diagram as Mermaid reads it"):
      oneByOne(otherForms): form =>
        val text     = source(form.yaml)
        val expected = Option(form.title).filter(_.nonEmpty)
        for
          drawn     <- drawnTitle(text)
          _          = check(drawn == expected, s"precondition: Mermaid draws ${shown(drawn)}, not ${shown(expected)}:\n$text")
          graph     <- MermaidExtractor().textToGraph(text)
          printed    = MermaidPrinter.graphToText(graph, omitInternal = false)
          drawnThen <- drawnTitle(printed)
        yield
          val read  = appTitle(graph)
          val nodes = graph.nodeIds.map(_.value)
          val lost  = RoundTripLoss.scan(text, DiagramFormat.Mermaid)
          // The graph does not keep a comment, so the scan must find it.
          val expectedLoss = if form.yaml.contains("# note") then Set(UnmodeledContent.Comments) else Set.empty[UnmodeledContent]
          List(
            Option.when(read != drawn)(s"the app reads ${shown(read)}, but Mermaid draws ${shown(drawn)}"),
            Option.when(drawnThen != drawn)(s"Mermaid draws ${shown(drawnThen)} for the printed text, not ${shown(drawn)}:\n$printed"),
            Option.when(nodes != Set("A", "B"))(s"the graph has the nodes $nodes"),
            Option.when(lost != expectedLoss)(s"the scan gives $lost, not $expectedLoss")
          ).flatten.map(clue => s"${form.name}: $clue")
      .map: clues =>
        val wrong = clues.flatten
        check(wrong.isEmpty, s"${clues.count(_.nonEmpty)} of ${otherForms.size} forms are wrong:\n${wrong.mkString("\n")}")

  test("the lines of a title are not statements of the flowchart"):
    // The app reads some labels and classes from the source, because the parser of Mermaid can drop them.
    val title = "title: |\n  A -->|first| B\n  class A hot\n  classDef hot fill:#f00\n  %%{init: {\"theme\": \"dark\"}}%%"
    def bodyOf(yaml: String): Future[String] =
      MermaidExtractor().textToGraph(withTitleLine(yaml)).map: graph =>
        MermaidPrinter.graphToText(graph, omitInternal = false).linesIterator.dropWhile(!_.startsWith("flowchart")).mkString("\n")
    for
      plain <- bodyOf("title: first")
      read  <- bodyOf(title)
    yield check(read == plain, s"the title changed the body of the printed text:\n$read\n-- and with a plain title:\n$plain")

  test("a `title:` line inside a different key is not the title"):
    oneByOne(diagrams): (_, source) =>
      val text = source("config:\n  title: hidden")
      for
        drawn <- drawnTitle(text)
        read  <- appTitleOf(text)
      yield
        check(drawn.isEmpty, s"precondition: Mermaid draws ${shown(drawn)}:\n$text")
        check(read.isEmpty, s"the app reads ${shown(read)}, but Mermaid draws no title:\n$text")

  // ------------------------------------------------- a title that the app cannot read

  for (diagram, source) <- diagrams do
    test(s"the viewer refuses a canvas edit on $diagram when it cannot read the title"):
      TestHelpers.sharedGraphviz.flatMap: graphviz =>
        oneByOne(unreadableForms): form =>
          val text  = source(form.yaml)
          val id    = s"unreadable-${diagram.replace(' ', '-')}-${unreadableForms.indexOf(form)}"
          val state = ViewerState(ViewTarget.diagram(id), graphviz, initialSource = Some(text))
          for
            drawn <- drawnTitle(text)
            _      = check(drawn.contains(form.title), s"precondition: Mermaid draws ${shown(drawn)}, not ${literal(form.title)}:\n$text")
            _     <- waitFor(state.fullGraphNow().nodes.contains(NodeId("B")), "the Mermaid parse")
            clue <- afterMicrotasks:
              state.addNodeWithSmartConnection()
              val offer = state.reformatOffer.now().map(_.message)
              List(
                Option.when(!offer.exists(_.contains("the title")))(s"the offer to reformat does not name the title: $offer"),
                Option.when(state.sourceText.now() != text)(s"the edit changed the source:\n${state.sourceText.now()}"),
                appTitle(state.fullGraphNow()).map(title => s"the app shows the title ${literal(title)}")
              ).flatten.map(clue => s"${form.name}: $clue")
          yield clue
        .map: clues =>
          val wrong = clues.flatten
          check(wrong.isEmpty, s"${clues.count(_.nonEmpty)} of ${unreadableForms.size} forms are wrong:\n${wrong.mkString("\n")}")

  // ------------------------------------------------- the accessible title

  test("a canvas edit does not make an accTitle into a visible title"):
    // `accTitle` is for screen readers. Mermaid does not draw it above the
    // flowchart, so a canvas edit must not print it as a front-matter title.
    // The print removes the accTitle, so the viewer refuses the edit. Apply and
    // reformat prints the graph, and that print must not have the title.
    val source = "flowchart TD\n  accTitle: Service map\n  A --> B"
    drawnTitle(source)
      .map: drawn =>
        check(drawn.isEmpty, s"precondition: Mermaid draws no title for an accTitle, but draws $drawn")
      .flatMap(_ => editOnCanvas("flowchart-acc-title", source, reformat = true))
      .flatMap: text =>
        check(!text.contains("title: Service map"), s"the canvas edit printed the accTitle as a front-matter title:\n$text")
        drawnTitle(text).map: drawn =>
          check(drawn.isEmpty, s"after the canvas edit, Mermaid draws the title $drawn:\n$text")
