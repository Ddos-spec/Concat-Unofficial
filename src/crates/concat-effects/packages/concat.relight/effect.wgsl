struct Params { strength: f32, x: f32, y: f32, size: f32, warmth: f32 }

// A lamp in the plane of the picture. Distance is measured in the shorter
// side, so the pool of light is round at any shape of frame, and it falls
// off with no edge to see. Light multiplies what is there, in linear light,
// with a trace added so that black near the lamp is not left dead.
fn effect(uv: vec2<f32>) -> vec4<f32> {
    let c = sample(uv);
    let side = min(frame.size.x, frame.size.y);
    let from = (uv - vec2<f32>(params.x, params.y) / 100.0) * frame.size / side;
    let reach = params.size / 100.0;
    let fall = 1.0 / (1.0 + dot(from, from) / (reach * reach));
    let tint = mix(vec3<f32>(1.0), vec3<f32>(1.2, 1.0, 0.75), params.warmth / 100.0);
    let light = tint * (fall * params.strength / 100.0 * 1.6);
    return vec4<f32>(c.rgb * (vec3<f32>(1.0) + light) + light * 0.02, c.a);
}
