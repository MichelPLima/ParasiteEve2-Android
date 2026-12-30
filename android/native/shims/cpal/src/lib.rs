//! What pe2-host's sound output uses of cpal, on AAudio (Android 8.1+).

use std::ffi::{CStr, c_char, c_void};
use std::sync::atomic::{AtomicPtr, Ordering};
use std::time::Duration;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum SampleFormat {
    F32,
    I16,
}

#[derive(Clone, Copy, Debug)]
pub struct SampleRate(pub u32);

#[derive(Clone, Debug)]
pub struct StreamConfig {
    pub channels: u16,
    pub sample_rate: SampleRate,
}

pub struct SupportedStreamConfig(StreamConfig);
impl SupportedStreamConfig {
    pub fn sample_format(&self) -> SampleFormat {
        SampleFormat::F32
    }
}
impl From<SupportedStreamConfig> for StreamConfig {
    fn from(c: SupportedStreamConfig) -> StreamConfig {
        c.0
    }
}

pub struct Host(());
pub struct Device(());
pub fn default_host() -> Host {
    Host(())
}

/// What a data callback is told about its time: nothing here.
pub struct OutputCallbackInfo(());

pub trait Sample: Copy + 'static {
    const FORMAT: i32;
}
impl Sample for i16 {
    const FORMAT: i32 = 1;
}
impl Sample for f32 {
    const FORMAT: i32 = 2;
}

pub mod traits {
    use super::*;
    pub trait HostTrait {
        fn default_output_device(&self) -> Option<Device>;
    }
    pub trait DeviceTrait {
        fn default_output_config(&self) -> Result<SupportedStreamConfig, String>;
        fn build_output_stream<T: Sample>(
            &self,
            config: &StreamConfig,
            data: impl FnMut(&mut [T], &OutputCallbackInfo) + Send + 'static,
            error: impl FnMut(String) + Send + 'static,
            timeout: Option<Duration>,
        ) -> Result<Stream, String>;
    }
    pub trait StreamTrait {
        fn play(&self) -> Result<(), String>;
    }

    impl HostTrait for Host {
        fn default_output_device(&self) -> Option<Device> {
            Some(Device(()))
        }
    }

    impl DeviceTrait for Device {
        /// The rate of nearly every Android device's mixer.
        fn default_output_config(&self) -> Result<SupportedStreamConfig, String> {
            Ok(SupportedStreamConfig(StreamConfig { channels: 2, sample_rate: SampleRate(48_000) }))
        }

        fn build_output_stream<T: Sample>(
            &self,
            config: &StreamConfig,
            mut data: impl FnMut(&mut [T], &OutputCallbackInfo) + Send + 'static,
            error: impl FnMut(String) + Send + 'static,
            _: Option<Duration>,
        ) -> Result<Stream, String> {
            let channels = usize::from(config.channels);
            let output = Box::new(Output {
                stream: AtomicPtr::new(std::ptr::null_mut()),
                format: T::FORMAT,
                channels: i32::from(config.channels),
                rate: config.sample_rate.0 as i32,
                fill: Box::new(move |at, frames| {
                    // SAFETY: AAudio's buffer of `frames` frames of the
                    // format asked for.
                    let out = unsafe { std::slice::from_raw_parts_mut(at.cast::<T>(), frames * channels) };
                    data(out, &OutputCallbackInfo(()));
                }),
                error: Box::new(error),
            });
            // Never freed: the sound plays for the process's life, and a
            // callback may still be on its way.
            let output = Box::into_raw(output);
            // SAFETY: just made.
            unsafe { open(output)? };
            Ok(Stream(output))
        }
    }

    impl StreamTrait for Stream {
        fn play(&self) -> Result<(), String> {
            // SAFETY: an open stream.
            check(unsafe { AAudioStream_requestStart((*self.0).stream.load(Ordering::SeqCst)) })
        }
    }
}

struct Output {
    stream: AtomicPtr<c_void>,
    format: i32,
    channels: i32,
    rate: i32,
    fill: Box<dyn FnMut(*mut c_void, usize) + Send>,
    error: Box<dyn FnMut(String) + Send>,
}

pub struct Stream(*mut Output);

type DataCallback = unsafe extern "C" fn(*mut c_void, *mut Output, *mut c_void, i32) -> i32;
type ErrorCallback = unsafe extern "C" fn(*mut c_void, *mut Output, i32);

#[link(name = "aaudio")]
unsafe extern "C" {
    fn AAudio_createStreamBuilder(builder: *mut *mut c_void) -> i32;
    fn AAudio_convertResultToText(result: i32) -> *const c_char;
    fn AAudioStreamBuilder_setSampleRate(builder: *mut c_void, rate: i32);
    fn AAudioStreamBuilder_setChannelCount(builder: *mut c_void, channels: i32);
    fn AAudioStreamBuilder_setFormat(builder: *mut c_void, format: i32);
    fn AAudioStreamBuilder_setPerformanceMode(builder: *mut c_void, mode: i32);
    fn AAudioStreamBuilder_setUsage(builder: *mut c_void, usage: i32);
    fn AAudioStreamBuilder_setDataCallback(builder: *mut c_void, callback: DataCallback, user: *mut Output);
    fn AAudioStreamBuilder_setErrorCallback(builder: *mut c_void, callback: ErrorCallback, user: *mut Output);
    fn AAudioStreamBuilder_openStream(builder: *mut c_void, stream: *mut *mut c_void) -> i32;
    fn AAudioStreamBuilder_delete(builder: *mut c_void) -> i32;
    fn AAudioStream_requestStart(stream: *mut c_void) -> i32;
    fn AAudioStream_close(stream: *mut c_void) -> i32;
    fn AAudioStream_getFramesPerBurst(stream: *mut c_void) -> i32;
    fn AAudioStream_setBufferSizeInFrames(stream: *mut c_void, frames: i32) -> i32;
}

const LOW_LATENCY: i32 = 12;
const USAGE_GAME: i32 = 14;

fn check(result: i32) -> Result<(), String> {
    if result >= 0 {
        return Ok(());
    }
    // SAFETY: a static string for any result.
    Err(unsafe { CStr::from_ptr(AAudio_convertResultToText(result)) }.to_string_lossy().into_owned())
}

/// # Safety
/// `output` lives for the process's life.
unsafe fn open(output: *mut Output) -> Result<(), String> {
    unsafe {
        let mut builder = std::ptr::null_mut();
        check(AAudio_createStreamBuilder(&mut builder))?;
        AAudioStreamBuilder_setSampleRate(builder, (*output).rate);
        AAudioStreamBuilder_setChannelCount(builder, (*output).channels);
        AAudioStreamBuilder_setFormat(builder, (*output).format);
        AAudioStreamBuilder_setPerformanceMode(builder, LOW_LATENCY);
        AAudioStreamBuilder_setUsage(builder, USAGE_GAME);
        AAudioStreamBuilder_setDataCallback(builder, on_data, output);
        AAudioStreamBuilder_setErrorCallback(builder, on_error, output);
        let mut stream = std::ptr::null_mut();
        let opened = check(AAudioStreamBuilder_openStream(builder, &mut stream));
        AAudioStreamBuilder_delete(builder);
        opened?;
        // Room for a late callback: some 30 ms.
        let burst = AAudioStream_getFramesPerBurst(stream).max(1);
        AAudioStream_setBufferSizeInFrames(stream, ((*output).rate * 30 / 1000).max(burst * 3));
        (*output).stream.store(stream, Ordering::SeqCst);
    }
    Ok(())
}

unsafe extern "C" fn on_data(_: *mut c_void, output: *mut Output, at: *mut c_void, frames: i32) -> i32 {
    // SAFETY: only the stream's callback thread uses `fill`.
    unsafe { ((*output).fill)(at, frames as usize) };
    0
}

/// The output went away (headphones plugged in or out): opened again on the
/// one there is now.
unsafe extern "C" fn on_error(stream: *mut c_void, output: *mut Output, result: i32) {
    struct Moved(*mut c_void, *mut Output);
    // SAFETY: the stream and `output` may be used from any thread.
    unsafe impl Send for Moved {}
    let moved = Moved(stream, output);
    std::thread::spawn(move || {
        let moved = moved;
        let Moved(stream, output) = moved;
        // SAFETY: closing waits for the callbacks to end.
        unsafe {
            ((*output).error)(check(result).err().unwrap_or_default());
            AAudioStream_close(stream);
            for _ in 0..20 {
                if open(output).is_ok()
                    && AAudioStream_requestStart((*output).stream.load(Ordering::SeqCst)) >= 0
                {
                    return;
                }
                std::thread::sleep(Duration::from_millis(250));
            }
            ((*output).error)("no output to go on with".into());
        }
    });
}
