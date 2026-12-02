package org.jpablo.graphexplorer.viewer.components

import com.raquo.airstream.ownership.ManualOwner
import com.raquo.laminar.api.L.*
import munit.FunSuite
import org.jpablo.graphexplorer.library.Library
import org.jpablo.graphexplorer.viewer.state.{ViewerSettings, ViewerState, ViewTarget}
import org.jpablo.graphexplorer.viewer.utils.TestHelpers
import org.scalajs.dom
import upickle.default.{read, write}

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The setting `canvasPattern`: the pattern on the canvas surface behind a diagram.
  *
  * The default is [[CanvasPattern.Theme]]: the theme gives the pattern, as before. A different value puts the
  * attribute [[CanvasPattern.attr]] on the document element, and the rules of `style.scss` for that attribute replace
  * the pattern of the theme. The settings keep the name of the value, and an unknown name reads as the theme pattern.
  *
  * The test page has no stylesheet of the app. Thus the tests check the attribute, which is the condition of the rules.
  */
class CanvasPatternSpec extends FunSuite with TestHelpers:

  override def munitFixtures = List(mockStorageFixture())

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  private def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[CanvasPatternSpec] $clue")

  private given CanEqual[CanvasPattern, CanvasPattern] = CanEqual.derived

  private def root = dom.document.documentElement

  // ------------------------------------------------------------ the value

  test("the stored name of each pattern reads back as that pattern, and an unknown or missing name gives the theme pattern"):
    CanvasPattern.values.foreach: p =>
      check(CanvasPattern.fromStored(Some(p.toString)) == p, s"the name ${p.toString} reads as ${CanvasPattern.fromStored(Some(p.toString))}")
    check(CanvasPattern.fromStored(None) == CanvasPattern.Theme, "no name does not give the theme pattern")
    check(CanvasPattern.fromStored(Some("Plaid")) == CanvasPattern.Theme, "an unknown name does not give the theme pattern")

  test("there are at least five patterns other than the theme pattern, each with its own label and css name"):
    val own = CanvasPattern.values.toSeq.filterNot(_ == CanvasPattern.Theme)
    check(own.size >= 5, s"only ${own.size} patterns: $own")
    check(own.contains(CanvasPattern.Plain), "there is no plain pattern")
    val names = own.map(_.cssName)
    check(names.forall(_.nonEmpty), s"a pattern has no css name: $names")
    check(names.distinct.size == names.size, s"two patterns have the same css name: $names")
    val labels = CanvasPattern.values.toSeq.map(_.label)
    check(labels.forall(_.nonEmpty) && labels.distinct.size == labels.size, s"the labels are empty or not different: $labels")

  // ------------------------------------------------------------ the settings

  test("settings stored before canvasPattern existed load with the theme pattern and keep the other fields"):
    val old = read[ViewerSettings]("""{"currentTheme":"signal","mermaidSheet":false,"schemaVersion":2}""")
    check(old.canvasPattern.isEmpty, s"the old settings load with the pattern ${old.canvasPattern}")
    check(old.currentTheme.contains("signal"), s"the old settings lost the theme: ${old.currentTheme}")
    check(!old.mermaidSheet, "the old settings lost the sheet setting")

  test("a pattern round-trips in the settings"):
    val settings = read[ViewerSettings](write(ViewerSettings(canvasPattern = Some(CanvasPattern.Grid.toString))))
    check(CanvasPattern.fromStored(settings.canvasPattern) == CanvasPattern.Grid, s"the pattern reads back as ${settings.canvasPattern}")

  // ------------------------------------------------------------ the document

  test("applyTo puts the css name of a pattern on the element, and the theme pattern removes it"):
    val el = dom.document.createElement("div")
    CanvasPattern.values.filterNot(_ == CanvasPattern.Theme).foreach: p =>
      CanvasPattern.applyTo(el, p)
      check(el.getAttribute(CanvasPattern.attr) == p.cssName, s"$p: the attribute is ${el.getAttribute(CanvasPattern.attr)}")
    CanvasPattern.applyTo(el, CanvasPattern.Theme)
    check(!el.hasAttribute(CanvasPattern.attr), "the theme pattern did not remove the attribute")

  // ------------------------------------------------------------ the preferences dialog

  test("the preferences dialog has one choice for each pattern, and a click on a choice selects it"):
    val box = dom.document.createElement("div").asInstanceOf[dom.html.Element]
    dom.document.body.appendChild(box)
    val pattern = Var(CanvasPattern.Theme)
    val app = render(
      box,
      PreferencesDialog(
        open = Var(true),
        currentTheme = Signal.fromValue(None),
        onSelectTheme = _ => (),
        promptLabelBeforeNewNode = Var(true),
        enable3D = Var(false),
        mermaidSheet = Var(true),
        diagramDarkColors = Var(true),
        canvasPattern = pattern
      )
    )
    try
      def choices = box.querySelectorAll(s"[${CanvasPattern.choiceAttr}]").toSeq.collect { case e: dom.html.Element => e }
      def choice(p: CanvasPattern) = choices.find(_.getAttribute(CanvasPattern.choiceAttr) == p.toString)
      def pressed(p: CanvasPattern) = choice(p).exists(_.getAttribute("aria-pressed") == "true")
      check(choices.size == CanvasPattern.values.size, s"the dialog has ${choices.size} choices, expected ${CanvasPattern.values.size}")
      CanvasPattern.values.foreach: p =>
        val c = choice(p)
        check(c.isDefined, s"the dialog has no choice for $p")
        val name = Option(c.get.getAttribute("title")).orElse(Option(c.get.getAttribute("aria-label"))).getOrElse("")
        check(name.contains(p.label), s"the choice for $p has no name with its label ${p.label}: '$name'")
      check(pressed(CanvasPattern.Theme), "the choice of the current pattern is not pressed")
      choice(CanvasPattern.Grid).get.click()
      check(pattern.now() == CanvasPattern.Grid, s"a click on the grid choice gives ${pattern.now()}")
      check(pressed(CanvasPattern.Grid) && !pressed(CanvasPattern.Theme), "the pressed choice did not change")
    finally
      app.unmount()
      box.remove()

  // ------------------------------------------------------------ a view

  test("the pattern of a view goes to the document element and to the stored settings"):
    val owner = ManualOwner()
    withGraphvizAsync: graphviz =>
      val state = ViewerState(ViewTarget.diagram("canvas-pattern-spec"), graphviz, writeText = _ => (), initialSource = Some("digraph { a }"))(
        using owner
      )
      Future:
        try
          check(state.canvasPattern.now() == CanvasPattern.Theme, s"precondition: the pattern starts as ${state.canvasPattern.now()}")
          check(!root.hasAttribute(CanvasPattern.attr), "precondition: the document element has a pattern")
          state.canvasPattern.set(CanvasPattern.Dots)
          check(root.getAttribute(CanvasPattern.attr) == CanvasPattern.Dots.cssName, s"the attribute is ${root.getAttribute(CanvasPattern.attr)}")
          val stored = Library.readViewerSettings().canvasPattern
          check(CanvasPattern.fromStored(stored) == CanvasPattern.Dots, s"the stored settings have the pattern $stored")
          state.canvasPattern.set(CanvasPattern.Theme)
          check(!root.hasAttribute(CanvasPattern.attr), "the theme pattern did not remove the attribute")
        finally
          owner.killSubscriptions()
          root.removeAttribute(CanvasPattern.attr)
