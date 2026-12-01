package org.jpablo.graphexplorer.viewer.utils

import scala.collection.mutable
import scala.scalajs.js

/** Counts the reads of the geometry or of the computed style that come after a change of the DOM.
  *
  * Such a read makes the browser compute the style and the layout of the page before it can answer. On a big drawing
  * each of these costs tens of milliseconds. A read with no change before it is cheap and is not counted.
  *
  * The count wraps the methods on the prototypes while `body` runs, and puts them back after. A change is a call of
  * `setAttribute`, `removeAttribute`, `appendChild`, `insertBefore`, `removeChild`, `replaceChild`, `remove`, or of
  * `add`, `remove`, `toggle` on a class list. A read is a call of `getScreenCTM`, `getCTM`, `getBBox`,
  * `getBoundingClientRect`, `getPointAtLength`, `getTotalLength`, or `getPropertyValue` of a computed style.
  */
object ForcedReads:

  /** The result: the number of forced reads, the forced reads by method name, and the number of calls of each read
    * method (forced or not).
    */
  final case class Report(forced: Int, forcedBy: Map[String, Int], calls: Map[String, Int])

  private def protoOf(name: String): js.Dynamic = name match
    case "SVGGraphicsElement"  => js.Dynamic.global.SVGGraphicsElement.prototype
    case "SVGGeometryElement"  => js.Dynamic.global.SVGGeometryElement.prototype
    case "CSSStyleDeclaration" => js.Dynamic.global.CSSStyleDeclaration.prototype
    case "DOMTokenList"        => js.Dynamic.global.DOMTokenList.prototype
    case "Node"                => js.Dynamic.global.Node.prototype
    case _                     => js.Dynamic.global.Element.prototype

  def count(body: => Unit): Report =
    var dirty    = false
    var forced   = 0
    val forcedBy = mutable.Map.empty[String, Int].withDefaultValue(0)
    val calls    = mutable.Map.empty[String, Int].withDefaultValue(0)
    val restore  = mutable.ArrayBuffer.empty[() => Unit]

    def wrap(proto: js.Dynamic, method: String)(before: () => Unit): Unit =
      val orig = proto.selectDynamic(method)
      if !js.isUndefined(orig) then
        // A plain JS function keeps `this` and all arguments.
        val wrapped = js.Function("orig", "before", "return function() { before(); return orig.apply(this, arguments); }")
          .asInstanceOf[js.Function2[js.Any, js.Function0[Unit], js.Any]](orig, () => before())
        proto.updateDynamic(method)(wrapped)
        restore += (() => proto.updateDynamic(method)(orig))

    def read(name: String)(): Unit =
      calls(name) += 1
      if dirty then
        forced += 1
        forcedBy(name) += 1
        dirty = false

    def write(): Unit = dirty = true

    val reads = Seq(
      "SVGGraphicsElement" -> "getScreenCTM",
      "SVGGraphicsElement" -> "getCTM",
      "SVGGraphicsElement" -> "getBBox",
      "Element"            -> "getBoundingClientRect",
      "SVGGeometryElement" -> "getPointAtLength",
      "SVGGeometryElement" -> "getTotalLength",
      "CSSStyleDeclaration" -> "getPropertyValue"
    )
    val writes = Seq(
      "Element"      -> "setAttribute",
      "Element"      -> "removeAttribute",
      "Element"      -> "remove",
      "Node"         -> "appendChild",
      "Node"         -> "insertBefore",
      "Node"         -> "removeChild",
      "Node"         -> "replaceChild",
      "DOMTokenList" -> "add",
      "DOMTokenList" -> "remove",
      "DOMTokenList" -> "toggle"
    )
    reads.foreach((cls, m) => wrap(protoOf(cls), m)(read(m)))
    writes.foreach((cls, m) => wrap(protoOf(cls), m)(() => write()))
    try body
    finally restore.reverseIterator.foreach(_())
    Report(forced, forcedBy.toMap, calls.toMap)
