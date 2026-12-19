//! Native Rust OpenGL ES 3.0 UI renderer & JNI bridge for tML Pocket Hoster.

mod ffi_gl;
pub mod renderer;
mod shaders;

#[cfg(target_os = "android")]
mod jni_exports {
    use crate::ffi_gl::ANativeWindow_fromSurface;
    use crate::renderer::{BackdropConfig, RustBackdropEngine};
    use core::ffi::c_void;

    #[no_mangle]
    pub extern "C" fn Java_com_tml_pockethoster_ui_rust_RustBackdropBridge_nativeCreate(
        _env: *mut c_void,
        _cls: *mut c_void,
        density: f32,
    ) -> i64 {
        let engine = Box::new(RustBackdropEngine::new(density));
        Box::into_raw(engine) as usize as i64
    }

    #[no_mangle]
    pub extern "C" fn Java_com_tml_pockethoster_ui_rust_RustBackdropBridge_nativeDestroy(
        _env: *mut c_void,
        _cls: *mut c_void,
        handle: i64,
    ) {
        if handle != 0 {
            unsafe {
                drop(Box::from_raw(handle as usize as *mut RustBackdropEngine));
            }
        }
    }

    #[no_mangle]
    pub extern "C" fn Java_com_tml_pockethoster_ui_rust_RustBackdropBridge_nativeSetSurface(
        env: *mut c_void,
        _cls: *mut c_void,
        handle: i64,
        surface: *mut c_void,
    ) -> u8 {
        if handle == 0 {
            return 0;
        }
        unsafe {
            let engine = &mut *(handle as usize as *mut RustBackdropEngine);
            let win = if surface.is_null() {
                core::ptr::null_mut()
            } else {
                ANativeWindow_fromSurface(env, surface)
            };
            if engine.set_window(win) { 1 } else { 0 }
        }
    }

    #[no_mangle]
    pub extern "C" fn Java_com_tml_pockethoster_ui_rust_RustBackdropBridge_nativeResize(
        _env: *mut c_void,
        _cls: *mut c_void,
        handle: i64,
        width: i32,
        height: i32,
        density: f32,
    ) {
        if handle == 0 {
            return;
        }
        unsafe {
            let engine = &mut *(handle as usize as *mut RustBackdropEngine);
            engine.resize(width, height, density);
        }
    }

    #[no_mangle]
    pub extern "C" fn Java_com_tml_pockethoster_ui_rust_RustBackdropBridge_nativeConfigure(
        _env: *mut c_void,
        _cls: *mut c_void,
        handle: i64,
        style: i32,
        dark: u8,
        flow_speed: i32,
        bg_argb: i32,
        accent_argb: i32,
        outline_argb: i32,
    ) {
        if handle == 0 {
            return;
        }
        unsafe {
            let engine = &mut *(handle as usize as *mut RustBackdropEngine);
            engine.configure(BackdropConfig {
                style,
                dark: dark != 0,
                flow_speed,
                bg_argb: bg_argb as u32,
                accent_argb: accent_argb as u32,
                outline_argb: outline_argb as u32,
            });
        }
    }

    #[no_mangle]
    pub extern "C" fn Java_com_tml_pockethoster_ui_rust_RustBackdropBridge_nativeRenderFrame(
        _env: *mut c_void,
        _cls: *mut c_void,
        handle: i64,
        dt_secs: f32,
    ) -> u8 {
        if handle == 0 {
            return 0;
        }
        unsafe {
            let engine = &mut *(handle as usize as *mut RustBackdropEngine);
            if engine.render_frame(dt_secs) { 1 } else { 0 }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::renderer::*;
    use core::f32::consts::TAU;

    #[test]
    fn unpacks_argb_channels_accurately() {
        let c = unpack_argb(0xFFB4_F04A);
        assert!((c[0] - 0xB4 as f32 / 255.0).abs() < 1e-5);
        assert!((c[1] - 0xF0 as f32 / 255.0).abs() < 1e-5);
        assert!((c[2] - 0x4A as f32 / 255.0).abs() < 1e-5);
        assert!((c[3] - 1.0).abs() < 1e-5);
    }

    #[test]
    fn phase_wraps_and_clamps_dt() {
        let p = advance_phase(0.0, 1.0, 100);
        let expected = (0.1 / FLOW_PERIOD_SECS) * TAU;
        assert!((p - expected).abs() < 1e-5);

        let wrapped = advance_phase(TAU - 0.001, 0.1, 200);
        assert!(wrapped >= 0.0 && wrapped < TAU);
    }

    #[test]
    fn only_liquid_glass_with_nonzero_speed_animates() {
        let mut cfg = BackdropConfig::default();
        assert!(!cfg.is_animated());
        cfg.style = 2;
        cfg.flow_speed = 100;
        assert!(cfg.is_animated());
        cfg.flow_speed = 0;
        assert!(!cfg.is_animated());
    }
}
