//! The Win32 calls of runtime/irq.rs and runtime/replay.rs, done with
//! Linux's: the game thread is stopped by a signal (native/c/crash.c), the
//! events are eventfds (no lock a stopped thread could hold).
#![allow(non_snake_case, non_camel_case_types, clippy::missing_safety_doc)]

pub mod Win32 {
    pub mod Foundation {
        pub type HANDLE = *mut core::ffi::c_void;
        pub const DUPLICATE_SAME_ACCESS: u32 = 2;

        unsafe extern "C" {
            fn pc_suspend_init();
        }

        /// The handle to the game thread: called on it, the one use there is.
        pub unsafe fn DuplicateHandle(
            _: HANDLE, _: HANDLE, _: HANDLE, target: *mut HANDLE, _: u32, _: i32, _: u32,
        ) -> i32 {
            unsafe {
                pc_suspend_init();
                *target = 1 as HANDLE;
            }
            1
        }
    }

    pub mod Media {
        pub unsafe fn timeBeginPeriod(_: u32) -> u32 {
            0
        }
    }

    pub mod System {
        pub mod Diagnostics {
            pub mod Debug {
                use super::super::super::Foundation::HANDLE;
                pub const CONTEXT_CONTROL_X86: u32 = 0;
                #[repr(C)]
                pub struct CONTEXT {
                    pub ContextFlags: u32,
                }
                unsafe extern "C" {
                    fn pc_suspended_in_own_code() -> i32;
                }
                /// SuspendThread below returns with the thread stopped. 0 if
                /// that was inside one of the system's functions.
                pub unsafe fn GetThreadContext(_: HANDLE, _: *mut CONTEXT) -> i32 {
                    unsafe { pc_suspended_in_own_code() }
                }
            }
        }

        pub mod Threading {
            use super::super::Foundation::HANDLE;
            pub const INFINITE: u32 = u32::MAX;

            unsafe extern "C" {
                fn pc_suspend_game();
                fn pc_resume_game();
            }

            pub unsafe fn GetCurrentProcess() -> HANDLE {
                std::ptr::null_mut()
            }
            pub unsafe fn GetCurrentThread() -> HANDLE {
                std::ptr::null_mut()
            }
            pub unsafe fn GetCurrentThreadId() -> u32 {
                unsafe { libc::gettid() as u32 }
            }
            pub unsafe fn SuspendThread(_: HANDLE) -> u32 {
                unsafe { pc_suspend_game() };
                0
            }
            pub unsafe fn ResumeThread(_: HANDLE) -> u32 {
                unsafe { pc_resume_game() };
                0
            }

            /// An auto-reset event.
            pub unsafe fn CreateEventW(_: *const u8, _: i32, _: i32, _: *const u16) -> HANDLE {
                let fd = unsafe { libc::eventfd(0, libc::EFD_NONBLOCK | libc::EFD_CLOEXEC) };
                assert!(fd >= 0, "eventfd: {}", std::io::Error::last_os_error());
                (fd as usize + 1) as HANDLE
            }
            pub unsafe fn SetEvent(event: HANDLE) -> i32 {
                let one = 1u64;
                unsafe { libc::write(event as i32 - 1, (&raw const one).cast(), 8) };
                1
            }
            /// Waits at most `ms`; may return before (the caller's loops
            /// look at what they wait for themselves).
            pub unsafe fn WaitForSingleObject(event: HANDLE, ms: u32) -> u32 {
                let fd = event as i32 - 1;
                let mut p = libc::pollfd { fd, events: libc::POLLIN, revents: 0 };
                let ms = i32::try_from(ms).unwrap_or(-1);
                unsafe {
                    if libc::poll(&mut p, 1, ms) > 0 {
                        let mut count = 0u64;
                        libc::read(fd, (&raw mut count).cast(), 8);
                        return 0;
                    }
                }
                258
            }
        }

        pub mod SystemInformation {
            #[repr(C)]
            pub struct SYSTEMTIME {
                pub wYear: u16,
                pub wMonth: u16,
                pub wDayOfWeek: u16,
                pub wDay: u16,
                pub wHour: u16,
                pub wMinute: u16,
                pub wSecond: u16,
                pub wMilliseconds: u16,
            }

            /// The local time.
            pub unsafe fn GetLocalTime(out: *mut SYSTEMTIME) {
                unsafe {
                    let mut now: libc::timespec = std::mem::zeroed();
                    libc::clock_gettime(libc::CLOCK_REALTIME, &mut now);
                    let mut t: libc::tm = std::mem::zeroed();
                    libc::localtime_r(&now.tv_sec, &mut t);
                    *out = SYSTEMTIME {
                        wYear: (t.tm_year + 1900) as u16,
                        wMonth: (t.tm_mon + 1) as u16,
                        wDayOfWeek: t.tm_wday as u16,
                        wDay: t.tm_mday as u16,
                        wHour: t.tm_hour as u16,
                        wMinute: t.tm_min as u16,
                        wSecond: t.tm_sec as u16,
                        wMilliseconds: (now.tv_nsec / 1_000_000) as u16,
                    };
                }
            }
        }
    }
}
