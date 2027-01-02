package org.jpablo.graphexplorer.viewer.backends.mermaid

import scala.scalajs.js
import scala.util.{Failure, Success, Try}

/** The texts of a state diagram. They keep the internal entity codes of Mermaid (see `MermaidStateGraph.decodeEntities`).
  *
  * @param states
  *   The lines of each state and each composite state, by its id. The first line is the label. A state with no text has
  *   one line, which is its id.
  * @param transitions
  *   The label of each transition, in the order of the source. A transition with no label has the text `""`.
  */
final case class StateDiagramTexts(states: Map[String, Vector[String]], transitions: Vector[String]) derives CanEqual

/** Gives the texts that the user wrote in a state diagram.
  *
  * `StateDB` cleans each text before it stores the layout data: `List<String>` becomes `List`, and `a < b` becomes
  * `a &lt; b`. A canvas edit prints the whole text from the graph. Thus a graph with the cleaned texts removes text of
  * the user.
  *
  * This object reads the source texts from the statements that the parser gave to `StateDB`. There is no second parse. It
  * relies on these facts of Mermaid 11.12.0:
  *   - `StateDB` keeps the statements in `rootDoc`. The clean step does not change the text of a state or of a transition
  *     there. It changes only the text of a note, and the graph has no notes.
  *   - After the parse, `rootDoc` has the ids of the layout. For example, the first `[*]` is `root_start`, and each
  *     region is a divider with its own statements.
  *   - `setupDoc` and `dataFetcher` make the layout from `rootDoc`. They read the statements in order, and a state comes
  *     before the statements in its block.
  *   - `dataFetcher` cleans the id of a state first. A description takes the place of an id that the clean step does not
  *     change, or that it makes empty. Each other id stays as the first line, before the descriptions.
  *   - The clean step does not change a text with no `<`.
  *   - `addRelation` uses the same clean step as `dataFetcher`. Thus a new `StateDB` can clean one text.
  *
  * A new version of Mermaid can change these facts. `StateDiagramSourceTextSpec` or `MermaidStateSourceSpec` then fails.
  *
  * The new `StateDB` also clears the title, the accTitle and the accDescription of the diagram, because Mermaid keeps
  * them in one global place. Thus the caller reads the title before it calls [[textsOf]].
  */
object MermaidStateSource:

  /** The texts of the states and the transitions in `data` for the graph. `db` is the database that the parse filled, and
    * `data` is its layout data.
    *
    * The result has a text for each state of `data` that is not a note and not a region. It has one label for each edge
    * that [[isTransition]] accepts, in the order of the edges.
    *
    * A failure does not stop the read of the diagram. The texts are then the cleaned texts, and the console shows a
    * warning.
    */
  def textsOf(db: StateDiagramDB, data: StateLayoutJS): StateDiagramTexts =
    val cleaned = storedTexts(data)
    Try(choose(cleaned, sourceTexts(db), cleanStepOf(db))) match
      case Success(Some(texts)) => texts
      case Success(None) =>
        MermaidSecondRead.warn("the statements give other states, descriptions or transitions than the layout")
        cleaned
      case Failure(e) =>
        MermaidSecondRead.warn(e.toString)
        cleaned

  /** The text of each element. `clean` is the clean step of `StateDB`.
    *
    * A text is the source text when it is equal to the cleaned text, or when `clean` makes the cleaned text from it. In
    * each other case, it is the cleaned text.
    *
    * The result has the states and the transitions of `cleaned`. It is `None` when `source` does not have one of these
    * states, or when it has a different number of lines or transitions. A source text can then belong to a different
    * element. A state that only `source` has is correct: the layout does not show each state of the source.
    */
  def choose(cleaned: StateDiagramTexts, source: StateDiagramTexts, clean: String => String): Option[StateDiagramTexts] =
    def chosen(cleanedTexts: Vector[String], sourceTexts: Vector[String]): Vector[String] =
      cleanedTexts.zip(sourceTexts).map: (cleanedText, sourceText) =>
        if sourceText == cleanedText || clean(sourceText) == cleanedText then sourceText else cleanedText
    val sameElements =
      cleaned.transitions.size == source.transitions.size &&
        cleaned.states.forall((id, lines) => source.states.get(id).exists(_.size == lines.size))
    Option.when(sameElements):
      StateDiagramTexts(
        states = cleaned.states.transform((id, lines) => source.states.get(id).fold(lines)(chosen(lines, _))),
        transitions = chosen(cleaned.transitions, source.transitions)
      )

  /** True for a transition, and false for the line to a note. */
  private[mermaid] def isTransition(edge: StateEdgeJS): Boolean =
    !edge.classes.getOrElse("").split("\\s+").contains("note-edge")

  // ---- the cleaned texts --------------------------------------------------------------------------------------------

  /** The shapes of the two nodes of a note and of a region. The graph does not have them. */
  private val ShapesOutsideGraph = Set("note", "noteGroup", "divider")

  private def storedTexts(data: StateLayoutJS): StateDiagramTexts =
    StateDiagramTexts(
      states = data.nodes.iterator
        .filterNot(_.shape.exists(ShapesOutsideGraph.contains))
        .map(node => node.id -> (node.label.fold(node.id)(_.toString) +: node.description.fold(Vector.empty[String])(_.toVector)))
        .toMap,
      transitions = data.edges.toVector.filter(isTransition).map(_.label.getOrElse(""))
    )

  // ---- the source texts ---------------------------------------------------------------------------------------------

  /** A part of the source that has a text. */
  private enum Element:
    case State(id: String, descriptions: Vector[String])
    case Transition(label: String)

  private def sourceTexts(db: StateDiagramDB): StateDiagramTexts =
    val elements = elementsOf(db.rootDoc.getOrElse(throw new Exception("the database has no statements")))
    // More than one statement can name a state. Its descriptions stay in the order of the statements.
    val descriptions = elements.collect { case Element.State(id, lines) => id -> lines }.groupMapReduce(_._1)(_._2)(_ ++ _)
    StateDiagramTexts(
      states = descriptions.transform(sourceLines(_, _, cleanStepOf(db))),
      transitions = elements.collect { case Element.Transition(label) => label }
    )

  /** The states and the transitions of `statements`, in the order of `setupDoc` and `dataFetcher`. */
  private def elementsOf(statements: js.Array[StateStatementJS]): Vector[Element] =
    def stateOf(statement: StateStatementJS): Vector[Element] =
      val id = statement.id.getOrElse(throw new Exception("a state has no id"))
      Element.State(id, descriptionsOf(statement)) +: statement.doc.fold(Vector.empty[Element])(elementsOf)
    def endOf(state: js.UndefOr[StateStatementJS]): Vector[Element] =
      stateOf(state.getOrElse(throw new Exception("a transition has no state at one end")))
    statements.toVector.flatMap: statement =>
      statement.stmt.toOption match
        case Some("state" | "default") => stateOf(statement)
        case Some("relation") =>
          endOf(statement.state1) ++ endOf(statement.state2) :+ Element.Transition(statement.description.fold("")(_.toString))
        // A different statement, such as `direction` or `classDef`, has no text for the graph.
        case _ => Vector.empty

  private def descriptionsOf(state: StateStatementJS): Vector[String] =
    state.description.toOption match
      case Some(lines) if js.Array.isArray(lines) => lines.asInstanceOf[js.Array[js.Any]].toVector.map(_.toString)
      // The parser gives the description `""` to a state with no description.
      case Some(line) => Vector(line.toString).filter(_.nonEmpty)
      case None       => Vector.empty

  /** The lines that `dataFetcher` makes for a state with the id `id`, before the clean step. */
  private def sourceLines(id: String, descriptions: Vector[String], clean: String => String): Vector[String] =
    def idStays =
      id.contains("<") && {
        val cleanedId = clean(id)
        cleanedId.nonEmpty && cleanedId != id
      }
    if descriptions.isEmpty || idStays then id +: descriptions else descriptions

  /** The clean step of `StateDB`. A new and empty database of the class of `db` cleans the text, so `db` does not change.
    * The `2` is the version that Mermaid gives to the database of a `stateDiagram-v2`.
    */
  private def cleanStepOf(db: StateDiagramDB)(text: String): String =
    val newDb = js.Dynamic.newInstance(db.asInstanceOf[js.Dynamic].constructor)(2).asInstanceOf[StateDiagramDB]
    newDb.addRelation("a", "b", text)
    newDb.getRelations()(0).relationTitle.getOrElse("")
