//! The menu bar of macOS has each item that the app needs, with its key.
//!
//! The app builds the menu by hand, so a change can lose an item, for example
//! Copy or Quit. This test reads the native menu (`NSMenu`) that the code
//! makes, and it compares each item with the list below.
//!
//! AppKit makes a menu only on the main thread. The default test runner runs
//! each test on a different thread, so this file has its own `main`
//! (`harness = false` in Cargo.toml).

#[cfg(target_os = "macos")]
#[allow(dead_code)]
#[path = "../src/menu.rs"]
mod menu;

#[cfg(target_os = "macos")]
#[allow(unexpected_cfgs)]
fn main() {
    use objc::runtime::{Object, Sel, BOOL, YES};
    use objc::{class, msg_send, sel, sel_impl};
    use std::ffi::CStr;
    use std::os::raw::c_char;

    type Id = *mut Object;

    unsafe fn text(string: Id) -> String {
        let utf8: *const c_char = msg_send![string, UTF8String];
        CStr::from_ptr(utf8).to_string_lossy().into_owned()
    }

    /// The keys of an item as macOS shows them, for example `⇧⌘Z`.
    unsafe fn keys(item: Id) -> String {
        let key: Id = msg_send![item, keyEquivalent];
        let key = text(key);
        if key.is_empty() {
            return key;
        }
        let modifiers: usize = msg_send![item, keyEquivalentModifierMask];
        let signs = [(1 << 18, "⌃"), (1 << 19, "⌥"), (1 << 17, "⇧"), (1 << 20, "⌘")];
        let held: String = signs.iter().filter(|(bit, _)| modifiers & bit != 0).map(|(_, sign)| *sign).collect();
        format!("{held}{}", key.to_uppercase())
    }

    /// One line for each item: the text, the keys and the action. "the app" is
    /// the action of the menu library: the item About, which shows a window,
    /// and each item that sends its id to the app.
    unsafe fn lines(menu: Id) -> Vec<String> {
        let count: isize = msg_send![menu, numberOfItems];
        (0..count)
            .map(|i| {
                let item: Id = msg_send![menu, itemAtIndex: i];
                let is_separator: BOOL = msg_send![item, isSeparatorItem];
                if is_separator == YES {
                    return "—".to_string();
                }
                let title: Id = msg_send![item, title];
                let action: Sel = msg_send![item, action];
                let action = match action.name() {
                    "fireMenuItemAction:" => "the app",
                    native => native,
                };
                format!("{} | {} | {}", text(title), keys(item), action)
            })
            .collect()
    }

    print!("test the_menu_bar_has_each_item_with_its_key ... ");
    let app = tauri::test::mock_app();
    app.set_menu(menu::macos_menu(app.handle()).expect("the menu")).expect("the menu bar");

    let bar: Vec<(String, Vec<String>)> = unsafe {
        let ns_app: Id = msg_send![class!(NSApplication), sharedApplication];
        let main_menu: Id = msg_send![ns_app, mainMenu];
        let count: isize = msg_send![main_menu, numberOfItems];
        (0..count)
            .map(|i| {
                let item: Id = msg_send![main_menu, itemAtIndex: i];
                let submenu: Id = msg_send![item, submenu];
                let title: Id = msg_send![submenu, title];
                (text(title), lines(submenu))
            })
            .collect()
    };

    let expected: Vec<(&str, Vec<&str>)> = vec![
        (
            "Graph Explorer Desktop",
            vec![
                "Graph Explorer Desktop |  | the app",
                "—",
                "Settings… | ⌘, | the app",
                "—",
                "Hide | ⌘H | hide:",
                "Hide Others | ⌥⌘H | hideOtherApplications:",
                "Show All |  | unhideAllApplications:",
                "—",
                "Quit Graph Explorer Desktop | ⌘Q | the app",
            ],
        ),
        (
            "Edit",
            vec![
                "Undo | ⌘Z | the app",
                "Redo | ⇧⌘Z | the app",
                "—",
                "Cut | ⌘X | cut:",
                "Copy | ⌘C | copy:",
                "Paste | ⌘V | paste:",
                "Select All | ⌘A | selectAll:",
            ],
        ),
        (
            "Window",
            vec!["Minimize | ⌘M | performMiniaturize:", "Close Window | ⌘W | performClose:"],
        ),
    ];
    assert_eq!(format!("{bar:#?}"), format!("{expected:#?}"));
    println!("ok");
}

#[cfg(not(target_os = "macos"))]
fn main() {}
