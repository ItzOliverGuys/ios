//! OpenGL ES 3.0 shaders for Pocket Grid, Frosted Glass, Liquid Glass, and tML Classic.

pub const VERTEX_SHADER: &[u8] = b"#version 300 es
precision highp float;
out vec2 v_uv;
void main() {
    vec2 pos = vec2(float((gl_VertexID & 1) << 2) - 1.0, float((gl_VertexID & 2) << 1) - 1.0);
    v_uv = pos * 0.5 + 0.5;
    v_uv.y = 1.0 - v_uv.y;
    gl_Position = vec4(pos, 0.0, 1.0);
}
\0";

pub const FRAGMENT_SHADER: &[u8] = b"#version 300 es
precision highp float;

in vec2 v_uv;
out vec4 frag_color;

uniform int u_style;       // 0=DEFAULT, 1=GLASS, 2=LIQUID_GLASS, 3=TML_CLASSIC
uniform int u_dark;        // 1=dark, 0=light
uniform float u_time;      // phase in [0, 2*PI)
uniform float u_density;   // px per dp
uniform vec2 u_res;        // viewport size in px
uniform vec4 u_bg;         // base background RGBA
uniform vec4 u_accent;     // theme accent RGBA
uniform vec4 u_outline;    // grid line RGBA

const float HALF_PI = 1.57079632679;

vec3 blend_orb(vec3 dst, vec3 orb_col, float orb_alpha, vec2 p, vec2 center, vec2 radius) {
    vec2 d = (p - center) / radius;
    float dist = length(d);
    float falloff = smoothstep(1.0, 0.0, dist);
    float a = orb_alpha * falloff * falloff;
    return mix(dst, orb_col, clamp(a, 0.0, 1.0));
}

void main() {
    vec2 px = v_uv * u_res;

    if (u_style == 0 || u_style == 3) {
        vec3 col = u_bg.rgb;
        float spacing = max(1.0, 24.0 * u_density);
        float fade_h = min(u_res.y, 260.0 * u_density);
        if (fade_h > 1.0 && px.y <= fade_h) {
            float fade = clamp(1.0 - px.y / fade_h, 0.0, 1.0);
            float stroke = max(1.0, 1.0 * u_density);
            float gx = mod(px.x, spacing);
            float gy = mod(px.y, spacing);
            float dx = min(gx, spacing - gx);
            float dy = min(gy, spacing - gy);
            float line_x = 1.0 - smoothstep(stroke * 0.35, stroke * 0.85, dx);
            float line_y = 1.0 - smoothstep(stroke * 0.35, stroke * 0.85, dy);
            float line = max(line_x, line_y);
            float alpha = u_outline.a * 0.45 * fade * line;
            col = mix(col, u_outline.rgb, alpha);
        }
        frag_color = vec4(col, 1.0);
        return;
    }

    if (u_style == 1) {
        float diag = clamp((v_uv.x + v_uv.y) * 0.5, 0.0, 1.0);
        vec3 c0 = (u_dark == 1) ? vec3(0.039, 0.071, 0.133) : vec3(0.890, 0.925, 0.980);
        vec3 c1 = (u_dark == 1) ? vec3(0.059, 0.098, 0.188) : vec3(0.945, 0.961, 0.992);
        vec3 c2 = (u_dark == 1) ? vec3(0.027, 0.043, 0.078) : vec3(0.906, 0.937, 0.980);
        vec3 col = (diag < 0.5) ? mix(c0, c1, diag * 2.0) : mix(c1, c2, (diag - 0.5) * 2.0);

        float aspect = u_res.x / max(u_res.y, 1.0);
        vec2 rad = vec2(0.65 / max(aspect, 0.5), 0.65);
        col = blend_orb(col, u_accent.rgb, (u_dark == 1) ? 0.25 : 0.20, v_uv, vec2(0.22, 0.16), rad);
        vec3 sec = (u_dark == 1) ? vec3(0.420, 0.275, 0.757) : vec3(0.576, 0.773, 0.992);
        col = blend_orb(col, sec, (u_dark == 1) ? 0.22 : 0.24, v_uv, vec2(0.84, 0.78), rad);
        frag_color = vec4(col, 1.0);
        return;
    }

    vec3 col = (u_dark == 1) ? vec3(0.039, 0.063, 0.125) : vec3(0.929, 0.945, 0.984);
    vec2 rad = vec2(0.82, 0.68);
    float a = u_time;

    vec3 orb0 = (u_dark == 1) ? vec3(0.212, 0.502, 0.600) : vec3(0.510, 0.847, 0.902);
    vec3 orb1 = (u_dark == 1) ? vec3(0.510, 0.275, 0.561) : vec3(0.898, 0.671, 0.859);
    vec3 orb2 = u_accent.rgb;
    vec3 orb3 = (u_dark == 1) ? vec3(0.549, 0.400, 0.349) : vec3(1.000, 0.827, 0.624);

    float al0 = (u_dark == 1) ? 0.62 : 0.58;
    float al1 = (u_dark == 1) ? 0.58 : 0.56;
    float al2 = (u_dark == 1) ? 0.48 : 0.40;
    float al3 = (u_dark == 1) ? 0.48 : 0.55;

    for (int i = 0; i < 4; i++) {
        float phase = float(i) * HALF_PI;
        vec2 center = vec2(
            0.5 + 0.36 * cos(a + phase) + 0.09 * sin(2.0 * a - phase),
            0.5 + 0.38 * sin(a + phase) + 0.07 * cos(2.0 * a + phase)
        );
        vec3 oc = (i == 0) ? orb0 : ((i == 1) ? orb1 : ((i == 2) ? orb2 : orb3));
        float oa = (i == 0) ? al0 : ((i == 1) ? al1 : ((i == 2) ? al2 : al3));
        col = blend_orb(col, oc, oa, v_uv, center, rad);
    }

    frag_color = vec4(col, 1.0);
}
\0";
