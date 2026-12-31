package org.jpablo.graphexplorer.viewer.components

import com.raquo.laminar.api.L.*
import com.raquo.laminar.codecs.StringAsIsCodec

/** The theme applied when nothing is stored: `islands`, or `islands-dark` on a
  * dark system. Also what a stored theme we no longer offer falls back to; see
  * [[resolveTheme]]. `style.css` marks the same two themes (`default: true` and
  * `prefersdark: true`), and index.html names no theme. Thus the first paint,
  * before Scala.js boots, has the same colors (DefaultThemeSpec).
  */
private def defaultTheme(systemIsDark: Boolean): String =
  if systemIsDark then "islands-dark" else "islands"

/** The themes that Preferences offers, in the order of their cards: the default theme first, then the neutral themes.
  *
  * A curated set, not everything daisyUI ships: 35 built-ins meant a long menu
  * where most rows were a slightly different pastel, and the ones worth picking
  * were buried. What survives is one entry per visual direction —
  *
  *   - `light` / `dark`   the neutral baselines people expect to find
  *   - `workbench` / `drafting` / `signal`
  *                        app-native (style.css defines them via
  *                        `@plugin "daisyui/theme"`, style.scss carries their
  *                        beyond-token treatments: canvas surface, chrome
  *                        typeface, hard shadows)
  *   - `islands` / `islands-dark`
  *                        app-native too, with their treatments in a file of their
  *                        own (theme-islands.scss): panels as rounded blocks on a
  *                        darker frame, and fields that show their value. One
  *                        direction in a light and a dark version
  *   - `cupcake`          soft pastel light
  *   - `nord`             muted cool light
  *   - `retro`            warm cream light
  *   - `night`            navy dark
  *   - `synthwave`        neon dark
  *
  * Two more were cut after comparing what they actually paint rather than what
  * their names suggest: `corporate` is white-on-blue, which is `signal` almost
  * exactly (and `signal` is ours, with style.scss treatments behind it), and
  * `dracula` is a dark purple base with a pink primary, which `synthwave` does
  * more distinctly. Judge a candidate by its resolved `--color-base-100` /
  * `--color-primary`, not by its name.
  *
  * Keep this in step with the `themes:` list in style.css — daisyUI only
  * compiles CSS for the built-ins named there, so adding a row here without
  * adding it there yields a theme that selects but does not paint.
  */
val daisyThemes = Seq(
  "islands",
  "islands-dark",
  "light",
  "dark",
  "drafting",
  "signal",
  "nord",
  "workbench",
  "cupcake",
  "retro",
  "night",
  "synthwave"
)

/** The theme that the person chose. `None` follows the system.
  *
  * A stored theme that is no longer in [[daisyThemes]] has no CSS, so it also gives `None`. This is the one check of a
  * stored theme: the page, the cards and the switch "Follow the system" agree on it.
  */
def chosenTheme(stored: Option[String]): Option[String] =
  stored.filter(daisyThemes.contains)

/** The theme to apply for a stored theme. `systemIsDark` (see [[SystemScheme]]) counts only when the person chose no
  * theme.
  */
def resolveTheme(stored: Option[String], systemIsDark: Boolean): String =
  chosenTheme(stored).getOrElse(defaultTheme(systemIsDark))

/** The name of a theme on the screen, for example "Islands dark". */
def themeLabel(theme: String): String =
  theme.replace('-', ' ').capitalize

/** The attribute on each card of [[ThemePicker]]. Its value is the name of the theme. */
val themeChoiceAttr = "data-theme-choice"

/** One card for each theme. A click applies the theme at once, and the window stays open to compare the themes.
  *
  * The card of the theme on the screen is the marked one, also when the theme comes from the system.
  */
def ThemePicker(current: Signal[Option[String]], onSelect: String => Unit): HtmlElement =
  val shown      = current.combineWithFn(SystemScheme.isDark)(resolveTheme).distinct
  val choiceAttr = htmlAttr(themeChoiceAttr, StringAsIsCodec)
  div(
    cls        := "gx-choices",
    role       := "group",
    aria.label := "Theme",
    daisyThemes.map: theme =>
      button(
        tpe := "button",
        cls := "gx-choice",
        choiceAttr := theme,
        aria.pressed <-- shown.map(t => (t == theme).toString),
        onClick --> (_ => onSelect(theme)),
        themePreview(theme),
        span(cls := "gx-choice-name", themeLabel(theme))
      )
  )

/** A small picture of the app in the theme `theme`: a side panel, and a canvas with two nodes.
  *
  * `data-theme` on the picture gives it the colors of that theme (`preferences.scss`), so a new theme needs no picture.
  */
private def themePreview(theme: String): HtmlElement =
  span(
    dataAttr("theme") := theme,
    cls         := "gx-theme-preview",
    aria.hidden := true,
    span(cls := "gx-theme-preview-side", Seq.fill(4)(span())),
    span(
      cls := "gx-theme-preview-canvas",
      svg.svg(
        svg.viewBox := "0 0 80 64",
        svg.path(svg.cls := "gx-theme-preview-arrow", svg.d := "M28 25 C28 37 52 31 52 41"),
        svg.rect(svg.cls := "gx-theme-preview-first", svg.x := "14", svg.y := "11", svg.width := "28", svg.height := "14", svg.rx := "3"),
        svg.rect(svg.cls := "gx-theme-preview-second", svg.x := "38", svg.y := "41", svg.width := "28", svg.height := "14", svg.rx := "3")
      )
    )
  )
