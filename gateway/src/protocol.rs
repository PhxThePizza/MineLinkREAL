use serde::{Deserialize, Serialize};

pub const PROTOCOL_VERSION: u8 = 1;

#[derive(Debug, Deserialize)]
pub struct InitMessage {
    pub v: u8,
    #[serde(rename = "type")]
    pub kind: String,
    pub host: String,
    pub port: u16,
    #[serde(default)]
    pub auth: Option<String>,
}

#[derive(Debug, Serialize)]
#[serde(tag = "type", rename_all = "snake_case")]
pub enum ServerMessage {
    Connected { v: u8 },
    Error { v: u8, code: &'static str, message: &'static str },
    Heartbeat { v: u8 },
    Close { v: u8, reason: &'static str },
}

#[derive(Debug, Serialize, Deserialize)]
pub struct Heartbeat<'a> {
    pub v: u8,
    #[serde(rename = "type")]
    pub kind: &'a str,
}
