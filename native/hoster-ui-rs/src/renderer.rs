//! Hardware-accelerated EGL 1.4 + OpenGL ES 3.0 backdrop renderer.

use core::f32::consts::TAU;

pub const FLOW_PERIOD_SECS: f32 = 28.0;

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct BackdropConfig {
    pub style: i32,
    pub dark: bool,
    pub flow_speed: i32,
    pub bg_argb: u32,
    pub accent_argb: u32,
    pub outline_argb: u32,
}

impl Default for BackdropConfig {
    fn default() -> Self {
        Self {
            style: 0,
            dark: true,
            flow_speed: 100,
            bg_argb: 0xFF07_0A07,
            accent_argb: 0xFFB4_F04A,
            outline_argb: 0xFF30_3D2C,
        }
    }
}

impl BackdropConfig {
    pub fn is_animated(&self) -> bool {
        self.style == 2 && self.flow_speed > 0
    }
}

pub fn unpack_argb(argb: u32) -> [f32; 4] {
    let a = ((argb >> 24) & 0xFF) as f32 / 255.0;
    let r = ((argb >> 16) & 0xFF) as f32 / 255.0;
    let g = ((argb >> 8) & 0xFF) as f32 / 255.0;
    let b = (argb & 0xFF) as f32 / 255.0;
    [r, g, b, a]
}

pub fn advance_phase(phase: f32, dt_secs: f32, flow_speed: i32) -> f32 {
    let clamped_dt = dt_secs.clamp(0.0, 0.1);
    let speed = (flow_speed.clamp(0, 200) as f32) / 100.0;
    let next = phase + (clamped_dt * speed / FLOW_PERIOD_SECS) * TAU;
    next.rem_euclid(TAU)
}

#[cfg(target_os = "android")]
mod android_gl {
    use super::*;
    use crate::ffi_gl::*;
    use crate::shaders::{FRAGMENT_SHADER, VERTEX_SHADER};
    use core::ffi::{c_char, c_void};
    use core::ptr;

    struct Uniforms {
        style: GLint,
        dark: GLint,
        time: GLint,
        density: GLint,
        res: GLint,
        bg: GLint,
        accent: GLint,
        outline: GLint,
    }

    pub struct RustBackdropEngine {
        display: EGLDisplay,
        config: EGLConfig,
        context: EGLContext,
        surface: EGLSurface,
        window: *mut c_void,
        program: GLuint,
        vao: GLuint,
        uniforms: Uniforms,
        width: i32,
        height: i32,
        density: f32,
        phase: f32,
        cfg: BackdropConfig,
    }

    impl RustBackdropEngine {
        pub fn new(density: f32) -> Self {
            Self {
                display: EGL_NO_DISPLAY,
                config: ptr::null_mut(),
                context: EGL_NO_CONTEXT,
                surface: EGL_NO_SURFACE,
                window: ptr::null_mut(),
                program: 0,
                vao: 0,
                uniforms: Uniforms {
                    style: -1,
                    dark: -1,
                    time: -1,
                    density: -1,
                    res: -1,
                    bg: -1,
                    accent: -1,
                    outline: -1,
                },
                width: 1,
                height: 1,
                density: density.max(1.0),
                phase: 0.0,
                cfg: BackdropConfig::default(),
            }
        }

        pub fn set_window(&mut self, native_window: *mut c_void) -> bool {
            self.release_surface();
            if native_window.is_null() {
                return true;
            }
            unsafe {
                if self.display == EGL_NO_DISPLAY && !self.init_egl_context() {
                    ANativeWindow_release(native_window);
                    return false;
                }
                let surface = eglCreateWindowSurface(self.display, self.config, native_window, ptr::null());
                if surface == EGL_NO_SURFACE {
                    log_msg(ANDROID_LOG_ERROR, "eglCreateWindowSurface failed");
                    ANativeWindow_release(native_window);
                    return false;
                }
                if eglMakeCurrent(self.display, surface, surface, self.context) == EGL_FALSE {
                    log_msg(ANDROID_LOG_ERROR, "eglMakeCurrent failed");
                    eglDestroySurface(self.display, surface);
                    ANativeWindow_release(native_window);
                    return false;
                }
                eglSwapInterval(self.display, 1);
                self.surface = surface;
                self.window = native_window;
                self.width = ANativeWindow_getWidth(native_window).max(1);
                self.height = ANativeWindow_getHeight(native_window).max(1);
                if self.program == 0 && !self.init_program() {
                    self.release_surface();
                    return false;
                }
                true
            }
        }

        pub fn resize(&mut self, width: i32, height: i32, density: f32) {
            self.width = width.max(1);
            self.height = height.max(1);
            self.density = density.max(1.0);
        }

        pub fn configure(&mut self, cfg: BackdropConfig) {
            self.cfg = cfg;
        }

        pub fn render_frame(&mut self, dt_secs: f32) -> bool {
            if self.display == EGL_NO_DISPLAY || self.surface == EGL_NO_SURFACE || self.program == 0 {
                return false;
            }
            if self.cfg.is_animated() {
                self.phase = advance_phase(self.phase, dt_secs, self.cfg.flow_speed);
            }

            let bg = unpack_argb(self.cfg.bg_argb);
            let accent = unpack_argb(self.cfg.accent_argb);
            let outline = unpack_argb(self.cfg.outline_argb);

            unsafe {
                glViewport(0, 0, self.width, self.height);
                glUseProgram(self.program);
                glBindVertexArray(self.vao);
                glUniform1i(self.uniforms.style, self.cfg.style);
                glUniform1i(self.uniforms.dark, if self.cfg.dark { 1 } else { 0 });
                glUniform1f(self.uniforms.time, self.phase);
                glUniform1f(self.uniforms.density, self.density);
                glUniform2f(self.uniforms.res, self.width as f32, self.height as f32);
                glUniform4f(self.uniforms.bg, bg[0], bg[1], bg[2], bg[3]);
                glUniform4f(self.uniforms.accent, accent[0], accent[1], accent[2], accent[3]);
                glUniform4f(self.uniforms.outline, outline[0], outline[1], outline[2], outline[3]);
                glDrawArrays(GL_TRIANGLES, 0, 3);
                eglSwapBuffers(self.display, self.surface) != EGL_FALSE
            }
        }

        unsafe fn init_egl_context(&mut self) -> bool {
            let display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
            if display == EGL_NO_DISPLAY {
                log_msg(ANDROID_LOG_ERROR, "eglGetDisplay failed");
                return false;
            }
            let mut major = 0;
            let mut minor = 0;
            if eglInitialize(display, &mut major, &mut minor) == EGL_FALSE {
                log_msg(ANDROID_LOG_ERROR, "eglInitialize failed");
                return false;
            }

            let attribs_es3 = [
                EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT,
                EGL_SURFACE_TYPE, EGL_WINDOW_BIT,
                EGL_RED_SIZE, 8,
                EGL_GREEN_SIZE, 8,
                EGL_BLUE_SIZE, 8,
                EGL_ALPHA_SIZE, 8,
                EGL_NONE,
            ];
            let mut config: EGLConfig = ptr::null_mut();
            let mut num = 0;
            if eglChooseConfig(display, attribs_es3.as_ptr(), &mut config, 1, &mut num) == EGL_FALSE || num == 0 {
                let attribs_es2 = [
                    EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT,
                    EGL_SURFACE_TYPE, EGL_WINDOW_BIT,
                    EGL_RED_SIZE, 8,
                    EGL_GREEN_SIZE, 8,
                    EGL_BLUE_SIZE, 8,
                    EGL_ALPHA_SIZE, 8,
                    EGL_NONE,
                ];
                if eglChooseConfig(display, attribs_es2.as_ptr(), &mut config, 1, &mut num) == EGL_FALSE || num == 0 {
                    log_msg(ANDROID_LOG_ERROR, "eglChooseConfig failed");
                    eglTerminate(display);
                    return false;
                }
            }

            let ctx_attribs = [EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE];
            let context = eglCreateContext(display, config, EGL_NO_CONTEXT, ctx_attribs.as_ptr());
            if context == EGL_NO_CONTEXT {
                log_msg(ANDROID_LOG_ERROR, "eglCreateContext(ES3) failed");
                eglTerminate(display);
                return false;
            }

            self.display = display;
            self.config = config;
            self.context = context;
            true
        }

        unsafe fn compile_shader(kind: GLenum, src: &[u8]) -> GLuint {
            let shader = glCreateShader(kind);
            if shader == 0 {
                return 0;
            }
            let ptr = src.as_ptr() as *const GLchar;
            glShaderSource(shader, 1, &ptr, ptr::null());
            glCompileShader(shader);
            let mut ok = 0;
            glGetShaderiv(shader, GL_COMPILE_STATUS, &mut ok);
            if ok == 0 {
                glDeleteShader(shader);
                return 0;
            }
            shader
        }

        unsafe fn init_program(&mut self) -> bool {
            let vs = Self::compile_shader(GL_VERTEX_SHADER, VERTEX_SHADER);
            let fs = Self::compile_shader(GL_FRAGMENT_SHADER, FRAGMENT_SHADER);
            if vs == 0 || fs == 0 {
                if vs != 0 { glDeleteShader(vs); }
                if fs != 0 { glDeleteShader(fs); }
                log_msg(ANDROID_LOG_ERROR, "Shader compilation failed");
                return false;
            }
            let prog = glCreateProgram();
            glAttachShader(prog, vs);
            glAttachShader(prog, fs);
            glLinkProgram(prog);
            glDeleteShader(vs);
            glDeleteShader(fs);

            let mut linked = 0;
            glGetProgramiv(prog, GL_LINK_STATUS, &mut linked);
            if linked == 0 {
                glDeleteProgram(prog);
                log_msg(ANDROID_LOG_ERROR, "Shader program link failed");
                return false;
            }

            let mut vao = 0;
            glGenVertexArrays(1, &mut vao);

            let loc = |name: &[u8]| glGetUniformLocation(prog, name.as_ptr() as *const c_char);
            self.uniforms = Uniforms {
                style: loc(b"u_style\0"),
                dark: loc(b"u_dark\0"),
                time: loc(b"u_time\0"),
                density: loc(b"u_density\0"),
                res: loc(b"u_res\0"),
                bg: loc(b"u_bg\0"),
                accent: loc(b"u_accent\0"),
                outline: loc(b"u_outline\0"),
            };
            self.program = prog;
            self.vao = vao;
            true
        }

        fn release_surface(&mut self) {
            unsafe {
                if self.display != EGL_NO_DISPLAY {
                    eglMakeCurrent(self.display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
                    if self.surface != EGL_NO_SURFACE {
                        eglDestroySurface(self.display, self.surface);
                        self.surface = EGL_NO_SURFACE;
                    }
                }
                if !self.window.is_null() {
                    ANativeWindow_release(self.window);
                    self.window = ptr::null_mut();
                }
            }
        }
    }

    impl Drop for RustBackdropEngine {
        fn drop(&mut self) {
            unsafe {
                if self.display != EGL_NO_DISPLAY && self.context != EGL_NO_CONTEXT && self.surface != EGL_NO_SURFACE {
                    eglMakeCurrent(self.display, self.surface, self.surface, self.context);
                    if self.vao != 0 {
                        glDeleteVertexArrays(1, &self.vao);
                        self.vao = 0;
                    }
                    if self.program != 0 {
                        glDeleteProgram(self.program);
                        self.program = 0;
                    }
                }
                self.release_surface();
                if self.display != EGL_NO_DISPLAY {
                    if self.context != EGL_NO_CONTEXT {
                        eglDestroyContext(self.display, self.context);
                        self.context = EGL_NO_CONTEXT;
                    }
                    eglTerminate(self.display);
                    self.display = EGL_NO_DISPLAY;
                }
            }
        }
    }
}

#[cfg(target_os = "android")]
pub use android_gl::RustBackdropEngine;
