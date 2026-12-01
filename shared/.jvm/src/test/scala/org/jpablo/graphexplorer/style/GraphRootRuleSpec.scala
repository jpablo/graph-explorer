package org.jpablo.graphexplorer.style

import munit.FunSuite

import java.io.File
import scala.io.Source

/** The rule that lets a click inside a node hit the node also applies when the graph has its own `id`.
  *
  * `style.scss` gave the shapes of the nodes `pointer-events: all` under `g#graph0`, the root group of a Graphviz
  * drawing. Graphviz names the root group by the `id` of the graph, and `graph0` only when the graph has no `id`. Since
  * the port writes the root `id` (as viz-js does), a graph with `id="x"` has the root group `g#x`, and the rule did
  * not apply: a click inside a node with no fill went through it. The rule must also match the class `graph` of the
  * root group, with the same specificity as before.
  */
class GraphRootRuleSpec extends FunSuite:

  private lazy val styleScss: String =
    val root = Iterator
      .iterate(File(sys.props("user.dir")).getCanonicalFile)(_.getParentFile)
      .takeWhile(_ != null)
      .find(d => File(d, "build.sbt").isFile)
      .getOrElse(sys.error("repo root (build.sbt) not found"))
    val src = Source.fromFile(File(root, "style.scss"), "UTF-8")
    try src.mkString finally src.close()

  test("no rule keys on the root id graph0 alone"):
    val bare = """(?m)^\s*g#graph0\s*\{""".r
    assert(bare.findFirstIn(styleScss).isEmpty, "a rule uses g#graph0 alone: it does not match a graph with an id")

  test("the node rule matches the root group by its class graph"):
    assert(styleScss.contains("g:is(#graph0, .graph)"), "no rule matches the root group by its class")
