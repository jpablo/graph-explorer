//! The menu bar of macOS, and the events that its items send to the page.
//!
//! On Linux and Windows the app has no menu bar. Tauri adds its default menu
//! only on macOS.

/// The id of the Quit item this app owns, rather than the predefined one.
pub const MENU_QUIT: &str = "gx-quit";

/// The id of the "Settings…" item. It opens Preferences.
pub const MENU_SETTINGS: &str = "gx-settings";

/// The ids of the Undo and Redo items this app owns.
pub const MENU_UNDO: &str = "gx-undo";
pub const MENU_REDO: &str = "gx-redo";

/// The script that sends a menu item to the page, or `None` for an item that
/// the shell handles itself.
///
/// The page listens for these window events, as it does for
/// `ge:close.requested`. An event has no queue: with no page that listens, it
/// has no effect, now and later.
pub fn menu_event_script(id: &str) -> Option<&'static str> {
    match id {
        MENU_SETTINGS => Some("window.dispatchEvent(new CustomEvent('ge:menu.settings'));"),
        MENU_UNDO => Some("window.dispatchEvent(new CustomEvent('ge:menu.undo'));"),
        MENU_REDO => Some("window.dispatchEvent(new CustomEvent('ge:menu.redo'));"),
        _ => None,
    }
}

/// The macOS menu, with a Quit that asks before it goes (§7.4).
///
/// Built by hand because Tauri offers no way to swap one item of the default
/// menu. The app owns four items: Settings, Quit, Undo and Redo. Every other
/// item is the predefined one, so Cut, Copy, Paste and Select All keep working
/// as before.
///
/// The predefined Undo and Redo send the native `undo:` to WebKit. That undo
/// does not know the history of the diagram, so the menu did nothing to the
/// diagram. The items of the app send `ge:menu.undo` and `ge:menu.redo` to the
/// page, and the page decides: the diagram history, or the undo of a text field.
///
/// The page also knows the keys of these items, and it owns them. WebKit gives
/// a key with ⌘ to the page first. The menu gets the key only when the page
/// does not call `preventDefault`. Thus one press has one effect.
#[cfg(target_os = "macos")]
pub fn macos_menu<R: tauri::Runtime>(handle: &tauri::AppHandle<R>) -> tauri::Result<tauri::menu::Menu<R>> {
    use tauri::menu::{Menu, MenuItem, PredefinedMenuItem, Submenu};

    let name = "Graph Explorer Desktop";

    // macOS has the name "Settings…" for this item. The window that it opens
    // has the name "Preferences".
    let settings = MenuItem::with_id(handle, MENU_SETTINGS, "Settings…", true, Some("Cmd+,"))?;
    let quit = MenuItem::with_id(handle, MENU_QUIT, "Quit Graph Explorer Desktop", true, Some("Cmd+Q"))?;
    let undo = MenuItem::with_id(handle, MENU_UNDO, "Undo", true, Some("Cmd+Z"))?;
    let redo = MenuItem::with_id(handle, MENU_REDO, "Redo", true, Some("Shift+Cmd+Z"))?;

    let app_menu = Submenu::with_items(
        handle,
        name,
        true,
        &[
            &PredefinedMenuItem::about(handle, Some(name), None)?,
            &PredefinedMenuItem::separator(handle)?,
            &settings,
            &PredefinedMenuItem::separator(handle)?,
            &PredefinedMenuItem::hide(handle, None)?,
            &PredefinedMenuItem::hide_others(handle, None)?,
            &PredefinedMenuItem::show_all(handle, None)?,
            &PredefinedMenuItem::separator(handle)?,
            &quit,
        ],
    )?;

    // The one submenu a text editor cannot lose.
    let edit_menu = Submenu::with_items(
        handle,
        "Edit",
        true,
        &[
            &undo,
            &redo,
            &PredefinedMenuItem::separator(handle)?,
            &PredefinedMenuItem::cut(handle, None)?,
            &PredefinedMenuItem::copy(handle, None)?,
            &PredefinedMenuItem::paste(handle, None)?,
            &PredefinedMenuItem::select_all(handle, None)?,
        ],
    )?;

    let window_menu = Submenu::with_items(
        handle,
        "Window",
        true,
        &[
            &PredefinedMenuItem::minimize(handle, None)?,
            &PredefinedMenuItem::close_window(handle, None)?,
        ],
    )?;

    Menu::with_items(handle, &[&app_menu, &edit_menu, &window_menu])
}
