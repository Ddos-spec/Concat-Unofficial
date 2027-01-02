struct Params { amount: f32, center_x: f32, center_y: f32, spread: f32, tilt: f32 }

// The signed distance to a box of half size `extent` with corners of radius `r`.
fn box_at(p: vec2<f32>, extent: vec2<f32>, r: f32) -> f32 {
    let d = abs(p) - extent + vec2<f32>(r);
    return length(max(d, vec2<f32>(0.0))) + min(max(d.x, d.y), 0.0) - r;
}

fn effect(uv: vec2<f32>) -> vec4<f32> {
    let c = sample(uv);
    let aspect = frame.size.x / max(frame.size.y, 1.0);
    let unit = max(params.spread / 100.0 * aspect, 0.001);
    let q = vec2<f32>((uv.x - params.center_x / 100.0) * aspect, uv.y - params.center_y / 100.0);
    let edge = min(1.0 / frame.size.y, 0.002);
    let turn = radians(params.tilt);
    let p = vec2<f32>(q.x * cos(turn) + q.y * sin(turn), q.y * cos(turn) - q.x * sin(turn));
    // One lens for both eyes: the picture folded at the nose.
    let local = vec2<f32>(abs(p.x) - unit * 0.5, p.y);
    let size = vec2<f32>(unit * 0.42, unit * 0.27);
    let lens = box_at(local, size, unit * 0.16);
    let bridge = box_at(p - vec2<f32>(0.0, -unit * 0.1), vec2<f32>(unit * 0.12, unit * 0.035), 0.0);
    let arm = box_at(vec2<f32>(abs(p.x) - unit * 1.04, p.y + unit * 0.12), vec2<f32>(unit * 0.14, unit * 0.035), 0.0);
    let rim = min(min(lens - unit * 0.05, bridge), arm);
    let glass = 1.0 - smoothstep(-edge, edge, lens);
    let metal = 1.0 - smoothstep(-edge, edge, rim);
    let shine = 1.0 - smoothstep(0.08, 0.12, abs(local.x / size.x + local.y / size.y + 0.75));
    var out = mix(c.rgb, vec3<f32>(0.55, 0.36, 0.08), metal);
    out = mix(out, vec3<f32>(0.012, 0.012, 0.016), glass);
    out += vec3<f32>(0.22, 0.24, 0.3) * shine * glass;
    return vec4<f32>(mix(c.rgb, out, params.amount / 100.0), c.a);
}
