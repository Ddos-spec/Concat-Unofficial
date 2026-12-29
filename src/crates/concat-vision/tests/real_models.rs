// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah and Concat contributors
//! Real downloaded model probes. The runner supplies hash-verified models
//! and a real RGBA photograph; an absent fixture is a failure, not a skip.
#![cfg(feature = "infer")]

use concat_core::Frame;
use concat_vision::{Brush, Enhancer, Mask, Segmenter};
use std::path::PathBuf;

fn model(name: &str) -> PathBuf {
    PathBuf::from(std::env::var_os("CONCAT_MODEL_PROBE_DIR").expect("CONCAT_MODEL_PROBE_DIR"))
        .join(name)
}

fn photo() -> Frame {
    let path = std::env::var_os("CONCAT_PERSON_RGBA").expect("CONCAT_PERSON_RGBA");
    let size = std::env::var("CONCAT_PERSON_SIZE").expect("CONCAT_PERSON_SIZE");
    let (w, h) = size.split_once('x').expect("WIDTHxHEIGHT");
    Frame::from_rgba(
        w.parse().unwrap(),
        h.parse().unwrap(),
        std::fs::read(path).unwrap(),
    )
    .expect("RGBA photo dimensions")
}

fn assert_nonempty(mask: &Mask) {
    let n = mask.bytes().iter().filter(|&&v| v >= 128).count();
    let ratio = n as f64 / mask.bytes().len().max(1) as f64;
    eprintln!("mask coverage {ratio:.4}");
    assert!(
        ratio > 0.001 && ratio < 0.99,
        "nontrivial mask expected: {ratio}"
    );
}

#[test]
#[ignore = "requires verified IS-Net model and real photograph"]
fn isnet_object_mask_real() {
    let frame = photo();
    let segmenter = Segmenter::object(&model("isnet-general-use.onnx")).expect("load IS-Net");
    assert_nonempty(&segmenter.mask(&frame).expect("run IS-Net"));
}

#[test]
#[ignore = "requires verified SlimSAM encoder/decoder and real photograph"]
fn slimsam_point_prompt_real() {
    let frame = photo();
    let brush = Brush::load(
        &model("slimsam-77-encoder.onnx"),
        &model("slimsam-77-decoder.onnx"),
    )
    .expect("load SlimSAM");
    let embedding = brush.embed(&frame).expect("encode real image");
    assert_nonempty(
        &brush
            .region(&embedding, &[[0.43, 0.30]])
            .expect("decode point prompt"),
    );
}

#[test]
#[ignore = "requires verified Real-ESRGAN model"]
fn realesrgan_flat_field_psnr_real() {
    let mut rgba = vec![128u8; 32 * 32 * 4];
    for p in rgba.chunks_exact_mut(4) {
        p[3] = 255;
    }
    let source = Frame::from_rgba(32, 32, rgba).unwrap();
    let result = Enhancer::load(&model("realesr-general-x4v3.onnx"))
        .expect("load Real-ESRGAN")
        .upscale(&source)
        .expect("run Real-ESRGAN");
    assert_eq!((result.width(), result.height()), (128, 128));
    let mse = result
        .pixels()
        .chunks_exact(4)
        .flat_map(|p| p[..3].iter())
        .map(|&v| (f64::from(v) - 128.0).powi(2))
        .sum::<f64>()
        / (128.0 * 128.0 * 3.0);
    let psnr = if mse == 0.0 {
        f64::INFINITY
    } else {
        10.0 * (255.0 * 255.0 / mse).log10()
    };
    eprintln!("flat-field PSNR {psnr:.2} dB");
    assert!(psnr >= 15.0, "flat field badly corrupted: {psnr:.2} dB");
}
