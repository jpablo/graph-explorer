package org.jpablo.graphexplorer.viewer.hub

import munit.FunSuite
import org.jpablo.graphexplorer.viewer.hub.HubCorpus.*
import org.jpablo.graphexplorer.viewer.hub.mermaid.MermaidClass
import org.jpablo.graphexplorer.viewer.hub.plantuml.PlantUmlClass
import org.jpablo.graphexplorer.viewer.notation.{ClassDiagram, Value}

import java.nio.file.{Files, Path}

/** The PlantUML class reader and printer on the hand-written corpus. No PlantUML oracle was at hand: the translations
  * of the Mermaid corpus use the Mermaid reader, and thus the Mermaid oracle, as the oracle.
  */
class PlantUmlClassSpec extends FunSuite:

  private val files = HubCorpus.files("plantuml", ".puml")

  private def parsed(p: Path): Source = PlantUmlClass.parse(read(p)).fold(e => fail(s"$p: $e"), identity)

  private def file(n: String): Source = parsed(files.find(f => name(f) == n).get)

  private def model(text: String): SGraph = PlantUmlClass.parse(text).fold(e => fail(e), _.model)

  private val preprocessor = file("docs-preprocessor")

  test("the corpus has the files"):
    assert(files.size >= 10, files.toString)

  for f <- files do
    test(s"${name(f)}: the model agrees with the schema"):
      assertEquals(Schema.check(ClassDiagram.notation, parsed(f).model), Vector.empty)

    test(s"${name(f)}: the statements cover each line that is not empty, and do not overlap"):
      val src     = parsed(f)
      val covered = src.stmts.flatMap(_.lines)
      assertEquals(covered.distinct, covered, "two statements share a line")
      val blank = src.lines.indices.filter(i => src.lines(i).trim.isEmpty).toSet
      assertEquals(src.lines.indices.filterNot(covered.toSet).filterNot(blank).toVector, Vector.empty[Int])

    test(s"${name(f)}: the print is the golden file"):
      val printed = PlantUmlClass.print(parsed(f).model)
      val golden  = f.resolveSibling("printed").resolve(f.getFileName)
      if !Files.exists(golden) || read(golden) != printed then
        val out = actual(s"plantuml/printed/${f.getFileName}")
        write(out, printed)
        fail(s"the print differs from $golden. To accept it, run: cp $out $golden")

    test(s"${name(f)}: L7: a read of the print gives the model without the losses"):
      val m = parsed(f).model
      assertEquals(PlantUmlClass.parse(PlantUmlClass.print(m)).map(_.model), Right(Loss.strip(m, PlantUmlClass.losses(m))))

    test(s"${name(f)}: L2: the splice of the same model gives the same text"):
      val src = parsed(f)
      assertEquals(PlantUmlClass.write(src, src.model), src.text)

    val mermaid = root.resolve("mermaid").resolve(name(f) + ".mmd")
    if Files.exists(mermaid) then
      test(s"${name(f)}: the hub reads the PlantUML translation and the Mermaid file as one model"):
        val expected = MermaidClass.parse(read(mermaid)).fold(e => fail(e), _.model)
        val obtained = parsed(f).model
        assert(obtained == expected, HubDiff(obtained, expected))

  test("the report of the corpus: the opaque statements, the partial reads and the losses"):
    val report = files.map: f =>
      val src   = parsed(f)
      val lines = src.opaque.map((s, r) => s"  line ${s.start + 1}: opaque, $r: ${src.lines(s.start).trim}") ++
        src.partial.map(s => s"  line ${s.start + 1}: partial, ${s.partial.mkString("; ")}: ${src.lines(s.start).trim}")
      val ro     = src.readOnly.map(r => s"  read-only: $r").toVector
      val losses = PlantUmlClass.losses(src.model).map(l => s"  loss: ${l.describe}")
      (Vector(s"${name(f)}: ${src.stmts.count(_.role == Role.Element)} statements") ++ ro ++ lines ++ losses).mkString("\n")
    write(actual("plantuml-corpus.txt"), report.mkString("\n") + "\n")

  // ------------------------------------------------------------------ the reader

  test("the features file: kinds, members, generics, labels and nested packages"):
    val m = file("docs-features").model
    assertEquals(m.attrs.get("title"), Some(Value.Text("Shop model")))
    val product = m.things("Product")
    assertEquals(product.kind, "abstract")
    assertEquals(product.group, Some("shop.core"))
    assertEquals(
      product.parts.map(p => PlantUmlClass.printMember(p).get),
      Vector("-id : long", "#name : String", "{static} +count : int", "{abstract} +price() : Money", "+rename(String newName) : void")
    )
    assertEquals(m.things("Currency").kind, "enum")
    assertEquals(m.things("Money").attrs.get("generic"), Some(Value.Text("C extends Currency")))
    assertEquals(m.things("Money").group, Some("money"))
    assertEquals(m.groups("money").parent, Some("shop.core"))
    assertEquals(m.groups("shop.core").attrs.get("stereotype"), Some(Value.Text("Folder")))
    assertEquals(m.things("OrderLine").attrs.get("displayName"), Some(Value.Text("Order line")))
    assertEquals(m.things("Payable").kind, "interface")
    assertEquals(m.things("Cart").group, None, "a `together` block is not a group")
    val order = m.things("Order").parts.map(p => PlantUmlClass.printMember(p).get)
    assertEquals(order, Vector("+lines : List<OrderLine>", "+total()", "{field} +notes()"))

  test("the features file: a relation goes from its tail to its head, with the multiplicity at each end"):
    val m        = file("docs-features").model
    val contains = m.links.values.find(_.attrs.get("label").contains(Value.Text("contains"))).get
    assertEquals((contains.kind, contains.from, contains.to), ("composition", "OrderLine", "Order"))
    assertEquals(contains.attrs.get("fromMultiplicity"), Some(Value.Text("1..*")))
    assertEquals(contains.attrs.get("toMultiplicity"), Some(Value.Text("1")))
    val kinds = m.links.values.filter(_.kind != "anchor").map(l => (l.from, l.kind, l.to)).toSet
    assert(kinds(("Order", "realization", "Payable")), kinds.toString)
    assert(kinds(("Money", "aggregation", "Product")), kinds.toString)
    assert(kinds(("Payable", "dependency", "Money")), kinds.toString)
    assert(kinds(("Cart", "link", "Wishlist")), kinds.toString)

  test("the features file: notes with ids, notes with no id, and their anchors"):
    val m = file("docs-features").model
    assertEquals(m.things.values.filter(_.kind == "note").map(_.id).toSet, Set("note0", "N1", "N2"))
    assertEquals(m.things("N2").attrs.get("text"), Some(Value.Text("Each product\nhas an id.")))
    val anchors = m.links.values.filter(_.kind == "anchor").map(l => l.from -> l.to).toSet
    assertEquals(anchors, Set("note0" -> "Order", "N1" -> "Money", "N2" -> "Product"))

  test("the relations file: the markers, the direction hints, and the markers that the hub does not read"):
    val src = file("docs-relation-syntax")
    val m   = src.model
    val ls  = m.links.values.map(l => (l.from, l.kind, l.to)).toVector
    assertEquals(
      ls,
      Vector(
        ("B", "inheritance", "A"),
        ("B", "realization", "C"),
        ("D", "composition", "A"),
        ("E", "aggregation", "A"),
        ("B", "association", "C"),
        ("C", "dependency", "D"),
        ("D", "link", "E"),
        ("E", "dashed-link", "F"),
        ("F", "association", "A"),
        ("B", "association", "D"),
        ("C", "association", "E"),
        ("F", "association", "D"),
        ("A", "link", "B")
      )
    )
    val talks = m.links.values.find(_.attrs.get("label").contains(Value.Text("talks"))).get
    assertEquals(talks.attrs.get("tailMarker"), Some(Value.Text("arrow")))
    val partial = src.partial.flatMap(_.partial)
    assert(partial.exists(_.contains("`+`")), partial.toString)
    assert(partial.exists(_.contains("`x`")), partial.toString)
    assert(partial.exists(_.contains("[...]")), partial.toString)

  test("the statements outside the core subset are opaque, and the classes in them are not in the model"):
    val src = file("docs-outside")
    assertEquals(src.model.things.keySet, Set("Invoice", "Ledger", "Journal"))
    assertEquals(src.model.attrs.get("title"), None, "a title of more than one line is opaque")
    val reasons = src.opaque.map(_._2)
    assert(reasons.exists(_.contains("before `@startuml`")), reasons.toString)
    assert(reasons.exists(_.contains("after `@enduml`")), reasons.toString)
    assert(reasons.count(_.contains("a block outside the core subset")) == 2, reasons.toString)
    assert(src.partial.exists(_.partial.exists(_.contains("`entity`"))), src.partial.toString)
    assert(src.partial.exists(_.partial.exists(_.contains("`extends`"))), src.partial.toString)

  test("a member: the modifiers, the visibility, and a method"):
    def attrs(text: String) = PlantUmlClass.parseMember(text).attrs.map((k, v) => k -> v.text).toMap
    assertEquals(attrs("{static} -count : int"), Map("visibility" -> "private", "text" -> "count : int", "classifier" -> "static"))
    assertEquals(attrs("{classifier} x"), Map("text" -> "x", "classifier" -> "static"))
    assertEquals(
      attrs("{abstract} #run(int a) : List<T>"),
      Map("visibility" -> "protected", "name" -> "run", "params" -> "int a", "returnType" -> "List<T>", "classifier" -> "abstract")
    )
    assertEquals(PlantUmlClass.parseMember("{field} f()").kind, "attribute")
    assertEquals(PlantUmlClass.parseMember("{method} m").kind, "method")

  test("a file with no `@startuml` is not a PlantUML diagram"):
    assert(PlantUmlClass.parse("classDiagram\n  class A\n").isLeft)

  test("a class body or a package with no end is an error"):
    assert(PlantUmlClass.parse("@startuml\nclass A {\n  +x\n@enduml\n").isLeft)
    assert(PlantUmlClass.parse("@startuml\npackage P {\n  class A\n@enduml\n").isLeft)

  test("a statement in a package that names a class with no declaration is a partial read"):
    val src = PlantUmlClass.parse("@startuml\npackage P {\n  A --> B\n}\nclass A\n@enduml\n").toOption.get
    assertEquals(src.model.things("B").group, None)
    assert(src.partial.exists(_.partial.exists(_.contains("`B` has no declaration"))), src.partial.toString)

  test("a relation of a package is opaque, and does not make a class"):
    val m = model("@startuml\npackage P {\n  class A\n}\npackage Q {\n  class B\n}\nP --> Q\n@enduml\n")
    assertEquals(m.things.keySet, Set("A", "B"))
    assertEquals(m.links, scala.collection.immutable.VectorMap.empty[String, Link])

  // ------------------------------------------------------------------ read-only files

  test("a file with a preprocessor line is read-only, and the hub reads the rest of it"):
    assert(preprocessor.readOnly.exists(_.contains("!include")), preprocessor.readOnly.toString)
    assertEquals(preprocessor.model.things.keySet, Set("Customer", "Account"))
    assertEquals(preprocessor.opaque.count(_._2 == "a preprocessor line"), 4)
    assert(preprocessor.opaque.exists(_._2.contains("outside the core subset")), "the body of the procedure is opaque")

  test("a save refuses a change to the text of a read-only file"):
    val after = Edit.applyTo(preprocessor.model, Edit.AddThing(Thing("Branch", "class")))
    val saved = Foreign.save(PlantUmlClass, Some(preprocessor), after)
    assert(saved.left.exists(_.contains("read-only")), saved.toString)

  test("a save of a read-only file keeps a Graphviz look in the overlay, and keeps the text"):
    val after = Edit.applyTo(preprocessor.model, Edit.SetLook(Ref.ThingRef("Customer"), "fillcolor", Some("#FFEEDD")))
    val saved = Foreign.save(PlantUmlClass, Some(preprocessor), after).fold(e => fail(e), identity)
    assertEquals(saved.text, preprocessor.text)
    val loaded = Foreign.load(PlantUmlClass, saved.text, saved.overlay).fold(e => fail(e.mkString("; ")), identity)
    assertEquals(loaded.model, after)
