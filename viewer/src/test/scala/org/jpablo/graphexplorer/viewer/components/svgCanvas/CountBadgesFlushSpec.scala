package org.jpablo.graphexplorer.viewer.components.svgCanvas

import munit.FunSuite
import org.jpablo.graphexplorer.viewer.components.selection.GraphvizSelectionStrategy
import org.jpablo.graphexplorer.viewer.domUtils.querySelectorAllT
import org.scalajs.dom

import scala.scalajs.js

/** The badges of a drawing do not make the browser compute the layout of the page again and again.
  *
  * A read of the geometry (`getScreenCTM`, `getBBox`) after a change of the DOM makes the browser compute the style
  * and the layout of the page before it can answer. When the code reads, writes, reads, writes, for each badge, the
  * browser does that work once for each badge. On a big diagram with 74 groups, this took about 1.4 s of each render.
  * The badges must read all the geometry first, and then write.
  */
class CountBadgesFlushSpec extends FunSuite:

  private val SvgNS = "http://www.w3.org/2000/svg"
  private val Groups = 30

  /** A drawing with `Groups` groups in a row. Each group is a Graphviz cluster with a box of 60×40. */
  private def drawing(): (dom.svg.SVG, dom.Element) =
    val svg = dom.document.createElementNS(SvgNS, "svg").asInstanceOf[dom.svg.SVG]
    svg.setAttribute("width", "2000")
    svg.setAttribute("height", "400")
    val main = dom.document.createElementNS(SvgNS, "g")
    main.setAttribute("transform", "translate(10,20) scale(0.5)")
    svg.appendChild(main)
    (0 until Groups).foreach: i =>
      val g = dom.document.createElementNS(SvgNS, "g")
      g.setAttribute("class", "cluster")
      g.setAttribute("id", s"group:cluster_$i")
      val title = dom.document.createElementNS(SvgNS, "title")
      title.textContent = s"cluster_$i"
      g.appendChild(title)
      val rect = dom.document.createElementNS(SvgNS, "rect")
      rect.setAttribute("x", (i * 70).toString)
      rect.setAttribute("y", "50")
      rect.setAttribute("width", "60")
      rect.setAttribute("height", "40")
      g.appendChild(rect)
      main.appendChild(g)
    dom.document.body.appendChild(svg)
    (svg, main)

  /** Runs `body` and counts the reads of the geometry that come after a change of the DOM. */
  private def forcedReads(body: => Unit): Int =
    val graphics  = js.Dynamic.global.SVGGraphicsElement.prototype
    val elem      = js.Dynamic.global.Element.prototype
    val node      = js.Dynamic.global.Node.prototype
    val origCtm   = graphics.getScreenCTM
    val origBBox  = graphics.getBBox
    val origSet   = elem.setAttribute
    val origApp   = node.appendChild
    val origIns   = node.insertBefore
    val origRem   = elem.remove
    var dirty     = false
    var count     = 0
    def readNoArg(orig: js.Dynamic): js.ThisFunction0[js.Any, js.Any] =
      (self: js.Any) =>
        if dirty then { count += 1; dirty = false }
        orig.applyDynamic("call")(self)
    def write(orig: js.Dynamic): js.ThisFunction =
      js.ThisFunction.fromFunction3((self: js.Any, a: js.Any, b: js.Any) =>
        dirty = true
        orig.applyDynamic("call")(self, a, b)
      )
    graphics.getScreenCTM = readNoArg(origCtm)
    graphics.getBBox = readNoArg(origBBox)
    elem.setAttribute = write(origSet)
    node.appendChild = write(origApp)
    node.insertBefore = write(origIns)
    elem.remove = write(origRem)
    try
      body
      count
    finally
      graphics.getScreenCTM = origCtm
      graphics.getBBox = origBBox
      elem.setAttribute = origSet
      node.appendChild = origApp
      node.insertBefore = origIns
      elem.remove = origRem

  private def decorate(main: dom.Element): Unit =
    CountBadges.decorate(main, GraphvizSelectionStrategy, Map.empty, (_, _) => (), Map.empty, _ => (), _ => ())

  test("the badges of many groups read the geometry once, not once for each badge"):
    val (svg, main) = drawing()
    try
      val n = forcedReads(decorate(main))
      assertEquals(main.querySelectorAllT[dom.Element](s"g.${CountBadges.foldClass}").size, Groups)
      assert(n <= 2, s"the badges made the browser compute the layout $n times for $Groups groups")
    finally svg.remove()

  test("each fold badge is on the top right corner of its group"):
    val (svg, main) = drawing()
    try
      decorate(main)
      val badges = main.querySelectorAllT[dom.Element](s"g.${CountBadges.foldClass}")
      val rects  = main.querySelectorAllT[dom.Element]("g.cluster rect")
      assertEquals(badges.size, rects.size)
      badges.zip(rects).foreach: (b, r) =>
        // The anchor of the badge, in the frame of the badge layer. The layer and the groups have no transform of
        // their own, thus the anchor is the corner in the frame of the box.
        val (ax, ay) = (b.getAttribute("data-ax").toDouble, b.getAttribute("data-ay").toDouble)
        val right    = r.getAttribute("x").toDouble + r.getAttribute("width").toDouble
        val top      = r.getAttribute("y").toDouble
        assert(math.abs(ax - right) < 1e-6 && math.abs(ay - top) < 1e-6, s"the badge is at ($ax, $ay), not at ($right, $top)")
    finally svg.remove()
