package org.jpablo.graphexplorer.viewer.hub

import munit.ScalaCheckSuite
import org.jpablo.graphexplorer.viewer.hub.plantuml.PlantUmlClass
import org.jpablo.graphexplorer.viewer.notation.Value
import org.scalacheck.Prop.{forAll, propBoolean}
import org.scalacheck.rng.Seed
import org.scalacheck.{Gen, Prop}

/** The laws of the statement splice (M.7, writer 2) on the PlantUML corpus: L1, L2 and L3, as in [[MermaidSpliceSpec]].
  * The read-only file of the corpus is not a source for an edit.
  */
class PlantUmlSpliceSpec extends ScalaCheckSuite:

  override def scalaCheckTestParameters = super.scalaCheckTestParameters.withMinSuccessfulTests(300)

  private val sources: Vector[Source] =
    HubCorpus.files("plantuml", ".puml").map(f => PlantUmlClass.parse(HubCorpus.read(f)).toOption.get).filter(_.readOnly.isEmpty)

  private val genSource: Gen[Source] = Gen.oneOf(sources)

  private def holds(m: SGraph): Boolean = PlantUmlClass.losses(m).isEmpty

  property("L1: a read of the splice gives the edited model, for a list of edits"):
    forAll(genSource.flatMap(s => HubGen.edits(s.model, 6).map(s -> _))): (src0, es) =>
      es.foldLeft[(Source, Prop)]((src0, Prop.passed)):
        case ((src, prop), e) =>
          val after = Edit.applyTo(src.model, e)
          if !holds(after) then (src, prop)
          else
            val text = PlantUmlClass.write(src, after)
            PlantUmlClass.parse(text) match
              case Left(err) => (src, prop && (false :| s"after $e the text does not parse: $err\n$text"))
              case Right(next) =>
                (next, prop && ((next.model == after) :| s"after $e:\n$text\n${HubDiff(next.model, after)}"))
      ._2

  property("L2: the splice of a model with no change gives the text, after any list of edits"):
    forAll(genSource.flatMap(s => HubGen.edits(s.model, 4).map(s -> _))): (src0, es) =>
      val last = es.foldLeft(src0): (src, e) =>
        val after = Edit.applyTo(src.model, e)
        if holds(after) then PlantUmlClass.parse(PlantUmlClass.write(src, after)).toOption.get else src
      PlantUmlClass.write(last, last.model) == last.text

  /** An edit of one thing or one relation, and the key of its statement. */
  private def local(e: Edit): Option[Key] = e match
    case Edit.SetAttr(Ref.ThingRef(id), _, _) => Some(Key.ThingKey(id))
    case Edit.SetAttr(Ref.LinkRef(k), _, _)   => Some(Key.LinkKey(k))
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
        val out    = PlantUmlClass.write(src, after).split("\n", -1).toVector
        val owners = src.stmts.filter(s => s.role == Role.Element && s.owns(key))
        val gone   = owners.flatMap(_.lines).toSet
        val kept   = src.lines.indices.filterNot(gone).map(src.lines).toVector
        val printed = PlantUmlClass.printer.printUnit(key, after, "", None)
        if out == src.lines then Prop.passed
        else
          (isSubsequence(kept, out) :| s"a line of another statement changed:\n${out.mkString("\n")}") &&
          ((out.size == kept.size + printed.size) :| s"the splice changed more lines than the element has:\n${out.mkString("\n")}")
      }

  test("most generated edits give a model that PlantUML holds: the test of L1 is not empty"):
    val gen     = genSource.flatMap(s => HubGen.edits(s.model, 6).map(s -> _))
    val samples = (1 to 300).flatMap(i => gen(Gen.Parameters.default, Seed(i.toLong)))
    val counts = samples.map: (src, es) =>
      es.foldLeft((src.model, 0)):
        case ((m, n), e) =>
          val after = Edit.applyTo(m, e)
          if holds(after) then (after, n + 1) else (m, n)
      ._2 -> es.size
    val (held, total) = (counts.map(_._1).sum, counts.map(_._2).sum)
    HubCorpus.write(HubCorpus.actual("plantuml-l1-edits.txt"), s"$held of $total edits give a model that PlantUML holds\n")
    assert(held * 2 > total, s"$held of $total edits give a model that PlantUML holds")

  // ------------------------------------------------------------------ examples

  private def parse(text: String): Source = PlantUmlClass.parse(text).fold(e => fail(e), identity)

  test("a new label of one relation changes one line, and the relation keeps its form"):
    val src   = parse("@startuml\nA <|-- B : base\nB -up-> C\n@enduml\n")
    val keys  = src.model.links.keys.toVector
    val after = Seq(
      Edit.SetAttr(Ref.LinkRef(keys(0)), "label", Some(Value.Text("parent"))),
      Edit.SetAttr(Ref.LinkRef(keys(1)), "label", Some(Value.Text("calls")))
    ).foldLeft(src.model)(Edit.applyTo)
    assertEquals(PlantUmlClass.write(src, after), "@startuml\nA <|-- B : parent\nB -up-> C : calls\n@enduml\n")

  test("a class that moves into a package gets its declaration in the block of the package"):
    val src   = parse("@startuml\npackage P {\n  class A\n}\nA --> B\n@enduml\n")
    val after = Edit.applyTo(src.model, Edit.MoveThing("B", Some("P")))
    val text  = PlantUmlClass.write(src, after)
    assertEquals(text, "@startuml\npackage P {\n  class A\n  class B\n}\nA --> B\n@enduml\n")
    assertEquals(PlantUmlClass.parse(text).map(_.model), Right(after))

  test("a new class in a new package goes at the end, before `@enduml`"):
    val src   = parse("@startuml\nclass A\n' the end\n@enduml\n")
    val withP = src.model.copy(groups = src.model.groups.updated("P", Group("P", "package")))
    val after = Edit.applyTo(withP, Edit.AddThing(Thing("B", "class", group = Some("P"))))
    val text = PlantUmlClass.write(src, after)
    assertEquals(text, "@startuml\nclass A\n' the end\npackage P {\n  class B\n}\n@enduml\n")
    assertEquals(PlantUmlClass.parse(text).map(_.model), Right(after))

  test("a note of a class that goes keeps its id: a new print gives the note its id"):
    val src   = parse("@startuml\nclass A\nclass B\nnote left of A : first\nnote right of B : second\n@enduml\n")
    val after = Edit.applyTo(src.model, Edit.RemoveThing("A"))
    val text  = PlantUmlClass.write(src, after)
    assertEquals(text, "@startuml\nclass B\nnote \"first\" as note0\nnote right of B : second\n@enduml\n")
    assertEquals(PlantUmlClass.parse(text).map(_.model), Right(after))

  test("a title and a direction go after `@startuml`"):
    val src   = parse("@startuml\nclass A\n@enduml\n")
    val after = Seq(
      Edit.SetAttr(Ref.Diagram, "title", Some(Value.Text("T"))),
      Edit.SetAttr(Ref.Diagram, "direction", Some(Value.Text("LR")))
    ).foldLeft(src.model)(Edit.applyTo)
    assertEquals(PlantUmlClass.write(src, after), "@startuml\ntitle T\nleft to right direction\nclass A\n@enduml\n")

  test("an opaque statement stays byte for byte when its class changes"):
    val text  = "@startuml\nclass A #red\nskinparam classBackgroundColor Wheat\nA --> B\n@enduml\n"
    val src   = parse(text)
    val after = Edit.applyTo(src.model, Edit.AddPart("A", PlantUmlClass.parseMember("+int x")))
    assertEquals(
      PlantUmlClass.write(src, after),
      "@startuml\nclass A {\n  +int x\n}\nskinparam classBackgroundColor Wheat\nA --> B\n@enduml\n"
    )
