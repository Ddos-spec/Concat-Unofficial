struct Params { amount: f32 }

fn effect(uv: vec2<f32>) -> vec4<f32> {
    let c = sample(uv);
    let px = 3.0 / frame.size;
    let edge = length(sample(uv + vec2<f32>(px.x, 0.0)).rgb - sample(uv - vec2<f32>(px.x, 0.0)).rgb);
    let wave = 0.5 + 0.5 * sin(uv.y * 42.0 + frame.time * 18.0 + uv.x * 19.0);
    let arc = clamp(edge * 3.2 * wave, 0.0, 1.0);
    let bolt = vec3<f32>(0.35, 0.72, 1.0) * arc * (params.amount / 100.0);
    return vec4<f32>(c.rgb + bolt, c.a);
}
