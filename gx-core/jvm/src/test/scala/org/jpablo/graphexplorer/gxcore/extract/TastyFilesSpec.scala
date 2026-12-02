package org.jpablo.graphexplorer.gxcore.extract

import munit.FunSuite

import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files

/** The TASTy files of the call graph extractor, and the Scala version in their header. */
class TastyFilesSpec extends FunSuite:

  /** A header as Scala 3.7.1 writes it: the magic number, the versions 28, 7 and 0 of the format, and the tool. */
  private def header(tool: String): Array[Byte] =
    val text = tool.getBytes(StandardCharsets.UTF_8)
    Array(0x5c, 0xa1, 0xab, 0x1f, 0x9c, 0x87, 0x80).map(_.toByte) ++ Array((0x80 | text.length).toByte) ++ text ++
      Array.fill[Byte](16)(1)

  test("the header of a TASTy file gives the Scala version of the compiler"):
    assertEquals(TastyFiles.scalaVersion(header("Scala 3.7.1")), Right("3.7.1"))
    assertEquals(TastyFiles.scalaVersion(header("Scala 3.8.0-RC1-bin-20250101-abc-NIGHTLY")), Right("3.8.0-RC1-bin-20250101-abc-NIGHTLY"))

  test("a TASTy file from this build gives the Scala version of the build"):
    val in = Option(classOf[CallGraphFacts].getResourceAsStream("CallGraphFacts.tasty")).getOrElse(fail("no TASTy file"))
    val bytes = try in.readAllBytes() finally in.close()
    val version = TastyFiles.scalaVersion(bytes).fold(e => fail(e), identity)
    assert(version.matches("""3\.\d+\.\d+.*"""), version)

  test("a file that is not TASTy, or a header that ends early, gives the reason"):
    assertEquals(TastyFiles.scalaVersion("hello".getBytes), Left("it is not a TASTy file"))
    assertEquals(TastyFiles.scalaVersion(header("Scala 3.7.1").take(10)), Left("its header ends too early"))
    assert(TastyFiles.scalaVersion(header("Kotlin 2")).left.exists(_.contains("Kotlin 2")))

  test("the newest version wins, and a release is newer than its candidates"):
    assertEquals(TastyFiles.newest(Vector("3.7.1", "3.10.0", "3.8.0")), Some("3.10.0"))
    assertEquals(TastyFiles.newest(Vector("3.8.0", "3.8.0-RC1")), Some("3.8.0"))
    assertEquals(TastyFiles.newest(Vector.empty), None)

  test("a class path file has one entry on each line, or entries with the path separator between them"):
    val sep = File.pathSeparator
    assertEquals(TastyFiles.classpathEntries(s"/a.jar$sep/b.jar\n/c\n\n"), Vector("/a.jar", "/b.jar", "/c"))

  test("find gives the TASTy files under the folders, in the order of their paths"):
    val dir = Files.createTempDirectory("gx-tasty").toRealPath()
    try
      Files.createDirectories(dir.resolve("a/p"))
      Files.createDirectories(dir.resolve("b"))
      for name <- Seq("a/p/Z.tasty", "a/p/A.tasty", "a/p/A.class", "b/B.tasty") do Files.writeString(dir.resolve(name), "")
      assertEquals(
        TastyFiles.find(Vector(dir.resolve("b"), dir.resolve("a"))).map(p => dir.relativize(p).toString.replace('\\', '/')),
        Vector("a/p/A.tasty", "a/p/Z.tasty", "b/B.tasty")
      )
    finally Files.walk(dir).sorted(java.util.Comparator.reverseOrder()).forEach(Files.deleteIfExists(_))
