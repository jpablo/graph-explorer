//! The one title bar of the macOS window.
//!
//! With `titleBarStyle: Overlay` in `tauri.conf.json`, the window has no title
//! bar of its own. The page goes to the top edge, and the three window buttons
//! are over it. So the bar of the page is the title bar, and this module gives
//! it what the native bar had: a drag moves the window, and a double-click
//! does what the person chose in System Settings.
//!
//! The page knows that it has this work from one mark on its root element,
//! `data-title-bar`. `title_bar.js` writes it before the page starts:
//!
//! | `data-title-bar` | The page |
//! |---|---|
//! | no attribute | has a native title bar, or runs in a browser |
//! | `window` | keeps free space for the window buttons |
//! | `full-screen` | has no window buttons, so it uses the full width |
//!
//! `trafficLightPosition` in `tauri.conf.json` puts the buttons in the vertical
//! center of `TITLE_BAR_HEIGHT`. If you change one of the two, measure again.

#![allow(unexpected_cfgs)] // objc 0.2 macro noise, see `set_macos_dock_icon`.

use objc::declare::ClassDecl;
use objc::runtime::{class_getInstanceMethod, method_setImplementation, Class, Imp, Method, Object, Sel, BOOL, NO, YES};
use objc::{class, msg_send, sel, sel_impl};
use std::ffi::{c_void, CStr};
use std::os::raw::c_char;
use tauri::webview::PageLoadEvent;
use tauri::{LogicalSize, TitleBarStyle, Wry};

type Id = *mut Object;
type Webview = tauri::Webview<Wry>;

/// The height of the title bar of the page, in px. `title_bar.js` gives it to
/// the styles.
pub const TITLE_BAR_HEIGHT: u32 = 44;

/// The smallest window, in px. A native title bar keeps its buttons and a part
/// to drag in each window. Here the page has them, so a smaller window could
/// hide them. `TitleBarSpec` of the viewer checks the bars at this width.
const SMALLEST_WINDOW: LogicalSize<u32> = LogicalSize::new(640, 400);

/// Give the title bar to the page, if the config of the window asks for it.
///
/// With a native title bar, the page must not keep space for the buttons. So
/// the config decides, and not the platform.
pub fn install(builder: tauri::Builder<Wry>, config: &tauri::Config) -> tauri::Builder<Wry> {
    if has_page_title_bar(config) {
        builder.plugin(plugin())
    } else {
        builder
    }
}

fn has_page_title_bar(config: &tauri::Config) -> bool {
    config.app.windows.iter().any(|window| window.title_bar_style == TitleBarStyle::Overlay)
}

fn plugin() -> tauri::plugin::TauriPlugin<Wry> {
    tauri::plugin::Builder::new("gx-title-bar")
        .js_init_script(page_script())
        .on_page_load(|webview, payload| {
            // A new page starts with the mark `window`.
            let full_screen = webview.window().is_fullscreen().unwrap_or(false);
            if full_screen && payload.event() == PageLoadEvent::Finished {
                mark_page(webview, TitleBar::FullScreen);
            }
        })
        .on_webview_ready(|webview| {
            let window = webview.window();
            if let Err(err) = window.set_min_size(Some(SMALLEST_WINDOW)) {
                eprintln!("graph explorer desktop: the window has no smallest size: {err}");
            }
            match window.ns_window() {
                Ok(window) => unsafe {
                    follow_full_screen(window as Id, webview);
                    accept_first_press_on_bar();
                },
                Err(err) => eprintln!("graph explorer desktop: no window for the title bar: {err}"),
            }
        })
        .build()
}

/// The script that runs before each page starts.
fn page_script() -> String {
    format!("{}({TITLE_BAR_HEIGHT})", include_str!("title_bar.js").trim_end())
}

/// What the title bar of the page has to leave free.
#[derive(Clone, Copy)]
enum TitleBar {
    Window,
    FullScreen,
}

impl TitleBar {
    /// The value of `data-title-bar`. The styles of the page read it.
    fn mark(self) -> &'static str {
        match self {
            TitleBar::Window => "window",
            TitleBar::FullScreen => "full-screen",
        }
    }
}

fn mark_page(webview: &Webview, title_bar: TitleBar) {
    let script = format!("document.documentElement.setAttribute('data-title-bar', '{}')", title_bar.mark());
    if let Err(err) = webview.eval(script) {
        eprintln!("graph explorer desktop: could not mark the page: {err}");
    }
}

#[link(name = "AppKit", kind = "framework")]
extern "C" {
    static NSWindowDidEnterFullScreenNotification: Id;
    static NSWindowWillExitFullScreenNotification: Id;
    static NSAppearanceNameAqua: Id;
    static NSAppearanceNameDarkAqua: Id;
}

// ---- Full screen ----

/// The name of the field of the observer that holds its web view.
const WEBVIEW: &str = "webview";

/// Change the mark of the page when the window goes to full screen and back.
///
/// The space goes away after the window is in full screen, and it comes back
/// before the window leaves. Thus the buttons are never over a control, also
/// when macOS cannot complete the change. Tauri has no event for the second
/// moment.
unsafe fn follow_full_screen(window: Id, webview: Webview) {
    let class = Class::get("GXFullScreenObserver").unwrap_or_else(|| {
        let mut decl = ClassDecl::new("GXFullScreenObserver", class!(NSObject)).expect("the name is free");
        decl.add_ivar::<*mut c_void>(WEBVIEW);
        decl.add_method(sel!(didEnter:), did_enter as extern "C" fn(&Object, Sel, Id));
        decl.add_method(sel!(willExit:), will_exit as extern "C" fn(&Object, Sel, Id));
        decl.register()
    });
    // The observer and its web view live as long as the app, which has one
    // window. A close of the window ends the app.
    let observer: Id = msg_send![class, new];
    (*observer).set_ivar(WEBVIEW, Box::into_raw(Box::new(webview)) as *mut c_void);
    let center: Id = msg_send![class!(NSNotificationCenter), defaultCenter];
    let _: () = msg_send![center, addObserver: observer
        selector: sel!(didEnter:) name: NSWindowDidEnterFullScreenNotification object: window];
    let _: () = msg_send![center, addObserver: observer
        selector: sel!(willExit:) name: NSWindowWillExitFullScreenNotification object: window];
}

extern "C" fn did_enter(this: &Object, _: Sel, _: Id) {
    mark_page(unsafe { webview_of(this) }, TitleBar::FullScreen);
}

extern "C" fn will_exit(this: &Object, _: Sel, _: Id) {
    mark_page(unsafe { webview_of(this) }, TitleBar::Window);
}

unsafe fn webview_of(observer: &Object) -> &Webview {
    &*(*observer.get_ivar::<*mut c_void>(WEBVIEW) as *const Webview)
}

// ---- The first press on a window that is not in front ----

/// Let the first press on the title bar of a window behind reach the page, so
/// that one drag moves the window, as with a native title bar.
///
/// A press below the bar only brings the window forward, as before. The web
/// view of `wry` has one answer for the full page (`acceptFirstMouse`), so this
/// puts a different answer in its class.
unsafe fn accept_first_press_on_bar() {
    let method = match Class::get("WryWebView") {
        Some(class) => class_getInstanceMethod(class, sel!(acceptsFirstMouse:)),
        None => std::ptr::null(),
    };
    if method.is_null() {
        eprintln!("graph explorer desktop: a window behind moves only after a first click");
        return;
    }
    let answer: extern "C" fn(&Object, Sel, Id) -> BOOL = accepts_first_mouse;
    method_setImplementation(method as *mut Method, std::mem::transmute::<_, Imp>(answer));
}

extern "C" fn accepts_first_mouse(view: &Object, _: Sel, event: Id) -> BOOL {
    unsafe {
        if event.is_null() {
            return NO;
        }
        let in_window: Point = msg_send![event, locationInWindow];
        let in_view: Point = msg_send![view, convertPoint: in_window fromView: std::ptr::null_mut::<Object>()];
        let bounds: Rect = msg_send![view, bounds];
        let flipped: BOOL = msg_send![view, isFlipped];
        let from_top = if flipped == YES { in_view.y } else { bounds.size.y - in_view.y };
        if from_top < f64::from(TITLE_BAR_HEIGHT) { YES } else { NO }
    }
}

/// `NSPoint`, and also `NSSize`: both are two numbers.
#[repr(C)]
#[derive(Clone, Copy)]
struct Point {
    x: f64,
    y: f64,
}

/// `NSRect`.
#[repr(C)]
#[derive(Clone, Copy)]
struct Rect {
    origin: Point,
    size: Point,
}

// ---- The requests of the page ----

/// What the page asks for. `title_bar.js` sends it.
#[derive(Clone, Copy, Debug, PartialEq, serde::Deserialize)]
pub enum Request {
    /// The person drags an empty part of the bar.
    Drag,
    /// The person double-clicked an empty part of the bar.
    DoubleClick,
    /// The theme of the page is light.
    LightPage,
    /// The theme of the page is dark.
    DarkPage,
}

/// A command with no `async` runs on the main thread, as AppKit needs.
#[tauri::command]
pub fn title_bar(window: tauri::WebviewWindow, request: Request) -> Result<(), String> {
    let text = |err: tauri::Error| err.to_string();
    let ns_window = window.ns_window().map_err(text)? as Id;
    match request {
        // A window in full screen has no title bar: it does not move.
        Request::Drag | Request::DoubleClick if window.is_fullscreen().map_err(text)? => (),
        Request::Drag => {
            // The message needs some time. A drag with no button down would
            // keep the window on the pointer.
            let buttons: usize = unsafe { msg_send![class!(NSEvent), pressedMouseButtons] };
            if buttons & 1 == 1 {
                window.start_dragging().map_err(text)?;
            }
        }
        Request::DoubleClick => {
            let action = DoubleClick::from_setting(unsafe { double_click_setting() }.as_deref());
            unsafe { action.run(ns_window) };
        }
        Request::LightPage => unsafe { set_button_appearance(ns_window, NSAppearanceNameAqua) },
        Request::DarkPage => unsafe { set_button_appearance(ns_window, NSAppearanceNameDarkAqua) },
    }
    Ok(())
}

/// Draw the window buttons for a light or a dark page.
///
/// Only the title bar gets the appearance, and not the window. The web view
/// takes the appearance of the window, and the page reads the theme of the
/// system from it (`prefers-color-scheme`).
unsafe fn set_button_appearance(window: Id, name: Id) {
    const CLOSE_BUTTON: usize = 0; // NSWindowCloseButton
    let close: Id = msg_send![window, standardWindowButton: CLOSE_BUTTON];
    // A message to nil gives nil, so a window with no buttons stays the same.
    let title_bar: Id = msg_send![close, superview];
    let appearance: Id = msg_send![class!(NSAppearance), appearanceNamed: name];
    let _: () = msg_send![title_bar, setAppearance: appearance];
}

/// What a double-click on a title bar does (System Settings, "Desktop & Dock").
#[derive(Clone, Copy, Debug, PartialEq)]
enum DoubleClick {
    Zoom,
    Fill,
    Minimize,
    Nothing,
}

impl DoubleClick {
    /// Parse the value of `AppleActionOnDoubleClick`. macOS zooms when there is
    /// no value, so an unknown value zooms too.
    fn from_setting(setting: Option<&str>) -> Self {
        match setting {
            Some("Minimize") => DoubleClick::Minimize,
            Some("Fill") => DoubleClick::Fill,
            Some("None") => DoubleClick::Nothing,
            Some(_) | None => DoubleClick::Zoom,
        }
    }

    unsafe fn run(self, window: Id) {
        let none = std::ptr::null_mut::<Object>();
        // `_zoomFill:` is private. Its public form is only the menu item
        // "Fill". A macOS without it has no setting "Fill".
        let can_fill: BOOL = msg_send![window, respondsToSelector: sel!(_zoomFill:)];
        match self {
            DoubleClick::Fill if can_fill == YES => msg_send![window, _zoomFill: none],
            DoubleClick::Fill | DoubleClick::Zoom => msg_send![window, zoom: none],
            DoubleClick::Minimize => msg_send![window, miniaturize: none],
            DoubleClick::Nothing => (),
        }
    }
}

unsafe fn double_click_setting() -> Option<String> {
    let key: Id = msg_send![class!(NSString), stringWithUTF8String: c"AppleActionOnDoubleClick".as_ptr()];
    let defaults: Id = msg_send![class!(NSUserDefaults), standardUserDefaults];
    let value: Id = msg_send![defaults, stringForKey: key];
    if value.is_null() {
        return None;
    }
    let utf8: *const c_char = msg_send![value, UTF8String];
    if utf8.is_null() {
        return None;
    }
    CStr::from_ptr(utf8).to_str().ok().map(str::to_owned)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn config_with(window: serde_json::Value) -> tauri::Config {
        serde_json::from_value(serde_json::json!({ "identifier": "test", "app": { "windows": [window] } })).unwrap()
    }

    #[test]
    fn the_window_of_the_app_has_its_title_bar_in_the_page_and_keeps_its_name() {
        let config: tauri::Config = serde_json::from_str(include_str!("../tauri.conf.json")).unwrap();
        assert!(has_page_title_bar(&config));
        let window = &config.app.windows[0];
        // Mission Control, the Window menu and a screen reader read the title.
        assert_eq!(window.title, "Graph Explorer");
        assert!(window.hidden_title, "the page shows the title");
        assert!(window.decorations, "the window buttons are decorations");
    }

    #[test]
    fn a_window_with_a_native_title_bar_gives_no_work_to_the_page() {
        assert!(!has_page_title_bar(&config_with(serde_json::json!({ "title": "Graph Explorer" }))));
        assert!(has_page_title_bar(&config_with(serde_json::json!({ "titleBarStyle": "Overlay" }))));
    }

    #[test]
    fn the_script_gets_the_height_of_the_bar() {
        assert!(page_script().ends_with("})(44)"), "{}", page_script());
    }

    /// The styles and the script of the page use these words. A word that only
    /// one side has does nothing, with no error.
    #[test]
    fn the_marks_and_the_requests_are_the_same_in_the_shell_the_script_and_the_styles() {
        let script = include_str!("title_bar.js");
        let styles = include_str!("../../../title-bar.scss");
        for title_bar in [TitleBar::Window, TitleBar::FullScreen] {
            assert!(styles.contains(&format!("[data-title-bar=\"{}\"]", title_bar.mark())), "{}", title_bar.mark());
        }
        assert!(script.contains(&format!("setAttribute('data-title-bar', '{}')", TitleBar::Window.mark())));
        for request in [Request::Drag, Request::DoubleClick, Request::LightPage, Request::DarkPage] {
            let word = format!("{request:?}");
            assert!(script.contains(&format!("'{word}'")), "{word}");
            assert_eq!(serde_json::from_value::<Request>(serde_json::json!(word)).unwrap(), request);
        }
        assert!(script.contains("invoke('title_bar', { request })"));
        assert!(serde_json::from_value::<Request>(serde_json::json!("Close")).is_err());
    }

    #[test]
    fn a_double_click_does_what_the_setting_says() {
        assert_eq!(DoubleClick::from_setting(Some("Minimize")), DoubleClick::Minimize);
        assert_eq!(DoubleClick::from_setting(Some("Maximize")), DoubleClick::Zoom);
        assert_eq!(DoubleClick::from_setting(Some("Fill")), DoubleClick::Fill);
        assert_eq!(DoubleClick::from_setting(Some("None")), DoubleClick::Nothing);
        assert_eq!(DoubleClick::from_setting(None), DoubleClick::Zoom);
    }
}
