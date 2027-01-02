package org.jpablo.graphexplorer.viewer.backends.mermaid

import org.scalajs.dom

import scala.scalajs.js
import scala.util.{Failure, Success, Try}

/** The labels and the tooltips of a flowchart, as a database of Mermaid (`FlowDB`) holds them. They keep the internal
  * entity codes of Mermaid (see `MermaidSourceScan.decodeEntityCodes`).
  *
  * @param vertices
  *   The label of each node, by the id of the node
  * @param links
  *   The label of each link, in the order of the source. A link with no label has the text `""`.
  * @param subgraphs
  *   The title of each subgraph, in the order of the source
  * @param tooltips
  *   The tooltip of each node and each subgraph that has one, by its id. It can be `""`, because the clean step can
  *   remove all the text.
  */
final case class FlowchartLabels(
    vertices:  Map[String, String],
    links:     Vector[String],
    subgraphs: Vector[String],
    tooltips:  Map[String, String]
) derives CanEqual

/** Gives the text of the labels and the tooltips that the user wrote. The word "label" includes a tooltip below.
  *
  * `FlowDB` cleans each label before it stores it: `List<String>` becomes `List`, and `a < b` becomes `a &lt; b`. A
  * canvas edit prints the whole text from the graph. Thus a graph with the cleaned labels removes text of the user.
  *
  * This object parses the text a second time, with the same parser and with a new `FlowDB` that does not clean. It
  * relies on these facts of Mermaid 11.12.0:
  *   - `FlowDB` calls its own method `sanitizeText` for each label, and a program can replace that method.
  *   - The parser writes into the database that `parser.parser.yy` holds.
  *   - The clean step does not change a text with no `<`.
  *   - The two reads give the same nodes, and they give the links and the subgraphs in the same order.
  *
  * A new version of Mermaid can change these facts. `MermaidSourceLabelSpec` then fails.
  *
  * The new `FlowDB` also clears the title and the accTitle of the diagram, because Mermaid keeps them in one global
  * place. Thus the caller reads the title before it calls [[labelsOf]].
  */
object MermaidSecondRead:

  /** The label of each element of `diagram` for the graph. `db` is the database that the first parse filled.
    *
    * A failure of the second read does not stop the read of the diagram. The labels are then the cleaned labels, and the
    * console shows a warning.
    */
  def labelsOf(diagram: Diagram, db: DiagramYY): FlowchartLabels =
    val cleaned = storedLabels(db)
    if !diagram.text.contains("<") then cleaned
    else
      Try(choose(cleaned, sourceLabels(diagram, db), db.sanitizeText(_))) match
        case Success(Some(labels)) => labels
        case Success(None) =>
          warn("the second read gives other nodes, links, subgraphs or tooltips than the first read")
          cleaned
        case Failure(e) =>
          warn(e.toString)
          cleaned

  /** The label of each element: the source label when `FlowDB` makes the cleaned label from it, or else the cleaned label.
    * `clean` is the clean step of `FlowDB`.
    *
    * `FlowDB` does not clean each label. For example, it stores the label of `A@{ label: "w<T>" }` as it is. The check
    * then fails, and the two labels are equal.
    *
    * The result has the nodes, the links, the subgraphs and the tooltips of `cleaned`. It is `None` when `source` has
    * other ones, because a source label can then belong to a different element.
    */
  def choose(cleaned: FlowchartLabels, source: FlowchartLabels, clean: String => String): Option[FlowchartLabels] =
    def chosen(stored: String => String)(cleanedLabel: String, sourceLabel: String): String =
      if stored(sourceLabel) == cleanedLabel then sourceLabel else cleanedLabel
    // The label that `FlowDB` stores. `FlowDB` changes a label again after the clean step. For a node or a link, it
    // removes a pair of quotes at the two ends. For a title of a subgraph, it removes the spaces at the two ends. It
    // does not change a tooltip again.
    def ofNodeOrLink(label: String) = withoutQuotes(clean(label))
    def ofSubgraph(title: String)   = clean(title).trim
    val sameElements =
      cleaned.vertices.keySet == source.vertices.keySet &&
        cleaned.links.size == source.links.size &&
        cleaned.subgraphs.size == source.subgraphs.size &&
        cleaned.tooltips.keySet == source.tooltips.keySet
    Option.when(sameElements):
      FlowchartLabels(
        vertices = cleaned.vertices.transform((id, label) => source.vertices.get(id).fold(label)(chosen(ofNodeOrLink)(label, _))),
        links = cleaned.links.zip(source.links).map(chosen(ofNodeOrLink)(_, _)),
        subgraphs = cleaned.subgraphs.zip(source.subgraphs).map(chosen(ofSubgraph)(_, _)),
        tooltips = cleaned.tooltips.transform((id, tooltip) => source.tooltips.get(id).fold(tooltip)(chosen(clean)(tooltip, _)))
      )

  private def withoutQuotes(label: String): String =
    if label.length >= 2 && label.startsWith("\"") && label.endsWith("\"") then label.substring(1, label.length - 1) else label

  private def storedLabels(db: DiagramYY): FlowchartLabels =
    val vertices  = MermaidBackend.entriesOf(db.getVertices())
    val subgraphs = db.getSubGraphs().toVector
    FlowchartLabels(
      vertices = vertices.map((id, vertex) => id -> vertex.text),
      links = db.getEdges().toVector.map(_.text.getOrElse("")),
      subgraphs = subgraphs.map(_.title.getOrElse("")),
      // `FlowDB` stores the tooltip of a `click` line also when the id has no vertex.
      tooltips = (vertices.keysIterator ++ subgraphs.iterator.map(_.id)).flatMap(id => db.getTooltip(id).toOption.map(id -> _)).toMap
    )

  /** Parse the text of `diagram` again, into a new database that does not clean. The parser has `db` again after this
    * read, also when the parse fails.
    */
  private def sourceLabels(diagram: Diagram, db: DiagramYY): FlowchartLabels =
    val parser    = diagram.parser.getOrElse(throw new Exception("the diagram has no parser"))
    val generated = parser.parser.getOrElse(throw new Exception("the parser of the diagram has no generated parser"))
    val newDb     = databaseWithNoClean(db)
    generated.yy = newDb
    try parser.parse(diagram.text)
    finally generated.yy = db
    storedLabels(newDb)

  /** A new and empty database of the class of `db`. It stores each label as the source has it. */
  private def databaseWithNoClean(db: DiagramYY): DiagramYY =
    val newDb = js.Dynamic.newInstance(db.asInstanceOf[js.Dynamic].constructor)()
    newDb.sanitizeText = ((label: js.Any) => label): js.Function1[js.Any, js.Any]
    newDb.asInstanceOf[DiagramYY]

  /** Say on the console that the graph has the cleaned labels of Mermaid, and why. */
  private[mermaid] def warn(reason: String): Unit =
    dom.console.warn(s"[mermaid] the graph has the cleaned labels, because the source labels are not available: $reason")
