//! What pe2-host's modules use of gilrs: one controller, fed by the app
//! (`android`) from the physical one and from the screen's buttons.

#[derive(Clone, Copy, PartialEq, Eq, Hash, Debug)]
#[repr(u8)]
#[rustfmt::skip]
pub enum Button {
    South, East, North, West, C, Z, LeftTrigger, LeftTrigger2, RightTrigger, RightTrigger2, Select, Start, Mode,
    LeftThumb, RightThumb, DPadUp, DPadDown, DPadLeft, DPadRight,
}

#[derive(Clone, Copy, PartialEq, Eq, Hash, Debug)]
#[repr(u8)]
pub enum Axis {
    LeftStickX,
    LeftStickY,
    RightStickX,
    RightStickY,
}

/// The controller's state, as the app sets it. Each source (0 the physical
/// controller, 1 the screen) has its own, and they add up.
pub mod android {
    use std::sync::atomic::{AtomicU32, Ordering::SeqCst};

    pub const SOURCES: usize = 2;
    /// The sticks' four axes, then L2 and R2.
    pub const AXES: usize = 6;

    pub(crate) static BUTTONS: [AtomicU32; SOURCES] = [const { AtomicU32::new(0) }; SOURCES];
    pub(crate) static VALUES: [[AtomicU32; AXES]; SOURCES] =
        [const { [const { AtomicU32::new(0) }; AXES] }; SOURCES];
    /// The vibration asked for: the large motor's strength (0-255) in bits
    /// 8-15, the small one's in bits 0-7.
    pub(crate) static RUMBLE: AtomicU32 = AtomicU32::new(0);

    /// Button `button` (Button's order) of `source` goes down or up.
    pub fn set_button(source: usize, button: u32, down: bool) {
        let Some(held) = BUTTONS.get(source).filter(|_| button < 32) else { return };
        if down {
            held.fetch_or(1 << button, SeqCst);
        } else {
            held.fetch_and(!(1 << button), SeqCst);
        }
    }

    /// An axis of `source`: the sticks' -1 to 1, up positive; L2 and R2 0 to 1.
    pub fn set_axis(source: usize, axis: usize, value: f32) {
        if let Some(v) = VALUES.get(source).and_then(|s| s.get(axis)) {
            v.store(value.to_bits(), SeqCst);
        }
    }

    /// Everything of `source` let go.
    pub fn release(source: usize) {
        if source < SOURCES {
            BUTTONS[source].store(0, SeqCst);
            VALUES[source].iter().for_each(|v| v.store(0, SeqCst));
        }
    }

    pub fn rumble() -> u32 {
        RUMBLE.load(SeqCst)
    }

    /// The value furthest from rest among the sources.
    pub(crate) fn axis(axis: usize) -> f32 {
        VALUES.iter().map(|s| f32::from_bits(s[axis].load(SeqCst))).fold(0.0, |a, v| if v.abs() > a.abs() { v } else { a })
    }
}

/// Taken off each side of an axis's rest, as gilrs does.
const DEAD_ZONE: f32 = 0.1;

fn without_dead_zone(v: f32) -> f32 {
    v.signum() * ((v.abs() - DEAD_ZONE) / (1.0 - DEAD_ZONE)).clamp(0.0, 1.0)
}

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub struct GamepadId(());

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub struct Code(());

#[derive(Clone, Copy)]
pub struct Gamepad(());

#[derive(Clone, Copy)]
pub struct ButtonData(f32);

impl ButtonData {
    pub fn value(&self) -> f32 {
        self.0
    }
}

impl Gamepad {
    pub fn id(&self) -> GamepadId {
        GamepadId(())
    }
    pub fn name(&self) -> &'static str {
        "Android"
    }
    pub fn vendor_id(&self) -> Option<u16> {
        None
    }
    fn trigger(b: Button) -> Option<usize> {
        match b {
            Button::LeftTrigger2 => Some(4),
            Button::RightTrigger2 => Some(5),
            _ => None,
        }
    }
    fn held(b: Button) -> bool {
        android::BUTTONS.iter().any(|s| s.load(std::sync::atomic::Ordering::SeqCst) >> b as u32 & 1 != 0)
    }
    pub fn is_pressed(&self, b: Button) -> bool {
        Self::held(b) || Self::trigger(b).is_some_and(|t| android::axis(t) >= 0.75)
    }
    /// A trigger that is a button too (or only) is pulled all the way.
    pub fn button_data(&self, b: Button) -> Option<ButtonData> {
        let pulled = Self::trigger(b).map_or(0.0, |t| without_dead_zone(android::axis(t)));
        Some(ButtonData(if Self::held(b) && pulled == 0.0 { 1.0 } else { pulled }))
    }
    pub fn button_code(&self, _: Button) -> Option<Code> {
        Some(Code(()))
    }
    pub fn axis_code(&self, _: Axis) -> Option<Code> {
        Some(Code(()))
    }
    pub fn deadzone(&self, _: Code) -> Option<f32> {
        Some(DEAD_ZONE)
    }
    pub fn value(&self, a: Axis) -> f32 {
        without_dead_zone(android::axis(a as usize))
    }
}

pub enum EventType {
    ButtonPressed(Button, Code),
    Connected,
    Disconnected,
}

pub struct Event {
    pub id: GamepadId,
    pub event: EventType,
}

pub struct Gilrs(());

impl Gilrs {
    pub fn new() -> Result<Gilrs, String> {
        Ok(Gilrs(()))
    }
    pub fn next_event(&mut self) -> Option<Event> {
        None
    }
    pub fn gamepad(&self, _: GamepadId) -> Gamepad {
        Gamepad(())
    }
    pub fn connected_gamepad(&self, _: GamepadId) -> Option<Gamepad> {
        Some(Gamepad(()))
    }
    pub fn gamepads(&self) -> impl Iterator<Item = (GamepadId, Gamepad)> {
        std::iter::once((GamepadId(()), Gamepad(())))
    }
}

/// Vibration: the effect playing is what `android::rumble` answers.
pub mod ff {
    use super::{Gilrs, GamepadId, android::RUMBLE};
    use std::sync::atomic::Ordering::SeqCst;

    #[derive(Clone, Copy, Default)]
    pub struct Ticks(());
    impl Ticks {
        pub fn from_ms(_: u32) -> Ticks {
            Ticks(())
        }
    }
    #[derive(Clone, Copy, Default)]
    pub struct Replay {
        pub after: Ticks,
        pub play_for: Ticks,
        pub with_delay: Ticks,
    }
    #[derive(Clone, Copy, Default)]
    pub struct Envelope(());
    #[derive(Clone, Copy)]
    pub enum BaseEffectType {
        Weak { magnitude: u16 },
        Strong { magnitude: u16 },
    }
    #[derive(Clone, Copy)]
    pub struct BaseEffect {
        pub kind: BaseEffectType,
        pub scheduling: Replay,
        pub envelope: Envelope,
    }
    #[derive(Default)]
    pub struct EffectBuilder(u32);
    impl EffectBuilder {
        pub fn new() -> EffectBuilder {
            EffectBuilder(0)
        }
        pub fn add_effect(&mut self, e: BaseEffect) -> &mut Self {
            self.0 |= match e.kind {
                BaseEffectType::Weak { magnitude } => u32::from(magnitude >> 8),
                BaseEffectType::Strong { magnitude } => u32::from(magnitude >> 8) << 8,
            };
            self
        }
        pub fn gamepads(&mut self, _: &[GamepadId]) -> &mut Self {
            self
        }
        pub fn finish(&mut self, _: &mut Gilrs) -> Result<Effect, ()> {
            Ok(Effect(self.0))
        }
    }
    /// Stops when dropped, unless another took its place.
    pub struct Effect(u32);
    impl Effect {
        pub fn play(&self) -> Result<(), ()> {
            RUMBLE.store(self.0, SeqCst);
            Ok(())
        }
    }
    impl Drop for Effect {
        fn drop(&mut self) {
            let _ = RUMBLE.compare_exchange(self.0, 0, SeqCst, SeqCst);
        }
    }
}
