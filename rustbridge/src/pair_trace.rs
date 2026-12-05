//! Pairing trace for View Once (native Android) links, for the 516 investigation.
//!
//! While a native link is being set up, every stanza sent and received on that
//! connection is written to the diagnostics log as its shape only: tags, a few
//! safe attribute values, child tags and byte sizes. Phone numbers, JIDs, IDs,
//! keys and message content are never logged. The trace also lists which login
//! fields Wupp tells WhatsApp, so a refused link can be compared field by field
//! with what the official app sends.
//!
//! Only local logging: this adds nothing on the wire.

use std::fmt::Write as _;
use std::sync::{Arc, Mutex, OnceLock};
use std::time::{Duration, Instant};

use whatsapp_rust::client::Client;
use whatsapp_rust::wacore_binary::marshal::unmarshal_packed_ref;
use whatsapp_rust::wacore_binary::node::ValueRef;
use whatsapp_rust::wacore_binary::{NodeContentRef, NodeRef};
use whatsapp_rust::waproto::whatsapp as wa;
use whatsapp_rust::{RawNodeLease, SentFrameLease};

use crate::runtime::BridgeRuntime;

/// Stops on its own after this long, in case neither login nor logout arrives.
const MAX_TRACE: Duration = Duration::from_secs(180);
const MAX_DEPTH: usize = 4;
const MAX_CHILDREN: usize = 12;
/// Attribute values that say what kind of stanza it is, and nothing about who.
const SAFE_ATTRS: &[&str] = &["type", "code", "xmlns", "class", "reason", "edit", "count", "v", "kind"];

struct Trace {
    started: Instant,
    _rx: RawNodeLease,
    _tx: SentFrameLease,
}

fn slot() -> &'static Mutex<Option<Trace>> {
    static SLOT: OnceLock<Mutex<Option<Trace>>> = OnceLock::new();
    SLOT.get_or_init(|| Mutex::new(None))
}

fn log(line: impl AsRef<str>) {
    if let Some(rt) = BridgeRuntime::get() {
        rt.emit_log(format!("[PAIRTRACE] {}", line.as_ref()));
    }
}

/// Starts tracing this client's stanzas. Call before the bot connects.
pub fn start(client: &Arc<Client>) {
    let trace = Trace {
        started: Instant::now(),
        _rx: client.acquire_raw_node_forwarding(),
        _tx: client.acquire_sent_frame_forwarding(),
    };
    *slot().lock().unwrap_or_else(|e| e.into_inner()) = Some(trace);
    log("start");
}

/// Stops tracing (login finished, logged out, or shut down).
pub fn stop(why: &str) {
    let ended = slot().lock().unwrap_or_else(|e| e.into_inner()).take();
    if let Some(t) = ended {
        log(format!("+{}ms stop reason={why}", t.started.elapsed().as_millis()));
    }
}

fn elapsed_ms() -> Option<u128> {
    let mut guard = slot().lock().unwrap_or_else(|e| e.into_inner());
    let started = guard.as_ref()?.started;
    let elapsed = started.elapsed();
    if elapsed > MAX_TRACE {
        *guard = None;
        drop(guard);
        log("stop reason=timeout");
        return None;
    }
    Some(elapsed.as_millis())
}

pub fn on_received(node: &NodeRef<'_>) {
    if let Some(ms) = elapsed_ms() {
        log(format!("+{ms}ms rx {}", describe(node)));
    }
}

pub fn on_sent(plaintext: &[u8]) {
    let Some(ms) = elapsed_ms() else { return };
    match unmarshal_packed_ref(plaintext) {
        Ok(node) => log(format!("+{ms}ms tx {}", describe(&node))),
        Err(_) => log(format!("+{ms}ms tx <undecoded bytes={}>", plaintext.len())),
    }
}

/// One stanza as `<tag type=result id=#8 <child bytes=151>>`: tags and safe values only.
pub fn describe(node: &NodeRef<'_>) -> String {
    let mut out = String::new();
    write_node(&mut out, node, 0);
    out
}

fn write_node(out: &mut String, node: &NodeRef<'_>, depth: usize) {
    let _ = write!(out, "<{}", clean(node.tag()));
    for (key, value) in node.attrs_iter() {
        let key: &str = key.as_ref();
        match value {
            ValueRef::Jid(jid) => {
                let _ = write!(out, " {}=jid@{}", clean(key), clean(&jid.server.to_string()));
            }
            ValueRef::String(text) => {
                let text: &str = text.as_ref();
                if SAFE_ATTRS.contains(&key) && text.len() <= 24 {
                    let _ = write!(out, " {}={}", clean(key), clean(text));
                } else {
                    let _ = write!(out, " {}=#{}", clean(key), text.len());
                }
            }
        }
    }
    match node.content.as_ref() {
        None => {}
        Some(NodeContentRef::Bytes(bytes)) => {
            let _ = write!(out, " bytes={}", bytes.len());
        }
        Some(NodeContentRef::String(text)) => {
            let text: &str = text.as_ref();
            let _ = write!(out, " text=#{}", text.len());
        }
        Some(NodeContentRef::Nodes(children)) => {
            if depth >= MAX_DEPTH {
                let _ = write!(out, " children={}", children.len());
            } else {
                for child in children.iter().take(MAX_CHILDREN) {
                    out.push(' ');
                    write_node(out, child, depth + 1);
                }
                if children.len() > MAX_CHILDREN {
                    let _ = write!(out, " +{} more", children.len() - MAX_CHILDREN);
                }
            }
        }
    }
    out.push('>');
}

/// Tags and keys come from the protocol, but keep the log one clean line.
fn clean(text: &str) -> String {
    text.chars()
        .filter(|c| c.is_ascii_alphanumeric() || matches!(c, '-' | '_' | ':' | '.' | '@'))
        .take(40)
        .collect()
}

/// Which login fields the pairing hello carries. Values only for fields that
/// describe the app or the phone model, never for IDs or keys.
pub fn describe_payload(payload: &wa::ClientPayload) -> String {
    fn has<T>(value: &Option<T>) -> &'static str {
        if value.is_some() { "set" } else { "-" }
    }
    let mut out = String::new();
    let ua = payload.user_agent.as_option();
    if let Some(ua) = ua {
        let v = ua.app_version.as_option();
        let _ = write!(
            out,
            "ua.platform={:?} ua.version={}.{}.{}.{} ua.os={:?} ua.build={:?} ua.manufacturer={:?} ua.device={:?} ua.board={:?} ua.mcc={} ua.mnc={} ua.locale={:?}-{:?} ua.phoneId={} ua.releaseChannel={:?} ua.deviceType={:?} ua.distribution={:?} ua.expId={} ua.modelType={:?}",
            ua.platform,
            v.and_then(|v| v.primary).unwrap_or(0),
            v.and_then(|v| v.secondary).unwrap_or(0),
            v.and_then(|v| v.tertiary).unwrap_or(0),
            v.and_then(|v| v.quaternary).unwrap_or(0),
            ua.os_version,
            ua.os_build_number,
            ua.manufacturer,
            ua.device,
            ua.device_board,
            has(&ua.mcc),
            has(&ua.mnc),
            ua.locale_language_iso6391,
            ua.locale_country_iso31661_alpha2,
            has(&ua.phone_id),
            ua.release_channel,
            ua.device_type,
            ua.distribution_channel,
            has(&ua.device_exp_id),
            ua.device_model_type,
        );
    } else {
        out.push_str("ua=-");
    }
    let _ = write!(
        out,
        " web={} username={} device={:?} passive={:?} pull={:?} pushName={} sessionId={} shortConnect={:?} connectType={:?} connectReason={:?} attempts={:?} lc={:?} oc={:?} product={:?} yearClass={:?} memClass={:?} dns={} anon={:?} seq={:?} lidMigrated={:?} paaLink={:?}",
        if payload.web_info.is_unset() { "-" } else { "set" },
        has(&payload.username),
        payload.device,
        payload.passive,
        payload.pull,
        has(&payload.push_name),
        has(&payload.session_id),
        payload.short_connect,
        payload.connect_type,
        payload.connect_reason,
        payload.connect_attempt_count,
        payload.lc,
        payload.oc,
        payload.product,
        payload.year_class,
        payload.mem_class,
        if payload.dns_source.is_unset() { "-" } else { "set" },
        payload.traffic_anonymization,
        payload.connection_sequence_info,
        payload.lid_db_migrated,
        payload.paa_link,
    );
    if let Some(reg) = payload.device_pairing_data.as_option() {
        let len = |v: &Option<Vec<u8>>| v.as_ref().map_or(0, Vec::len);
        let _ = write!(
            out,
            " reg.regId={}B reg.keyType={}B reg.ident={}B reg.skeyId={}B reg.skeyVal={}B reg.skeySig={}B reg.buildHash={}",
            len(&reg.e_regid),
            len(&reg.e_keytype),
            len(&reg.e_ident),
            len(&reg.e_skey_id),
            len(&reg.e_skey_val),
            len(&reg.e_skey_sig),
            reg.build_hash.as_ref().map_or_else(|| "-".to_string(), |h| format!("{}B:{}", h.len(), hex(h))),
        );
        match reg
            .device_props
            .as_ref()
            .map(|b| whatsapp_rust::waproto::codec::device_props_decode(b))
        {
            Some(Ok(props)) => {
                let v = props.version.as_option();
                let _ = write!(
                    out,
                    " props.os={:?} props.version={}.{}.{}.{} props.platform={:?} props.fullSync={:?} props.historyConfig={}",
                    props.os,
                    v.and_then(|v| v.primary).unwrap_or(0),
                    v.and_then(|v| v.secondary).unwrap_or(0),
                    v.and_then(|v| v.tertiary).unwrap_or(0),
                    v.and_then(|v| v.quaternary).unwrap_or(0),
                    props.platform_type,
                    props.require_full_sync,
                    if props.history_sync_config.is_unset() { "-" } else { "set" },
                );
            }
            Some(Err(_)) => out.push_str(" props=undecodable"),
            None => out.push_str(" props=-"),
        }
    } else {
        out.push_str(" reg=-");
    }
    out
}

/// The build hash is a hash of the public app version, so it's safe to show.
fn hex(bytes: &[u8]) -> String {
    bytes.iter().map(|b| format!("{b:02x}")).collect()
}

pub fn log_payload(payload: &wa::ClientPayload) {
    log(format!("hello {}", describe_payload(payload)));
}

#[cfg(test)]
mod tests {
    use super::*;
    use whatsapp_rust::wacore_binary::builder::NodeBuilder;
    use whatsapp_rust::wacore_binary::marshal::marshal;

    #[test]
    fn stanzas_show_their_shape_and_hide_who_and_what() {
        let node = NodeBuilder::new("iq")
            .attr("type", "result")
            .attr("id", "3EB0A1B2C3D4E5F6")
            .attr("to", "s.whatsapp.net")
            .children([NodeBuilder::new("pair-device-sign")
                .children([NodeBuilder::new("device-identity")
                    .attr("key-index", "7")
                    .bytes(vec![1u8; 151])
                    .build()])
                .build()])
            .build();
        let bytes = marshal(&node).unwrap();
        let parsed = unmarshal_packed_ref(&bytes).unwrap();
        let line = describe(&parsed);
        assert!(line.starts_with("<iq type=result id=#16"), "{line}");
        assert!(line.contains("<pair-device-sign <device-identity key-index=#1 bytes=151>>"), "{line}");
        assert!(!line.contains("3EB0A1B2"), "{line}");
    }

    #[test]
    fn hello_lists_fields_without_ids_or_keys() {
        let mut payload = wa::ClientPayload::default();
        payload.username = Some(15_550_001_111);
        payload.passive = Some(false);
        let mut ua = wa::client_payload::UserAgent::default();
        ua.phone_id = Some("fe6e86e0-secret".into());
        ua.manufacturer = Some("Google".into());
        payload.user_agent = whatsapp_rust::waproto::protobuf::MessageField::some(ua);
        let mut reg = wa::client_payload::DevicePairingRegistrationData::default();
        reg.e_ident = Some(vec![9; 32]);
        reg.build_hash = Some(vec![0xab; 24]);
        payload.device_pairing_data = whatsapp_rust::waproto::protobuf::MessageField::some(reg);
        let line = describe_payload(&payload);
        assert!(line.contains("ua.phoneId=set"), "{line}");
        assert!(line.contains("username=set"), "{line}");
        assert!(line.contains("reg.ident=32B"), "{line}");
        assert!(line.contains("reg.buildHash=24B:abab"), "{line}");
        assert!(!line.contains("15550001111") && !line.contains("secret"), "{line}");
    }
}
