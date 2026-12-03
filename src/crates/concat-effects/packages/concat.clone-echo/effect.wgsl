struct Params { amount: f32 }

fn effect(uv: vec2<f32>) -> vec4<f32> {
    let c = sample(uv);
    let shift = vec2<f32>(0.035, 0.0) * (params.amount / 100.0);
    let left = sample(clamp(uv - shift, vec2<f32>(0.0), vec2<f32>(1.0)));
    let right = sample(clamp(uv + shift, vec2<f32>(0.0), vec2<f32>(1.0)));
    let echo = (left.rgb * vec3<f32>(0.7, 0.5, 1.0) + right.rgb * vec3<f32>(0.4, 0.9, 1.0)) * 0.5;
    let k = 0.35 * (params.amount / 100.0) * clamp(length(left.rgb - right.rgb) * 2.0, 0.0, 1.0);
    return vec4<f32>(mix(c.rgb, echo, k), c.a);
}
