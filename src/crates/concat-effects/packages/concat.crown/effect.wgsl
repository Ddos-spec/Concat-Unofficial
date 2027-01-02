struct Params { amount: f32, center_x: f32, center_y: f32, spread: f32 }

fn effect(uv: vec2<f32>) -> vec4<f32> {
    let c = sample(uv);
    let aspect = frame.size.x / max(frame.size.y, 1.0);
    let unit = max(params.spread / 100.0 * aspect, 0.001);
    let q = vec2<f32>((uv.x - params.center_x / 100.0) * aspect, uv.y - params.center_y / 100.0);
    let edge = min(1.0 / frame.size.y, 0.002);
    let w = unit * 1.1;
    let h = unit * 0.9;
    // Three points: high at both ends and in the middle.
    let peak = abs(2.0 * clamp(abs(q.x) / w, 0.0, 1.0) - 1.0);
    let top = -h * (0.42 + 0.58 * peak);
    let body = max(max(abs(q.x) - w, q.y), top - q.y);
    let ball = min(length(vec2<f32>(abs(q.x) - w, q.y + h)), length(vec2<f32>(q.x, q.y + h))) - unit * 0.11;
    let gold = 1.0 - smoothstep(-edge, edge, min(body, ball));
    var metal = vec3<f32>(0.8, 0.52, 0.08);
    if (q.y > -h * 0.12) {
        metal = vec3<f32>(0.45, 0.27, 0.03);
    }
    metal = mix(metal, vec3<f32>(1.0, 0.82, 0.3), smoothstep(h * 0.5, h, -q.y));
    var out = mix(c.rgb, metal, gold);
    let ruby = 1.0 - smoothstep(-edge, edge, length(vec2<f32>(q.x, q.y + h * 0.28)) - unit * 0.1);
    let sapphire = 1.0 - smoothstep(-edge, edge, length(vec2<f32>(abs(q.x) - w * 0.62, q.y + h * 0.22)) - unit * 0.07);
    out = mix(out, vec3<f32>(0.6, 0.01, 0.04), ruby);
    out = mix(out, vec3<f32>(0.02, 0.12, 0.6), sapphire);
    return vec4<f32>(mix(c.rgb, out, params.amount / 100.0), c.a);
}
