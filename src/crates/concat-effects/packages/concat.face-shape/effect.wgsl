// Shaping around a face the person places: where the eyes are, how far
// apart and how tilted. There is no face detector; the position is set by
// hand, keyed, or anchored to the person's outline. Lengths are measured in
// the face's own frame, in picture widths, with the eyes on its x axis.

struct Params { center_x: f32, center_y: f32, spread: f32, angle: f32, slim: f32, eyes: f32, blush: f32, lips: f32 }

// 1 at the middle of an ellipse, falling smoothly to 0 at its edge.
fn face_fall(p: vec2<f32>, radius: vec2<f32>) -> f32 {
    let q = p / radius;
    let inside = max(1.0 - dot(q, q), 0.0);
    return inside * inside;
}

// 1 over most of an ellipse, with a soft edge: for colour.
fn face_disc(p: vec2<f32>, radius: vec2<f32>) -> f32 {
    let q = p / radius;
    return 1.0 - smoothstep(0.5, 1.0, dot(q, q));
}

fn effect(uv: vec2<f32>) -> vec4<f32> {
    let aspect = texel().y / texel().x;
    let centre = vec2<f32>(params.center_x, params.center_y) * 0.01;
    let d = params.spread * 0.01;
    let turn = radians(params.angle);
    let c = cos(turn);
    let s = sin(turn);
    let q = vec2<f32>(uv.x - centre.x, (uv.y - centre.y) / aspect);
    var f = vec2<f32>(c * q.x + s * q.y, c * q.y - s * q.x);

    // Slimming: the lower face is read from further out, so it draws in.
    let jaw = face_fall(f - vec2<f32>(0.0, 0.9 * d), vec2<f32>(1.6 * d, 1.6 * d));
    f.x += f.x * 0.22 * params.slim * 0.01 * jaw;

    // Each eye is read from nearer its own middle, so it grows.
    for (var side: i32 = -1; side <= 1; side += 2) {
        let eye = vec2<f32>(f32(side) * 0.5 * d, 0.0);
        let p = f - eye;
        let fall = face_fall(p, vec2<f32>(0.48 * d, 0.48 * d));
        f = eye + p * (1.0 - 0.4 * params.eyes * 0.01 * fall);
    }

    let turned = vec2<f32>(c * f.x - s * f.y, s * f.x + c * f.y);
    let colour = sample(centre + vec2<f32>(turned.x, turned.y * aspect));
    var rgb = colour.rgb;

    // The colour goes where the features are in the source, so it stays on
    // them however the face was reshaped.
    let cheek = vec2<f32>(0.45 * d, 0.45 * d);
    let cheeks = face_disc(f - vec2<f32>(-0.75 * d, 0.75 * d), cheek)
        + face_disc(f - vec2<f32>(0.75 * d, 0.75 * d), cheek);
    rgb = mix(rgb, rgb * vec3<f32>(1.12, 0.82, 0.86), params.blush * 0.01 * min(cheeks, 1.0));
    let mouth = face_disc(f - vec2<f32>(0.0, 1.05 * d), vec2<f32>(0.45 * d, 0.2 * d));
    rgb = mix(rgb, rgb * vec3<f32>(1.15, 0.75, 0.8), params.lips * 0.01 * mouth);

    return vec4<f32>(rgb, colour.a);
}
