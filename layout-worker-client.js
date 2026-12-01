// The factory of the layout worker. `?worker` makes Vite build the worker as
// its own chunk (dist/assets/layout-worker-*.js), and in the dev server it
// serves the worker as a module. The viewer reads this global function
// (WorkerLayoutService.start). A page with no such function, for example the
// test page, lays out on the page.
import LayoutWorker from './layout-worker.js?worker'

globalThis.graphExplorerLayoutWorker = () => new LayoutWorker({ name: 'layout' })
