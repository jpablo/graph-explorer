package org.jpablo.graphexplorer.gxcore.command

import munit.FunSuite
import org.jpablo.graphexplorer.graphviz.dotlang.DotParser
import org.jpablo.graphexplorer.graphviz.html.{HtmlLabel, HtmlParser}
import org.jpablo.graphexplorer.graphviz.model.{AttrResolver, Attrs, RGraph, RSubgraph}

import java.nio.file.{Files, Path, Paths}
import scala.jdk.CollectionConverters.*

/** Each HTML-like label of the Graphviz corpus and of the examples is the same label after a read and a print.
  *
  * The engine resolves the source and the printed text. The test compares the parsed labels, thus also each blank in a
  * text. `HtmlLabelPrintSpec` (shared) has the small cases.
  */
class HtmlLabelCorpusSpec extends FunSuite:

  override val munitTimeout = scala.concurrent.duration.Duration(120, "s")

  private val root: Path =
    val here = Paths.get("").toAbsolutePath
    if Files.isDirectory(here.resolve("graphviz/corpus")) then here else here.getParent.getParent

  private lazy val files: Vector[Path] =
    Vector("graphviz/corpus", "viewer/src/main/resources/examples", "viewer/src/test/resources/examples")
      .flatMap(d => Files.walk(root.resolve(d)).iterator().asScala)
      .filter(_.toString.endsWith(".dot"))
      .sortBy(_.toString)

  private val keys = Vector("label", "xlabel", "headlabel", "taillabel")

  /** The texts of the HTML-like labels of `g`, with the kind of the owner and the key. */
  private def labels(g: RGraph): Vector[(String, String)] =
    def of(kind: String, attrs: Attrs): Vector[(String, String)] =
      keys.filter(attrs.isHtml).flatMap(k => attrs.get(k).map(s"$kind $k" -> _))
    def groups(s: RSubgraph): Vector[(String, String)] =
      Option.when(s.isCluster && s.labelHtml)("group label" -> s.label).toVector ++ s.children.flatMap(groups)
    g.nodes.flatMap(n => of("node", n.attrs)) ++ g.edges.flatMap(e => of("arrow", e.attrs)) ++
      g.subgraphs.flatMap(groups) ++ of("diagram", g.rootAttrs)

  private def parsed(labels: Vector[(String, String)]): Vector[(String, Option[HtmlLabel])] =
    labels.map((owner, text) => owner -> HtmlParser.parse(text))

  private def counts[A](values: Vector[A]): Map[A, Int] = values.groupBy(identity).transform((_, v) => v.size)

  private def labelsOf(text: String): Option[Vector[(String, String)]] =
    DotParser.parse(text).toOption.map(AttrResolver.resolve).map(labels)

  private def print(text: String): Option[String] = DiagramText.parse(text).toOption.map(DiagramText.render)

  test("each HTML-like label of the corpus is the same after a read and a print"):
    var compared = 0
    val wrong    = Vector.newBuilder[String]
    for
      file  <- files
      text   = Files.readString(file)
      was   <- labelsOf(text)
      first <- print(text)
    do
      val name = root.relativize(file)
      val is   = labelsOf(first).getOrElse(Vector.empty)
      compared += was.size
      if counts(parsed(was)) != counts(parsed(is)) then
        val lost = parsed(was).diff(parsed(is))
        wrong += s"$name: ${lost.size} of ${was.size} labels changed, for example ${lost.headOption}"
      val again = print(first).flatMap(labelsOf).getOrElse(Vector.empty)
      if counts(is) != counts(again) then wrong += s"$name: the second print gives other labels"
    assert(compared > 100, s"only $compared labels")
    val faults = wrong.result()
    assert(faults.isEmpty, faults.map(_.take(400)).mkString(s"${faults.size} faults:\n", "\n", ""))

end HtmlLabelCorpusSpec
