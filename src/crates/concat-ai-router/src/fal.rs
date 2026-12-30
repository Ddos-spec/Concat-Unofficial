//! Fal Queue REST lifecycle. Invoke on a background worker, never a UI thread.
//! The caller supplies a configured endpoint and explicitly approved budget.
use crate::{
    budget::{MicroUsd, SpendBudget},
    http::{self, CloudError},
};
use serde_json::Value;
use std::{
    sync::atomic::{AtomicBool, Ordering},
    time::{Duration, Instant},
};
use url::Url;

const HOST: &str = "queue.fal.run";

/// A submitted job whose provider-generated URLs have been verified.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct QueueTicket {
    /// Provider request ID.
    pub request_id: String,
    status: String,
    result: String,
    cancel: String,
}

fn endpoint(model: &str) -> Result<String, CloudError> {
    if model.len() > 256
        || model.split('/').count() < 2
        || !model.split('/').all(|p| {
            !p.is_empty()
                && p != "."
                && p != ".."
                && p.bytes()
                    .all(|b| b.is_ascii_alphanumeric() || b == b'-' || b == b'_' || b == b'.')
        })
    {
        return Err(CloudError::Invalid("invalid configured fal model path"));
    }
    Ok(format!("https://{HOST}/{model}"))
}

fn ticket_url(v: &Value, key: &str, request_id: &str, suffix: &str) -> Result<String, CloudError> {
    let raw = v
        .get(key)
        .and_then(Value::as_str)
        .ok_or(CloudError::Response("missing queue URL"))?;
    let parsed = Url::parse(raw).map_err(|_| CloudError::Response("invalid queue URL"))?;
    let tail = format!("/requests/{request_id}{suffix}");
    if parsed.scheme() != "https"
        || parsed.host_str() != Some(HOST)
        || !parsed.username().is_empty()
        || parsed.password().is_some()
        || parsed.port().is_some()
        || parsed.fragment().is_some()
        || parsed.query().is_some()
        || !parsed.path().ends_with(&tail)
    {
        return Err(CloudError::Response(
            "queue URL is outside the trusted request path",
        ));
    }
    Ok(parsed.to_string())
}

impl QueueTicket {
    fn from_response(v: &Value) -> Result<Self, CloudError> {
        let id = v
            .get("request_id")
            .and_then(Value::as_str)
            .filter(|id| {
                !id.is_empty()
                    && id.len() <= 128
                    && id.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'-')
            })
            .ok_or(CloudError::Response("missing or invalid fal request ID"))?;
        Ok(Self {
            request_id: id.to_owned(),
            status: ticket_url(v, "status_url", id, "/status")?,
            result: ticket_url(v, "response_url", id, "")?,
            cancel: ticket_url(v, "cancel_url", id, "/cancel")?,
        })
    }
}

/// Fal client. No default credentials or hardcoded model IDs.
pub struct FalQueue {
    agent: ureq::Agent,
}

impl Default for FalQueue {
    fn default() -> Self {
        Self {
            agent: http::agent(),
        }
    }
}

impl FalQueue {
    /// Submit, poll and fetch the result on a worker. Once submitted, transport
    /// errors never resubmit the paid operation. The conservative reservation is
    /// retained when the provider does not report a verified final price.
    #[allow(clippy::too_many_arguments)]
    pub fn execute(
        &self,
        key: &str,
        model: &str,
        payload: &Value,
        budget: &mut SpendBudget,
        max_cost: MicroUsd,
        consent: bool,
        cancel: &AtomicBool,
        timeout: Duration,
    ) -> Result<Value, CloudError> {
        if !http::key_valid(key) || !payload.is_object() || timeout.is_zero() {
            return Err(CloudError::Invalid("invalid fal request configuration"));
        }
        let url = endpoint(model)?;
        let body = serde_json::to_vec(payload)
            .map_err(|_| CloudError::Invalid("cannot encode fal payload"))?;
        if body.len() > 4 * 1024 * 1024 {
            return Err(CloudError::Invalid("fal JSON payload exceeds 4 MiB"));
        }
        if cancel.load(Ordering::Acquire) {
            return Err(CloudError::Cancelled);
        }
        let deadline = Instant::now()
            .checked_add(timeout.min(Duration::from_secs(1800)))
            .ok_or(CloudError::Deadline)?;
        let reservation = budget
            .reserve(max_cost, consent)
            .map_err(|_| CloudError::Local("paid request denied by spend budget"))?;
        let auth = format!("Key {key}");
        let result = (|| {
            let submitted = http::response(
                self.agent
                    .post(&url)
                    .set("Authorization", &auth)
                    .set("Content-Type", "application/json")
                    .send_bytes(&body),
            )?;
            let ticket = QueueTicket::from_response(&submitted)?;
            let result = self.poll(&ticket, &auth, cancel, deadline);
            if result.is_err() {
                // Current fal Queue API specifies PUT, including in-progress requests.
                let _ = self
                    .agent
                    .put(&ticket.cancel)
                    .set("Authorization", &auth)
                    .call();
            }
            result
        })();
        budget
            .settle(reservation, None)
            .map_err(|_| CloudError::Local("could not settle paid reservation"))?;
        result
    }

    fn poll(
        &self,
        ticket: &QueueTicket,
        auth: &str,
        cancel: &AtomicBool,
        deadline: Instant,
    ) -> Result<Value, CloudError> {
        let mut delay_ms = 500u64;
        loop {
            if cancel.load(Ordering::Acquire) {
                return Err(CloudError::Cancelled);
            }
            if Instant::now() >= deadline {
                return Err(CloudError::Deadline);
            }
            match http::response(
                self.agent
                    .get(&ticket.status)
                    .set("Authorization", auth)
                    .call(),
            ) {
                Ok(status) => {
                    if status.get("request_id").and_then(Value::as_str)
                        != Some(ticket.request_id.as_str())
                    {
                        return Err(CloudError::Response("queue status request ID mismatch"));
                    }
                    match status.get("status").and_then(Value::as_str) {
                        Some("COMPLETED")
                            if status
                                .get("error")
                                .is_some_and(|e| !e.is_null() && e.as_str() != Some("")) =>
                        {
                            return Err(CloudError::Response("fal request failed"));
                        }
                        Some("COMPLETED") => {
                            if cancel.load(Ordering::Acquire) {
                                return Err(CloudError::Cancelled);
                            }
                            return http::response(
                                self.agent
                                    .get(&ticket.result)
                                    .set("Authorization", auth)
                                    .call(),
                            );
                        }
                        Some("IN_QUEUE" | "IN_PROGRESS") => {}
                        _ => return Err(CloudError::Response("unknown fal queue status")),
                    }
                }
                Err(CloudError::Status(429 | 500 | 502 | 503 | 504) | CloudError::Transport) => {}
                Err(error) => return Err(error),
            }
            let jitter = u64::from(
                std::time::SystemTime::now()
                    .duration_since(std::time::UNIX_EPOCH)
                    .unwrap_or_default()
                    .subsec_nanos()
                    % 201,
            );
            http::pause(cancel, deadline, Duration::from_millis(delay_ms + jitter))?;
            delay_ms = (delay_ms * 2).min(8000);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn validates_queue_origin_and_request_id() {
        let base = "https://queue.fal.run/owner/app/requests/abc";
        let mut value = serde_json::json!({"request_id":"abc","status_url":format!("{base}/status"),
            "response_url":base,"cancel_url":format!("{base}/cancel")});
        assert!(QueueTicket::from_response(&value).is_ok());
        for invalid in [
            "https://queue.fal.run.attacker.invalid/requests/abc/status",
            "https://queue.fal.run/owner/app/requests/other/status",
            "https://user@queue.fal.run/owner/app/requests/abc/status",
        ] {
            value["status_url"] = invalid.into();
            assert!(QueueTicket::from_response(&value).is_err());
        }
        assert!(endpoint("fal-ai/model/path").is_ok());
        assert!(endpoint("fal-ai/../path").is_err());
    }
}
