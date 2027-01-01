package org.jpablo.graphexplorer.viewer.graph

import org.jpablo.graphexplorer.viewer.models.{AttributeId, GroupId}

/** Where the value of a row of a panel comes from, for one element (ADR 0007). The two languages use the same type. The
  * look of a notation is not a value of the source: see `Notation.lookValues`.
  */
enum ValueSource derives CanEqual:
  /** The element has the value itself. A reset of the row changes the element.
    *
    * @param overStatement
    *   true when a default statement gives a different value, thus a reset gives that value. The element can also have an
    *   empty value here, for example `color=""`, which stops the value of the statement.
    */
  case Own(overStatement: Boolean)

  /** A Mermaid class (`classDef`) or `linkStyle default` gives the value. Other elements can use it, thus a reset of the
    * row cannot remove it.
    */
  case MermaidClass

  /** A default statement of a DOT text gives the value: the `node [...]` or the `edge [...]` statement `target` in the body
    * of the group `scope`, or in the root graph. A reset of the row changes nothing.
    */
  case Statement(target: DefaultTarget, scope: Option[GroupId])

  def isOwn: Boolean = this match
    case Own(_) => true
    case _      => false

/** The note of a row whose values come only from default statements. It is text for a person.
  *
  * @param place the short name of the place of the statement: "Diagram", or the label of a group
  * @param text  the sentence, for a tooltip
  */
final case class SourceNote(place: String, text: String) derives CanEqual

/** The sources of the rows of a selection.
  *
  * @param sources
  *   for each row, the sources of the value of each element. A row with no value has no entry
  * @param notes
  *   the note of each row whose values come only from default statements
  */
final case class RowSources(sources: Map[AttributeId, Set[ValueSource]], notes: Map[AttributeId, SourceNote]) derives CanEqual:

  def of(row: AttributeId): Set[ValueSource] = sources.getOrElse(row, Set.empty)

  /** False when the values of the row come only from default statements or from Mermaid classes. The row then has no reset
    * button. When at least one element has an own value, the reset removes the own values.
    */
  def isResettable(row: AttributeId): Boolean = sources.get(row).forall(_.exists(_.isOwn))

  /** True when an own value of the selection takes the place of the value of a default statement. The value of the row can
    * then be equal to the default of Graphviz, and a reset still changes it.
    */
  def replacesStatement(row: AttributeId): Boolean = of(row).contains(ValueSource.Own(overStatement = true))

object RowSources:
  val none: RowSources = RowSources(Map.empty, Map.empty)
