package org.jpablo.graphexplorer.viewer.backends.plantuml

import org.jpablo.graphexplorer.viewer.backends.graphviz.vizjs.VizJS

import scala.concurrent.{ExecutionContext, Future, Promise}
import scala.scalajs.js

/** The module `plantuml.js` of `@plantuml/core`. */
@js.native
private trait PlantUmlModule extends js.Object:
  /** Draw the lines of a source. The engine calls one of the two callbacks, once. A syntax error is not an error
    * here: the engine draws it, and `onSuccess` gets that drawing.
    */
  def renderToString(
      lines:     js.Array[String],
      onSuccess: js.Function1[String, Unit],
      onError:   js.Function1[js.Any, Unit],
      options:   js.Object
  ): Unit = js.native

/** The official PlantUML engine, compiled to JavaScript with TeaVM (`@plantuml/core`, MIT from 1.2026.6). M.17.
  *
  * The app loads the engine (`plantuml.js`, 3.1 MB in 1.2026.10) only at the first draw of a PlantUML diagram. A
  * build copies the files of the package into `assets/` as they are (`vite-plantuml.js`), so the app loads them from
  * its own origin: no CDN. The engine does not load `viz-global.js`: it lays out with the `@viz-js/viz` module of
  * the app (`PLANTUML_VIZ`), so the page has one Viz.js.
  *
  * The engine has no route to the network for a URL include. It loads only scripts by name, through
  * `PLANTUML_STDLIB_LOADER`: the themes, the emoji and the icons come from the bundle of the app, and each library
  * of the standard library (`<C4/C4_Context>`) fails with no request.
  */
private[plantuml] object PlantUmlEngine:

  /** The scripts of `@plantuml/core` that the engine asks for by name. Each one is a file of the build of the app.
    * Each `js.import` has a literal name, so that Vite can find the file.
    */
  private val bundledScripts: Map[String, () => js.Promise[js.Any]] = Map(
    "themes.js"     -> (() => js.`import`[js.Any]("@plantuml/core/themes.js")),
    "emoji.js"      -> (() => js.`import`[js.Any]("@plantuml/core/emoji.js")),
    "openiconic.js" -> (() => js.`import`[js.Any]("@plantuml/core/openiconic.js"))
  )

  /** The message of a script that the app does not have: a library of the standard library of PlantUML. */
  def libraryRefusal(script: String): String =
    s"Graph Explorer does not have the PlantUML library $script. It loads no file from the network."

  private var module: Option[Future[PlantUmlModule]] = None

  /** The engine. The first call loads it. A failed load is not kept, so that the next draw tries again. */
  private def load()(using ExecutionContext): Future[PlantUmlModule] =
    module.getOrElse:
      installGlobals()
      val loading = js.`import`[PlantUmlModule]("@plantuml/core").toFuture
      module = Some(loading)
      loading.failed.foreach(_ => module = None)
      loading

  /** Set the globals before the first draw: the engine reads them at each draw. The module code is strict, so the
    * assignments go to the properties of `globalThis`, not to free names.
    */
  private def installGlobals(): Unit =
    val globalObject = js.Dynamic.global.globalThis
    globalObject.PLANTUML_VIZ = VizJS
    val loader: js.Function3[String, js.Function0[Unit], js.Function1[String, Unit], Unit] = (script, ok, fail) =>
      bundledScripts.get(script) match
        case Some(importScript) =>
          importScript().`then`[Unit](_ => ok(), (e: Any) => fail(s"Graph Explorer did not load $script: $e"))
          ()
        case None => fail(libraryRefusal(script))
    globalObject.PLANTUML_STDLIB_LOADER = loader

  /** The SVG text of a PlantUML source.
    *
    * The engine queues each call, and it answers each one, in the order of the calls. The future fails only when
    * the engine cannot draw at all. A source with an error gives a drawing of the error, as PlantUML does.
    */
  def renderToString(text: String)(using ExecutionContext): Future[String] =
    load().flatMap: engine =>
      val result = Promise[String]()
      val lines  = js.Array(text.split("\r\n|\r|\n", -1)*)
      // No limit on the size of the drawing (the default is 8192 px). The canvas draws a large Graphviz diagram
      // too, and a large sequence diagram is higher than 8192 px.
      val options = js.Dynamic.literal(maxSvgSize = 0)
      engine.renderToString(
        lines,
        svg => result.trySuccess(svg),
        error => result.tryFailure(Exception(s"PlantUML did not draw the diagram: $error")),
        options
      )
      result.future
