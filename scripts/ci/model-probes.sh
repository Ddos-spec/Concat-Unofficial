#!/usr/bin/env bash
# Real inference probes; caller supplies the ONNX, FFmpeg and sherpa runtime
# paths used by that runner. Model bytes are checked before each CI job.
set -euo pipefail
root="$(cd "$(dirname "$0")/../.." && pwd)"
cache="${CONCAT_MODEL_PROBE_CACHE:?set a CI-local cache directory}"
: "${CONCAT_PERSON_RGBA:?set a real RGBA image path}"
: "${CONCAT_PERSON_SIZE:?set WIDTHxHEIGHT}"
export CONCAT_MODEL_PROBE_DIR="$cache/vision"
python "$root/scripts/ci/fetch-model-probes.py" "$CONCAT_MODEL_PROBE_DIR"
cd "$root/src"
cargo test --profile quick -p concat-vision --features infer --test real_models -- --ignored --nocapture --test-threads=1
cargo test --profile quick -p concat-speech --features chatterbox --lib -- --ignored real_additional_voices --nocapture --test-threads=1
