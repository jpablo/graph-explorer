package org.jpablo

import com.raquo.laminar.api.L.*
import com.raquo.laminar.nodes.{ReactiveHtmlElement, ReactiveSvgElement}

package object graphexplorer:
  type Mods = Modifier[ReactiveHtmlElement.Base]
  type SvgMods = Modifier[ReactiveSvgElement.Base]
