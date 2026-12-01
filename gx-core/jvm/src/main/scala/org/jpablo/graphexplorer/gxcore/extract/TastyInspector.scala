package org.jpablo.graphexplorer.gxcore.extract

import java.io.{File, IOException}
import java.nio.charset.StandardCharsets
import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*
import scala.util.Using
import scala.util.control.NonFatal

/** The TASTy files of some class folders, and the Scala version of the compiler that wrote them. */
object TastyFiles:

  private val Magic = Vector(0x5c, 0xa1, 0xab, 0x1f).map(_.toByte)

  /** The `.tasty` files under the folders, in the order of their paths. */
  def find(folders: Vector[Path]): Vector[Path] =
    folders
      .flatMap: folder =>
        Using.resource(Files.walk(folder)): paths =>
          paths.iterator.asScala.filter(p => p.getFileName.toString.endsWith(".tasty") && Files.isRegularFile(p)).toVector
      .distinct
      .sorted

  /** The Scala version in the header of a TASTy file, for example `3.7.1`.
    *
    * The header is the magic number `5CA1AB1F`, three numbers (the major, the minor and the experimental version of
    * the format), and then the length and the UTF-8 text of the tool that wrote the file, for example `Scala 3.7.1`. A
    * number has 7 bits in each byte, with the most significant byte first. The last byte of a number has its high
    * bit set.
    */
  def scalaVersion(bytes: Array[Byte]): Either[String, String] =
    var at = 0
    def nat(): Option[Int] =
      var value = 0L
      var done  = false
      while !done && at < bytes.length && value <= Int.MaxValue do
        val b = bytes(at) & 0xff
        value = (value << 7) | (b & 0x7f)
        at += 1
        done = (b & 0x80) != 0
      Option.when(done && value <= Int.MaxValue)(value.toInt)
    if bytes.length < Magic.size || bytes.take(Magic.size).toVector != Magic then Left("it is not a TASTy file")
    else
      at = Magic.size
      val tooling =
        for
          _      <- nat()
          _      <- nat()
          _      <- nat()
          length <- nat()
          if at + length <= bytes.length
        yield String(bytes, at, length, StandardCharsets.UTF_8)
      tooling match
        case Some(s"Scala $version") if version.nonEmpty => Right(version)
        case Some(other)                                 => Left(s"its compiler is '$other', not Scala 3")
        case None                                        => Left("its header ends too early")

  /** The Scala version of a TASTy file. The header is in the first bytes of the file. */
  def scalaVersionOf(file: Path): Either[String, String] =
    try
      Using.resource(Files.newInputStream(file))(in => scalaVersion(in.readNBytes(1024)))
    catch case NonFatal(e) => Left(s"gx cannot read it: ${e.getMessage}")

  /** The newest of the versions. A release is newer than its candidates: `3.8.0` is newer than `3.8.0-RC1`. */
  def newest(versions: Iterable[String]): Option[String] =
    def key(v: String): (Int, Int, Int, Int, String) =
      val (release, suffix) = v.span(c => c.isDigit || c == '.')
      val numbers           = release.split('.').flatMap(_.toIntOption).padTo(3, 0)
      (numbers(0), numbers(1), numbers(2), if suffix.isEmpty then 1 else 0, suffix)
    versions.toVector.distinct.sortBy(key).lastOption

  /** The entries of a class path file: one entry on each line, or entries with the path separator between them (the
    * form of `sbt export`). The empty entries go.
    */
  def classpathEntries(text: String): Vector[String] =
    text.linesIterator.flatMap(_.split(File.pathSeparator)).map(_.trim).filter(_.nonEmpty).toVector

/** One run of the inspector.
  *
  * @param scalaVersion the Scala version of the inspector: the newest version of the TASTy files.
  */
final case class InspectorRequest(scalaVersion: String, tastyFiles: Vector[Path], classpath: Vector[String])
    derives CanEqual

/** The facts that the inspector wrote ([[CallGraphFacts]]), and the TASTy files that it skipped, with the reason. */
final case class InspectorOutput(facts: String, skipped: Vector[String]) derives CanEqual

/** The run of the call graph inspector ([[CallGraphInspectorScript]]) with scala-cli. The design comes from
  * `scripts/callgraph/callgraph.py` of dspy4s. scala-cli gets the `scala3-tasty-inspector` of the Scala version of
  * the TASTy files, because an inspector reads only the TASTy of its own Scala version or of an older one.
  */
object TastyInspector:

  /** The command that runs scala-cli. */
  val ScalaCli = "scala-cli"

  /** Runs the inspector. `workDir` keeps the source and one scala-cli workspace for each Scala version, so a second run
    * with the same version compiles nothing. The lists, the facts and the log of a run are temporary files.
    */
  def run(workDir: Path, request: InspectorRequest): Either[String, InspectorOutput] =
    try
      Files.createDirectories(workDir)
      val source = workDir.resolve("CallGraphInspector.scala")
      if !Files.exists(source) || Files.readString(source) != CallGraphInspectorScript.source then
        Files.writeString(source, CallGraphInspectorScript.source)
      val classpath = Files.createTempFile(workDir, "classpath", ".txt")
      val list      = Files.createTempFile(workDir, "tasty-files", ".txt")
      val facts     = Files.createTempFile(workDir, "facts", ".tsv")
      val log       = Files.createTempFile(workDir, "scala-cli", ".log")
      try
        Files.write(classpath, request.classpath.asJava)
        Files.write(list, request.tastyFiles.map(_.toString).asJava)
        val v = request.scalaVersion
        val command = Vector(
          ScalaCli, "run", source.toString, "--server=false",
          "--workspace", workDir.resolve(s"workspace-$v").toString,
          "--scala", v, "--dep", s"org.scala-lang::scala3-tasty-inspector:$v",
          "--main-class", CallGraphInspectorScript.MainClass,
          "--", facts.toString, classpath.toString, list.toString
        )
        // The output goes to a file, so a full pipe cannot stop the process. The input closes at once, so a question
        // from scala-cli gets no answer and does not wait for one.
        val process = ProcessBuilder(command.asJava)
          .directory(workDir.toFile)
          .redirectErrorStream(true)
          .redirectOutput(log.toFile)
          .start()
        process.getOutputStream.close()
        val code   = process.waitFor()
        val output = Files.readAllLines(log).asScala.toVector
        if code != 0 then
          Left(s"scala-cli stopped with exit code $code. The last lines of its output:\n" + output.takeRight(30).mkString("\n"))
        else Right(InspectorOutput(Files.readString(facts), output.filter(_.startsWith("skip ")).map(_.stripPrefix("skip "))))
      finally Seq(classpath, list, facts, log).foreach(Files.deleteIfExists)
    catch
      case e: IOException if Option(e.getMessage).exists(_.contains(ScalaCli)) =>
        Left(
          s"gx cannot run $ScalaCli: ${e.getMessage}. gx runs it to read TASTy files. " +
            "Install it from https://scala-cli.virtuslab.org"
        )
      case NonFatal(e) => Left(s"the inspector failed: $e")
