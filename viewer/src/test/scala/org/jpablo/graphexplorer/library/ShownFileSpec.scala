package org.jpablo.graphexplorer.library

import munit.ScalaCheckSuite
import org.scalacheck.Gen
import org.scalacheck.Prop.*

/** The text of a file on the screen (`ShownFile`), and what the app shows beside a name (`FileNote`).
  *
  * The rules:
  *   - A file in the folder for new diagrams has a path relative to that folder. A file somewhere else has its path,
  *     with `~` for the home folder.
  *   - The note does not repeat a name that is the name of the file.
  *   - The name and the note together give the full text. Thus two different files never look the same.
  */
class ShownFileSpec extends ScalaCheckSuite:

  private val folders = KnownFolders(diagrams = Some("/Users/me/Documents/Graph Explorer"), home = Some("/Users/me"))

  private val word: Gen[String] = Gen.oneOf("orders", "demo", "a", "a b", ".hidden", "plan.v2", "Graph Explorer", "me", "x.dot")
  private val path: Gen[String] =
    for
      root  <- Gen.oneOf("/Users/me/Documents/Graph Explorer", "/Users/me", "/srv", "")
      parts <- Gen.choose(1, 3).flatMap(Gen.listOfN(_, word))
      ext   <- Gen.oneOf("", ".dot", ".gv", ".mmd", ".gxboard")
    yield s"$root/${parts.mkString("/")}$ext"
  private val name: Gen[String] = Gen.oneOf("orders", "orders.dot", "Order flow", "demo", "a", "")

  private def textOf(path: String, in: KnownFolders = folders): String = ShownFile.of(path, in).text

  test("a file in the folder for new diagrams has a path relative to that folder"):
    assertEquals(textOf("/Users/me/Documents/Graph Explorer/demo/orders.dot"), "demo/orders.dot")
    assertEquals(textOf("/Users/me/Documents/Graph Explorer/orders.dot"), "orders.dot")
    assertEquals(textOf("/Users/me/Documents/Graph Explorer/a/b/plan.gxboard"), "a/b/plan.gxboard")

  test("a file somewhere else has its path, with ~ for the home folder"):
    assertEquals(textOf("/Users/me/work/demo/orders.dot"), "~/work/demo/orders.dot")
    assertEquals(textOf("/Users/me/orders.dot"), "~/orders.dot")
    assertEquals(textOf("/srv/demo/orders.dot"), "/srv/demo/orders.dot")

  test("a folder with a name that only starts the same is a different folder"):
    assertEquals(textOf("/Users/me/Documents/Graph Explorer 2/orders.dot"), "~/Documents/Graph Explorer 2/orders.dot")
    assertEquals(textOf("/Users/meg/orders.dot"), "/Users/meg/orders.dot")

  test("the folder for new diagrams can be out of the home folder, and a last separator changes nothing"):
    val other = KnownFolders(Some("/data/diagrams/"), Some("/Users/me/"))
    assertEquals(textOf("/data/diagrams/demo/orders.dot", other), "demo/orders.dot")
    assertEquals(textOf("/Users/me/orders.dot", other), "~/orders.dot")

  test("with no known folder, and with a folder that is empty or the root, the path stays as it is"):
    for known <- Seq(KnownFolders.none, KnownFolders(Some(""), Some("")), KnownFolders(Some("/"), Some("/"))) do
      assertEquals(textOf("/srv/demo/orders.dot", known), "/srv/demo/orders.dot", known.toString)

  test("a path of Windows keeps its separators"):
    val windows = KnownFolders(Some("C:\\Users\\me\\Documents\\Graph Explorer"), Some("C:\\Users\\me"))
    assertEquals(textOf("C:\\Users\\me\\Documents\\Graph Explorer\\demo\\orders.dot", windows), "demo\\orders.dot")
    assertEquals(textOf("C:\\Users\\me\\work\\orders.dot", windows), "~\\work\\orders.dot")
    assertEquals(ShownFile.of("C:\\Users\\me\\work\\orders.dot", windows).fileName, "orders.dot")

  test("the note of a diagram with a title is the folder and the name of the file"):
    val file = ShownFile.of("/Users/me/Documents/Graph Explorer/demo/orders.dot", folders)
    assertEquals(file.beside("Order flow"), FileNote.OtherName("demo/", "orders.dot"))
    assertEquals(file.beside("Orders"), FileNote.OtherName("demo/", "orders.dot"), "a title with a different case is not the file name")

  test("the note of a diagram with no title does not repeat the name of the file"):
    def note(path: String, name: String) = ShownFile.of(path, folders).beside(name)
    assertEquals(note("/Users/me/Documents/Graph Explorer/demo/orders.dot", "orders"), FileNote.NameIsFile("demo/", ".dot"))
    assertEquals(note("/Users/me/Documents/Graph Explorer/orders.dot", "orders"), FileNote.NameIsFile("", ".dot"))
    assertEquals(note("/Users/me/work/orders", "orders"), FileNote.NameIsFile("~/work/", ""))
    assertEquals(note("/Users/me/work/.hidden", ".hidden"), FileNote.NameIsFile("~/work/", ""))

  // ------------------------------------------------------------ the laws

  private def rebuilt(name: String, note: FileNote): String = note match
    case FileNote.NameIsFile(folder, extension) => folder + name + extension
    case FileNote.OtherName(folder, fileName)   => folder + fileName

  property("the name and the note give the text of the file"):
    forAll(path, name): (path, name) =>
      val file = ShownFile.of(path, folders)
      assertEquals(rebuilt(name, file.beside(name)), file.text)

  property("two different files have two different texts"):
    forAll(path, path): (one, two) =>
      assertEquals(textOf(one) == textOf(two), one == two, s"$one, $two")

  property("the name of the file is the end of the path, and it has no separator"):
    forAll(path): path =>
      val file = ShownFile.of(path, folders)
      assert(path.endsWith(s"/${file.fileName}"), s"$path: ${file.fileName}")
      assert(!file.fileName.contains('/') && file.fileName.nonEmpty)
      assertEquals(file.path, path)
