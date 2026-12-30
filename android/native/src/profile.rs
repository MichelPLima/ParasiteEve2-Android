//! Upstream's profilers read Windows' thread contexts: not here. Use
//! Android's simpleperf.
use windows_sys::Win32::Foundation::HANDLE;
pub fn start(_: HANDLE) {}
pub fn start_irq(_: HANDLE) {}
pub fn report(_: std::time::Instant) {}
pub fn start_cpu_monitor() {}
