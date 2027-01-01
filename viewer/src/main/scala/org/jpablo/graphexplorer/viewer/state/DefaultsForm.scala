package org.jpablo.graphexplorer.viewer.state

import com.raquo.airstream.core.Signal
import com.raquo.airstream.state.Var
import org.jpablo.graphexplorer.gxcore.patch.{DefaultEdits, DefaultPlace}
import org.jpablo.graphexplorer.viewer.backends.DiagramFormat
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.Label
import org.jpablo.graphexplorer.viewer.graph.{AttributesOps, DefaultTarget, ViewerGraph}
import org.jpablo.graphexplorer.viewer.models.*
import org.jpablo.graphexplorer.viewer.settings.{Context, Contexts}

/** The default statements of the kind `target` of one scope, for the rows of the inspector (ADR 0007, step 5).
  *
  * The form reads the text, and it writes the text ([[DefaultEdits]]): the graph has only the effective values. While the
  * text has an error, the form shows the last statements that it read, and it ignores a write, as each canvas edit does.
  *
  * @param scope the group of the statements, or None for the diagram
  */
final class DefaultsForm(state: ViewerState, val scope: Option[GroupId], val target: DefaultTarget):

  private type Source  = (String, ViewerGraph)
  private type Entries = Either[String, Vector[DefaultEdits.Entry]]

  /** The last source that the form read, with its statements. Each row reads the same source, thus one read serves all. The
    * form is the only owner, and it lives as long as its view.
    */
  private var last: Option[(Source, Entries)] = None

  private def parse(text: String): Either[String, ViewerGraph] =
    state.languages.patcher(DiagramFormat.DOT).toRight("no patcher for DOT").flatMap(_.parse(text))

  private def read(source: Option[Source]): Entries =
    source match
      case None => last.fold(Right(Vector.empty))(_._2)
      case Some((text, graph)) =>
        last.collect { case ((t, g), known) if (t eq text) && (g eq graph) => known }.getOrElse:
          val found = DefaultEdits.entries(text, graph, scope, target, parse).left.map(_.message)
          last = Some((text, graph) -> found)
          found

  /** The statements in the order of the text, or the reason for no statements. With no statement in the text, there is one
    * entry, with the place of a new one.
    */
  val entries: Signal[Entries] = state.phases.syncedSource.map(read).distinct

  /** The line of each statement in the text. */
  val lines: Signal[Vector[Int]] =
    state.phases.syncedSource
      .map: source =>
        for
          (text, _) <- source.toVector
          entry     <- read(source).getOrElse(Vector.empty)
          span      <- entry.span
        yield text.substring(0, span.start).count(_ == '\n') + 1
      .distinct

  /** The number of elements that the statement `index` reaches. */
  def reached(index: Int): Signal[Int] = state.fullGraph.map(_.countReached(scope, target, index)).distinct

  def entry(index: Int): Signal[Option[DefaultEdits.Entry]] = entries.map(_.toOption.flatMap(_.lift(index)))

  /** [[entry]] now, for the handler of a click. */
  def entryNow(index: Int): Option[DefaultEdits.Entry] = read(state.phases.syncedSourceNow).toOption.flatMap(_.lift(index))

  /** The rows of the statement `index`. */
  def updates(index: Int): Var[AttributeUpdates] =
    state.phases.textForm(source => read(source).toOption.flatMap(_.lift(index)).fold(AttributeUpdates.of())(valuesOf)):
      (text, graph, next) => DefaultEdits.write(text, graph, DefaultPlace(scope, target, index), next, parse)

  /** Removes the values of the statement `index`, and the statement with them. */
  def reset(index: Int): Unit =
    state.phases.editText((text, graph) => DefaultEdits.reset(text, graph, DefaultPlace(scope, target, index), parse))

  private def valuesOf(entry: DefaultEdits.Entry): AttributeUpdates =
    AttributesOps.elementAttributesUpdates(ElementIds(Set(entry.element))).get(entry.graph)

  /** The context of the rows (ADR 0005): an element with only the values of the statement. An arrow gets a label there. Else
    * the rows of the font have no effect, and a default font of the arrows is usual.
    */
  def contexts(index: Int): Signal[Seq[Context]] =
    entry(index).combineWithFn(state.settingsDrawing, state.settingsLanguage): (found, drawing, language) =>
      found.toSeq.flatMap: e =>
        val graph = e.element match
          case id: ArrowId => e.graph.updateAttributes(ElementIds(Set(id)), AttributeUpdates.of(Label -> "text"))
          case _           => e.graph
        Contexts.element(drawing, language, graph, e.element)
