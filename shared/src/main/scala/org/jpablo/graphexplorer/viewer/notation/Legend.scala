package org.jpablo.graphexplorer.viewer.notation

import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.Attributes

/** The type of element that a row of a legend explains. */
enum LegendPart derives CanEqual:
  case Node, Group, Arrow

/** One row of a legend: a kind or a modifier of a notation, with a sample element that has its look (ADR 0006).
  *
  * @param name
  *   the value of `kind` for a kind. For a modifier: the attribute (`sealed`) when the value is `true`, or else the
  *   attribute and the value (`resolved=guess`).
  * @param look
  *   the look of the sample. A modifier row puts the look of the modifier on a plain element.
  */
final case class LegendRow(part: LegendPart, name: String, meaning: String, look: Look):

  /** A DOT text that draws one sample element of the part, with the look. */
  def sampleDot: String =
    val page = """graph [pad="0.02", margin="0", bgcolor="transparent"];"""
    part match
      case LegendPart.Node =>
        s"""digraph legend { $page node [label="", width="0.5", height="0.3", fixedsize="true"]; sample ${Legend.attrList(look)}; }"""
      case LegendPart.Group =>
        val attrs = look.dot.map((k, v) => s"$k=${Legend.quote(v)};").mkString(" ")
        s"""digraph legend { $page subgraph cluster_sample { $attrs label=""; sample [shape="box", style="invis", label="", width="0.45", height="0.1", fixedsize="true"]; } }"""
      case LegendPart.Arrow =>
        // The ends are thin and invisible, but high: the box of the graph must hold the arrow head, or the SVG cuts it.
        s"""digraph legend { $page rankdir="LR"; ranksep="0.45"; node [shape="none", style="invis", label="", width="0.01", height="0.2", fixedsize="true"]; edge [fontsize="10"]; tail -> head ${Legend.attrList(look)}; }"""

  /** The SVG text of the sample, or the errors of Graphviz. The row keeps the result, because a row of a known
    * notation is made one time (see [[Legend.full]]).
    */
  lazy val sampleSvg: Either[String, String] =
    val result = ScalaGraphviz.renderFormats(sampleDot, Seq("svg"))
    result.output
      .get("svg")
      .filter(_ => result.status == "success")
      .toRight(result.errors.map(_.message).mkString("; "))

/** The legend of a diagram: the title of its notation, and one row for each kind and each modifier that the view
  * shows (ADR 0006). The rows have the order of the notation: the nodes, the groups, then the arrows; in each, the
  * kinds, then the modifiers. The source holds no legend.
  */
final case class Legend(title: String, rows: Seq[LegendRow])

object Legend:

  /** A row, and the test of an element that the row explains. */
  private final class Entry(val row: LegendRow, val shows: Attributes => Boolean)

  /** A modifier draws on this element in its sample. */
  private val plainNode = Look.of("shape" -> "box")

  private def entries(n: Notation): Seq[Entry] =
    def of(part: LegendPart, rules: ElementRules, plain: Look): Seq[Entry] =
      rules.kinds.map: k =>
        Entry(
          LegendRow(part, k.name, k.meaning, k.look),
          _.get(Notation.KindAttribute).exists(_.toString == k.name)
        )
      ++ rules.modifiers.map: m =>
        val name = if m.value == "true" then m.attribute else s"${m.attribute}=${m.value}"
        Entry(LegendRow(part, name, m.meaning, Look(plain.dot ++ m.look.dot)), m.appliesTo)
    of(LegendPart.Node, n.nodes, plainNode) ++ of(LegendPart.Group, n.groups, Look.none) ++
      of(LegendPart.Arrow, n.arrows, Look.none)

  /** The rows of each known notation, made one time. Thus each sample renders one time. */
  private lazy val known: Map[String, Seq[Entry]] = Notation.all.map(n => n.id -> entries(n)).toMap

  private def entriesOf(n: Notation): Seq[Entry] = known.getOrElse(n.id, entries(n))

  /** The legend with all the kinds and all the modifiers of `n`. */
  def full(n: Notation): Legend = Legend(n.title, entriesOf(n).map(_.row))

  /** The legend of `graph`: the rows of the kinds and the modifiers that its elements have. Give the graph of the
    * view, so that a hidden element adds no row. A graph with no known notation, or with no row, has no legend.
    */
  def of(graph: ViewerGraph): Option[Legend] =
    Notation.of(graph).flatMap: n =>
      val elements: Map[LegendPart, Seq[Attributes]] = Map(
        LegendPart.Node  -> graph.nodes.values.map(_.attributes).toSeq,
        LegendPart.Group -> graph.groups.values.map(_.attributes).toSeq,
        LegendPart.Arrow -> graph.arrows.values.map(_.attributes).toSeq
      )
      val rows = entriesOf(n).filter(e => elements(e.row.part).exists(e.shows)).map(_.row)
      Option.when(rows.nonEmpty)(Legend(n.title, rows))

  private[notation] def quote(value: String): String = "\"" + value.replace("\"", "\\\"") + "\""

  private[notation] def attrList(look: Look): String =
    look.dot.map((k, v) => s"$k=${quote(v)}").mkString("[", ", ", "]")
