use crate::profile::{ComputeTier, HardwareProfile};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum AiTaskKind { Transcribe, Tts, VoiceClone, CutoutPerson, CutoutObject, SamBrush, Upscale, OpticalFlow, StemSeparation, ScriptGen, SubtitleTranslate, ImageGen, VideoGen }
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum RoutingMode { Auto, ForceLocal, ForceCloud }
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Provider { LocalOnnx, LocalWhisper, FalQueue, OpenRouter }
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct CloudKeys { pub fal: bool, pub openrouter: bool }
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RouteDecision { pub provider: Provider, pub model_id: Option<&'static str>, pub max_input_resolution: Option<u32>, pub reason: &'static str }
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum RouteError { MissingCloudKey(Provider), NoLocalImplementation }

fn local(task: AiTaskKind) -> Option<RouteDecision> {
    use AiTaskKind::*;
    let (provider, model_id, resolution) = match task {
        Transcribe => (Provider::LocalWhisper, "whisper-tiny", None),
        Tts => (Provider::LocalOnnx, "kokoro", None),
        VoiceClone => (Provider::LocalOnnx, "chatterbox", None),
        CutoutPerson => (Provider::LocalOnnx, "rvm-mobilenetv3", Some(256)),
        CutoutObject => (Provider::LocalOnnx, "isnet", Some(1024)),
        SamBrush => (Provider::LocalOnnx, "slimsam", Some(1024)),
        Upscale => (Provider::LocalOnnx, "realesrgan-4x", Some(720)),
        OpticalFlow => (Provider::LocalOnnx, "rife", Some(720)),
        StemSeparation => (Provider::LocalOnnx, "vocal-separator-int8", None),
        ScriptGen | SubtitleTranslate | ImageGen | VideoGen => return None,
    };
    Some(RouteDecision { provider, model_id: Some(model_id), max_input_resolution: resolution, reason: "local policy; model availability must be verified" })
}
fn cloud(task: AiTaskKind, keys: CloudKeys) -> Result<RouteDecision, RouteError> {
    use AiTaskKind::*;
    let (provider, enabled) = match task {
        ScriptGen | SubtitleTranslate => (Provider::OpenRouter, keys.openrouter),
        _ => (Provider::FalQueue, keys.fal),
    };
    if !enabled { return Err(RouteError::MissingCloudKey(provider)); }
    Ok(RouteDecision { provider, model_id: None, max_input_resolution: Some(720), reason: "cloud policy; configured model required" })
}
/// A decision is advisory: the execution layer must still verify model and provider availability.
pub fn route(task: AiTaskKind, mode: RoutingMode, profile: &HardwareProfile, keys: CloudKeys) -> Result<RouteDecision, RouteError> {
    if mode == RoutingMode::ForceCloud { return cloud(task, keys); }
    if mode == RoutingMode::ForceLocal { return local(task).ok_or(RouteError::NoLocalImplementation); }
    let generative = matches!(task, AiTaskKind::ScriptGen | AiTaskKind::SubtitleTranslate | AiTaskKind::ImageGen | AiTaskKind::VideoGen);
    let heavy = matches!(task, AiTaskKind::VoiceClone | AiTaskKind::Upscale | AiTaskKind::OpticalFlow | AiTaskKind::StemSeparation | AiTaskKind::SamBrush | AiTaskKind::CutoutObject);
    let light = matches!(task, AiTaskKind::Transcribe | AiTaskKind::CutoutPerson);
    let should_cloud = generative || (!light && profile.tier() == ComputeTier::CloudOffload) || (heavy && (profile.tier() != ComputeTier::LocalHeavy || profile.free_ram_mb < 1500 || !profile.has_accelerator()));
    if should_cloud { cloud(task, keys) } else { local(task).ok_or(RouteError::NoLocalImplementation) }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::ThermalState;
    fn profile(free: u64, total: u64, gpu: Option<&str>) -> HardwareProfile { HardwareProfile { os: "windows".into(), arch: "x86_64".into(), total_ram_mb: total, free_ram_mb: free, vram_mb: None, gpu_vendor: gpu.map(str::to_owned), npu_available: None, thermal_headroom: None, thermal_state: ThermalState::Normal, battery_pct: None, metered_network: None, disk_free_mb: Some(10000), low_memory: false, local_oom: false } }
    #[test] fn low_mid_high_and_overrides() {
        let keys = CloudKeys { fal: true, openrouter: true };
        let mut low = profile(1000, 3072, None); low.os = "android".into();
        let mid = profile(4000, 16000, Some("integrated"));
        let mut high = profile(16000, 32000, Some("discrete")); high.vram_mb = Some(8192);
        assert_eq!(route(AiTaskKind::Transcribe, RoutingMode::Auto, &low, keys).unwrap().provider, Provider::LocalWhisper);
        assert_eq!(route(AiTaskKind::Upscale, RoutingMode::Auto, &low, keys).unwrap().provider, Provider::FalQueue);
        assert_eq!(route(AiTaskKind::Upscale, RoutingMode::Auto, &mid, keys).unwrap().provider, Provider::FalQueue);
        assert_eq!(route(AiTaskKind::Upscale, RoutingMode::Auto, &high, keys).unwrap().provider, Provider::LocalOnnx);
        assert_eq!(route(AiTaskKind::Upscale, RoutingMode::ForceLocal, &low, keys).unwrap().provider, Provider::LocalOnnx);
        assert_eq!(route(AiTaskKind::Upscale, RoutingMode::ForceCloud, &high, keys).unwrap().provider, Provider::FalQueue);
        assert_eq!(route(AiTaskKind::VideoGen, RoutingMode::ForceLocal, &high, keys), Err(RouteError::NoLocalImplementation));
        assert_eq!(route(AiTaskKind::VideoGen, RoutingMode::Auto, &high, CloudKeys::default()), Err(RouteError::MissingCloudKey(Provider::FalQueue)));
        high.local_oom = true;
        assert_eq!(route(AiTaskKind::Upscale, RoutingMode::Auto, &high, keys).unwrap().provider, Provider::FalQueue);
    }
}
