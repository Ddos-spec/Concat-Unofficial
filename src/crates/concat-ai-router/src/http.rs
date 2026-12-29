//! Shared bounded transport for explicitly authorized cloud jobs.
use serde_json::Value;
use std::{io::Read, time::Duration};

/// Provider failures contain no response bodies, URLs, prompts or credentials.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum CloudError {
    /// Invalid request or missing credential.
    Invalid(&'static str),
    /// The server returned a non-success status.
    Status(u16),
    /// A transport failure may have happened after the provider accepted work.
    Transport,
    /// Invalid or oversized provider response.
    Response(&'static str),
    /// The user cancelled the operation.
    Cancelled,
    /// The deadline elapsed.
    Deadline,
    /// Local cache or spend ledger rejected the operation.
    Local(&'static str),
}

impl std::fmt::Display for CloudError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::Invalid(s) | Self::Response(s) | Self::Local(s) => f.write_str(s),
            Self::Status(code) => write!(f, "provider HTTP {code}"),
            Self::Transport => f.write_str("provider transport failed; request acceptance unknown"),
            Self::Cancelled => f.write_str("operation cancelled"),
            Self::Deadline => f.write_str("provider deadline exceeded"),
        }
    }
}
impl std::error::Error for CloudError {}

pub(crate) fn agent() -> ureq::Agent {
    ureq::AgentBuilder::new()
        .redirects(0)
        .timeout_connect(Duration::from_secs(10))
        .timeout_read(Duration::from_secs(20))
        .timeout_write(Duration::from_secs(20))
        .timeout(Duration::from_secs(45))
        .build()
}
pub(crate) fn key_valid(key: &str) -> bool {
    !key.is_empty() && key.len() <= 4096 && key.bytes().all(|b| b.is_ascii_graphic())
}
pub(crate) fn response(result: Result<ureq::Response, ureq::Error>) -> Result<Value, CloudError> {
    let response = match result {
        Ok(r) => r,
        Err(ureq::Error::Status(code, _)) => return Err(CloudError::Status(code)),
        Err(_) => return Err(CloudError::Transport),
    };
    if !(200..300).contains(&response.status()) {
        return Err(CloudError::Status(response.status()));
    }
    const MAX: u64 = 8 * 1024 * 1024;
    let mut body = Vec::new();
    response
        .into_reader()
        .take(MAX + 1)
        .read_to_end(&mut body)
        .map_err(|_| CloudError::Transport)?;
    if body.len() as u64 > MAX {
        return Err(CloudError::Response("provider response exceeds 8 MiB"));
    }
    serde_json::from_slice(&body)
        .map_err(|_| CloudError::Response("provider returned invalid JSON"))
}

pub(crate) fn pause(
    cancel: &std::sync::atomic::AtomicBool,
    until: std::time::Instant,
    duration: Duration,
) -> Result<(), CloudError> {
    let wake = std::time::Instant::now()
        .checked_add(duration)
        .ok_or(CloudError::Deadline)?;
    loop {
        if cancel.load(std::sync::atomic::Ordering::Acquire) {
            return Err(CloudError::Cancelled);
        }
        let now = std::time::Instant::now();
        if now >= until {
            return Err(CloudError::Deadline);
        }
        if now >= wake {
            return Ok(());
        }
        std::thread::sleep(
            (wake - now)
                .min(until - now)
                .min(Duration::from_millis(100)),
        );
    }
}
