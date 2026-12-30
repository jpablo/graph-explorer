package org.jpablo.graphexplorer.viewer.notation

import org.jpablo.graphexplorer.graphviz.Graphviz as ScalaGraphviz
import org.jpablo.graphexplorer.viewer.graph.ViewerGraph
import org.jpablo.graphexplorer.viewer.models.*

/** The type of element that a row of a legend explains. */
enum LegendPart derives CanEqual:
  case Node, Group, Arrow

/** One row of a legend: a kind, a grade or a modifier of a notation, with a sample element that has its look (ADR 0006).
  *
  * @param name
  *   the value of `kind` for a kind, and the attribute for a grade. For a modifier: the attribute (`sealed`) when the
  *   value is `true`, or else the attribute and the value (`resolved=guess`).
  * @param look
  *   the look of the sample. A modifier row puts the look of the modifier on a plain element.
  * @param asText
  *   true for a group that the labels show: the sample is a text, and not a box ([[Kind.inLabel]]).
  */
final case class LegendRow(part: LegendPart, name: String, meaning: String, look: Look, asText: Boolean = false):

  /** The id of the sample in its SVG. Graphviz makes the id of a gradient from it. The samples of a legend are in one
    * page, so two samples with one id would have the same gradient.
    */
  private def sampleId: String = s"legend-${part.toString.toLowerCase}-${name.replaceAll("[^A-Za-z0-9-]", "-")}"

  /** A DOT text that draws one sample element of the part, with the look. */
  def sampleDot: String =
    val page = """graph [pad="0.02", margin="0", bgcolor="transparent"];"""
    def node(attrs: Look) =
      val withId = Look(attrs.dot + ("id" -> sampleId))
      s"""digraph legend { $page node [label="", width="0.5", height="0.3", fixedsize="true"]; sample ${Legend.attrList(withId)}; }"""
    part match
      case _ if asText     => node(Look(look.dot + ("shape" -> "plaintext")))
      case LegendPart.Node => node(look)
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

/** The legend of a diagram: the title of its notation, and one row for each kind, each grade and each modifier that the
  * view shows (ADR 0006). The rows have the order of the notation: the nodes, the groups, then the arrows; in each, the
  * kinds, then the grades, then the modifiers. The source holds no legend.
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
          LegendRow(part, k.name, k.meaning, k.inLabel.getOrElse(k.look), asText = k.inLabel.isDefined),
          _.get(Notation.KindAttribute).exists(_.toString == k.name)
        )
      // An arrow has the color of the node at the same step, so the row of the node explains the two.
      ++ rules.grades.filter(_ => part != LegendPart.Arrow).map: g =>
        Entry(LegendRow(part, g.attribute, g.meaning, g.sample), _.contains(g.attrId))
      ++ rules.modifiers.map: m =>
        val name = if m.value == "true" then m.attribute else s"${m.attribute}=${m.value}"
        Entry(LegendRow(part, name, m.meaning, Look(plain.dot ++ m.look.dot ++ m.sample.dot)), m.appliesTo)
    of(LegendPart.Node, n.nodes, plainNode) ++ of(LegendPart.Group, n.groups, Look.none) ++
      of(LegendPart.Arrow, n.arrows, Look.none)

  /** The rows of each known notation, made one time. Thus each sample renders one time. */
  private lazy val known: Map[String, Seq[Entry]] = Notation.all.map(n => n.id -> entries(n)).toMap

  private def entriesOf(n: Notation): Seq[Entry] = known.getOrElse(n.id, entries(n))

  /** The legend with all the kinds, all the grades and all the modifiers of `n`. */
  def full(n: Notation): Legend = Legend(n.title, entriesOf(n).map(_.row))

  /** The legend of a graph with no hidden element. */
  def of(graph: ViewerGraph): Option[Legend] =
    Notation.of(graph).flatMap(_ => of(graph, Notation.view(graph, ElementIds(), Set.empty, Set.empty)))

  /** The legend of a view: the rows of the kinds, the grades and the modifiers that its elements have. A graph with no
    * known notation, or with no row, has no legend.
    *
    * @param full
    *   the full graph. It gives the grade of each element, and the groups that the labels show.
    * @param view
    *   the graph that the canvas shows, with the source values ([[Notation.view]]). Thus a hidden element adds no row.
    */
  def of(full: ViewerGraph, view: ViewerGraph): Option[Legend] =
    Notation.of(full).flatMap: n =>
      val derived = n.graphRules.derived(full)
      // The nodes of the source that the view shows, also in a stack. A stack has the color of a member.
      val shown = view.nodeIds.flatMap(id => view.stackAt(id).fold(Set(id))(_.members))
      val nodes = view.nodes.values.map(_.attributes) ++ shown.flatMap(derived.get)
      // A group that the labels show has no box in the view: a member shows it.
      val inLabels = shown
        .flatMap(id => Iterator.iterate(full.membership(id))(_.flatMap(full.membership)).take(64).takeWhile(_.isDefined).flatten)
        .flatMap(full.groups.get)
        .filter(g => n.groups.kindOf(g.attributes).exists(_.inLabel.isDefined))
      val elements: Map[LegendPart, Seq[Attributes]] = Map(
        LegendPart.Node  -> nodes.toSeq,
        LegendPart.Group -> (view.groups.values ++ inLabels).map(_.attributes).toSeq,
        LegendPart.Arrow -> view.arrows.values.map(_.attributes).toSeq
      )
      val rows = entriesOf(n).filter(e => elements(e.row.part).exists(e.shows)).map(_.row)
      Option.when(rows.nonEmpty)(Legend(n.title, rows))

  private[notation] def quote(value: String): String = "\"" + value.replace("\"", "\\\"") + "\""

  private[notation] def attrList(look: Look): String =
    look.dot.map((k, v) => s"$k=${quote(v)}").mkString("[", ", ", "]")
