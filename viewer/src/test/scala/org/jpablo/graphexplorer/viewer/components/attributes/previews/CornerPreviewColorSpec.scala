package org.jpablo.graphexplorer.viewer.components.attributes.previews

import com.raquo.laminar.api.L.*
import munit.FunSuite
import org.jpablo.graphexplorer.viewer.formats.dot.attributes.CornerStyle
import org.scalajs.dom

/** The corner style icons take the text color of their place, as the other preview icons do.
  *
  * The icons drew their line in black (`stroke:black`). In the dark theme the toolbar and its menus are dark, so the
  * icons were black on a dark background (found on 2026-11-30). The arrow style icons already use `currentColor`.
  */
class CornerPreviewColorSpec extends FunSuite:

  private val light = "rgb(220, 221, 222)"

  test("each corner style icon draws its line in the text color of its container"):
    CornerStyle.values.foreach: corner =>
      val box = dom.document.createElement("div").asInstanceOf[dom.html.Element]
      box.style.color = light
      dom.document.body.appendChild(box)
      val root = render(box, div(CornerPreview(corner).map(_()).getOrElse(emptyNode)))
      try
        val path = box.querySelector("path")
        assert(path != null, s"$corner: the icon has no path")
        val stroke = dom.window.getComputedStyle(path).getPropertyValue("stroke")
        assertEquals(stroke, light, s"$corner: the line is not in the text color")
      finally
        root.unmount()
        box.remove()
