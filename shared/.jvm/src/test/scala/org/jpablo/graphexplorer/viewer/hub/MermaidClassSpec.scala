package org.jpablo.graphexplorer.viewer.hub

import munit.FunSuite
import org.jpablo.graphexplorer.viewer.hub.HubCorpus.*
import org.jpablo.graphexplorer.viewer.hub.mermaid.MermaidClass
import org.jpablo.graphexplorer.viewer.notation.ClassDiagram

import java.nio.file.Path

/** The Mermaid class reader and printer on the corpus of real diagrams, with Mermaid 11.12 as the oracle. */
class MermaidClassSpec extends FunSuite:

  private val files = HubCorpus.files("mermaid", ".mmd")

  private def parsed(p: Path): Source = MermaidClass.parse(read(p)).fold(e => fail(s"$p: $e"), identity)

  private def oracle(p: Path): MermaidOracle.View =
    MermaidOracle.fromOracle(ujson.read(read(sibling(p, ".oracle.json")))).fold(e => fail(s"$p: Mermaid: $e"), identity)

  test("the corpus has the files"):
    assert(files.size >= 15, files.toString)

  for f <- files do
    test(s"${name(f)}: the hub reads the file as Mermaid does"):
      assertEquals(MermaidOracle.fromModel(parsed(f).model), oracle(f))

    test(s"${name(f)}: the model agrees with the schema"):
      assertEquals(Schema.check(ClassDiagram.notation, parsed(f).model), Vector.empty)

    test(s"${name(f)}: the statements cover each line that is not empty, and do not overlap"):
      val src     = parsed(f)
      val covered = src.stmts.flatMap(_.lines)
      assertEquals(covered.distinct, covered, "two statements share a line")
      val blank = src.lines.indices.filter(i => src.lines(i).trim.isEmpty).toSet
      assertEquals(src.lines.indices.filterNot(covered.toSet).filterNot(blank).toVector, Vector.empty[Int])

    test(s"${name(f)}: the print is the golden file, and Mermaid reads the print as the hub does"):
      val printed = MermaidClass.print(parsed(f).model)
      val golden  = f.resolveSibling("printed").resolve(f.getFileName)
      if !java.nio.file.Files.exists(golden) || read(golden) != printed then
        val out = actual(s"printed/${f.getFileName}")
        write(out, printed)
        fail(s"the print differs from $golden. To accept it, run: cp $out $golden, then run the oracle script again")
      val back = MermaidClass.parse(printed).fold(e => fail(e), identity)
      assertEquals(MermaidOracle.fromModel(back.model), oracle(golden))

    test(s"${name(f)}: L7: a read of the print gives the model without the losses"):
      val m    = parsed(f).model
      val back = MermaidClass.parse(MermaidClass.print(m)).map(_.model)
      assertEquals(back, Right(Loss.strip(m, MermaidClass.losses(m))))

    test(s"${name(f)}: L2: the splice of the same model gives the same text"):
      val src = parsed(f)
      assertEquals(MermaidClass.write(src, src.model), src.text)

  test("the report of the corpus: the opaque statements and the partial reads"):
    val report = files.map: f =>
      val src   = parsed(f)
      val lines = src.opaque.map((s, r) => s"  line ${s.start + 1}: opaque, $r: ${src.lines(s.start).trim}") ++
        src.partial.map(s => s"  line ${s.start + 1}: partial, ${s.partial.mkString("; ")}: ${src.lines(s.start).trim}")
      val losses = MermaidClass.losses(src.model).map(l => s"  loss: ${l.describe}")
      (Vector(s"${name(f)}: ${src.stmts.count(_.role == Role.Element)} statements") ++ lines ++ losses).mkString("\n")
    write(actual("mermaid-corpus.txt"), report.mkString("\n") + "\n")

  test("a file of another diagram type is not a class diagram"):
    assert(MermaidClass.parse("flowchart LR\n  a --> b\n").isLeft)

  test("a class body with no end is an error"):
    assert(MermaidClass.parse("classDiagram\n  class A {\n    +x\n").isLeft)
