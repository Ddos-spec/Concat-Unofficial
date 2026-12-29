/// Facts provided by the host platform. Unknown metrics are represented by
/// None, rather than invented hardware readings.
#[derive(Debug, Clone, PartialEq)]
pub struct HardwareProfile {
    pub os: String,
    pub arch: String,
    pub total_ram_mb: u64,
    pub free_ram_mb: u64,
    pub vram_mb: Option<u64>,
    pub gpu_vendor: Option<String>,
    /// None means no adapter probe was performed or available.
    pub gpu_available: Option<bool>,
    pub npu_available: Option<bool>,
    pub thermal_headroom: Option<f32>,
    pub thermal_state: ThermalState,
    pub battery_pct: Option<u8>,
    pub metered_network: Option<bool>,
    pub disk_free_mb: Option<u64>,
    pub low_memory: bool,
    /// The last local attempt failed due to memory exhaustion.
    pub local_oom: bool,
}
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ThermalState {
    Unknown,
    Normal,
    Moderate,
    Severe,
    Critical,
}
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ComputeTier {
    LocalHeavy,
    LocalLight,
    CloudOffload,
}
impl HardwareProfile {
    pub fn tier(&self) -> ComputeTier {
        if self.low_memory
            || self.local_oom
            || self.free_ram_mb < 512
            || self.disk_free_mb.is_some_and(|v| v < 512)
            || matches!(
                self.thermal_state,
                ThermalState::Severe | ThermalState::Critical
            )
        {
            return ComputeTier::CloudOffload;
        }
        let mobile = matches!(self.os.to_ascii_lowercase().as_str(), "android" | "ios");
        if self.thermal_state != ThermalState::Moderate
            && ((mobile && self.total_ram_mb >= 6144)
                || (!mobile
                    && (self.free_ram_mb >= 8192 || self.vram_mb.is_some_and(|v| v >= 4096))))
        {
            ComputeTier::LocalHeavy
        } else {
            ComputeTier::LocalLight
        }
    }
    pub fn accelerator_available(&self) -> Option<bool> {
        if self.npu_available == Some(true)
            || self.gpu_available == Some(true)
            || self
                .gpu_vendor
                .as_ref()
                .is_some_and(|v| !v.trim().is_empty())
        {
            Some(true)
        } else if self.npu_available == Some(false) && self.gpu_available == Some(false) {
            Some(false)
        } else {
            None
        }
    }
    pub fn has_accelerator(&self) -> bool {
        self.accelerator_available() == Some(true)
    }
}

impl HardwareProfile {
    /// Collect CPU memory and free space for the data directory. GPU, power,
    /// and network telemetry must be supplied by their platform integrations.
    pub fn collect(data_dir: &std::path::Path) -> std::io::Result<Self> {
        let mut sys = sysinfo::System::new();
        sys.refresh_memory();
        let dir = data_dir.canonicalize()?;
        let disks = sysinfo::Disks::new_with_refreshed_list();
        let disk_free_mb = disks
            .list()
            .iter()
            .filter(|disk| path_on_mount(&dir, disk.mount_point()))
            .max_by_key(|disk| disk.mount_point().as_os_str().len())
            .map(|disk| disk.available_space() / (1024 * 1024));
        Ok(Self {
            os: std::env::consts::OS.into(),
            arch: std::env::consts::ARCH.into(),
            total_ram_mb: sys.total_memory() / (1024 * 1024),
            free_ram_mb: sys.available_memory() / (1024 * 1024),
            vram_mb: None,
            gpu_vendor: None,
            gpu_available: None,
            npu_available: None,
            thermal_headroom: None,
            thermal_state: platform_thermal_state(),
            battery_pct: platform_battery_pct(),
            metered_network: platform_metered_network(),
            disk_free_mb,
            low_memory: false,
            local_oom: false,
        })
    }
}

/// Probe actual adapters; software adapters are not treated as accelerators.
/// WGPU exposes no portable VRAM figure, so it remains unknown except where
/// platform-specific telemetry can reliably identify the same PCI device.
#[cfg(feature = "gpu-telemetry")]
impl HardwareProfile {
    pub async fn collect_with_gpu(data_dir: &std::path::Path) -> std::io::Result<Self> {
        let mut profile = Self::collect(data_dir)?;
        profile.probe_gpu().await;
        Ok(profile)
    }

    pub async fn probe_gpu(&mut self) {
        let instance = wgpu::Instance::default();
        let adapters = instance.enumerate_adapters(wgpu::Backends::all()).await;
        let selected = adapters
            .iter()
            .map(|a| a.get_info())
            .filter(|i| {
                matches!(
                    i.device_type,
                    wgpu::DeviceType::DiscreteGpu | wgpu::DeviceType::IntegratedGpu
                )
            })
            .max_by_key(|i| i.device_type == wgpu::DeviceType::DiscreteGpu);
        self.gpu_available = if selected.is_some() {
            Some(true)
        } else if adapters.is_empty() {
            None
        } else {
            Some(false)
        };
        if let Some(info) = selected {
            self.vram_mb = platform_vram_mb(&info.device_pci_bus_id);
            self.gpu_vendor = Some(format!("{:04x}:{}", info.vendor, info.name));
        } else {
            self.vram_mb = None;
            self.gpu_vendor = None;
        }
    }
}

#[cfg(feature = "gpu-telemetry")]
fn platform_vram_mb(pci: &str) -> Option<u64> {
    #[cfg(target_os = "linux")]
    {
        if pci.is_empty()
            || !pci
                .bytes()
                .all(|c| c.is_ascii_hexdigit() || c == b':' || c == b'.')
        {
            return None;
        }
        let path = std::path::Path::new("/sys/bus/pci/devices")
            .join(pci)
            .join("mem_info_vram_total");
        return std::fs::read_to_string(path)
            .ok()?
            .trim()
            .parse::<u64>()
            .ok()
            .map(|v| v / (1024 * 1024));
    }
    #[cfg(not(target_os = "linux"))]
    {
        let _ = pci;
        None
    }
}

fn platform_battery_pct() -> Option<u8> {
    #[cfg(target_os = "linux")]
    {
        let entries = std::fs::read_dir("/sys/class/power_supply").ok()?;
        for entry in entries.flatten() {
            let path = entry.path();
            if std::fs::read_to_string(path.join("type"))
                .ok()
                .as_deref()
                .map(str::trim)
                != Some("Battery")
            {
                continue;
            }
            if let Some(value) = std::fs::read_to_string(path.join("capacity"))
                .ok()
                .and_then(|s| s.trim().parse::<u8>().ok())
                .filter(|v| *v <= 100)
            {
                return Some(value);
            }
        }
        None
    }
    #[cfg(target_os = "windows")]
    {
        use windows_sys::Win32::System::Power::{GetSystemPowerStatus, SYSTEM_POWER_STATUS};
        let mut status = SYSTEM_POWER_STATUS::default();
        // SAFETY: status points to a valid, initialized output buffer.
        if unsafe { GetSystemPowerStatus(&mut status) } != 0
            && status.BatteryFlag != 255
            && status.BatteryFlag & 128 == 0
            && status.BatteryLifePercent <= 100
        {
            Some(status.BatteryLifePercent)
        } else {
            None
        }
    }
    #[cfg(target_os = "macos")]
    {
        let output = std::process::Command::new("/usr/bin/pmset")
            .args(["-g", "batt"])
            .output()
            .ok()?;
        if !output.status.success() {
            return None;
        }
        parse_pmset_battery(&String::from_utf8_lossy(&output.stdout))
    }
    #[cfg(not(any(target_os = "linux", target_os = "windows", target_os = "macos")))]
    {
        None
    }
}

/// A snapshot from the host's power/network/NPU APIs. Unknown fields remain
/// unknown; this interface does not infer capability from the operating system.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct PlatformTelemetry {
    pub npu_available: Option<bool>,
    pub thermal_headroom: Option<f32>,
    pub thermal_state: Option<ThermalState>,
    pub battery_pct: Option<u8>,
    pub metered_network: Option<bool>,
    pub low_memory: Option<bool>,
    pub vram_mb: Option<u64>,
}
impl HardwareProfile {
    pub fn apply_platform_telemetry(&mut self, telemetry: &PlatformTelemetry) {
        if let Some(value) = telemetry.npu_available {
            self.npu_available = Some(value);
        }
        if let Some(value) = telemetry
            .thermal_headroom
            .filter(|v| v.is_finite() && *v >= 0.0)
        {
            self.thermal_headroom = Some(value);
        }
        if let Some(value) = telemetry.thermal_state {
            self.thermal_state = value;
        }
        if let Some(value) = telemetry.battery_pct.filter(|v| *v <= 100) {
            self.battery_pct = Some(value);
        }
        if let Some(value) = telemetry.metered_network {
            self.metered_network = Some(value);
        }
        if let Some(value) = telemetry.low_memory {
            self.low_memory = value;
        }
        if let Some(value) = telemetry.vram_mb {
            self.vram_mb = Some(value);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    #[cfg(windows)]
    fn windows_existing_directory_has_disk_space() {
        let dir = std::env::temp_dir();
        let profile = HardwareProfile::collect(&dir).expect("collect temp directory");
        assert!(
            profile.disk_free_mb.is_some(),
            "no mount matched {}",
            dir.display()
        );
    }
    #[test]
    #[cfg(windows)]
    fn windows_mount_comparison_handles_verbatim_and_case() {
        assert!(path_on_mount(
            std::path::Path::new(r"\\?\C:\Users\Lenovo"),
            std::path::Path::new(r"c:\")
        ));
        assert!(!path_on_mount(
            std::path::Path::new(r"C:\foobar"),
            std::path::Path::new(r"C:\foo")
        ));
    }
    #[test]
    fn thermal_trip_requires_an_actual_hot_or_critical_crossing() {
        assert_eq!(
            thermal_state_from_trip(99_000, 100_000, "critical"),
            ThermalState::Unknown
        );
        assert_eq!(
            thermal_state_from_trip(100_000, 100_000, "critical"),
            ThermalState::Critical
        );
        assert_eq!(
            thermal_state_from_trip(90_000, 80_000, "hot"),
            ThermalState::Severe
        );
        assert_eq!(
            thermal_state_from_trip(90_000, 80_000, "passive"),
            ThermalState::Unknown
        );
        assert_eq!(
            thermal_state_from_trip(90_000, 0, "critical"),
            ThermalState::Unknown
        );
    }
    #[test]
    fn networkmanager_metering_requires_explicit_status() {
        assert_eq!(parse_nm_metered("u 1\n"), Some(true));
        assert_eq!(parse_nm_metered("u 2"), Some(false));
        for status in ["u 0", "u 3", "u 4", "u 5", "true"] {
            assert_eq!(parse_nm_metered(status), None);
        }
    }
    #[test]
    fn pmset_battery_parser_ignores_ups_and_bad_values() {
        assert_eq!(
            parse_pmset_battery(
                "Now drawing from AC Power\n -InternalBattery-0 (id=1) 85%; charging;"
            ),
            Some(85)
        );
        assert_eq!(parse_pmset_battery("-UPS (id=1) 90%; present"), None);
        assert_eq!(
            parse_pmset_battery("-InternalBattery-0 255%; unknown"),
            None
        );
    }
    #[test]
    fn apply_telemetry_preserves_unknowns_and_rejects_invalid_values() {
        let mut profile = HardwareProfile {
            os: "android".into(),
            arch: "arm64".into(),
            total_ram_mb: 4096,
            free_ram_mb: 2048,
            vram_mb: None,
            gpu_vendor: None,
            gpu_available: None,
            npu_available: None,
            thermal_headroom: None,
            thermal_state: ThermalState::Unknown,
            battery_pct: None,
            metered_network: None,
            disk_free_mb: None,
            low_memory: false,
            local_oom: false,
        };
        profile.apply_platform_telemetry(&PlatformTelemetry {
            battery_pct: Some(150),
            thermal_headroom: Some(f32::NAN),
            ..Default::default()
        });
        assert_eq!(profile.battery_pct, None);
        assert_eq!(profile.thermal_headroom, None);
        assert_eq!(profile.metered_network, None);
        profile.apply_platform_telemetry(&PlatformTelemetry {
            npu_available: Some(true),
            thermal_state: Some(ThermalState::Severe),
            battery_pct: Some(42),
            metered_network: Some(true),
            ..Default::default()
        });
        assert!(profile.has_accelerator());
        assert_eq!(profile.battery_pct, Some(42));
        assert_eq!(profile.metered_network, Some(true));
        assert_eq!(profile.tier(), ComputeTier::CloudOffload);
    }
}

#[cfg(any(target_os = "macos", test))]
fn parse_pmset_battery(output: &str) -> Option<u8> {
    output
        .lines()
        .filter(|line| line.contains("InternalBattery"))
        .find_map(|line| {
            let prefix = line.split_once('%')?.0;
            let digits: String = prefix
                .chars()
                .rev()
                .take_while(|c| c.is_ascii_digit())
                .collect::<Vec<_>>()
                .into_iter()
                .rev()
                .collect();
            digits.parse::<u8>().ok().filter(|value| *value <= 100)
        })
}

/// Linux NetworkManager exposes the metering state of its primary connection.
/// Guess states are left unknown because a guess is not an observed fact.
/// See https://networkmanager.dev/docs/api/latest/gdbus-org.freedesktop.NetworkManager.html
#[cfg(any(target_os = "linux", test))]
fn parse_nm_metered(output: &str) -> Option<bool> {
    match output.trim() {
        "u 1" => Some(true),
        "u 2" => Some(false),
        _ => None,
    }
}
fn platform_metered_network() -> Option<bool> {
    #[cfg(target_os = "linux")]
    {
        let output = std::process::Command::new("busctl")
            .args([
                "--system",
                "--timeout=2s",
                "get-property",
                "org.freedesktop.NetworkManager",
                "/org/freedesktop/NetworkManager",
                "org.freedesktop.NetworkManager",
                "Metered",
            ])
            .output()
            .ok()?;
        if !output.status.success() {
            return None;
        }
        parse_nm_metered(std::str::from_utf8(&output.stdout).ok()?)
    }
    #[cfg(not(target_os = "linux"))]
    {
        None
    }
}

/// Detect Linux kernel hot/critical trip crossings without assigning generic
/// CPU temperature thresholds to unrelated hardware sensors. Below those
/// reported trip points the throttling level remains unknown.
/// https://www.kernel.org/doc/html/latest/driver-api/thermal/sysfs-api.html
#[cfg(any(target_os = "linux", test))]
fn thermal_state_from_trip(temp: i64, trip: i64, kind: &str) -> ThermalState {
    if trip <= 0 || temp < trip {
        return ThermalState::Unknown;
    }
    match kind.trim() {
        "critical" => ThermalState::Critical,
        "hot" => ThermalState::Severe,
        _ => ThermalState::Unknown,
    }
}
fn platform_thermal_state() -> ThermalState {
    #[cfg(target_os = "linux")]
    {
        let Ok(zones) = std::fs::read_dir("/sys/class/thermal") else {
            return ThermalState::Unknown;
        };
        let mut result = ThermalState::Unknown;
        for zone in zones.flatten() {
            if !zone
                .file_name()
                .to_string_lossy()
                .starts_with("thermal_zone")
            {
                continue;
            }
            let path = zone.path();
            if std::fs::read_to_string(path.join("mode"))
                .ok()
                .is_some_and(|s| s.trim() == "disabled")
            {
                continue;
            }
            let Some(temp) = std::fs::read_to_string(path.join("temp"))
                .ok()
                .and_then(|s| s.trim().parse::<i64>().ok())
            else {
                continue;
            };
            let Ok(entries) = std::fs::read_dir(&path) else {
                continue;
            };
            for entry in entries.flatten() {
                let name = entry.file_name().to_string_lossy().into_owned();
                let Some(index) = name
                    .strip_prefix("trip_point_")
                    .and_then(|s| s.strip_suffix("_type"))
                else {
                    continue;
                };
                if !index.bytes().all(|c| c.is_ascii_digit()) {
                    continue;
                }
                let Some(kind) = std::fs::read_to_string(entry.path()).ok() else {
                    continue;
                };
                let Some(trip) =
                    std::fs::read_to_string(path.join(format!("trip_point_{index}_temp")))
                        .ok()
                        .and_then(|s| s.trim().parse::<i64>().ok())
                else {
                    continue;
                };
                match thermal_state_from_trip(temp, trip, &kind) {
                    ThermalState::Critical => return ThermalState::Critical,
                    ThermalState::Severe => result = ThermalState::Severe,
                    _ => {}
                }
            }
        }
        result
    }
    #[cfg(not(target_os = "linux"))]
    {
        ThermalState::Unknown
    }
}

#[cfg(windows)]
fn path_on_mount(path: &std::path::Path, mount: &std::path::Path) -> bool {
    fn normalized(path: &std::path::Path) -> String {
        let s = path.to_string_lossy().replace('/', "\\").to_lowercase();
        s.strip_prefix("\\\\?\\")
            .unwrap_or(&s)
            .trim_end_matches('\\')
            .to_owned()
    }
    let path = normalized(path);
    let mount = normalized(mount);
    path == mount
        || path
            .strip_prefix(&mount)
            .is_some_and(|suffix| suffix.starts_with('\\'))
}
#[cfg(not(windows))]
fn path_on_mount(path: &std::path::Path, mount: &std::path::Path) -> bool {
    path.starts_with(mount)
}
