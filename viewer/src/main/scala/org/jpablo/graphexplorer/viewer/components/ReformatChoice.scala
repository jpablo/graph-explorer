package org.jpablo.graphexplorer.viewer.components

import com.raquo.laminar.api.L.*
import org.jpablo.graphexplorer.viewer.state.ViewerState
import org.jpablo.graphexplorer.viewer.widgets.{AlertTone, Button, VerticalAlertBox, primary, tiny}

/** The choice after the viewer refused a canvas edit, because the edit would remove content from the source (M.15,
  * question 6). The web app and the desktop app show the same choice.
  *
  *   - "Apply and reformat" applies the edit. The printer then writes the whole source again, as `gx --reformat` does.
  *     Then the follow-up of the canvas action runs, as for an edit that applies at once: for example the new
  *     selection, or the places of new nodes in a free layout. The change is one undo step, so one undo puts back the
  *     source and the layout.
  *   - "Dismiss" keeps the source as it is.
  *
  * The alert stays until the person selects a button, or until the source changes. A changed source makes the offer
  * stale, and `ViewerState` then removes it. Put the alert in the corner of [[ErrorAlert]], so that the two alerts
  * stack and do not cover each other.
  */
def ReformatChoice(state: ViewerState): Modifier[HtmlElement] =
  child.maybe <-- state.reformatOffer.signal.map:
    _.map: offer =>
      VerticalAlertBox(
        AlertTone.Warning,
        cls := "reformat-choice max-w-md shadow-lg text-start",
        span(cls := "whitespace-normal", offer.message),
        div(
          cls := "flex gap-2 justify-self-end",
          Button("Dismiss", onClick --> (_ => state.dismissReformatOffer())).tiny,
          Button("Apply and reformat", onClick --> (_ => offer.accept())).primary.tiny
        )
      )
