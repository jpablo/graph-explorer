// The title bar of the page, in the macOS desktop app.
//
// The window has no title bar of its own (see title_bar.rs). Its three buttons are over the page, and the top
// `height` px of each page are the title bar. This script puts the mark on the page, and it moves the window. The
// shell runs it before the page starts, so a page that does not start also has a title bar.
//
// It is one function of `height`, and not a module: title_bar.rs and the viewer tests call it with a number.
(function (height) {
  const root = document.documentElement

  // The mark of the page, and the height for the styles (title-bar.scss). In full screen, title_bar.rs changes the
  // mark to "full-screen".
  root.setAttribute('data-title-bar', 'window')
  root.style.setProperty('--gx-title-bar-height', `${height}px`)

  // A press on one of these elements is for the page. A dialog fills the page, so only its content is in the list.
  const controls = [
    'a', 'button', 'input', 'select', 'textarea', 'label', 'summary', '[role="button"]', '[contenteditable]',
    '[draggable="true"]', '[popover]', '[role="alert"]', 'dialog > *',
  ].join()

  // A press on one of these elements can select text. The other parts of the bar have no text to select, as a native
  // title bar.
  const texts = 'input, textarea, [contenteditable], [popover], [role="alert"], dialog > *'

  // The pointer moves this far before the window does. Thus a click on the bar stays a click: it closes a menu.
  const slack = 3

  // The place of a press on an empty part of the bar, or null.
  let press = null

  // True from a press on the bar that selects no text, until its release.
  let keepsText = false

  const onBar = (event, except) =>
    event.clientY < height && event.target instanceof Element && !event.target.closest(except)
  const onEmptyBar = event => onBar(event, controls)

  const send = request =>
    window.__TAURI_INTERNALS__
      .invoke('title_bar', { request })
      .catch(error => console.error(`The window did not do "${request}":`, error))

  // All the listeners are on the window, in the capture phase, so they come before the listeners of the page.
  const listen = (type, listener) => window.addEventListener(type, listener, true)

  listen('mousedown', event => {
    const starts = event.button === 0 && !event.ctrlKey && onEmptyBar(event)
    press = starts ? { x: event.screenX, y: event.screenY } : null
    keepsText = onBar(event, texts)
    // The dark layer of a dialog covers the bar. A press there moves the window, and it does not close the dialog.
    if (starts && event.target instanceof HTMLDialogElement) event.stopPropagation()
  })

  const release = () => { press = null; keepsText = false }
  listen('mouseup', release)

  listen('mousemove', event => {
    const held = (event.buttons & 1) === 1
    // The page does not get a release that is outside it.
    if (!held) release()
    if (!press) return
    const moved = Math.hypot(event.screenX - press.x, event.screenY - press.y) >= slack
    if (!moved) return
    press = null
    send('Drag')
  })

  listen('selectstart', event => { if (keepsText) event.preventDefault() })
  // A drag of a picture would take the drag of the window.
  listen('dragstart', event => { if (press) event.preventDefault() })

  listen('dblclick', event => {
    if (event.button === 0 && onEmptyBar(event)) send('DoubleClick')
  })

  // The buttons of a window behind are gray. macOS chooses the gray for the theme of the system, and the page can have
  // a different theme. So the page says if it is light or dark. It says nothing before it has its styles.
  let scheme = null
  const sendScheme = () => {
    const now = getComputedStyle(root).colorScheme
    if (now === scheme || (now !== 'light' && now !== 'dark')) return
    scheme = now
    send(now === 'dark' ? 'DarkPage' : 'LightPage')
  }
  new MutationObserver(sendScheme).observe(root, { attributeFilter: ['data-theme'] })
  listen('load', sendScheme)
})
