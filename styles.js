// The styles of the app, in the order of the cascade.
// `main.js` loads this list for the app, and `scripts/test-app-css.mjs` compiles the same list for the viewer tests.
// The icons (`bi bi-*`), from the package. The desktop app must show them with no network.
import 'bootstrap-icons/font/bootstrap-icons.css'
import './style.css'
import './style.scss'
import './menus.scss'
import './empty.scss'
import './preferences.scss'
// After style.scss: its rules replace the rules there for one theme.
import './theme-islands.scss'
// The last one: the macOS desktop app gives the title bar of the window to the page.
import './title-bar.scss'
