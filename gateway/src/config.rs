use serde::Deserialize;

#[derive(Debug, Clone, Deserialize)]
pub struct Config {
    pub listen: String,
    #[serde(default)]
    pub public_url: String,
    #[serde(default = "default_timeout")]
    pub connection_timeout_seconds: u64,
    #[serde(default = "default_idle")]
    pub idle_timeout_seconds: u64,
    #[serde(default = "default_per_user")]
    pub max_connections_per_user: usize,
    #[serde(default = "default_global")]
    pub max_global_connections: usize,
    #[serde(default = "default_frame")]
    pub max_frame_bytes: usize,
    #[serde(default = "default_buffer")]
    pub max_buffered_bytes: usize,
    #[serde(default)]
    pub auth_tokens: Vec<String>,
    #[serde(default)]
    pub destination_allowlist: Vec<String>,
}

fn default_timeout() -> u64 { 15 }
fn default_idle() -> u64 { 300 }
fn default_per_user() -> usize { 8 }
fn default_global() -> usize { 1000 }
fn default_frame() -> usize { 65536 }
fn default_buffer() -> usize { 4194304 }

impl Config {
    pub fn load(path: &str) -> anyhow::Result<Self> {
        let text = std::fs::read_to_string(path)?;
        Ok(toml::from_str(&text)?)
    }
}
