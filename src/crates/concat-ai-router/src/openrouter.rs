//! Structured text inference with explicit configured model tiers.
//! Call on a worker. A cache hit is validated before use and spends nothing.
use crate::{
    budget::{MicroUsd, SpendBudget},
    cache::{CacheKey, ResultCache},
    http::{self, CloudError},
};
use serde_json::{Value, json};
use std::{
    sync::atomic::{AtomicBool, Ordering},
    time::{Duration, Instant},
};

/// Supported strict-schema text tasks.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum TextTask {
    /// Translate a batch of indexed subtitle lines; timestamps stay local.
    Translate,
    /// Create a list of narrated storyboard slots.
    Storyboard,
}

impl TextTask {
    /// Fixed task-specific maximum output token budget.
    pub fn max_tokens(self) -> u32 {
        match self {
            Self::Translate => 2048,
            Self::Storyboard => 4096,
        }
    }
    fn name(self) -> &'static str {
        match self {
            Self::Translate => "subtitle_translation",
            Self::Storyboard => "storyboard",
        }
    }
    fn schema(self) -> Value {
        let item = match self {
            Self::Translate => json!({"type":"object","additionalProperties":false,
                "properties":{"index":{"type":"integer"},"text":{"type":"string"}},
                "required":["index","text"]}),
            Self::Storyboard => json!({"type":"object","additionalProperties":false,
                "properties":{"narration":{"type":"string"},"visual":{"type":"string"},"seconds":{"type":"number"}},
                "required":["narration","visual","seconds"]}),
        };
        json!({"type":"object","additionalProperties":false,
            "properties":{"items":{"type":"array","items":item}},"required":["items"]})
    }
    /// Validate content beyond the remote JSON schema, including sequence length.
    pub fn validate(self, output: &Value, expected_count: Option<usize>) -> Result<(), CloudError> {
        let invalid = CloudError::Response("structured output failed task validation");
        let obj = output
            .as_object()
            .filter(|o| o.len() == 1)
            .ok_or(invalid.clone())?;
        let items = obj
            .get("items")
            .and_then(Value::as_array)
            .ok_or(invalid.clone())?;
        if items.is_empty() || items.len() > 128 || expected_count.is_some_and(|n| n != items.len())
        {
            return Err(invalid);
        }
        let text = |v: &Value, name: &str| {
            v.get(name)
                .and_then(Value::as_str)
                .is_some_and(|s| !s.trim().is_empty() && s.len() <= 16_384)
        };
        for (i, item) in items.iter().enumerate() {
            let count = item.as_object().map(|o| o.len()).ok_or(invalid.clone())?;
            match self {
                Self::Translate
                    if count == 2
                        && item.get("index").and_then(Value::as_u64) == Some(i as u64)
                        && text(item, "text") => {}
                Self::Storyboard
                    if count == 3
                        && text(item, "narration")
                        && text(item, "visual")
                        && item
                            .get("seconds")
                            .and_then(Value::as_f64)
                            .is_some_and(|s| (0.25..=60.0).contains(&s)) => {}
                _ => return Err(invalid),
            }
        }
        Ok(())
    }
}

/// Model lists are explicitly configured rather than shipping stale model IDs.
#[derive(Clone, Debug, Default)]
pub struct TextModels {
    /// Ordered lower-cost models supporting strict structured output.
    pub micro: Vec<String>,
    /// Ordered reasoning models supporting strict structured output.
    pub frontier: Vec<String>,
}

/// Build the exact strict request, allowing providers only when they support its parameters.
pub fn payload(
    task: TextTask,
    models: &TextModels,
    system: &str,
    user: &str,
) -> Result<Value, CloudError> {
    let selected = match task {
        TextTask::Translate => &models.micro,
        TextTask::Storyboard => &models.frontier,
    };
    if selected.is_empty()
        || selected.len() > 4
        || selected.iter().any(|m| {
            m.is_empty()
                || m.len() > 256
                || !m.contains('/')
                || !m
                    .bytes()
                    .all(|b| b.is_ascii_alphanumeric() || b"/-_.:".contains(&b))
        })
        || system.is_empty()
        || user.is_empty()
        || system.len() > 32_768
        || user.len() > 128 * 1024
    {
        return Err(CloudError::Invalid("invalid model tier or prompt size"));
    }
    Ok(
        json!({"model":selected[0], "models":selected, "route":"fallback",
        "provider":{"require_parameters":true},
        "messages":[{"role":"system","content":system},{"role":"user","content":user}],
        "max_tokens":task.max_tokens(),"stream":false,
        "response_format":{"type":"json_schema","json_schema":{"name":task.name(),"strict":true,"schema":task.schema()}}}),
    )
}

/// Cloud text worker using a fixed HTTPS origin and no redirects.
pub struct OpenRouter {
    agent: ureq::Agent,
}
impl Default for OpenRouter {
    fn default() -> Self {
        Self {
            agent: http::agent(),
        }
    }
}

impl OpenRouter {
    /// Execute one bounded structured request. Explicit 429/503 retries each
    /// reserve their own maximum; transport ambiguity is never replayed.
    #[allow(clippy::too_many_arguments)]
    pub fn execute(
        &self,
        key: &str,
        task: TextTask,
        models: &TextModels,
        system: &str,
        user: &str,
        expected_count: Option<usize>,
        cache: &ResultCache,
        budget: &mut SpendBudget,
        max_cost: MicroUsd,
        consent: bool,
        cancel: &AtomicBool,
    ) -> Result<Value, CloudError> {
        let body = payload(task, models, system, user)?;
        let selected = match task {
            TextTask::Translate => &models.micro,
            TextTask::Storyboard => &models.frontier,
        };
        let identity = CacheKey::new(task.name(), "openrouter", &selected[0], &body, &[0; 32]);
        if cancel.load(Ordering::Acquire) {
            return Err(CloudError::Cancelled);
        }
        if let Some(bytes) = cache
            .get(identity, 8 * 1024 * 1024)
            .map_err(|_| CloudError::Local("AI cache read failed"))?
        {
            let value = serde_json::from_slice(&bytes)
                .map_err(|_| CloudError::Response("invalid cached JSON"))?;
            task.validate(&value, expected_count)?;
            return Ok(value);
        }
        if !http::key_valid(key) {
            return Err(CloudError::Invalid("OpenRouter key is missing or invalid"));
        }
        let bytes = serde_json::to_vec(&body)
            .map_err(|_| CloudError::Invalid("request encoding failed"))?;
        let auth = format!("Bearer {key}");
        let deadline = Instant::now() + Duration::from_secs(120);
        for attempt in 0..3u32 {
            if cancel.load(Ordering::Acquire) {
                return Err(CloudError::Cancelled);
            }
            if Instant::now() >= deadline {
                return Err(CloudError::Deadline);
            }
            let reservation = budget
                .reserve(max_cost, consent)
                .map_err(|_| CloudError::Local("paid request denied by spend budget"))?;
            let response = http::response(
                self.agent
                    .post("https://openrouter.ai/api/v1/chat/completions")
                    .set("Authorization", &auth)
                    .set("Content-Type", "application/json")
                    .set(
                        "HTTP-Referer",
                        "https://github.com/Ddos-spec/Concat-Unofficial",
                    )
                    .set("X-Title", "CipCit Editor")
                    .send_bytes(&bytes),
            );
            let actual = response
                .as_ref()
                .ok()
                .and_then(|v| v.pointer("/usage/cost"))
                .and_then(Value::as_f64)
                .filter(|v| v.is_finite() && *v >= 0.0 && *v <= 1_000_000.0)
                .map(|usd| (usd * 1_000_000.0).ceil() as u64);
            budget
                .settle(reservation, actual)
                .map_err(|_| CloudError::Local("spend settlement failed"))?;
            match response {
                Ok(value) => {
                    if cancel.load(Ordering::Acquire) {
                        return Err(CloudError::Cancelled);
                    }
                    if value.get("error").is_some_and(|v| !v.is_null()) {
                        return Err(CloudError::Response("OpenRouter returned a provider error"));
                    }
                    if value
                        .pointer("/choices/0/finish_reason")
                        .and_then(Value::as_str)
                        != Some("stop")
                    {
                        return Err(CloudError::Response(
                            "structured completion did not finish normally",
                        ));
                    }
                    let content = value
                        .pointer("/choices/0/message/content")
                        .and_then(Value::as_str)
                        .ok_or(CloudError::Response("missing structured completion"))?;
                    let output = serde_json::from_str(content)
                        .map_err(|_| CloudError::Response("invalid JSON completion"))?;
                    task.validate(&output, expected_count)?;
                    let data = serde_json::to_vec(&output)
                        .map_err(|_| CloudError::Response("cannot encode structured completion"))?;
                    cache
                        .put(identity, &data)
                        .map_err(|_| CloudError::Local("AI result cache write failed"))?;
                    return Ok(output);
                }
                Err(CloudError::Status(429 | 503)) if attempt < 2 => {
                    http::pause(
                        cancel,
                        deadline,
                        Duration::from_millis(500 * (1 << attempt)),
                    )?;
                }
                Err(error) => return Err(error),
            }
        }
        Err(CloudError::Deadline)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn schema_and_tier_are_explicit() {
        let models = TextModels {
            micro: vec!["owner/micro".into()],
            frontier: vec!["owner/frontier".into()],
        };
        let v = payload(TextTask::Translate, &models, "Translate", "caption").unwrap();
        assert_eq!(v["model"], "owner/micro");
        assert_eq!(v["response_format"]["json_schema"]["strict"], true);
        assert_eq!(v["provider"]["require_parameters"], true);
        assert_eq!(v["route"], "fallback");
    }
    #[test]
    fn rejects_missing_extra_reordered_or_invalid_values() {
        let task = TextTask::Translate;
        assert!(
            task.validate(&json!({"items":[{"index":0,"text":"halo"}]}), Some(1))
                .is_ok()
        );
        for bad in [
            json!({"items":[]}),
            json!({"items":[{"index":1,"text":"halo"}]}),
            json!({"items":[{"index":0,"text":"halo","extra":1}]}),
            json!({"items":[{"index":0,"text":5}]}),
        ] {
            assert!(task.validate(&bad, Some(1)).is_err());
        }
        assert!(
            TextTask::Storyboard
                .validate(
                    &json!({"items":[{"narration":"a","visual":"b","seconds":0}]}),
                    None
                )
                .is_err()
        );
    }
}
