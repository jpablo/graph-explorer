package org.jpablo.graphexplorer.gxcore.extract

import munit.FunSuite
import org.jpablo.graphexplorer.gxcore.extract.SemanticDb.{Kind, Property}

import java.nio.file.{Files, Path}

/** The reader of SemanticDB: the protobuf wire format, the symbols, and the files of a folder. */
class SemanticDbSpec extends FunSuite:

  private lazy val read = SemanticDb.read(SemanticDbFixture.metaDir)

  private def symbol(name: String): SdbSymbol =
    read.documents.flatMap(_.symbols).find(_.symbol == name).getOrElse(fail(s"no symbol $name"))

  // ------------------------------------------------------------ wire format

  test("the wire reader reads varints and nested bytes, and steps over the fixed-size values"):
    val bytes = Array[Int](
      0x08, 0x96, 0x01,                   // field 1, varint 150
      0x12, 0x02, 'h', 'i',               // field 2, bytes "hi"
      0x1d, 1, 0, 0, 0,                   // field 3, fixed32
      0x21, 1, 0, 0, 0, 0, 0, 0, 0,       // field 4, fixed64
      0x28, 0xff, 0xff, 0xff, 0xff, 0x0f  // field 5, varint 2^32 - 1
    ).map(_.toByte)
    val fields = Protobuf.fields(Slice(bytes)).fold(e => fail(e), identity)
    assertEquals(fields.map(_.number), Vector(1, 2, 3, 4, 5))
    assertEquals(fields(0).value, WireValue.Varint(150L))
    fields(1).value match
      case WireValue.Bytes(s) => assertEquals(s.utf8, "hi")
      case other              => fail(s"field 2 is $other")
    assertEquals(fields(4).value, WireValue.Varint(4294967295L))

  test("a message that ends inside a value is an error"):
    assert(Protobuf.fields(Slice(Array[Byte](0x12, 0x05, 'h'.toByte))).isLeft, "a short length gave no error")
    assert(Protobuf.fields(Slice(Array[Byte](0x08, 0x96.toByte))).isLeft, "a short varint gave no error")

  test("a group, the old wire type, is an error"):
    assert(Protobuf.fields(Slice(Array[Byte](0x0b))).isLeft)

  // ------------------------------------------------------------ names

  test("a symbol gives a full name with dots, and a package object adds nothing"):
    assertEquals(SemanticDb.fullName("a/b/Outer#Inner#"), "a.b.Outer.Inner")
    assertEquals(SemanticDb.fullName("a/b/Obj."), "a.b.Obj")
    assertEquals(SemanticDb.fullName("a/b/File$package.Alias#"), "a.b.Alias")
    assertEquals(SemanticDb.fullName("a/b/package.Alias#"), "a.b.Alias")
    assertEquals(SemanticDb.fullName("a/`my type`#"), "a.my type")
    assertEquals(SemanticDb.fullName("Top#"), "Top")

  test("only a symbol `local<digits>` is local, and a package can start with local"):
    assert(SemanticDb.isLocal("local12"))
    assert(SemanticDb.isLocal("a/B#[T]"))
    assert(!SemanticDb.isLocal("localization/Translator#"))
    assert(!SemanticDb.isLocal("locale/Foo#"))
    assert(!SemanticDb.isLocal("local/Foo#"))

  test("the package of a symbol is the part before its first type or term"):
    assertEquals(SemanticDb.packageOf("a/b/Outer#Inner#"), "a.b")
    assertEquals(SemanticDb.packageOf("a/b/package.Alias#"), "a.b")
    assertEquals(SemanticDb.packageOf("Top#"), "")

  // ------------------------------------------------------------ files

  test("a folder gives one document for each .semanticdb file"):
    assertEquals(read.unreadable, Vector.empty)
    assertEquals(
      read.documents.map(_.uri).sorted,
      Vector("fixture/shapes/Shapes.scala", "fixture/solids/Solids.scala", "fixture/solids/package.scala")
    )

  test("a symbol keeps its kind, its properties and its signature"):
    val shape = symbol("fixture/shapes/Shape#")
    assertEquals(shape.kind, Kind.Trait)
    assert(shape.has(Property.Sealed), "Shape is not sealed")
    assertEquals(
      symbol("fixture/shapes/Square#").signature,
      SdbSignature.Class(
        Vector(SdbType.Ref("fixture/shapes/Polygon#", Vector.empty), SdbType.Ref("fixture/shapes/Named#", Vector.empty)),
        SdbType.Ref("fixture/shapes/Square#", Vector.empty)
      )
    )
    assertEquals(
      symbol("fixture/shapes/Shapes$package.squareShow.").signature,
      SdbSignature.Value(SdbType.Ref("fixture/shapes/Show#", Vector(SdbType.Ref("fixture/shapes/Square#", Vector.empty))))
    )

  test("the definitions of a document are the symbols that its text defines"):
    val shapes = read.documents.find(_.uri.endsWith("Shapes.scala")).get
    assert(shapes.definitions.contains("fixture/shapes/Circle#"))
    // The companion object of a case class has no definition in the text.
    assert(!shapes.definitions.contains("fixture/shapes/Circle."))

  test("a file that is not SemanticDB is reported, and the other files are read"):
    val dir = Files.createTempDirectory("semanticdb")
    try
      copyTree(SemanticDbFixture.metaDir, dir)
      Files.write(dir.resolve("META-INF/semanticdb/Bad.scala.semanticdb"), Array[Byte](0x0a, 0x7f))
      val result = SemanticDb.read(dir)
      assertEquals(result.documents.size, 3)
      assertEquals(result.unreadable.map(_._1.getFileName.toString), Vector("Bad.scala.semanticdb"))
    finally deleteTree(dir)

  test("a folder with no .semanticdb file gives no document"):
    val dir = Files.createTempDirectory("semanticdb")
    try assertEquals(SemanticDb.read(dir).documents, Vector.empty)
    finally deleteTree(dir)

  private def copyTree(from: Path, to: Path): Unit =
    Files.walk(from).forEach: p =>
      val target = to.resolve(from.relativize(p).toString)
      if Files.isDirectory(p) then Files.createDirectories(target)
      else Files.copy(p, target)

  private def deleteTree(dir: Path): Unit =
    Files.walk(dir).sorted(java.util.Comparator.reverseOrder()).forEach(Files.deleteIfExists(_))
