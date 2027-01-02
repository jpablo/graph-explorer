package org.jpablo.graphexplorer.viewer.components.svgCanvas

import com.raquo.airstream.ownership.ManualOwner
import munit.FunSuite
import org.jpablo.graphexplorer.gxcore.model.LayoutPoint
import org.jpablo.graphexplorer.library.LoggedChecks
import org.jpablo.graphexplorer.viewer.backends.graphviz.ArrowPath
import org.jpablo.graphexplorer.viewer.components.selection.{EdgeElement, GraphvizSelectionStrategy, SelectableElement}
import org.jpablo.graphexplorer.viewer.formats.dot.DotText
import org.jpablo.graphexplorer.viewer.models.{ArrowId, ElementIds, NodeId}
import org.jpablo.graphexplorer.viewer.state.ThumbnailRenderer
import org.jpablo.graphexplorer.viewer.state.mouseActions.ArrowEndpoint
import org.jpablo.graphexplorer.viewer.state.mouseActions.MouseAction.MoveArrowEndpointAction
import org.jpablo.graphexplorer.viewer.utils.{ClientPoint, MouseActionRect, TestHelpers, Waits}
import org.scalajs.dom

import scala.concurrent.ExecutionContext.Implicits.global
import scala.concurrent.Future

/** The tools of the canvas on an arrow with a gap at a crossing (`crossings="gap"`).
  *
  * A tool that reads the route of an arrow must read its full path. With the path that has the gap, a drag would start
  * from a part of the arrow only.
  */
class CrossingToolsSpec extends FunSuite with TestHelpers with LoggedChecks with CanvasFixture:

  def checkPrefix     = "CrossingToolsSpec"
  def canvasDiagramId = "crossing-tools-spec"

  // Through the Scala.js test bridge and the sbt client, a munit failure arrives with no message. An AssertionError
  // keeps its message.
  override def check(condition: Boolean, clue: => String): Unit =
    if !condition then throw AssertionError(s"[$checkPrefix] $clue")

  override def munitFixtures = List(mockStorageFixture())

  private val a = NodeId("a")
  private val b = NodeId("b")
  private val c = NodeId("c")
  private val d = NodeId("d")

  /** The arrows `a -> d` and `c -> b` are the diagonals of a box. `a -> d` is the first one, so it has the gap. */
  private def cross(attributes: String = """crossings="gap""""): String =
    s"digraph G {\n  $attributes\n  a -> d\n  c -> b\n}"

  private val places = Map(a -> LayoutPoint(0, 0), b -> LayoutPoint(270, 0), c -> LayoutPoint(0, -180), d -> LayoutPoint(270, -180))

  // ------------------------------------------------------------ the canvas

  private def sizeLikeApp(canvas: TestCanvas): Unit =
    val rules = dom.document.createElement("style")
    rules.textContent =
      ".floating-toolbar { position: absolute; } " +
        "#canvas-container { width: 100%; height: 100%; } " +
        "#canvas-container > svg { display: block; width: 100%; height: 100%; }"
    canvas.box.appendChild(rules)

  private def redrawn(canvas: TestCanvas, before: dom.svg.SVG): Future[Unit] =
    Waits
      .settle(!(canvas.svg eq before) && canvas.nodeGroup(a).isDefined, timeoutMs = 5000)
      .flatMap(_ => Waits.after(30))
      .map(_ => check(!(canvas.svg eq before), "the canvas did not draw the diagram again"))

  /** A canvas of a free layout with the nodes at [[places]], with no layout animation. */
  private def withFreeCanvas(body: TestCanvas => Future[Unit]): Future[Unit] = withFreeCanvasOf(cross())(body)

  private def withFreeCanvasOf(source: String)(body: TestCanvas => Future[Unit]): Future[Unit] =
    withCanvas(source, a): canvas =>
      sizeLikeApp(canvas)
      canvas.state.animateLayoutChanges.set(false)
      val before = canvas.svg
      canvas.state.history.markGesture()
      canvas.state.placeNodes(places)
      redrawn(canvas, before).flatMap(_ => body(canvas))

  private def arrowId(canvas: TestCanvas, s: NodeId, t: NodeId): ArrowId =
    canvas.state.fullGraphNow().arrows.values.find(x => x.source == s && x.target == t).get.id

  private def edge(canvas: TestCanvas, s: NodeId, t: NodeId): dom.Element =
    val id = arrowId(canvas, s, t).toSvg
    canvas.box.querySelectorAll("g.edge").toSeq.find(_.id == id).get

  private def spline(edge: dom.Element): dom.svg.Path =
    edge.querySelector(SelectableElement.splineSelector).asInstanceOf[dom.svg.Path]

  private def shown(path: dom.Element): String = path.getAttribute("d")

  /** The pale parts of the arrows and of the group borders (`gapopacity`). */
  private def pale(root: dom.Element): Seq[String] =
    root.querySelectorAll(s".${SelectableElement.gapPartClass}").toSeq.map(_.outerHTML)

  private def pieces(path: dom.Element): Int = shown(path).count(_ == 'M')

  /** True when the page shows the whole path, and the path has no mark of an older full path. */
  private def isWhole(path: dom.Element): Boolean = pieces(path) == 1 && ArrowPath.full(path).contains(shown(path))

  /** The client point of the middle of the full path of `edge`, which is in the gap. */
  private def middle(edge: dom.Element): (Double, Double) =
    val all        = ArrowPath.segments(spline(edge))
    val (from, to) = (all.head.p0, all.last.p1)
    val pt         = spline(edge).ownerSVGElement.createSVGPoint()
    pt.x = (from.x + to.x) / 2
    pt.y = (from.y + to.y) / 2
    val client = pt.matrixTransform(spline(edge).getScreenCTM())
    (client.x, client.y)

  private def mouse(kind: String, x: Double, y: Double, buttons: Int = 1): dom.MouseEvent =
    val init = new dom.MouseEventInit {}
    init.clientX = x
    init.clientY = y
    init.button = 0
    init.buttons = buttons
    init.bubbles = true
    init.cancelable = true
    dom.MouseEvent(kind, init)

  private def press(target: dom.Element, x: Double, y: Double): Unit =
    val init = new dom.PointerEventInit {}
    init.clientX = x
    init.clientY = y
    init.button = 0
    init.buttons = 1
    init.bubbles = true
    target.dispatchEvent(new dom.PointerEvent("pointerdown", init))
    target.dispatchEvent(mouse("mousedown", x, y))

  private def move(canvas: TestCanvas, x: Double, y: Double): Unit = canvas.svg.dispatchEvent(mouse("mousemove", x, y))

  private def release(canvas: TestCanvas, x: Double, y: Double): Unit =
    canvas.svg.dispatchEvent(mouse("mouseup", x, y, buttons = 0))

  private def select(canvas: TestCanvas, id: ArrowId): Future[Unit] =
    canvas.state.selection.set(ElementIds.from(id))
    Waits
      .settle(canvas.box.querySelector("g.edge-endpoint-disk") != null, timeoutMs = 3000)
      .map(_ => check(canvas.box.querySelector("g.edge-endpoint-disk") != null, "the canvas does not show the controls of the arrow"))

  private def escape(): Unit =
    val init = new dom.KeyboardEventInit {}
    init.key = "Escape"
    init.bubbles = true
    init.cancelable = true
    dom.document.body.dispatchEvent(new dom.KeyboardEvent("keydown", init))

  // ------------------------------------------------------------ the press

  test("a press in the gap hits the lower arrow or the upper arrow, and a press on the two sides hits the lower one"):
    withFreeCanvas: canvas =>
      val lower  = edge(canvas, a, d)
      val (x, y) = middle(lower)
      check(pieces(spline(lower)) == 2, s"precondition: a -> d has ${pieces(spline(lower))} pieces")
      check(dom.document.elementFromPoint(x, y).closest("g.edge") != null, "the gap is not on an arrow")
      // A place next to the gap, where the wide halo of the other arrow is not.
      val box = spline(lower).getBoundingClientRect()
      val at  = dom.document.elementFromPoint(x + 0.1 * box.width, y + 0.1 * box.height)
      check(at.closest("g.edge") eq lower, s"the press next to the gap does not hit the arrow: ${at.outerHTML.take(150)}")
      Future.unit

  // ------------------------------------------------------------ the bend drag

  test("during the drag of a bend the arrow is whole, Escape puts the gap back, and the other arrow does not change"):
    withFreeCanvas: canvas =>
      val (lower, upper) = (edge(canvas, a, d), edge(canvas, c, b))
      val look           = lower.outerHTML
      val upperLook      = upper.outerHTML
      check(pieces(spline(lower)) == 2, s"precondition: a -> d has ${pieces(spline(lower))} pieces")
      select(canvas, arrowId(canvas, a, d)).map: _ =>
        val paths0 = lower.querySelectorAll("path").toSeq.map(shown)
        val (x, y) = middle(lower)
        // The place of the press is next to the gap, where only the lower arrow is.
        val box    = spline(lower).getBoundingClientRect()
        val (px, py) = (x + 0.2 * box.width, y + 0.2 * box.height)
        val target = dom.document.elementFromPoint(px, py)
        check(target.closest("g.edge") eq lower, s"precondition: the press is not on the arrow: ${target.outerHTML.take(150)}")
        press(target, px, py)
        for i <- 1 to 4 do move(canvas, px + 10 * i, py)
        check(isWhole(spline(lower)), s"during the drag, the arrow is not whole: ${spline(lower).outerHTML}")
        check(shown(spline(lower)) != paths0.last, "the drag did not change the path")
        check(shown(spline(upper)) == shown(parseLook(upperLook)), "the drag changed the other arrow")
        escape()
        check(lower.querySelectorAll("path").toSeq.map(shown) == paths0, "Escape did not put back the paths of the arrow")
        check(ArrowPath.full(spline(lower)) == ArrowPath.full(parseLook(look)), "Escape did not put back the full path")

  test("with a pale gap, the drag of a bend shows no pale part, and Escape puts it back at its place"):
    withFreeCanvasOf(cross("crossings=gap gapopacity=0.4")): canvas =>
      val lower = edge(canvas, a, d)
      val before = pale(canvas.svg)
      check(before.size == 1 && pale(lower) == before, s"precondition: the pale parts are $before")
      select(canvas, arrowId(canvas, a, d)).map: _ =>
        val paths0   = lower.querySelectorAll("path").toSeq.map(shown)
        val (x, y)   = middle(lower)
        val box      = spline(lower).getBoundingClientRect()
        val (px, py) = (x + 0.2 * box.width, y + 0.2 * box.height)
        press(dom.document.elementFromPoint(px, py), px, py)
        for i <- 1 to 4 do move(canvas, px + 10 * i, py)
        check(isWhole(spline(lower)), s"during the drag, the arrow is not whole: ${spline(lower).outerHTML}")
        check(pale(canvas.svg).isEmpty, s"during the drag, a pale part stays: ${pale(canvas.svg)}")
        escape()
        check(pale(canvas.svg) == before, s"after Escape, the pale parts are ${pale(canvas.svg)}")
        check(lower.querySelectorAll("path").toSeq.map(shown) == paths0, "Escape did not put back the paths of the arrow")

  /** The spline of an arrow from its text. */
  private def parseLook(outer: String): dom.Element =
    val svg = dom.document.createElementNS("http://www.w3.org/2000/svg", "svg")
    svg.innerHTML = outer
    svg.querySelector(SelectableElement.splineSelector)

  test("after the release of a bend, the new drawing has the gap at the new crossing"):
    withFreeCanvas: canvas =>
      val lower = edge(canvas, a, d)
      select(canvas, arrowId(canvas, a, d)).flatMap: _ =>
        val before   = canvas.svg
        val full     = ArrowPath.full(spline(lower))
        val (x, y)   = middle(lower)
        val box      = spline(lower).getBoundingClientRect()
        val (px, py) = (x + 0.2 * box.width, y + 0.2 * box.height)
        press(dom.document.elementFromPoint(px, py), px, py)
        for i <- 1 to 4 do move(canvas, px + 10 * i, py)
        release(canvas, px + 40, py)
        redrawn(canvas, before).map: _ =>
          // The bent arrow is now the longer one. The rule can turn the two arrows over, but one of them has a gap.
          val counts = Seq(edge(canvas, a, d), edge(canvas, c, b)).map(e => pieces(spline(e)))
          check(counts.sum == 3, s"the pieces of the two arrows are $counts")
          check(ArrowPath.full(spline(edge(canvas, a, d))) != full, "the release did not change the route")

  // ------------------------------------------------------------ the node drag

  for options <- Seq("", " gapopacity=0.4") do test(s"during the drag of a node, its arrow is whole$options"):
    withFreeCanvasOf(cross(s"crossings=gap$options")): canvas =>
      val node   = canvas.nodeGroup(d).get.querySelector("ellipse, polygon, path")
      val r      = node.getBoundingClientRect()
      val (x, y) = (r.left + r.width / 2, r.top + r.height / 2)
      press(node, x, y)
      for i <- 1 to 4 do move(canvas, x + 10 * i, y + 5 * i)
      val links = canvas.svg.querySelectorAll(s".${NodeDrag.LinkClass}").toSeq
      val paths = links.flatMap(l => Option.when(l.matches("path"))(l).toSeq ++ l.querySelectorAll(SelectableElement.splineSelector).toSeq)
      check(links.nonEmpty && paths.nonEmpty, s"precondition: the drag shows no arrow: ${links.map(_.outerHTML)}")
      check(paths.forall(isWhole), s"the arrow of the drag is not whole: ${paths.map(_.outerHTML)}")
      check(links.flatMap(pale).isEmpty, s"the arrow of the drag has a pale part: ${links.map(_.outerHTML)}")
      release(canvas, x, y)
      Future.unit

  // ------------------------------------------------------------ the end drag

  test("the preview line of an end drag is whole"):
    withFreeCanvas: canvas =>
      val lower = edge(canvas, a, d)
      check(pieces(spline(lower)) == 2, "precondition: the arrow has a gap")
      val action: MoveArrowEndpointAction = MoveArrowEndpointAction(
        MouseActionRect(start = ClientPoint(300, 300), end = ClientPoint(350, 200), shift = false),
        EdgeElement(lower.asInstanceOf[dom.svg.Element], GraphvizSelectionStrategy),
        ArrowEndpoint.target
      )
      val group = ArrowBetweenPointerAndEndpoint(action, CanvasRoot.mainGroup(canvas.svg), snap = None).ref
      val line  = group.querySelector("#dragging-arrow-line")
      check(line != null && isWhole(line), s"the preview line is not whole: ${group.outerHTML.take(400)}")
      Future.unit

  // ------------------------------------------------------------ the animation

  for options <- Seq("", "gapopacity=0.4 fan=true") do test(s"after the animation between two layouts, the arrows have the look of a new drawing $options"):
    val (small, large) = (complete(5, options), complete(6, options))
    withCanvas(small, NodeId("n1")): canvas =>
      sizeLikeApp(canvas)
      check(canvas.state.animateLayoutChanges.now(), "precondition: the layout animation is off")
      check(!LayoutTransition.reducedMotion, "precondition: the test browser asks for reduced motion")
      for
        _ <- Waits.after(600)
        before = canvas.svg
        _  = canvas.state.history.markGesture()
        _  = canvas.state.replaceSourceDetectingFormat(large)
        _ <- Waits.settle(!(canvas.svg eq before) && canvas.nodeGroup(NodeId("n6")).isDefined, timeoutMs = 10000)
        _ <- Waits.settle(canvas.svg.classList.contains(LayoutTransition.transitioningClass), timeoutMs = 3000)
        _  = check(canvas.svg.classList.contains(LayoutTransition.transitioningClass), "precondition: no animation started")
        _ <- Waits.settle(!canvas.svg.classList.contains(LayoutTransition.transitioningClass), timeoutMs = 10000)
        _ <- Waits.after(50)
        found     = looksOf(canvas.svg)
        foundPale = pale(canvas.svg)
        expected <- looks(large)
      yield
        check(foundPale.nonEmpty == options.nonEmpty, s"after the animation, the pale parts are $foundPale")
        check(expected.exists((d, full) => full.exists(_ != d)), "precondition: the new drawing has no gap")
        check(found == expected, s"the looks after the animation are different:\n$found\n$expected")

  /** Each node has an arrow to each later node. */
  private def complete(n: Int, options: String = ""): String =
    val arrows = for i <- 1 to n; j <- i + 1 to n yield s"  n$i -> n$j"
    s"digraph G {\n  crossings=\"gap\" $options\n${arrows.mkString("\n")}\n}"

  /** The path that the page shows, and the full path, of each arrow. */
  private def looksOf(root: dom.Element): Seq[(String, Option[String])] =
    root.querySelectorAll(s"g.edge ${SelectableElement.splineSelector}").toSeq.map(p => shown(p) -> ArrowPath.full(p))

  /** The looks of a new canvas of `dot`. */
  private def looks(dot: String): Future[Seq[(String, Option[String])]] =
    var found = Seq.empty[(String, Option[String])]
    withCanvas(dot, NodeId("n1")): canvas =>
      found = looksOf(canvas.svg)
      Future.unit
    .map(_ => found)

  // ------------------------------------------------------------ the copies

  for options <- Seq("", "gapopacity=0.4") do test(s"the thumbnail of the library has the gaps of the canvas, and no mark $options"):
    val source = complete(6, options)
    val owner  = ManualOwner()
    (for
      expected <- looks(source)
      graphviz <- TestHelpers.sharedGraphviz
      card      = ThumbnailRenderer.processDotText(graphviz, DotText(source)).observe(using owner)
      _        <- Waits.settle(card.now().ref.querySelector("g.edge") != null, timeoutMs = 10000)
    yield
      val svg   = card.now().ref
      val found = svg.querySelectorAll(s"g.edge ${SelectableElement.splineSelector}").toSeq.map(shown)
      check(expected.exists(_._1.count(_ == 'M') > 1), "precondition: the drawing has no gap")
      check(found == expected.map(_._1), s"the thumbnail has other paths: $found")
      check(!svg.outerHTML.contains("data-gx-full-path"), "the thumbnail has a mark")
      check(pale(svg).nonEmpty == options.nonEmpty, s"the pale parts of the thumbnail are ${pale(svg)}")
    ).transform: outcome =>
      owner.killSubscriptions()
      outcome

  test("the badge of a link is at the same place with a gap and with no gap"):
    def badges(attributes: String): Future[Seq[String]] =
      var found = Seq.empty[String]
      val dot   = s"digraph G {\n  $attributes\n  layout=neato\n  node [pin=true]\n" +
        "  a [pos=\"0,0!\"]; b [pos=\"4,0!\"]; c [pos=\"0,-3!\"]; d [pos=\"4,-3!\"]\n" +
        "  a -> d [URL=\"https://example.com\"]\n  c -> b\n}"
      withCanvas(dot, a): canvas =>
        sizeLikeApp(canvas)
        Waits.after(300).map: _ =>
          if attributes.nonEmpty then
            check(pieces(spline(edge(canvas, a, d))) == 2, "precondition: the arrow with the link has no gap")
          found = canvas.svg.querySelectorAll(s"g.${LinkBadges.badgeClass}").toSeq.map(_.outerHTML)
      .map(_ => found)
    for plain <- badges(""); cut <- badges("""crossings="gap"""") yield
      check(plain.nonEmpty && cut == plain, s"the badges: $plain, and with the gap $cut")

end CrossingToolsSpec
