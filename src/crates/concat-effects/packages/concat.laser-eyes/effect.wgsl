struct Params { amount: f32 }

fn effect(uv: vec2<f32>) -> vec4<f32> {
    let c = sample(uv);
    let le = vec2<f32>(0.42, 0.34);
    let re = vec2<f32>(0.58, 0.34);
    let dl = length(uv - le);
    let dr = length(uv - re);
    let beam = exp(-dl * 28.0) + exp(-dr * 28.0);
    let glow = vec3<f32>(1.0, 0.16, 0.22) * clamp(beam * 0.85, 0.0, 1.0) * (params.amount / 100.0) * step(0.01, beam);
    return vec4<f32>(c.rgb + glow * select(0.0, 1.0, min(dl, dr) < 0.12), c.a);
}
