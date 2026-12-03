//! Hardware-aware AI routing. Providers must be configured and capabilities
//! supplied by the platform; this crate never assumes a cloud key exists.
pub mod policy;
pub mod profile;
pub use policy::{AiTaskKind, CloudKeys, Provider, RouteDecision, RouteError, RoutingMode, RuntimeModels, ResolvedRoute, ResolveError, route};
pub use profile::{ComputeTier, HardwareProfile, PlatformTelemetry, ThermalState};
