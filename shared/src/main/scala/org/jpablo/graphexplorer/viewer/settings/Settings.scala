package org.jpablo.graphexplorer.viewer.settings

import org.jpablo.graphexplorer.viewer.formats.dot.attributes.DotAttribute
import org.jpablo.graphexplorer.viewer.models.AttributeId

/** The values that show the effect of a setting in a drawing. The oracle test draws the element with `base`, and
  * again with `base` and each of `values`. The setting applies when one of the drawings differs (ADR 0005,
  * "Verification").
  *
  * An empty `values` means that a drawing cannot show the setting alone (the Engine row changes the drawer).
  */
final case class Probe(base: List[(String, String)], values: List[List[(String, String)]])

object Probe:
  def apply(value: (String, String)*): Probe = Probe(Nil, value.toList.map(List(_)))

  /** The arrows of the diagram of a Diagram probe: parallel arrows and a loop, so that a setting that changes only
    * those shows.
    */
  val arrows: List[(String, String)] =
    List("a" -> "b", "a" -> "b", "a" -> "c", "b" -> "d", "c" -> "d", "d" -> "e", "a" -> "e", "e" -> "f", "c" -> "f", "f" -> "f", "a" -> "d")

  /** The places of the nodes of a Diagram probe in the Manual mode, in points. */
  val places: List[(String, (Int, Int))] =
    List("a" -> (0, 300), "b" -> (-100, 200), "c" -> (100, 200), "d" -> (0, 100), "e" -> (150, 50), "f" -> (50, 0))

  private def quote(v: String): String = "\"" + v.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

  private def attrs(as: Seq[(String, String)]): String = as.map((k, v) => s"$k=${quote(v)}").mkString(" ")

  /** The DOT text of a Diagram probe with the graph attributes `graph`. */
  def diagramText(graph: Seq[(String, String)]): String =
    val lines = graph.map((k, v) => s"  $k=${quote(v)}") ++ arrows.map((s, t) => s"  $s -> $t")
    lines.mkString("digraph G {\n", "\n", "\n}\n")

  /** The DOT text that the Manual mode draws for a Diagram probe: the graph attributes of the free layout, and a
    * pinned place for each node (as `FreeLayout.renderGraph` gives).
    */
  def manualText(graph: Seq[(String, String)]): String =
    val pins  = places.map((n, p) => s"  $n [pos=${quote(s"${p._1},${p._2}!")}]")
    val lines = FreeLayoutAttributes.forRender(graph).map((k, v) => s"  $k=${quote(v)}") ++ pins ++
      arrows.map((s, t) => s"  $s -> $t")
    lines.mkString("digraph G {\n", "\n", "\n}\n")

  /** The DOT text of a node probe: one node with the shape `shape`, the label `text` and the attributes `node`. */
  def nodeText(shape: String, text: String, node: Seq[(String, String)], graph: Seq[(String, String)] = Nil): String =
    val g = graph.map((k, v) => s"  $k=${quote(v)}\n").mkString
    s"digraph G {\n$g  n [${attrs(("shape" -> shape) +: ("label" -> text) +: node)}]\n}\n"

/** One setting that the UI offers: an attribute row of an element kind, or one option of the row.
  *
  * @param option a value of a choice row, for example `rounded` of the Corner row
  */
final case class Setting(kind: Kind, attr: DotAttribute[?], option: Option[String], probe: Probe):
  def id: AttributeId = attr.attrId

  /** The name in the golden file and in the messages: `node orientation`, `node cornerstyle=rounded`. */
  def name: String = s"${kind.noun} ${attr.attrId}${option.fold("")(o => s"=$o")}"

  /** The rule of the setting: the facts of Graphviz on the attribute, and the rules of the renderers. */
  def rule: Rule = Settings.ruleOf(kind, attr, option)

/** The registry of the settings (ADR 0005). The tests and the CLI read it. */
object Settings:
  /** The rows of the Diagram panel. */
  def diagram: List[Setting] = ???

  /** The rows of the node toolbar, and the options of its Corner row. */
  def node: List[Setting] = ???

  def all: List[Setting] = diagram ++ node

  /** The rule of the attribute `attr` on an element of kind `kind`. An attribute with no entry in the registry gets
    * the structural rules and its own facts (`DotAttribute.appliesWhen`).
    */
  def ruleOf(kind: Kind, attr: DotAttribute[?], option: Option[String] = None): Rule = ???

  /** The effect of a row on the elements of a selection, one context for each element (law 4). */
  def effect(kind: Kind, attr: DotAttribute[?], contexts: Seq[Context]): SelectionEffect = ???
