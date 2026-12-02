package org.jpablo.graphexplorer.gxcore.extract

import munit.FunSuite

import java.io.File
import java.nio.file.{Files, Path, Paths}
import scala.concurrent.duration.*
import scala.jdk.CollectionConverters.*

/** The real call graph inspector. scala-cli compiles a small fixture, and then the inspector reads its TASTy files with
  * its class path, as `gx extract` does for a project. The other tests give the facts in place of the inspector, so
  * this test checks that the real facts have the form and the content that the parser and the view expect.
  *
  * The test needs scala-cli on the PATH, and the first run downloads the compiler and the inspector. With no
  * scala-cli, the test is skipped.
  */
class TastyInspectorSpec extends FunSuite:

  override val munitTimeout: Duration = 10.minutes

  private val ScalaVersion = "3.7.1"

  private def onPath(command: String): Boolean =
    sys.env.getOrElse("PATH", "").split(File.pathSeparator).exists(dir => Files.isExecutable(Paths.get(dir, command)))

  /** The source of the fixture: a dispatch, a val read, a reference from a lambda, a recursion, a top-level
    * definition, a default argument and a `derives` clause.
    */
  private val Fixture =
    """package fx
      |
      |trait Shape:
      |  def area: Double
      |  def describe(prefix: String = "shape"): String = s"$prefix $area"
      |
      |final case class Circle(r: Double) extends Shape derives CanEqual:
      |  def area: Double = Geometry.pi * r * r
      |
      |object Geometry:
      |  val pi: Double = 3.14159
      |  def total(shapes: List[Shape]): Double = shapes.map(_.area).sum
      |  def countdown(n: Int): Int = if n <= 0 then 0 else countdown(n - 1)
      |
      |def report(shapes: List[Shape]): String =
      |  shapes.map(_.describe()).mkString(", ") + Geometry.total(shapes)
      |""".stripMargin

  /** Compiles the fixture in `dir`, and gives its TASTy files and its class path. */
  private def compileFixture(dir: Path): (Vector[Path], Vector[String]) =
    val src = Files.createDirectories(dir.resolve("src"))
    Files.writeString(src.resolve("Fixture.scala"), Fixture)
    val workspace = dir.resolve("workspace")
    val log       = dir.resolve("compile.log")
    val command = Vector(
      TastyInspector.ScalaCli, "compile", src.toString, "--scala", ScalaVersion, "--server=false",
      "--workspace", workspace.toString, "--print-class-path"
    )
    val process = ProcessBuilder(command.asJava).redirectErrorStream(true).redirectOutput(log.toFile).start()
    process.getOutputStream.close()
    val code   = process.waitFor()
    val output = Files.readAllLines(log).asScala.toVector
    assertEquals(code, 0, output.mkString("\n"))
    val classpath = output.reverseIterator.find(_.contains(File.pathSeparator)).getOrElse(fail(output.mkString("\n")))
      .split(File.pathSeparator).toVector
    val classes = classpath.map(Paths.get(_)).filter(p => p.startsWith(workspace) && Files.isDirectory(p))
    (TastyFiles.find(classes), classpath)

  private val P = "fx"

  test("the inspector writes the members, the references and the overrides of a compiled project"):
    assume(onPath(TastyInspector.ScalaCli), s"${TastyInspector.ScalaCli} is not on the PATH")
    val dir                = Files.createTempDirectory("gx-inspector").toRealPath()
    val (files, classpath) = compileFixture(dir)
    assert(files.nonEmpty, s"no TASTy file in $classpath")
    assertEquals(TastyFiles.newest(files.flatMap(f => TastyFiles.scalaVersionOf(f).toOption)), Some(ScalaVersion))

    val output = TastyInspector.run(dir.resolve("work"), InspectorRequest(ScalaVersion, files, classpath)).fold(e => fail(e), identity)
    assertEquals(output.skipped, Vector.empty)
    val facts = CallGraphFacts.parse(output.facts).fold(e => fail(e), identity)

    assertEquals(
      facts.members.map(m => (m.name, m.kind, m.ownerKind, m.packageName)).toSet,
      Set(
        (s"$P.Shape.area", "def", "trait", P),
        (s"$P.Shape.describe", "def", "trait", P),
        (s"$P.Circle.area", "def", "class", P),
        (s"$P.Geometry$$.pi", "val", "object", P),
        (s"$P.Geometry$$.total", "def", "object", P),
        (s"$P.Geometry$$.countdown", "def", "object", P),
        (s"$P.Fixture$$package$$.report", "def", "file", P)
      ),
      "the inspector skips the constructor parameter r, the default argument, the givens of derives, and the members " +
        "that a case class gets from the compiler"
    )
    assert(facts.members.forall(_.site.contains("Fixture.scala:")), facts.members)
    assertEquals(
      facts.references.map(r => (r.caller, r.callee, r.count)).toSet,
      Set(
        (s"$P.Shape.describe", s"$P.Shape.area", 1),
        (s"$P.Circle.area", s"$P.Geometry$$.pi", 1),
        // The reference in the lambda `_.area` counts for `total`, which holds the lambda.
        (s"$P.Geometry$$.total", s"$P.Shape.area", 1),
        (s"$P.Geometry$$.countdown", s"$P.Geometry$$.countdown", 1),
        (s"$P.Fixture$$package$$.report", s"$P.Shape.describe", 1),
        (s"$P.Fixture$$package$$.report", s"$P.Geometry$$.total", 1)
      )
    )
    assertEquals(facts.overrides.map(o => (o.base, o.impl)), Vector((s"$P.Shape.area", s"$P.Circle.area")))

    // The callers of Circle.area go through the override of Shape.area.
    val view = CallGraphView.render(facts, CallGraphParams(Vector("classes"), "cp.txt", focus = Vector("Circle.area"))).fold(e => fail(e), identity)
    for id <- Seq("fx.Circle.area", "fx.Shape.area", "fx.Shape.describe", "fx.Geometry.total", "fx.report", "fx.Geometry.pi") do
      assert(view.text.contains(s"\"$id\" ["), s"no $id in\n${view.text}")
