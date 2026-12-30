package org.jpablo.graphexplorer.style

import munit.FunSuite

import java.io.File
import scala.io.Source

/** Each theme of the theme menu has its CSS, and the style sheet of a theme changes only that theme.
  *
  * The name of a theme is in two places that no type connects: the list `daisyThemes` (ThemeSelect.scala) and the
  * style sheets. A name with no CSS gives an app with no colors. This test reads the source files. The browser tests
  * measure the look with the compiled styles (`AppStyles` in the viewer tests).
  */
class ThemeStylesSpec extends FunSuite:

  private lazy val repoRoot: File =
    Iterator
      .iterate(File(sys.props("user.dir")).getCanonicalFile)(_.getParentFile)
      .takeWhile(_ != null)
      .find(d => File(d, "build.sbt").isFile)
      .getOrElse(sys.error("repo root (build.sbt) not found"))

  private def readFile(file: File): String =
    val src = Source.fromFile(file, "UTF-8")
    try src.mkString
    finally src.close()

  private def read(path: String): String = readFile(File(repoRoot, path))

  private def scalaFiles(dir: File): List[File] =
    Option(dir.listFiles).toList.flatten.flatMap: f =>
      if f.isDirectory then scalaFiles(f) else List(f).filter(_.getName.endsWith(".scala"))

  /** The lines of theme-islands.scss with no comments. */
  private def islandsCode: List[String] =
    read("theme-islands.scss")
      .replaceAll("""(?s)/\*.*?\*/""", "")
      .linesIterator
      .filterNot(_.trim.startsWith("//"))
      .toList

  private val quoted = "\"([^\"]+)\"".r

  /** The names in the list `daisyThemes`. */
  private def offered: Set[String] =
    val text  = read("viewer/src/main/scala/org/jpablo/graphexplorer/viewer/components/ThemeSelect.scala")
    val start = text.indexOf("val daisyThemes = Seq(")
    assert(start >= 0, "ThemeSelect.scala has no list daisyThemes")
    quoted.findAllMatchIn(text.substring(start, text.indexOf(")", start))).map(_.group(1)).toSet

  /** The themes with CSS: the themes of daisyUI in the `themes:` list, and each `daisyui/theme` block. */
  private def styled: Set[String] =
    val css     = read("style.css")
    val builtIn = """(?m)^\s*themes:\s*([^;]+);""".r.findFirstMatchIn(css).map(_.group(1).split(',').map(_.trim).toSet)
    val own     = """@plugin "daisyui/theme" \{\s*name:\s*"([^"]+)"""".r.findAllMatchIn(css).map(_.group(1)).toSet
    builtIn.getOrElse(fail("style.css has no list of the daisyUI themes")) ++ own

  private val lightVersion = """[data-theme="islands"]"""
  private val darkVersion  = """[data-theme="islands-dark"]"""
  // The start of the name, so a rule has effect in the two versions.
  private val bothVersions = """[data-theme^="islands"]"""

  test("each theme of the menu has its CSS, and the menu offers each theme with CSS"):
    assertEquals(offered, styled)

  test("the app loads theme-islands.scss, and each of its rules applies only to the versions of islands"):
    assert(read("main.js").contains("import './styles.js'"), "main.js does not load styles.js")
    assert(read("styles.js").contains("import './theme-islands.scss'"), "styles.js does not load theme-islands.scss")
    // A mixin and a function have no effect until a rule uses them.
    val selectors =
      islandsCode.filter(_.matches("""^[^\s}$].*""")).filterNot(l => l.startsWith("@mixin ") || l.startsWith("@function "))
    assert(selectors.nonEmpty, "theme-islands.scss has no rule")
    selectors.foreach: selector =>
      assert(
        Seq(lightVersion, darkVersion, bothVersions).exists(selector.contains),
        s"this rule also changes other themes: $selector"
      )
    val versions = offered.filter(_.startsWith("islands"))
    assertEquals(versions, Set("islands", "islands-dark"), "a rule for the two versions also changes a new theme")

  /** The lines of the block that starts at the line `selector {`. */
  private def block(selector: String): List[String] =
    val lines = islandsCode.dropWhile(_ != s"$selector {").drop(1).takeWhile(_ != "}")
    assert(lines.nonEmpty, s"theme-islands.scss has no block $selector")
    lines

  // A token that only the light version has gives no error in the dark version: the browser ignores the declaration that
  // uses it, and a control has no color.
  test("the light version and the dark version of islands have the same tokens"):
    def tokens(selector: String): Set[String] =
      block(selector).flatMap("""^\s*(--gx-[\w-]+):""".r.findFirstMatchIn(_).map(_.group(1))).toSet
    assert(tokens(lightVersion).nonEmpty)
    assertEquals(tokens(darkVersion), tokens(lightVersion))

  // A fixed color in a rule is correct in one version only.
  test("a rule for the two versions of islands has no fixed color"):
    val perVersion = block(lightVersion).toSet ++ block(darkVersion)
    val fixed      = """#[0-9a-fA-F]{3,8}\b|\b(?:rgb|rgba|hsl|oklch)\(\s*\d|:\s*(?:white|black)\b""".r
    // The text on a blue or a red button is white in the two versions.
    val allowed = islandsCode.filter(_.trim.startsWith("--gx-on-fill:")).toSet
    val found   = islandsCode.filterNot(perVersion ++ allowed).filter(fixed.findFirstIn(_).isDefined)
    assertEquals(found, Nil)

  // The names of the classes and the ids are only text in both places. When a component gets a new name, its rule in the
  // theme has no effect, and no compiler tells it.
  test("each gx- class and each id in theme-islands.scss is a name in the code of the app"):
    val selectorLines = islandsCode.map(_.trim).filter(l => l.endsWith("{") || l.endsWith(",")).filterNot(_.startsWith("--"))
    val names =
      """\.(gx-[\w-]+)|#([a-zA-Z][\w-]*)""".r
        .findAllMatchIn(selectorLines.mkString("\n"))
        .map(m => Option(m.group(1)).getOrElse(m.group(2)))
        .toSet
    assert(names.size > 30, s"the test found only these names: $names")
    val app = scalaFiles(File(repoRoot, "viewer/src/main/scala")).map(readFile).mkString("\n")
    // A name is a full word: `gx-help` is not a part of `gx-help-box`.
    val missing = names.filterNot(name => s"(?<![\\w-])\\Q$name\\E(?![\\w-])".r.findFirstIn(app).isDefined)
    assertEquals(missing, Set.empty[String])

  test("the name of a value in a trigger is hidden, unless a theme shows it"):
    val rule = """\.gx-trigger-name\s*\{([^}]*)\}""".r.findFirstMatchIn(read("style.scss")).map(_.group(1))
    assert(rule.exists(_.contains("display: none")), s"style.scss does not hide .gx-trigger-name: $rule")
