struct Params { amount: f32 }

fn effect(uv: vec2<f32>) -> vec4<f32> {
    let c = sample(uv);
    let px = 2.0 / frame.size;
    let gx = sample(uv + vec2<f32>(px.x, 0.0)).rgb - sample(uv - vec2<f32>(px.x, 0.0)).rgb;
    let gy = sample(uv + vec2<f32>(0.0, px.y)).rgb - sample(uv - vec2<f32>(0.0, px.y)).rgb;
    let mag = clamp(sqrt(dot(gx, gx) + dot(gy, gy)) * 3.0, 0.0, 1.0);
    let neon = vec3<f32>(0.98, 0.25, 0.72) * mag * (params.amount / 100.0);
    return vec4<f32>(mix(c.rgb, c.rgb + neon, params.amount / 100.0), c.a);
}
