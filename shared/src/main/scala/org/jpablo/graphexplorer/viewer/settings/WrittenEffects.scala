package org.jpablo.graphexplorer.viewer.settings

import org.jpablo.graphexplorer.viewer.backends.mermaid.{MermaidShape, MermaidShapes}
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.{BorderStyle, CornerStyle, EdgeStyle, InvisibleStyle, Shape, Style}
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.{ArrowId, ElementId, GroupId, NodeId}

/** One value that a command wrote: the attribute `name` with the value `value` on an element, or on the diagram when
  * `element` is None. An empty value removes the attribute.
  */
final case class Written(element: Option[ElementId], name: String, value: String) derives CanEqual

/** A written value that has no effect in the context of its element (ADR 0005, "The CLI").
  *
  * @param value the value that the rule reads. For `style`, it is one part of the written value (`rounded`).
  */
final case class NoEffect(written: Written, value: String, reason: Reason, fix: Fix) derives CanEqual:
  def attribute: String = written.name

/** The effects of the values that a command wrote (ADR 0005, "The CLI").
  *
  * The function reads the same registry ([[Settings]]), the same rules and the same contexts ([[Contexts]]) as the
  * UI. Thus the CLI warns about a value when the panel of the app hides it.
  *
  * A value that has no setting in the registry gets no effect: the registry has no rule for it.
  */
object WrittenEffects:

  /** Each written value of `written` that has no effect, in the order of `written`.
    *
    * @param drawing  what draws the diagram ([[Drawing.of]], law 5)
    * @param language the language of the source
    * @param graph    the graph as the app reads it after the write
    */
  def noEffect(drawing: Drawing, language: Language, graph: ViewerGraph, written: Seq[Written]): Vector[NoEffect] =
    written.toVector.flatMap: w =>
      val context = w.element match
        case None     => Some(Contexts.diagram(drawing, language, graph))
        case Some(id) => Contexts.element(drawing, language, graph, id)
      if w.value.isEmpty then Vector.empty
      else
        context.toVector.flatMap: c =>
          rules(c.kind, w.name, w.value).flatMap: (value, rule) =>
            rule.check(c).map(f => NoEffect(w, value, f.reason, f.fix))

  /** The kind of an element, or the Diagram for None. */
  def kindOf(element: Option[ElementId]): Kind = element match
    case None             => Kind.Diagram
    case Some(_: NodeId)  => Kind.Node
    case Some(_: ArrowId) => Kind.Arrow
    case Some(_: GroupId) => Kind.Group

  /** The rules that the value `value` of the attribute `name` writes on an element of kind `kind`, each one with the
    * value that it reads. No rule when the registry has no setting for the attribute.
    *
    *   - The rule of a value is the rule of its row and, when the registry lists the value as an option of the row,
    *     the rule of the option (`&&`, so the reason is the first failure in the order of the dimensions).
    *   - A `style` value of a node or a group has parts, and each part has a row of its own: Corner (`rounded`,
    *     `diagonals`), Border style (`dashed`, `dotted`, `solid`) and Invisible (`invis`). Another part (`filled`) has no
    *     row. Each part of the `style` value of an arrow is an option of the Style row.
    *   - A Graphviz shape of a node also writes the Mermaid figure with the same DOT form, when the pair is exact
    *     ([[MermaidShapes.nameOf]]). Thus `shape=circle` has an effect on a Mermaid flowchart, where the Mermaid Shape row
    *     replaces the Shape row. The reason comes from the Shape row.
    */
  def rules(kind: Kind, name: String, value: String): Vector[(String, Rule)] =
    if name == Style.attrId.value && kind != Kind.Diagram then
      value.split(",").toVector.map(_.trim).filter(_.nonEmpty).distinct.flatMap: part =>
        val row =
          if kind == Kind.Arrow then Some(EdgeStyle.attrId.value)
          else if CornerStyle.values.exists(_.toString == part) then Some(CornerStyle.attrId.value)
          else if BorderStyle.values.exists(_.toString == part) then Some(BorderStyle.attrId.value)
          else if part == InvisibleStyle.invis then Some(InvisibleStyle.attrId.value)
          else None
        row.flatMap(rowAndOption(kind, _, part)).map(part -> _)
    else
      val main = rowAndOption(kind, name, value)
      val figure =
        if kind != Kind.Node || name != Shape.attrId.value then None
        else
          // Only an exact pair: the printer writes the Mermaid figure of a DOT form only when the form gives its name
          // back. Another figure needs the kept name (`mermaid_shape`).
          MermaidShapes.nameOf(MermaidShapes.formOf(value))
            .flatMap(MermaidShapes.paletteShape)
            .flatMap(p => rowAndOption(Kind.Node, MermaidShape.attrId.value, p.name))
      main.map(rule => value -> figure.fold(rule)(rule || _)).toVector

  /** The rule of the row `id` of the kind `kind`, and of its option `option` when the registry lists it. None when the
    * registry has no setting for the attribute.
    */
  private def rowAndOption(kind: Kind, id: String, option: String): Option[Rule] =
    val settings = Settings.all.filter(s => s.kind == kind && s.id.value == id)
    val row      = settings.find(_.option.isEmpty).map(_.rule)
    val choice   = settings.find(_.option.contains(option)).map(_.rule)
    (row.toList ++ choice.toList).reduceOption(_ && _)
