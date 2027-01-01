package org.jpablo.graphexplorer.router

import com.raquo.laminar.api.L.*
import org.scalajs.dom
import org.jpablo.graphexplorer.viewer.utils.ShareUrl
import org.jpablo.graphexplorer.viewer.telemetry.Telemetry
import scala.scalajs.js

import Router.{app, boards, diagrams, documents, example}

enum Route derives CanEqual:
  case Home
  /** A diagram of the browser library. Only the web app has this route. */
  case Diagram(id: String, source: Option[String] = None)

  /** A built-in example that opens WITHOUT a copy in the library.
    *
    * It has its own route, and not a flag on [[Diagram]]. An example has no
    * DiagramId, and the difference must stay after a reload and the back
    * button. Before, a click on an example made a copy in the library, only to
    * have a destination for the navigation.
    */
  case Example(slug: String)

  /** One open file, named by an opaque session id (§5). The desktop app opens
    * each diagram on this route, because each diagram there is a file.
    *
    * The id, and not the path. §13 gives the rule: an absolute path must not go
    * into a URL. The browser keeps a URL in its history, and a path holds
    * private information.
    *
    * A file needs a route, because a route is a destination. Before this, a
    * file had no route. On Home, `gx open <path>` reached no viewer. With a
    * diagram open, it put the file text into the viewer of a different
    * diagram. `DesktopDocumentRegistry` maps the id back to the file.
    */
  case File(sessionId: String)

  /** A board of the web app: many diagrams on one canvas (ADR 0003). The
    * browser keeps the board, and the id names it there.
    */
  case Board(id: String)

class Router:
  given Owner = unsafeWindowOwner

  private val currentRouteV = Var(now())

  val currentRoute = currentRouteV.signal.distinct

  def currentRouteNow: Route = currentRouteV.now()

  /** The routes that this window showed, and the last one is the first. Each route is here one time.
    *
    * The library page is not here, because it is not a thing to go back to. The value stays in memory: after a new start
    * of the app, it has only the route of the start.
    */
  val visited: StrictSignal[Vector[Route]] =
    currentRoute.scanLeft(Router.visit(Vector.empty, _))(Router.visit).observe

  private def now(): Route =
    parsePath(currentPathname())

  // --- Environment helpers (SSR / Node-friendly) ---
  private inline def hasWindow: Boolean = js.typeOf(js.Dynamic.global.selectDynamic("window")) != "undefined"

  private def currentPathname(): String =
    if hasWindow then dom.window.location.pathname else "/"

  private def currentSearch(): String =
    if hasWindow then dom.window.location.search else ""

  // 📊 Hook GA after the router is initialized:
  currentRoute.foreach: route =>
    val path = buildPath(route)
    Telemetry.log("router.routeChanged", "path" -> path, "route" -> route.toString)
    Telemetry.gaEvent("page_view", js.Dictionary("page_path" -> path))

  // 1. popstate fires when the user clicks back/forward or we pushState
  if hasWindow && js.typeOf(js.Dynamic.global.window.selectDynamic("addEventListener")) == "function" then
    windowEvents(_.onPopState)
      .foreach(_ => currentRouteV.set(now()))

  /** Show `route`.
    *
    * The route on the screen gets no second history entry. The route signal
    * is `distinct`, so the view does not change either. Only its URL can
    * change: `/` and `/app` are both Home, and the canonical path replaces
    * the URL in place.
    */
  def navigateTo(route: Route): Unit =
    if currentRouteV.now() == route then replaceUrl(route) else go(route, replace = false)

  /** Go to `route`, and replace the URL on the screen with no new history
    * entry.
    *
    * This is for a redirect: the start URL must not stay in the history. A
    * share URL (`/diagrams/<id>?dot=...`) goes to its diagram in this way.
    * With a new entry, Back went to the share URL again, and the old text of
    * the link came back over the stored diagram. The query goes too, because
    * `buildPath` has no query.
    */
  def redirectTo(route: Route): Unit =
    go(route, replace = true)

  private def replaceUrl(route: Route): Unit =
    val path = buildPath(route)
    if currentPathname() != path then writeHistory(path, replace = true)

  /** Show `route`. A new history entry holds its URL, or the URL replaces the
    * entry on the screen.
    */
  private def go(route: Route, replace: Boolean): Unit =
    val path = buildPath(route)
    Telemetry.markNavigationStart(path)
    // 2. update the URL bar without reload
    writeHistory(path, replace)
    currentRouteV.set(route)

  private def writeHistory(path: String, replace: Boolean): Unit =
    val method = if replace then "replaceState" else "pushState"
    if hasWindow && js.typeOf(js.Dynamic.global.window.selectDynamic("history")) != "undefined" &&
      js.typeOf(js.Dynamic.global.window.history.selectDynamic(method)) == "function"
    then
      if replace then dom.window.history.replaceState(null, "", path)
      else dom.window.history.pushState(null, "", path)

  private def parsePath(path: String): Route =
    // strip leading slash, split on '/'
    val sourceOpt = if hasWindow then ShareUrl.readDotParam() else None

    path.stripPrefix("/").split("/").filter(_.nonEmpty).toList match
      case `app` :: Nil                  => Route.Home
      case `diagrams` :: id :: Nil       => Route.Diagram(id, sourceOpt)
      case `example` :: slug :: Nil      => Route.Example(slug)
      // The id is not checked here. The router does not read the registry, in
      // the same way that it does not read the library for `diagrams`. The view
      // holds that check, because only the view can show the answer.
      case `documents` :: session :: Nil => Route.File(session)
      case `boards` :: id :: Nil         => Route.Board(id)
      case _                             => Route.Home

  private def buildPath(route: Route): String =
    route match
      case Route.Home            => Router.homePath
      case Route.Diagram(id, _)  => s"/$diagrams/$id"
      case Route.Example(slug)   => s"/$example/$slug"
      case Route.File(sessionId) => s"/$documents/$sessionId"
      case Route.Board(id)       => s"/$boards/$id"

object Router:
  /** The library. On the web, `/` is the product page, which Netlify serves
    * from `site/index.html` (see `_redirects`). A library at `/` would show the
    * product page on a reload. The desktop loads `/`, and `/` still falls
    * through to Home.
    */
  val app = "app"

  val homePath = s"/$app"

  /** The largest number of routes of [[Router.visited]]. */
  val maxVisited = 50

  /** The visits after a visit of `route`. The source of a share link is not a part of a visit: the library has the
    * diagram.
    */
  def visit(visited: Vector[Route], route: Route): Vector[Route] =
    val place = route match
      case Route.Home           => None
      case Route.Diagram(id, _) => Some(Route.Diagram(id))
      case other                => Some(other)
    place.fold(visited)(p => (p +: visited.filterNot(_ == p)).take(maxVisited))

  val diagrams = "diagrams"

  /** Singular on purpose: the example FILES are served from `/examples/`, and a
    * route sharing that prefix would race the static handler.
    */
  val example = "example"

  /** Plural, and matching no static directory. §5 gives the shape
    * `/documents/<opaque-session-id>`.
    */
  val documents = "documents"

  val boards = "boards"
