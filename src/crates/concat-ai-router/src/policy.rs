use crate::profile::{ComputeTier, HardwareProfile};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum AiTaskKind {
    Transcribe,
    Tts,
    VoiceClone,
    CutoutPerson,
    CutoutObject,
    SamBrush,
    Upscale,
    OpticalFlow,
    StemSeparation,
    ScriptGen,
    SubtitleTranslate,
    ImageGen,
    VideoGen,
}
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum RoutingMode {
    Auto,
    ForceLocal,
    ForceCloud,
}
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Provider {
    LocalOnnx,
    LocalWhisper,
    FalQueue,
    OpenRouter,
}
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct CloudKeys {
    pub fal: bool,
    pub openrouter: bool,
}
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RouteDecision {
    pub provider: Provider,
    pub model_id: Option<&'static str>,
    pub max_input_resolution: Option<u32>,
    pub reason: &'static str,
}
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum RouteError {
    MissingCloudKey(Provider),
    NoLocalImplementation,
    HardwareCapabilitiesUnknown,
}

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
    Some(RouteDecision {
        provider,
        model_id: Some(model_id),
        max_input_resolution: resolution,
        reason: "local policy; model availability must be verified",
    })
}
fn cloud(task: AiTaskKind, keys: CloudKeys) -> Result<RouteDecision, RouteError> {
    use AiTaskKind::*;
    let (provider, enabled) = match task {
        ScriptGen | SubtitleTranslate => (Provider::OpenRouter, keys.openrouter),
        _ => (Provider::FalQueue, keys.fal),
    };
    if !enabled {
        return Err(RouteError::MissingCloudKey(provider));
    }
    Ok(RouteDecision {
        provider,
        model_id: None,
        max_input_resolution: Some(720),
        reason: "cloud policy; configured model required",
    })
}
/// A decision is advisory: the execution layer must still verify model and provider availability.
pub fn route(
    task: AiTaskKind,
    mode: RoutingMode,
    profile: &HardwareProfile,
    keys: CloudKeys,
) -> Result<RouteDecision, RouteError> {
    if mode == RoutingMode::ForceCloud {
        return cloud(task, keys);
    }
    if mode == RoutingMode::ForceLocal {
        return local(task).ok_or(RouteError::NoLocalImplementation);
    }
    let generative = matches!(
        task,
        AiTaskKind::ScriptGen
            | AiTaskKind::SubtitleTranslate
            | AiTaskKind::ImageGen
            | AiTaskKind::VideoGen
    );
    let heavy = matches!(
        task,
        AiTaskKind::VoiceClone
            | AiTaskKind::Upscale
            | AiTaskKind::OpticalFlow
            | AiTaskKind::StemSeparation
            | AiTaskKind::SamBrush
            | AiTaskKind::CutoutObject
    );
    let light = matches!(task, AiTaskKind::Transcribe | AiTaskKind::CutoutPerson);
    if heavy
        && profile.tier() == ComputeTier::LocalHeavy
        && profile.free_ram_mb >= 1500
        && profile.accelerator_available().is_none()
    {
        return Err(RouteError::HardwareCapabilitiesUnknown);
    }
    let should_cloud = generative
        || (!light && profile.tier() == ComputeTier::CloudOffload)
        || (heavy
            && (profile.tier() != ComputeTier::LocalHeavy
                || profile.free_ram_mb < 1500
                || !profile.has_accelerator()));
    if should_cloud {
        cloud(task, keys)
    } else {
        local(task).ok_or(RouteError::NoLocalImplementation)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::ThermalState;
    fn profile(free: u64, total: u64, gpu: Option<&str>) -> HardwareProfile {
        HardwareProfile {
            os: "windows".into(),
            arch: "x86_64".into(),
            total_ram_mb: total,
            free_ram_mb: free,
            vram_mb: None,
            gpu_vendor: gpu.map(str::to_owned),
            gpu_available: gpu.map(|_| true),
            npu_available: None,
            thermal_headroom: None,
            thermal_state: ThermalState::Normal,
            battery_pct: None,
            metered_network: None,
            disk_free_mb: Some(10000),
            low_memory: false,
            local_oom: false,
        }
    }
    #[test]
    fn low_mid_high_and_overrides() {
        let keys = CloudKeys {
            fal: true,
            openrouter: true,
        };
        let mut low = profile(1000, 3072, None);
        low.os = "android".into();
        let mid = profile(4000, 16000, Some("integrated"));
        let mut high = profile(16000, 32000, Some("discrete"));
        high.vram_mb = Some(8192);
        assert_eq!(
            route(AiTaskKind::Transcribe, RoutingMode::Auto, &low, keys)
                .unwrap()
                .provider,
            Provider::LocalWhisper
        );
        assert_eq!(
            route(AiTaskKind::Upscale, RoutingMode::Auto, &low, keys)
                .unwrap()
                .provider,
            Provider::FalQueue
        );
        assert_eq!(
            route(AiTaskKind::Upscale, RoutingMode::Auto, &mid, keys)
                .unwrap()
                .provider,
            Provider::FalQueue
        );
        assert_eq!(
            route(AiTaskKind::Upscale, RoutingMode::Auto, &high, keys)
                .unwrap()
                .provider,
            Provider::LocalOnnx
        );
        assert_eq!(
            route(AiTaskKind::Upscale, RoutingMode::ForceLocal, &low, keys)
                .unwrap()
                .provider,
            Provider::LocalOnnx
        );
        assert_eq!(
            route(AiTaskKind::Upscale, RoutingMode::ForceCloud, &high, keys)
                .unwrap()
                .provider,
            Provider::FalQueue
        );
        assert_eq!(
            route(AiTaskKind::VideoGen, RoutingMode::ForceLocal, &high, keys),
            Err(RouteError::NoLocalImplementation)
        );
        assert_eq!(
            route(
                AiTaskKind::VideoGen,
                RoutingMode::Auto,
                &high,
                CloudKeys::default()
            ),
            Err(RouteError::MissingCloudKey(Provider::FalQueue))
        );
        assert_eq!(
            route(
                AiTaskKind::Upscale,
                RoutingMode::ForceCloud,
                &high,
                CloudKeys::default()
            ),
            Err(RouteError::MissingCloudKey(Provider::FalQueue))
        );
        assert_eq!(
            route(
                AiTaskKind::ScriptGen,
                RoutingMode::ForceCloud,
                &high,
                CloudKeys::default()
            ),
            Err(RouteError::MissingCloudKey(Provider::OpenRouter))
        );
        let mut unknown = high.clone();
        unknown.gpu_available = None;
        unknown.gpu_vendor = None;
        unknown.npu_available = None;
        assert_eq!(
            route(AiTaskKind::Upscale, RoutingMode::Auto, &unknown, keys),
            Err(RouteError::HardwareCapabilitiesUnknown)
        );
        unknown.gpu_available = Some(false);
        unknown.npu_available = Some(false);
        assert_eq!(
            route(AiTaskKind::Upscale, RoutingMode::Auto, &unknown, keys)
                .unwrap()
                .provider,
            Provider::FalQueue
        );
        high.thermal_state = ThermalState::Severe;
        assert_eq!(
            route(AiTaskKind::Upscale, RoutingMode::Auto, &high, keys)
                .unwrap()
                .provider,
            Provider::FalQueue
        );
        assert_eq!(
            route(
                AiTaskKind::Upscale,
                RoutingMode::Auto,
                &high,
                CloudKeys::default()
            ),
            Err(RouteError::MissingCloudKey(Provider::FalQueue))
        );
        high.thermal_state = ThermalState::Normal;
        high.local_oom = true;
        assert_eq!(
            route(AiTaskKind::Upscale, RoutingMode::Auto, &high, keys)
                .unwrap()
                .provider,
            Provider::FalQueue
        );
    }
}

/// Concrete provider and model readiness, supplied by the execution layer.
/// Policy selections are not execution proof: resolving rejects a missing
/// local model or unset remote model instead of returning a cosmetic route.
#[derive(Debug, Clone, Default)]
pub struct RuntimeModels {
    pub local: Vec<(AiTaskKind, String)>,
    pub cloud: Vec<(AiTaskKind, String)>,
}
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ResolvedRoute {
    pub provider: Provider,
    pub model_id: String,
    pub max_input_resolution: Option<u32>,
    pub reason: &'static str,
}
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum ResolveError {
    Policy(RouteError),
    LocalModelUnavailable(AiTaskKind),
    CloudModelUnconfigured(AiTaskKind),
}

impl RuntimeModels {
    pub fn resolve(
        &self,
        task: AiTaskKind,
        mode: RoutingMode,
        profile: &HardwareProfile,
        keys: CloudKeys,
    ) -> Result<ResolvedRoute, ResolveError> {
        let decision = match route(task, mode, profile, keys) {
            Ok(decision) => decision,
            Err(RouteError::MissingCloudKey(provider)) if mode == RoutingMode::Auto => {
                // The execution layer explicitly confirms local availability;
                // do not retry a heavy local model on a critically constrained
                // or CPU-only device merely because a cloud key is missing.
                let available = self
                    .local
                    .iter()
                    .any(|(kind, id)| *kind == task && !id.trim().is_empty());
                if available
                    && profile.tier() != ComputeTier::CloudOffload
                    && profile.free_ram_mb >= 1500
                    && profile.accelerator_available() == Some(true)
                {
                    let mut decision = local(task)
                        .ok_or(ResolveError::Policy(RouteError::MissingCloudKey(provider)))?;
                    decision.reason =
                        "cloud key missing; using configured local model on a capable device";
                    decision
                } else {
                    return Err(ResolveError::Policy(RouteError::MissingCloudKey(provider)));
                }
            }
            Err(error) => return Err(ResolveError::Policy(error)),
        };
        let cloud = matches!(decision.provider, Provider::FalQueue | Provider::OpenRouter);
        let models = if cloud { &self.cloud } else { &self.local };
        let model_id = models
            .iter()
            .find(|(kind, id)| *kind == task && !id.trim().is_empty())
            .map(|(_, id)| id.clone())
            .ok_or(if cloud {
                ResolveError::CloudModelUnconfigured(task)
            } else {
                ResolveError::LocalModelUnavailable(task)
            })?;
        Ok(ResolvedRoute {
            provider: decision.provider,
            model_id,
            max_input_resolution: decision.max_input_resolution,
            reason: decision.reason,
        })
    }
}

#[cfg(test)]
mod runtime_tests {
    use super::*;
    use crate::ThermalState;
    fn profile() -> HardwareProfile {
        HardwareProfile {
            os: "linux".into(),
            arch: "x86_64".into(),
            total_ram_mb: 16000,
            free_ram_mb: 9000,
            vram_mb: Some(4096),
            gpu_vendor: Some("vendor".into()),
            gpu_available: Some(true),
            npu_available: None,
            thermal_headroom: None,
            thermal_state: ThermalState::Unknown,
            battery_pct: None,
            metered_network: None,
            disk_free_mb: Some(10000),
            low_memory: false,
            local_oom: false,
        }
    }
    #[test]
    fn runtime_requires_explicit_real_model_configuration() {
        let keys = CloudKeys {
            fal: true,
            openrouter: true,
        };
        let mut models = RuntimeModels::default();
        assert_eq!(
            models.resolve(AiTaskKind::Transcribe, RoutingMode::Auto, &profile(), keys),
            Err(ResolveError::LocalModelUnavailable(AiTaskKind::Transcribe))
        );
        models
            .local
            .push((AiTaskKind::Transcribe, "actual-whisper-model".into()));
        assert_eq!(
            models
                .resolve(AiTaskKind::Transcribe, RoutingMode::Auto, &profile(), keys)
                .unwrap()
                .model_id,
            "actual-whisper-model"
        );
        assert_eq!(
            models.resolve(AiTaskKind::VideoGen, RoutingMode::Auto, &profile(), keys),
            Err(ResolveError::CloudModelUnconfigured(AiTaskKind::VideoGen))
        );
        let mut mid = profile();
        mid.free_ram_mb = 4000;
        mid.vram_mb = Some(1024);
        models
            .local
            .push((AiTaskKind::Upscale, "installed-upscale".into()));
        assert_eq!(
            models
                .resolve(
                    AiTaskKind::Upscale,
                    RoutingMode::Auto,
                    &mid,
                    CloudKeys::default()
                )
                .unwrap()
                .model_id,
            "installed-upscale"
        );
        assert_eq!(
            models.resolve(
                AiTaskKind::Upscale,
                RoutingMode::ForceCloud,
                &mid,
                CloudKeys::default()
            ),
            Err(ResolveError::Policy(RouteError::MissingCloudKey(
                Provider::FalQueue
            )))
        );
        mid.thermal_state = ThermalState::Severe;
        assert_eq!(
            models.resolve(
                AiTaskKind::Upscale,
                RoutingMode::Auto,
                &mid,
                CloudKeys::default()
            ),
            Err(ResolveError::Policy(RouteError::MissingCloudKey(
                Provider::FalQueue
            )))
        );
        models
            .cloud
            .push((AiTaskKind::VideoGen, "owner/app".into()));
        assert_eq!(
            models
                .resolve(AiTaskKind::VideoGen, RoutingMode::Auto, &profile(), keys)
                .unwrap()
                .model_id,
            "owner/app"
        );
    }
}
