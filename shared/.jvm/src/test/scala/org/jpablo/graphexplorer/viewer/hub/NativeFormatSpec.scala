package org.jpablo.graphexplorer.viewer.hub

import munit.ScalaCheckSuite
import org.jpablo.graphexplorer.viewer.hub.mermaid.MermaidClass
import org.jpablo.graphexplorer.viewer.notation.{ClassDiagram, Value}
import org.scalacheck.Prop.{forAll, propBoolean}

/** The native JSON format: a model goes to the file and back with no change, and a read refuses a file that does
  * not agree with the format or with the schema, with the reason.
  */
class NativeFormatSpec extends ScalaCheckSuite:

  private val sources = HubCorpus.files("mermaid", ".mmd").map(f => MermaidClass.parse(HubCorpus.read(f)).toOption.get)

  private val good = NativeFormat.write(sources.head.model)

  private def problems(text: String): Vector[String] = NativeFormat.read(text).left.getOrElse(Vector.empty)

  property("a model goes to the native file and back with no change"):
    forAll(HubGen.model(sources, looks = true)): (_, m) =>
      Schema.check(ClassDiagram.notation, m).isEmpty ==> (NativeFormat.read(NativeFormat.write(m)) == Right(m))

  test("each model of the corpus goes to the native file and back with no change"):
    for src <- sources do assertEquals(NativeFormat.read(NativeFormat.write(src.model)), Right(src.model))

  test("the native file of a small diagram"):
    val m = MermaidClass.parse("classDiagram\n  class A {\n    +run() int\n  }\n  A <|-- B : base\n").toOption.get.model
    assertNoDiff(
      NativeFormat.write(m),
      """{
        |  "format": "gx",
        |  "form": "native",
        |  "version": 1,
        |  "notation": "class-diagram",
        |  "things": [
        |    {
        |      "id": "A",
        |      "kind": "class",
        |      "parts": [
        |        {
        |          "kind": "method",
        |          "attrs": {
        |            "visibility": "public",
        |            "name": "run",
        |            "params": "",
        |            "returnType": "int"
        |          }
        |        }
        |      ]
        |    },
        |    {
        |      "id": "B",
        |      "kind": "class"
        |    }
        |  ],
        |  "links": [
        |    {
        |      "kind": "inheritance",
        |      "from": "B",
        |      "to": "A",
        |      "attrs": {
        |        "label": "base"
        |      }
        |    }
        |  ]
        |}
        |""".stripMargin
    )

  test("a read refuses a file that is not JSON"):
    assert(problems("{ not json").exists(_.contains("not JSON")))

  test("a read refuses another format, another form and another version"):
    assert(problems(good.replace("\"format\": \"gx\"", "\"format\": \"x\"")).exists(_.contains("`format`")))
    assert(problems(good.replace("\"form\": \"native\"", "\"form\": \"overlay\"")).exists(_.contains("`form`")))
    assert(problems(good.replace("\"version\": 1", "\"version\": 2")).exists(_.contains("version 2")))

  test("a read refuses a field that the format does not have"):
    assert(problems(good.replace("\"notation\":", "\"extra\": 1,\n  \"notation\":")).exists(_.contains("`extra`")))
    assert(problems(good.replace("\"kind\": \"class\"", "\"kind\": \"class\", \"colour\": \"red\"")).exists(_.contains("`colour`")))

  test("a read refuses a model that does not agree with the schema, and gives the reason"):
    val bad = SGraph(ClassDiagram.Id, scala.collection.immutable.VectorMap.empty, scala.collection.immutable.VectorMap.empty,
      scala.collection.immutable.VectorMap.empty,
      scala.collection.immutable.VectorMap("A" -> Thing("A", "table", scala.collection.immutable.VectorMap("size" -> Value.Text("2")))))
    val ps = problems(NativeFormat.write(bad))
    assert(ps.exists(_.contains("no node kind `table`")), ps.toString)

  test("a read refuses two things with one id"):
    val text = """{"format": "gx", "form": "native", "version": 1, "notation": "class-diagram",
                 |"things": [{"id": "A", "kind": "class"}, {"id": "A", "kind": "enum"}]}""".stripMargin
    assert(problems(text).exists(_.contains("two things have the id `A`")))
