struct Params { amount: f32 }

fn effect(uv: vec2<f32>) -> vec4<f32> {
    let c = sample(uv);
    let r = length(uv - vec2<f32>(0.5, 0.5));
    let wave_r = 0.22 + fract(frame.time * 0.8) * 0.35;
    let ring = clamp(1.0 - abs(r - wave_r) / 0.04, 0.0, 1.0);
    let pulse = vec3<f32>(0.25, 0.78, 1.0) * ring * (params.amount / 100.0);
    return vec4<f32>(c.rgb + pulse, c.a);
}
