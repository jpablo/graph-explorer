package org.jpablo.graphexplorer.viewer.backends.mermaid

import org.scalajs.dom

import scala.scalajs.js
import scala.util.{Failure, Success, Try}

/** Gives the link of a line `click S href "url"` to the subgraph `S`.
  *
  * For that line, `FlowDB` stores the URL only on a vertex `S` that exists at the line. It also gives the class
  * `clickable` to the vertex and to the subgraph. A subgraph has a vertex only when an arrow, a `style` line or a `:::`
  * names it. Thus the database can have a subgraph with the class and with no URL.
  *
  * This object then parses the text a second time, with the same parser and with a new `FlowDB`. Before the parse, the
  * new database gets a vertex for the subgraph. `MermaidSecondRead` has its own parse, because a database with a new
  * vertex does not have the vertices of the first parse. This object relies on these facts of Mermaid 11.12.0:
  *   - `FlowDB.addVertex(id)` adds a vertex, and the parse keeps that vertex.
  *   - The parser writes into the database that `parser.parser.yy` holds.
  *
  * A new version of Mermaid can change these facts. `MermaidSubgraphLinkSpec` then fails.
  *
  * The new `FlowDB` also clears the title and the accTitle of the diagram, because Mermaid keeps them in one global
  * place. Thus the caller reads the title before it calls [[withLinks]].
  */
object MermaidSubgraphLinks:

  /** `subgraphs`, with the link of each subgraph whose link is not on its vertex. `db` is the database that the first
    * parse filled, and `vertices` are its vertices. `tooltips` has the tooltips of the source (see `MermaidSecondRead`),
    * because the new `FlowDB` cleans a tooltip too.
    *
    * A failure of the second parse does not stop the read of the diagram. The subgraphs then have no link, and the
    * console shows a warning.
    */
  def withLinks(
      diagram:   Diagram,
      db:        DiagramYY,
      vertices:  Map[String, MermaidVertex],
      subgraphs: List[MermaidSubgraph],
      tooltips:  Map[String, String]
  ): List[MermaidSubgraph] =
    val ids = subgraphs
      .filter(s => s.classes.contains(ClickableClass) && vertices.get(s.id).forall(_.link.isEmpty))
      .map(_.id)
      .distinct
    if ids.isEmpty then subgraphs
    else
      Try(secondRead(diagram, db, ids, tooltips)) match
        case Success(links) => subgraphs.map(s => s.copy(link = links.get(s.id)))
        case Failure(e) =>
          dom.console.warn(
            s"[mermaid] the graph can miss the link of these subgraphs: ${ids.mkString(", ")}. The second parse failed: $e"
          )
          subgraphs

  /** The link of each subgraph of `ids` that has one. The parser has `db` again after this read, also when the parse
    * fails.
    */
  private def secondRead(
      diagram:  Diagram,
      db:       DiagramYY,
      ids:      List[String],
      tooltips: Map[String, String]
  ): Map[String, MermaidClickLink] =
    val parser    = diagram.parser.getOrElse(throw new Exception("the diagram has no parser"))
    val generated = parser.parser.getOrElse(throw new Exception("the parser of the diagram has no generated parser"))
    val newDb     = databaseWithVertices(db, ids)
    generated.yy = newDb
    try parser.parse(diagram.text)
    finally generated.yy = db
    val vertices = MermaidBackend.entriesOf(newDb.getVertices())
    ids.flatMap(id => vertices.get(id).flatMap(linkOf(_, tooltips.get(id))).map(id -> _)).toMap

  /** A new database of the class of `db`, with only the vertices `ids`. */
  private def databaseWithVertices(db: DiagramYY, ids: List[String]): DiagramYY =
    val newDb = js.Dynamic.newInstance(db.asInstanceOf[js.Dynamic].constructor)()
    ids.foreach(id => newDb.addVertex(id))
    newDb.asInstanceOf[DiagramYY]

  private def linkOf(vertex: MermaidVertexJS, tooltip: Option[String]): Option[MermaidClickLink] =
    def text(value: Option[String]) = value.filter(_.trim.nonEmpty).map(MermaidSourceScan.decodeEntityCodes)
    text(vertex.link.toOption).map(url => MermaidClickLink(url, text(tooltip), text(vertex.linkTarget.toOption)))
