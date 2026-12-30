//! Upstream's memory watchpoints use x86's debug registers: not here.
use windows_sys::Win32::Foundation::HANDLE;
pub fn enabled() -> bool {
    false
}
pub fn arm(_: HANDLE) {}
pub fn start_peek() {}
pub fn install_handler() {}
