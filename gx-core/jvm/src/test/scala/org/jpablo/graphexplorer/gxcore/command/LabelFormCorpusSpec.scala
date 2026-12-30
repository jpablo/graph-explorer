package org.jpablo.graphexplorer.gxcore.command

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.dotlang.DotParser
import org.jpablo.graphexplorer.graphviz.model.{AttrResolver, Attrs, RGraph, RSubgraph}

import java.nio.file.{Files, Path, Paths}
import scala.jdk.CollectionConverters.*

/** The form of each label of the Graphviz corpus (`"..."` or `<...>`) stays the same after a read and a print.
  *
  * The engine resolves the source and the printed text, and the test compares the form of each label. The engine is the
  * oracle here: its lexer knows the form.
  */
class LabelFormCorpusSpec extends FunSuite:

  override val munitTimeout = scala.concurrent.duration.Duration(120, "s")

  private val corpus: Path =
    val here = Paths.get("").toAbsolutePath.resolve("graphviz/corpus")
    if Files.isDirectory(here) then here
    else Paths.get("").toAbsolutePath.getParent.getParent.resolve("graphviz/corpus")

  private lazy val files: Vector[Path] =
    Files.list(corpus).iterator().asScala.toVector.filter(_.toString.endsWith(".dot")).sortBy(_.getFileName.toString)

  private val keys = Vector("label", "xlabel", "headlabel", "taillabel")

  /** A label with a value. `what` is the kind of its owner and its key. It has no name of an owner, because the printer
    * can change a name (`g1` becomes `cluster_g1`). `text` has no blanks, because the printer indents the tags of a
    * table.
    */
  private final case class Label(what: String, text: String, html: Boolean) derives CanEqual

  private def label(what: String, text: String, html: Boolean): Option[Label] =
    Option.when(text.nonEmpty)(Label(what, text.filterNot(_.isWhitespace), html))

  private def labels(g: RGraph): Vector[Label] =
    def of(kind: String, attrs: Attrs): Vector[Label] =
      keys.flatMap(k => attrs.get(k).flatMap(label(s"$kind $k", _, attrs.isHtml(k))))
    def groups(s: RSubgraph): Vector[Label] =
      Option.when(s.isCluster)(label("group label", s.label, s.labelHtml)).flatten.toVector ++ s.children.flatMap(groups)
    g.nodes.flatMap(n => of("node", n.attrs)) ++ g.edges.flatMap(e => of("arrow", e.attrs)) ++
      g.subgraphs.flatMap(groups) ++ of("diagram", g.rootAttrs)

  private def htmlCounts(ls: Vector[Label]): Map[String, Int] = ls.filter(_.html).groupBy(_.what).transform((_, v) => v.size)

  private def resolved(text: String): Option[RGraph] = DotParser.parse(text).toOption.map(AttrResolver.resolve)

  test("each label of the corpus keeps its form after a read and a print"):
    var compared = 0
    val wrong    = Vector.newBuilder[String]
    for
      file   <- files
      text    = Files.readString(file)
      source <- resolved(text)
      graph  <- DiagramText.parse(text).toOption
    do
      resolved(DiagramText.render(graph)) match
        case None => wrong += s"${file.getFileName}: the printed text has no parse"
        case Some(printed) =>
          val (was, is) = (labels(source), labels(printed))
          compared += was.size
          val changed   = is.filter(l => !was.contains(l) && was.contains(l.copy(html = !l.html))).distinct
          if changed.nonEmpty then wrong += s"${file.getFileName}: ${changed.take(4).mkString("; ")}"
          // The number also finds a changed form when the printer wrote the text in a different way.
          if htmlCounts(is) != htmlCounts(was) then
            wrong += s"${file.getFileName}: the HTML-like labels were ${htmlCounts(was)}, and are ${htmlCounts(is)}"
    assert(compared > 500, s"only $compared labels")
    val faults = wrong.result()
    assert(faults.isEmpty, faults.mkString(s"${faults.size} faults:\n", "\n", ""))
