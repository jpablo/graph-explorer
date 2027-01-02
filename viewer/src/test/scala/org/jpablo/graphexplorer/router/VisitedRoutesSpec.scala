package org.jpablo.graphexplorer.router

import munit.FunSuite

/** The routes that the window showed (`Router.visited`). The grid of the title and the quick switch have this order. */
class VisitedRoutesSpec extends FunSuite:

  private val (a, b, c) = (Route.Diagram("a"), Route.Diagram("b"), Route.Example("c"))

  private def visits(routes: Route*): Vector[Route] = routes.foldLeft(Vector.empty)(Router.visit)

  test("the last visit is the first one, and a diagram is there one time"):
    assertEquals(visits(a, b, c, a), Vector(a, c, b))

  test("the library page is not a visit"):
    assertEquals(visits(a, Route.Home, b, Route.Home), Vector(b, a))

  test("a share link and its diagram are the same visit"):
    assertEquals(visits(Route.Diagram("a", Some("digraph {}")), b, a), Vector(a, b))

  test("the number of visits has a limit"):
    val many = (1 to Router.maxVisited + 5).map(i => Route.Diagram(s"d$i"))
    assertEquals(visits(many*), many.reverse.take(Router.maxVisited).toVector)
