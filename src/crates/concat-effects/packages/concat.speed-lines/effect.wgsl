struct Params { amount: f32, center_x: f32, center_y: f32, clear: f32 }

fn effect(uv: vec2<f32>) -> vec4<f32> {
    let c = sample(uv);
    let aspect = frame.size.x / max(frame.size.y, 1.0);
    let q = vec2<f32>((uv.x - params.center_x / 100.0) * aspect, uv.y - params.center_y / 100.0);
    let r = length(q);
    let turn = (atan2(q.y, q.x) / 6.2831853 + 0.5) * 120.0;
    let lane = floor(turn);
    let tick = floor(frame.time * 12.0);
    let pick = hash(vec2<f32>(lane, tick), 11.0);
    let begin = params.clear / 100.0 * (1.0 + 0.6 * hash(vec2<f32>(lane, tick), 29.0));
    let width = smoothstep(begin, begin + 0.35, r) * (0.25 + 0.75 * pick);
    let across = abs(fract(turn) - 0.5) * 2.0;
    let line = step(0.5, pick) * step(across, width) * step(begin, r);
    let out = mix(c.rgb, vec3<f32>(1.0), line * 0.85);
    return vec4<f32>(mix(c.rgb, out, params.amount / 100.0), c.a);
}
