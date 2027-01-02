struct Params { amount: f32, center_x: f32, center_y: f32, spread: f32 }

fn effect(uv: vec2<f32>) -> vec4<f32> {
    let c = sample(uv);
    let aspect = frame.size.x / max(frame.size.y, 1.0);
    let unit = max(params.spread / 100.0 * aspect, 0.001);
    let q = vec2<f32>((uv.x - params.center_x / 100.0) * aspect, uv.y - params.center_y / 100.0);
    let edge = min(1.0 / frame.size.y, 0.002);
    var out = c.rgb;
    for (var k: i32 = 0; k < 7; k++) {
        let angle = f32(k) * 0.8975979 + frame.time * 1.6;
        let at = vec2<f32>(cos(angle) * unit * 1.5, sin(angle) * unit * 0.55);
        // Nearer ones, low on the ring, a little larger.
        let size = unit * 0.16 * (1.0 + 0.25 * sin(angle));
        let d = (q - at) / size;
        let h = vec2<f32>(d.x, -d.y);
        let r = h.x * h.x + h.y * h.y - 1.0;
        let f = r * r * r - h.x * h.x * h.y * h.y * h.y;
        let heart = 1.0 - smoothstep(-0.02, 0.02, f);
        var red = vec3<f32>(0.95, 0.02, 0.18);
        if (length(h - vec2<f32>(-0.45, 0.4)) < 0.18) {
            red = vec3<f32>(1.0, 0.6, 0.7);
        }
        out = mix(out, red, heart);
    }
    return vec4<f32>(mix(c.rgb, out, params.amount / 100.0), c.a);
}
