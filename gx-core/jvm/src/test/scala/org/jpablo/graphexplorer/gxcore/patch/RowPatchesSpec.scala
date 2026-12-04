package org.jpablo.graphexplorer.gxcore.patch

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.dotlang.{CstParser, Span}
import org.jpablo.graphexplorer.gxcore.command.{AttributeForms, DiagramText, SourceCommand, SourceCommands, SourceResult}
import org.jpablo.graphexplorer.viewer.formats.dot.HtmlLabelOps
import org.jpablo.graphexplorer.viewer.formats.dot.ast.AttrValue
import org.jpablo.graphexplorer.viewer.graph.{AttributesOps, ViewerGraph}
import org.jpablo.graphexplorer.viewer.models.*

import java.nio.file.{Files, Path, Paths}
import scala.jdk.CollectionConverters.*

/** The text patches of the attribute rows of the viewer (design D2, second slice), on the files of the Graphviz
  * corpus.
  *
  * The rows of the viewer send the commands of `AttributeForms`: `ChangeAttributes` for the selection toolbar, the
  * diagram commands for the Diagram panel, and the cell commands for the rows of a cell of an HTML-like table. The
  * viewer gives the model edit of these commands to the planner (`DotPatcher`). `DotPatchLawsSpec` sweeps the commands
  * of `gx set`. This sweep sends the commands of the rows, and it adds the cells.
  *
  * For each patch the sweep checks these laws of the design (B.2):
  *
  *   - L1 for a cell: the parse of the patched text gives the cell the new value. The planner checks the whole model.
  *   - L2: a row write that changes no value gives no command, or the same bytes.
  *   - L3: the text outside the spans of the patch keeps the same bytes. A cell patch also changes only the bytes of
  *     the label of its table, or it adds a new statement or attribute list.
  *   - L5: the inverse patch gives back the same bytes.
  *
  * The parse is the gx parse (`DiagramText.parse`). The viewer parse also removes a line break at the start of a label,
  * and it reads a text for a layout engine other than `dot` with viz-js. The sweep prints the count of patches and of
  * fallbacks.
  */
class RowPatchesSpec extends FunSuite:

  override val munitTimeout = scala.concurrent.duration.Duration(600, "s")

  private val corpus: Path =
    val here = Paths.get("").toAbsolutePath.resolve("graphviz/corpus")
    if Files.isDirectory(here) then here
    else Paths.get("").toAbsolutePath.getParent.getParent.resolve("graphviz/corpus")

  /** Each corpus file that the gx parse reads, with its text and its model. */
  private lazy val files: Vector[(String, String, ViewerGraph)] =
    Files.list(corpus).iterator().asScala.toVector
      .filter(_.getFileName.toString.endsWith(".dot"))
      .sortBy(_.getFileName.toString)
      .flatMap: p =>
        val text = Files.readString(p)
        DiagramText.parse(text).toOption.map(g => (p.getFileName.toString, text, g))

  // ------------------------------------------------------------- edits

  /** One row write: the form, the element, and the commands of the write. */
  private final case class RowEdit(kind: String, label: String, commands: Vector[SourceCommand], cell: Option[(NodeId, List[Int], String, Option[String])])

  private def put(rows: AttributeUpdates, key: String, value: String): AttributeUpdates =
    AttributeUpdates(rows.statuses + (AttributeId(key) -> AttrStatus.Single(AttrValue(value))))

  private def drop(rows: AttributeUpdates, key: String): AttributeUpdates =
    AttributeUpdates(rows.statuses + (AttributeId(key) -> AttrStatus.Missing))

  /** The keys of a map of rows that a person can remove: no internal key, and no sub-attribute of `style`. */
  private def removable(keys: Iterable[String]): Vector[String] =
    keys.toVector.filterNot(k => k.startsWith("_") || k == "name" || k == "cluster" || k.endsWith("style")).sorted

  /** Some elements of each kind: the first two and the last one. */
  private def sample[A](xs: Vector[A]): Vector[A] = (xs.take(2) ++ xs.takeRight(1)).distinct

  private def elementEdits(graph: ViewerGraph): Vector[RowEdit] =
    val targets: Vector[(String, ElementId)] =
      sample(graph.nodes.keys.toVector).map(id => ("node", id)) ++
        sample(graph.arrows.values.toVector.sortBy(_.seq).map(_.id)).map(id => ("arrow", id)) ++
        sample(graph.elements.groups.keys.toVector.sortBy(_.value)).map(id => ("group", id))
    targets.flatMap: (kind, id) =>
      val rows   = AttributesOps.elementAttributesUpdates(ElementIds(Set(id))).get(graph)
      val write  = (next: AttributeUpdates) => AttributeForms.elements(graph, Set(id), next)
      val keys   = removable(graph.ownRowValues(id).values.keys.map(_.value)).take(1)
      Vector(RowEdit(kind, s"set color ${id.toSvg}", write(put(rows, "color", "red")), None)) ++
        keys.map(k => RowEdit(kind, s"remove $k ${id.toSvg}", write(drop(rows, k)), None))

  private def diagramEdits(graph: ViewerGraph): Vector[RowEdit] =
    val rows  = AttributesOps.diagramAttributesUpdates.get(graph)
    val write = (next: AttributeUpdates) => AttributeForms.diagram(graph, next)
    val keys  = removable(rows.statuses.keys.map(_.value)).take(1)
    Vector(RowEdit("diagram", "set bgcolor", write(put(rows, "bgcolor", "yellow")), None)) ++
      keys.map(k => RowEdit("diagram", s"remove $k", write(drop(rows, k)), None))

  /** The paths of the cells of the top table of the label of `node`, when its label is an HTML-like table. The read
    * of the label is the read of the cell rows (`AttributesOps.cellAttributesUpdates`).
    */
  private def cellPaths(graph: ViewerGraph, node: NodeId): Vector[List[Int]] =
    HtmlLabelOps.parseTable(graph.nodes(node).label.toString).toVector.flatMap: table =>
      table.rows.zipWithIndex.flatMap((row, r) => row.indices.map(c => List(r, c))).toVector

  private def cellEdits(graph: ViewerGraph): Vector[RowEdit] =
    val tables = graph.nodes.keys.toVector.filter(cellPaths(graph, _).nonEmpty).take(3)
    tables.flatMap: node =>
      sample(cellPaths(graph, node)).flatMap: path =>
        val rows  = graph.cellAttributesUpdates(node, path).getOrElse(AttributeUpdates())
        val write = (next: AttributeUpdates) => AttributeForms.cell(graph, node, path, next)
        val keys  = removable(rows.statuses.keys.map(_.value)).filterNot(_ == "port").take(1)
        Vector(RowEdit("cell", s"set bgcolor ${node.value} $path", write(put(rows, "bgcolor", "red")), Some((node, path, "bgcolor", Some("red"))))) ++
          keys.map(k => RowEdit("cell", s"remove $k ${node.value} $path", write(drop(rows, k)), Some((node, path, k, None))))

  // -------------------------------------------------------------- laws

  /** The graph after `commands`, or None when a command refuses. */
  private def run(graph: ViewerGraph, commands: Vector[SourceCommand]): Option[ViewerGraph] =
    commands.foldLeft(Option(graph)): (g, command) =>
      g.flatMap(x => scala.util.Try(SourceCommands.run(x, command)).toOption.flatMap(_.toOption)).flatMap:
        case SourceResult.Updated(next) => Some(next)
        case _                          => None

  /** The spans of the values of `label` of each node statement that names `node`. */
  private def labelSpans(text: String, node: NodeId): Vector[Span] =
    CstParser.parse(text).toOption.toVector.flatMap: cst =>
      DotIndex(cst).mentions.getOrElse(node.value, Vector.empty).flatMap: m =>
        m.stmt.lists.flatMap(_.attrs).filter(_.key.id.value == "label").map(_.value.span)

  private def violations(text: String, before: ViewerGraph, after: ViewerGraph, edit: RowEdit, planned: Planned): Vector[String] =
    val out    = planned.text
    val patch  = planned.patch
    val errors = Vector.newBuilder[String]

    // L2
    if DotPatches.diff(before, after).exists(_.isEmpty) && out != text then errors += "L2: an edit with no change changed the text"

    // L3
    val gaps    = (Vector(0) ++ patch.edits.map(_.span.end)).zip(patch.edits.map(_.span.start) :+ text.length)
    val newGaps = (Vector(0) ++ patch.newSpans.map(_.end)).zip(patch.newSpans.map(_.start) :+ out.length)
    gaps.zip(newGaps).foreach: (g, n) =>
      if text.substring(g._1, g._2) != out.substring(n._1, n._2) then errors += s"L3: the text at ${g._1}..${g._2} changed"

    edit.cell.foreach: (node, path, key, value) =>
      // L3 for a cell: only the label of the table changes, or a new statement or list comes in.
      val labels = labelSpans(text, node)
      patch.edits.filterNot(_.span.isEmpty).foreach: e =>
        if !labels.exists(_.contains(e.span)) then errors += s"L3: a cell patch changes ${e.span} outside the label of ${node.value}"
      // L1 for a cell: the parse of the patched text gives the cell its new value.
      val got = DiagramText.parse(out).toOption.flatMap(_.cellAttributesUpdates(node, path)).map(_.statuses.get(AttributeId(key)))
      val want = value.map(v => AttrStatus.Single(AttrValue(v)))
      if !got.contains(want) then errors += s"L1: the cell $path of ${node.value} has $key=$got, not $want"

    // L5
    if patch.inverse(text)(out) != text then errors += "L5: the inverse patch does not give the text back"
    errors.result()

  // -------------------------------------------------------------- tests

  test("the corpus is where it is expected to be"):
    assert(files.size > 300, s"only ${files.size} corpus files at $corpus")

  test("sweep: the row writes of the viewer on the corpus: each patch keeps the laws; the count of patches and fallbacks"):
    val counts   = scala.collection.mutable.Map.empty[(String, String), Int].withDefaultValue(0)
    val examples = scala.collection.mutable.Map.empty[String, String]
    val broken   = Vector.newBuilder[String]
    for
      (name, text, graph) <- files
      edit                <- elementEdits(graph) ++ diagramEdits(graph) ++ cellEdits(graph)
    do
      if edit.commands.isEmpty then counts((edit.kind, "no command")) += 1
      else
        run(graph, edit.commands) match
          case None => counts((edit.kind, "refused by the model")) += 1
          case Some(after) =>
            DotPatches.plan(text, graph, after, DiagramText.parse) match
              case Right(planned) =>
                counts((edit.kind, if planned.patch.isEmpty then "patch (no change)" else "patch")) += 1
                violations(text, graph, after, edit, planned).foreach(v => broken += s"$name ${edit.label}: $v")
              case Left(f) =>
                counts((edit.kind, s"fallback: ${f.code}")) += 1
                examples.getOrElseUpdate(s"${edit.kind} ${f.code}", s"$name ${edit.label}: ${f.message.take(200)}")
    val planned = counts.filter((k, _) => k._2.startsWith("patch") || k._2.startsWith("fallback"))
    val total   = planned.values.sum
    val patches = planned.filter((k, _) => k._2.startsWith("patch")).values.sum
    println(f"[rows] $total row edits with commands on ${files.size} corpus files: $patches patches (${100.0 * patches / total}%.1f%%)")
    counts.toVector.sortBy((k, n) => (k._1, -n)).foreach((k, n) => println(s"[rows]   ${k._1} / ${k._2}: $n"))
    examples.toVector.sortBy(_._1).foreach((k, e) => println(s"[rows]   example of $k: $e"))
    val bad = broken.result()
    bad.take(10).foreach(v => println(s"[rows]   ${v.take(400)}"))
    assertEquals(bad.take(20), Vector.empty[String], s"${bad.size} violations")
    assert(counts.exists((k, n) => k == ("cell", "patch") && n > 0), "no cell edit got a patch")
