struct Params { amount: f32, center_x: f32, center_y: f32, spread: f32 }

// `over` screened onto `base`: light added the way two projectors add it.
// A level of `base` beyond white stays beyond it.
fn screen(base: vec3<f32>, over: vec3<f32>) -> vec3<f32> {
    let b = min(base, vec3<f32>(1.0));
    return vec3<f32>(1.0) - (vec3<f32>(1.0) - b) * (vec3<f32>(1.0) - over) + (base - b);
}

fn effect(uv: vec2<f32>) -> vec4<f32> {
    let c = sample(uv);
    let aspect = frame.size.x / max(frame.size.y, 1.0);
    let unit = max(params.spread / 100.0 * aspect, 0.001);
    let q = vec2<f32>((uv.x - params.center_x / 100.0) * aspect, uv.y - params.center_y / 100.0);
    let edge = min(1.0 / frame.size.y, 0.002);
    // One wing drawn, the other its mirror, each rooted outside the chest.
    let p = vec2<f32>(abs(q.x) - unit * 0.45, q.y);
    let beat = 0.08 * sin(frame.time * 3.0);
    var feather = vec3<f32>(0.0);
    var cover = 0.0;
    for (var i: i32 = 0; i < 6; i++) {
        let n = f32(i);
        let angle = -1.0 + 0.35 * n + beat;
        let reach = unit * (1.7 - 0.13 * n);
        let along = p.x * cos(angle) + p.y * sin(angle);
        let across = (p.y * cos(angle) - p.x * sin(angle)) / (unit * 0.14);
        let e = length(vec2<f32>((along - reach * 0.5) / (reach * 0.5), across));
        let here = 1.0 - smoothstep(0.75, 1.0, e);
        let tone = vec3<f32>(0.8, 0.88, 1.0) * (1.0 - 0.3 * smoothstep(0.15, 0.9, across));
        feather = mix(feather, tone, here);
        cover = max(cover, here);
    }
    let out = mix(c.rgb, screen(c.rgb, feather), cover);
    return vec4<f32>(mix(c.rgb, out, params.amount / 100.0), c.a);
}
