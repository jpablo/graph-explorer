package org.jpablo.graphexplorer.style

import munit.FunSuite

import java.io.File
import scala.io.Source

/** The "no color" swatch (⊘) of the color panel can be seen in the dark theme.
  *
  * The rule `.none-color-icon` of `style.scss` gave the icon the color `text-neutral/75`. In the dark theme of daisyUI,
  * `neutral` is a dark color, so the icon was dark on the dark panel and was hard to see (found on 2026-11-30). The
  * icon must take the content color of the theme (`base-content`), which is light in a dark theme and dark in a light
  * theme.
  *
  * The test page of the browser tests has no stylesheet of the app, so this test reads the rule in `style.scss`.
  */
class NoneColorIconThemeSpec extends FunSuite:

  private lazy val repoRoot: File =
    Iterator
      .iterate(File(sys.props("user.dir")).getCanonicalFile)(_.getParentFile)
      .takeWhile(_ != null)
      .find(d => File(d, "build.sbt").isFile)
      .getOrElse(sys.error("repo root (build.sbt) not found"))

  /** The body of the top-level rule `.none-color-icon { ... }` in style.scss, with its nested rules. */
  private def noneIconRule: String =
    val src   = Source.fromFile(File(repoRoot, "style.scss"), "UTF-8")
    val text  = try src.mkString finally src.close()
    val start = text.indexOf(".none-color-icon")
    assert(start >= 0, "style.scss has no rule .none-color-icon")
    val open  = text.indexOf('{', start)
    var depth = 0
    var i     = open
    while i < text.length && !(depth == 1 && text(i) == '}') do
      if text(i) == '{' then depth += 1
      else if text(i) == '}' then depth -= 1
      i += 1
    text.substring(open + 1, i)

  test("the no-color icon does not take the neutral color, which is dark in the dark theme"):
    val rule = noneIconRule
    assert(!rule.contains("text-neutral"), s"the rule uses text-neutral: $rule")

  test("the no-color icon takes the content color of the theme"):
    val rule = noneIconRule
    assert(rule.contains("text-base-content"), s"the rule does not use the content color of the theme: $rule")
