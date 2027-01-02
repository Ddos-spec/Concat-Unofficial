struct Params { amount: f32, center_x: f32, center_y: f32, spread: f32 }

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
    let extent = vec2<f32>(unit * 1.25, unit * 1.5);
    let thick = max(unit * 0.05, 0.0025);
    let border = 1.0 - smoothstep(thick - edge, thick + edge, abs(box_at(q, extent, 0.0)));
    let corner = step(extent.x - unit * 0.6, abs(q.x)) * step(extent.y - unit * 0.6, abs(q.y));
    let scan = step(abs(q.y - extent.y * sin(frame.time * 2.5)), edge) * step(abs(q.x), extent.x);
    let out = mix(c.rgb, vec3<f32>(0.08, 1.0, 0.45), max(border * corner, scan * 0.5));
    return vec4<f32>(mix(c.rgb, out, params.amount / 100.0), c.a);
}
