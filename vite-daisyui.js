// Removes the rules of daisyUI that make each click slow, and that the app does not need.
//
// A `:has()` rule lets a change of one element change the style of an element above it or before it, so the browser
// looks for such elements after a change. Most of these rules cost nothing. Two kinds do cost in Chromium (measured with
// 600 nodes on 2027-01-01, see StyleCostSpec):
//
// 1. `:root:has(...)`, 3 to 5 ms for each click. daisyUI has them for two things:
//    - A theme that a checkbox `input.theme-controller` selects. The app sets `data-theme` on the page.
//    - The lock of the scroll of the page while a modal or a drawer is open. The page of the app never scrolls: its
//      parts do.
// 2. `:has(~ [class*="dropdown-content"])`. Each change of each class is a change of the attribute `class`, so each one
//    starts a search: 15 ms for one change in the drawing. The app has only the class `dropdown-content`, and a rule
//    for that class has no such cost.
//
// daisyUI has no option for these rules. The components that the app does not use are in the list `exclude` in
// style.css. Put this plugin after the plugin of Tailwind, which makes the CSS of style.css.
import postcss from "postcss";

const asksThePage = /:root:has\(/;
const classText = /(:has\(~ )\[class\*="dropdown-content"\]/g;

export default function daisyUiWithoutSlowRules() {
    return {
        name: "daisyui-without-slow-rules",
        enforce: "pre",
        transform(code, id) {
            if (!/\/style\.css(?:\?|$)/.test(id)) return null;
            const root = postcss.parse(code, {from: id});
            root.walkRules(rule => {
                const kept = rule.selectors.filter(selector => !asksThePage.test(selector));
                if (kept.length === 0) return void rule.remove();
                // Write only a rule that changes: the other rules stay as Tailwind made them.
                if (kept.length < rule.selectors.length) rule.selectors = kept;
                if (rule.selector.includes("class*=")) rule.selector = rule.selector.replace(classText, "$1.dropdown-content");
            });
            return {code: root.toString(), map: null};
        },
    };
}
