package org.jpablo.graphexplorer.viewer.utils

import org.jpablo.graphexplorer.gxcore.model.DiagramLayout
import org.jpablo.graphexplorer.router.Router
import org.jpablo.graphexplorer.viewer.desktop.DesktopIpc
import org.jpablo.graphexplorer.viewer.models.DiagramId
import org.scalajs.dom
import scala.scalajs.js

object ShareUrl:
  val param: String = "dot"

  /** The parameter of the layout of a manual diagram (ADR 0004): the text of a layout file, with no spaces. A link
    * of an automatic diagram has no such parameter, so it is as short as before, and an older link opens as before.
    */
  val layoutParam: String = "layout"

  /** The text of `layout` for a share link: the layout file on one line. None for the empty layout. */
  def layoutText(layout: DiagramLayout): Option[String] =
    Option.when(layout != DiagramLayout.empty)(ujson.write(ujson.read(DiagramLayout.render(layout))))

  /** The public web app. The desktop app serves the page from a webview origin
    * (`tauri://localhost`, or `http://tauri.localhost` on Windows). Only this
    * computer can open that origin, so a desktop share link uses this address.
    */
  val publicOrigin: String = "https://graph-explorer.net"

  private def encode(value: String): String =
    js.URIUtils.encodeURIComponent(value)

  /** The link that a user copies to share a diagram. On the web, the link keeps
    * the origin of the page, so local dev and previews link to themselves.
    */
  def buildForDiagram(diagramId: DiagramId, dot: String, layout: Option[String] = None): String =
    val origin = if DesktopIpc.available then publicOrigin else dom.window.location.origin
    val withLayout = layout.fold("")(text => s"&$layoutParam=${encode(text)}")
    s"$origin/${Router.diagrams}/${diagramId.value}?$param=${encode(dot)}$withLayout"

  def readDotParam(): Option[String] =
    val params = new dom.URLSearchParams(dom.window.location.search)
    Option(params.get(param))

  /** The layout of a share link (`&layout=`). None for a link with no layout, and for a layout that this build
    * cannot read: the link then opens as an automatic diagram, with a warning in the console.
    */
  def readLayoutParam(): Option[DiagramLayout] =
    val params = new dom.URLSearchParams(dom.window.location.search)
    Option(params.get(layoutParam)).flatMap: text =>
      DiagramLayout.parse(text) match
        case Right(layout) => Some(layout)
        case Left(message) =>
          dom.console.warn(s"The layout of the share link does not load: $message")
          None

  /** The diagram id in the path of a share URL (`/diagrams/<id>?dot=...`), if the path has one. */
  def readDiagramIdFromPath(): Option[DiagramId] =
    dom.window.location.pathname.split("/").toList.filter(_.nonEmpty) match
      case seg :: id :: Nil if seg == Router.diagrams => Some(DiagramId(id))
      case _                                          => None
