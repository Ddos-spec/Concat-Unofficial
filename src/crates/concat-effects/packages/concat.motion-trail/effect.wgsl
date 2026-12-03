struct Params { amount: f32 }

fn effect(uv: vec2<f32>) -> vec4<f32> {
    let c = sample(uv);
    let step_uv = vec2<f32>(-0.015, 0.0) * (params.amount / 100.0);
    let t1 = sample(clamp(uv + step_uv, vec2<f32>(0.0), vec2<f32>(1.0))).rgb;
    let t2 = sample(clamp(uv + step_uv * 2.0, vec2<f32>(0.0), vec2<f32>(1.0))).rgb;
    let trail = (c.rgb * 0.5 + t1 * 0.3 + t2 * 0.2);
    return vec4<f32>(mix(c.rgb, trail, params.amount / 100.0), c.a);
}
