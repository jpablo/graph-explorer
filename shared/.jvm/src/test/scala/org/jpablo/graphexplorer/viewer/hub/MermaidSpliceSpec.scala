package org.jpablo.graphexplorer.viewer.hub

import munit.ScalaCheckSuite
import org.jpablo.graphexplorer.viewer.hub.mermaid.MermaidClass
import org.jpablo.graphexplorer.viewer.notation.Value
import org.scalacheck.Prop.{forAll, propBoolean}
import org.scalacheck.{Gen, Prop}

/** The laws of the statement splice (M.7, writer 2) on the Mermaid corpus.
  *
  *   - L1: `parse(applyToText(t, e)) == applyToModel(parse(t), e)`, for each edit `e` that Mermaid can hold.
  *   - L2: no change of the model, no change of the text.
  *   - L3: an edit of one element changes only the statements of that element.
  */
class MermaidSpliceSpec extends ScalaCheckSuite:

  override def scalaCheckTestParameters = super.scalaCheckTestParameters.withMinSuccessfulTests(300)

  private val sources: Vector[Source] =
    HubCorpus.files("mermaid", ".mmd").map(f => MermaidClass.parse(HubCorpus.read(f)).toOption.get)

  private val genSource: Gen[Source] = Gen.oneOf(sources)

  private def holds(m: SGraph): Boolean = MermaidClass.losses(m).isEmpty

  property("L1: a read of the splice gives the edited model, for a list of edits"):
    forAll(genSource.flatMap(s => HubGen.edits(s.model, 6).map(s -> _))): (src0, es) =>
      es.foldLeft[(Source, Prop)]((src0, Prop.passed)):
        case ((src, prop), e) =>
          val after = Edit.applyTo(src.model, e)
          if !holds(after) then (src, prop)
          else
            val text = MermaidClass.write(src, after)
            MermaidClass.parse(text) match
              case Left(err) => (src, prop && (false :| s"after $e the text does not parse: $err\n$text"))
              case Right(next) =>
                (next, prop && ((next.model == after) :| s"after $e:\n$text\nmodel ${next.model}\nexpected $after"))
      ._2

  property("L2: the splice of a model with no change gives the text, after any list of edits"):
    forAll(genSource.flatMap(s => HubGen.edits(s.model, 4).map(s -> _))): (src0, es) =>
      val last = es.foldLeft(src0): (src, e) =>
        val after = Edit.applyTo(src.model, e)
        if holds(after) then MermaidClass.parse(MermaidClass.write(src, after)).toOption.get else src
      MermaidClass.write(last, last.model) == last.text

  /** An edit of one thing or one relation, and the key of its statement. */
  private def local(e: Edit): Option[Key] = e match
    case Edit.SetAttr(Ref.ThingRef(id), _, _) => Some(Key.ThingKey(id))
    case Edit.SetAttr(Ref.LinkRef(k), _, _)   => Some(Key.LinkKey(k))
    case Edit.SetLook(Ref.ThingRef(id), _, _) => Some(Key.ThingKey(id))
    case Edit.SetKind(Ref.ThingRef(id), _)    => Some(Key.ThingKey(id))
    case Edit.SetKind(Ref.LinkRef(k), _)      => Some(Key.LinkKey(k))
    case Edit.AddPart(id, _)                  => Some(Key.ThingKey(id))
    case Edit.RemovePart(id, _)               => Some(Key.ThingKey(id))
    case _                                    => None

  private def isSubsequence(a: Vector[String], b: Vector[String]): Boolean =
    val it = b.iterator
    a.forall(x => it.exists(_ == x))

  property("L3: an edit of one element keeps each line of the other statements, in order"):
    val gen = for
      src <- genSource
      e   <- HubGen.edit(src.model).retryUntil(local(_).isDefined)
    yield (src, e)
    forAll(gen): (src, e) =>
      val key   = local(e).get
      val after = Edit.applyTo(src.model, e)
      holds(after) ==> {
        val out     = MermaidClass.write(src, after).split("\n", -1).toVector
        val owners  = src.stmts.filter(s => s.role == Role.Element && s.owns(key))
        val gone    = owners.flatMap(_.lines).toSet
        val kept    = src.lines.indices.filterNot(gone).map(src.lines).toVector
        val printed = MermaidClass.printer.printUnit(key, after, "", None)
        if out == src.lines then Prop.passed
        else
          (isSubsequence(kept, out) :| s"a line of another statement changed:\n${out.mkString("\n")}") &&
          ((out.size == kept.size + printed.size) :| s"the splice changed more lines than the element has:\n${out.mkString("\n")}")
      }

  // ------------------------------------------------------------------ examples

  private val observer = sources(HubCorpus.files("mermaid", ".mmd").indexWhere(_.toString.endsWith("agents-observer.mmd")))

  test("a new label of one relation changes one line"):
    val key   = observer.model.links.find((_, l) => l.from == "ConcreteSubject" && l.to == "Observer").get._1
    val after = Edit.applyTo(observer.model, Edit.SetAttr(Ref.LinkRef(key), "label", Some(Value.Text("tells"))))
    val out   = MermaidClass.write(observer, after).split("\n", -1).toVector
    val diff  = out.indices.filter(i => out(i) != observer.lines(i))
    assertEquals(diff.map(out), Vector("    ConcreteSubject --> Observer : tells"))

  test("a relation keeps its direction in the text: `A <|-- B` stays on the left"):
    val src   = MermaidClass.parse("classDiagram\n  A <|-- B : base\n").toOption.get
    val key   = src.model.links.keys.head
    val after = Edit.applyTo(src.model, Edit.SetAttr(Ref.LinkRef(key), "label", Some(Value.Text("parent"))))
    assertEquals(MermaidClass.write(src, after), "classDiagram\n  A <|-- B : parent\n")

  test("a class that leaves its namespace takes the namespace block with it when the namespace is empty"):
    val src   = MermaidClass.parse("classDiagram\nnamespace N {\n    class A\n}\nclass B\n").toOption.get
    val after = Edit.applyTo(src.model, Edit.MoveThing("A", None))
    val text  = MermaidClass.write(src, after)
    assertEquals(text, "classDiagram\nclass B\nclass A\n")
    assertEquals(MermaidClass.losses(after).map(_.describe).size, 1, "the empty namespace is a loss")

  test("a title that leaves takes the delimiters of the front matter with it"):
    val src   = MermaidClass.parse("---\ntitle: T\n---\nclassDiagram\n  class A\n").toOption.get
    val after = Edit.applyTo(src.model, Edit.SetAttr(Ref.Diagram, "title", None))
    assertEquals(MermaidClass.write(src, after), "classDiagram\n  class A\n")
    val back = Edit.applyTo(after, Edit.SetAttr(Ref.Diagram, "title", Some(Value.Text("U"))))
    val src2 = MermaidClass.parse(MermaidClass.write(src, after)).toOption.get
    assertEquals(MermaidClass.write(src2, back), "---\ntitle: U\n---\nclassDiagram\n  class A\n")

  test("an opaque statement stays byte for byte when its class changes"):
    val text  = "classDiagram\n  class A\n  style A fill:#f00\n  A --> B\n"
    val src   = MermaidClass.parse(text).toOption.get
    val after = Edit.applyTo(src.model, Edit.AddPart("A", MermaidClass.parseMember("+int x")))
    assertEquals(MermaidClass.write(src, after), "classDiagram\n  class A {\n      +int x\n  }\n  style A fill:#f00\n  A --> B\n")
