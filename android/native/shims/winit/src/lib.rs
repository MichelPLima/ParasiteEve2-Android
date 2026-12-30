//! What pe2-host's modules use of winit, on an Android surface.

pub mod window {
    use raw_window_handle::{
        AndroidNdkWindowHandle, DisplayHandle, HandleError, HasDisplayHandle, HasWindowHandle, RawWindowHandle,
        WindowHandle,
    };
    use std::ffi::c_void;
    use std::ptr::NonNull;

    #[link(name = "android")]
    unsafe extern "C" {
        fn ANativeWindow_getWidth(window: *mut c_void) -> i32;
        fn ANativeWindow_getHeight(window: *mut c_void) -> i32;
        fn ANativeWindow_release(window: *mut c_void);
    }

    pub struct PhysicalSize {
        pub width: u32,
        pub height: u32,
    }

    /// An ANativeWindow, released when dropped.
    pub struct Window(NonNull<c_void>);
    // SAFETY: ANativeWindow is reference counted and thread-safe.
    unsafe impl Send for Window {}
    unsafe impl Sync for Window {}

    impl Window {
        /// # Safety
        /// `window` is an ANativeWindow whose reference passes to this.
        pub unsafe fn from_android(window: NonNull<c_void>) -> Window {
            Window(window)
        }

        pub fn inner_size(&self) -> PhysicalSize {
            // SAFETY: a live window.
            let (w, h) =
                unsafe { (ANativeWindow_getWidth(self.0.as_ptr()), ANativeWindow_getHeight(self.0.as_ptr())) };
            PhysicalSize { width: w.max(1) as u32, height: h.max(1) as u32 }
        }
    }

    impl Drop for Window {
        fn drop(&mut self) {
            // SAFETY: gives back the reference taken in from_android.
            unsafe { ANativeWindow_release(self.0.as_ptr()) };
        }
    }

    impl HasWindowHandle for Window {
        fn window_handle(&self) -> Result<WindowHandle<'_>, HandleError> {
            let raw = RawWindowHandle::AndroidNdk(AndroidNdkWindowHandle::new(self.0));
            // SAFETY: valid while `self` lives.
            Ok(unsafe { WindowHandle::borrow_raw(raw) })
        }
    }

    impl HasDisplayHandle for Window {
        fn display_handle(&self) -> Result<DisplayHandle<'_>, HandleError> {
            Ok(DisplayHandle::android())
        }
    }
}

pub mod keyboard {
    /// The keys pe2.toml can name.
    #[derive(Clone, Copy, PartialEq, Eq, Hash, Debug)]
    #[rustfmt::skip]
    pub enum KeyCode {
        KeyA, KeyB, KeyC, KeyD, KeyE, KeyF, KeyG, KeyH, KeyI, KeyJ, KeyK, KeyL, KeyM, KeyN, KeyO, KeyP, KeyQ, KeyR,
        KeyS, KeyT, KeyU, KeyV, KeyW, KeyX, KeyY, KeyZ, Digit0, Digit1, Digit2, Digit3, Digit4, Digit5, Digit6, Digit7,
        Digit8, Digit9, Numpad0, Numpad1, Numpad2, Numpad3, Numpad4, Numpad5, Numpad6, Numpad7, Numpad8, Numpad9,
        NumpadAdd, NumpadSubtract, NumpadMultiply, NumpadDivide, NumpadDecimal, NumpadEnter, ArrowUp, ArrowDown,
        ArrowLeft, ArrowRight, Enter, Space, Backspace, Tab, ShiftLeft, ShiftRight, ControlLeft, ControlRight, Comma,
        Period, Slash, Semicolon, Quote, BracketLeft, BracketRight, Minus, Equal, Backquote, Backslash, Insert, Delete,
        Home, End, PageUp, PageDown, F1, F2, F4, F5, F6, F7, F8, Escape,
    }
}
