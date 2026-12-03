//! Hardware-aware AI routing. Providers must be configured and capabilities
//! supplied by the platform; this crate never assumes a cloud key exists.
/// Verified content-addressed disk cache.
pub mod cache;
/// Conservative spend reservation and settlement.
pub mod budget;
mod http;
/// Authenticated fal queue worker.
pub mod fal;
/// Structured OpenRouter requests.
pub mod openrouter;
/// Media payload optimization.
pub mod optimize;
pub use http::CloudError;
pub mod policy;
pub mod profile;
pub use policy::{AiTaskKind, CloudKeys, Provider, RouteDecision, RouteError, RoutingMode, RuntimeModels, ResolvedRoute, ResolveError, route};
pub use profile::{ComputeTier, HardwareProfile, PlatformTelemetry, ThermalState};
