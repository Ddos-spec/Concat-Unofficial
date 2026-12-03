struct Params { amount: f32 }

fn effect(uv: vec2<f32>) -> vec4<f32> {
    let c = sample(uv);
    let px = 4.0 / frame.size;
    let dx = abs(sample(uv + vec2<f32>(px.x, 0.0)).rgb - sample(uv - vec2<f32>(px.x, 0.0)).rgb);
    let dy = abs(sample(uv + vec2<f32>(0.0, px.y)).rgb - sample(uv - vec2<f32>(0.0, px.y)).rgb);
    let edge = clamp(length(dx + dy) * 2.5, 0.0, 1.0);
    let aura = vec3<f32>(0.22, 0.95, 0.85) * edge * (params.amount / 100.0);
    return vec4<f32>(c.rgb + aura, c.a);
}
