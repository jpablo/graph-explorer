import './style.css'
import './style.scss'
// Before the viewer: it defines the factory of the layout worker.
import './layout-worker-client.js'
// `scalajs:` is defined by vite-plugin-scalajs
// It will be replaced by something like:
// graph-explorer/viewer/target/scala-3.5.0/viewer-opt
import 'scalajs:main.js'
