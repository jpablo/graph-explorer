package org.jpablo.graphexplorer.viewer.components.svgCanvas

import munit.FunSuite
import org.jpablo.graphexplorer.viewer.domUtils.querySelectorAllT
import org.scalajs.dom

/** The paint order of the selected arrows (see [[SelectionZOrder]]). */
class SelectionZOrderSpec extends FunSuite:

  // The arrows a1 and a2 are neighbors, as Graphviz draws the arrows of one node.
  private val arrows   = List("a1", "a2", "a3")
  private val original = List("n0", "a1", "a2", "n1", "a3", "badges")

  private def drawing(): dom.Element =
    val main = dom.document.createElementNS("http://www.w3.org/2000/svg", "g")
    original.foreach: name =>
      val g = dom.document.createElementNS("http://www.w3.org/2000/svg", "g")
      g.id = name
      if name == "badges" then g.setAttribute("class", "gx-badge-layer")
      main.appendChild(g)
    main

  private def order(main: dom.Element): List[String] = main.querySelectorAllT[dom.Element]("g").map(_.id).toList

  private def elements(main: dom.Element, names: Set[String]): Seq[dom.Element] =
    main.querySelectorAllT[dom.Element]("g").filter(e => names.contains(e.id))

  private def check(condition: Boolean, clue: => String): Unit = if !condition then throw AssertionError(clue)

  private def raised(main: dom.Element): Set[String] =
    elements(main, arrows.toSet).filter(_.classList.contains(SelectionZOrder.raisedClass)).map(_.id).toSet

  test("the selected arrow is directly below the badges, and it goes back to its place when a different one is selected"):
    for first <- arrows; second <- arrows do
      val main   = drawing()
      val zOrder = SelectionZOrder(main)
      for selected <- List(first, second) do
        zOrder.reflectSelection(elements(main, Set(selected)))
        val expected = original.filterNot(n => n == selected || n == "badges") ++ List(selected, "badges")
        check(order(main) == expected, s"$first, then $second, at $selected: ${order(main)}")
        check(raised(main) == Set(selected), s"$first, then $second, at $selected: the raised arrows are ${raised(main)}")
      zOrder.reflectSelection(Nil)
      check(order(main) == original, s"$first, then $second, and then nothing: ${order(main)}")
      check(raised(main).isEmpty, s"$first, then $second, and then nothing: the raised arrows are ${raised(main)}")

  test("several selected arrows are above all other elements, and below the badges"):
    val main = drawing()
    SelectionZOrder(main).reflectSelection(elements(main, Set("a1", "a3")))
    check(order(main).take(3) == List("n0", "a2", "n1") && order(main).last == "badges", s"${order(main)}")

  test("an arrow of a different drawing does not move"):
    val (main, other) = (drawing(), drawing())
    SelectionZOrder(main).reflectSelection(elements(other, Set("a1")))
    check(order(main) == original && order(other) == original, s"${order(main)}, ${order(other)}")

end SelectionZOrderSpec
