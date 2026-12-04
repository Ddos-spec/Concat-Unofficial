struct Params { amount: f32, center_x: f32, center_y: f32 }

fn effect(uv: vec2<f32>) -> vec4<f32> {
    let c = sample(uv);
    let p = vec2<f32>((uv.x - params.center_x / 100.0) * 1.1, (uv.y - params.center_y / 100.0) * 3.0);
    let ring = abs(length(p) - 0.14);
    let glow = clamp(1.0 - ring / 0.035, 0.0, 1.0);
    let halo = vec3<f32>(1.0, 0.84, 0.28) * glow * (params.amount / 100.0);
    return vec4<f32>(c.rgb + halo, c.a);
}
