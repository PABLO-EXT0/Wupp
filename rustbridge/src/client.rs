use std::path::Path;
use std::sync::atomic::Ordering;
use std::sync::Arc;
use std::time::Duration;

use serde::Deserialize;
use whatsapp_rust::bot::Bot;
use whatsapp_rust::features::{PresencePolicy, PresenceStatus};
use whatsapp_rust::pair_code::PairCodeOptions;
use whatsapp_rust::runtime_impl::TokioRuntime;
use whatsapp_rust::store::{SqliteDatabase, SqliteDatabaseConfig};
use whatsapp_rust::wacore::client_profile::ClientProfile;
use whatsapp_rust::wacore::store::DevicePropsOverride;
use whatsapp_rust::waproto::whatsapp::device_props::{AppVersion, PlatformType};
use whatsapp_rust::AndroidCompanionConfig;

use crate::android_http::AndroidNativeHttpClient;
use crate::events::handle_sdk_event;
use crate::jid_helpers::canonical_jid_str;
use crate::meta_db::init_storage;
use crate::runtime::{now_secs, BridgeRuntime};

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct AndroidCompanionFileConfig {
    #[serde(default)]
    enabled: bool,
    app_version: [u32; 4],
    os_version: String,
    os_build_number: String,
    manufacturer: String,
    device: String,
    phone_id: String,
    #[serde(default = "default_lang")]
    locale_language: String,
    #[serde(default = "default_country")]
    locale_country: String,
    #[serde(default)]
    mcc: Option<String>,
    #[serde(default)]
    mnc: Option<String>,
}

fn default_lang() -> String {
    "en".to_string()
}

fn default_country() -> String {
    "US".to_string()
}

fn load_android_companion_config(files_dir: &str) -> Option<AndroidCompanionConfig> {
    let path = Path::new(files_dir).join("android_companion_mode.json");
    let raw = std::fs::read_to_string(&path).ok()?;
    let parsed: AndroidCompanionFileConfig = serde_json::from_str(&raw).ok()?;
    if !parsed.enabled || parsed.phone_id.trim().is_empty() {
        return None;
    }
    let [p, s, t, q] = parsed.app_version;
    let mut cfg = AndroidCompanionConfig::new(
        (p, s, t, q),
        parsed.os_version,
        parsed.os_build_number,
        parsed.manufacturer,
        parsed.device,
        parsed.phone_id,
    )
    .with_locale(parsed.locale_language, parsed.locale_country);
    if let (Some(mcc), Some(mnc)) = (parsed.mcc, parsed.mnc) {
        let mcc = mcc.trim();
        let mnc = mnc.trim();
        if mcc.len() == 3
            && (2..=3).contains(&mnc.len())
            && mcc.bytes().all(|b| b.is_ascii_digit())
            && mnc.bytes().all(|b| b.is_ascii_digit())
        {
            cfg = cfg.with_mcc_mnc(mcc, mnc);
        }
    }
    Some(cfg)
}

/// Opens `filesDir/wa_rust.db`, initializes bridge metadata tables, builds the WhatsApp
/// `Bot` (Web companion by default, or native Android companion over raw TCP when
/// `android_companion_mode.json` is enabled), and spawns the background event/socket loop.
pub async fn init_client(runtime: Arc<BridgeRuntime>, files_dir: String) -> Result<(), String> {
    if runtime.client_arc().is_some() {
        return Ok(());
    }

    *runtime.files_dir.write().unwrap_or_else(|e| e.into_inner()) = files_dir.clone();

    let db_path = Path::new(&files_dir).join("wa_rust.db");
    let db_url = db_path.to_string_lossy().into_owned();
    let db = SqliteDatabase::open(&db_url, SqliteDatabaseConfig::default().with_read_pool_size(1))
        .await
        .map_err(|e| format!("failed to open SQLite store {db_url}: {e}"))?;

    let backend = db.store(1);
    let shared = backend.shared();

    init_storage(&files_dir, &shared).await?;
    *runtime.shared_db.write().unwrap_or_else(|e| e.into_inner()) = Some(shared);

    let android_companion = load_android_companion_config(&files_dir);
    let use_android_http = android_companion.is_some() && runtime.has_http_bridge_class();
    let rt_events = Arc::clone(&runtime);
    let bot = if let Some(ref cfg) = android_companion {
        let tcp_factory = cfg
            .build_tcp_transport_factory(Arc::new(TokioRuntime))
            .map_err(|e| format!("failed to configure native TCP transport: {e}"))?;
        let base_builder = Bot::builder()
            .with_backend(backend)
            .with_presence_policy(PresencePolicy::Manual)
            .with_transport_factory_arc(tcp_factory)
            .with_android_companion(cfg)
            .map_err(|e| format!("failed to configure Android companion profile: {e}"))?;
        if use_android_http {
            base_builder
                .with_http_client(AndroidNativeHttpClient::new(Arc::clone(&runtime)))
                .on_event(move |event, client| {
                    let rt_clone = Arc::clone(&rt_events);
                    async move {
                        handle_sdk_event(rt_clone, event, client).await;
                    }
                })
                .build()
                .await
                .map_err(|e| format!("failed to build Android companion bot: {e}"))?
        } else {
            base_builder
                .on_event(move |event, client| {
                    let rt_clone = Arc::clone(&rt_events);
                    async move {
                        handle_sdk_event(rt_clone, event, client).await;
                    }
                })
                .build()
                .await
                .map_err(|e| format!("failed to build Android companion bot: {e}"))?
        }
    } else {
        let mut device_os_ver = AppVersion::default();
        device_os_ver.primary = Some(10);
        device_os_ver.secondary = Some(0);
        device_os_ver.tertiary = Some(0);
        Bot::builder()
            .with_backend(backend)
            .with_presence_policy(PresencePolicy::Manual)
            .with_device_props(
                DevicePropsOverride::new()
                    .with_os("Windows")
                    .with_version(device_os_ver)
                    .with_platform_type(PlatformType::CHROME),
            )
            .on_event(move |event, client| {
                let rt_clone = Arc::clone(&rt_events);
                async move {
                    handle_sdk_event(rt_clone, event, client).await;
                }
            })
            .build()
            .await
            .map_err(|e| format!("failed to build whatsapp bot: {e}"))?
    };

    let client = bot.client();
    let snap = client.persistence_manager().get_device_snapshot();
    let is_logged_in = snap.pn.is_some() || snap.lid.is_some();
    let device_slot = snap.pn.as_ref().map(|j| j.device).unwrap_or(0);
    if let Some(ref cfg) = android_companion {
        let media_ua = cfg.media_user_agent();
        *runtime
            .android_media_ua
            .write()
            .unwrap_or_else(|e| e.into_inner()) = Some(media_ua.clone());
        let (p, s, t, q) = cfg.app_version;
        let phone_id_prefix: String = cfg.phone_id.chars().take(8).collect();
        let mcc = cfg.mcc.as_deref().unwrap_or("000");
        let mnc = cfg.mnc.as_deref().unwrap_or("000");
        let http_stack = if use_android_http { "ANDROID_BORINGSSL" } else { "RUSTLS_FALLBACK" };
        runtime.emit_log(format!(
            "[EXP-DIAG] INIT mode=ANDROID_COMPANION_TCP host={}:{}|{} version={p}.{s}.{t}.{q} os=Android/{} build={} device={}/{} mcc={mcc} mnc={mnc} http={http_stack} phoneId={phone_id_prefix}... mediaUA={media_ua} loggedIn={is_logged_in} deviceSlot={device_slot}",
            cfg.tcp_host,
            cfg.tcp_port_primary,
            cfg.tcp_port_fallback,
            cfg.os_version,
            cfg.os_build_number,
            cfg.manufacturer,
            cfg.device,
        ));
    } else {
        *runtime
            .android_media_ua
            .write()
            .unwrap_or_else(|e| e.into_inner()) = None;
        let mut profile = ClientProfile::web();
        profile.os_version = "10.0.0".to_string();
        client.set_client_profile(profile).await;
        runtime.emit_log(format!(
            "[EXP-DIAG] INIT mode=WEB_COMPANION_WS loggedIn={is_logged_in} deviceSlot={device_slot}"
        ));
    }
    runtime.logged_in.store(is_logged_in, Ordering::SeqCst);
    let own_jid = snap
        .pn
        .as_ref()
        .map(|j| canonical_jid_str(&j.to_string()))
        .or_else(|| snap.lid.as_ref().map(|j| canonical_jid_str(&j.to_string())))
        .unwrap_or_default();

    runtime.shutting_down.store(false, Ordering::SeqCst);
    *runtime.client.write().unwrap_or_else(|e| e.into_inner()) = Some(Arc::clone(&client));

    let handle = bot.spawn();

    let rt_watch = Arc::clone(&runtime);
    let join_handle = runtime.rt.spawn(async move {
        let reason = handle.await;
        rt_watch.connected.store(false, Ordering::SeqCst);
        rt_watch.emit_log(&format!("Bot runner exited: {reason:?}"));
    });

    *runtime.bot_abort.write().unwrap_or_else(|e| e.into_inner()) = Some(join_handle.abort_handle());
    runtime.emit_json(
        "ENGINE_READY",
        serde_json::json!({
            "ready": true,
            "isLoggedIn": is_logged_in,
            "ownJid": own_jid,
        }),
    );
    runtime.emit_log("Rust whatsapp-rust client initialized");
    Ok(())
}

pub async fn connect_client(runtime: &BridgeRuntime) -> Result<(), String> {
    if runtime.terminal_stop.load(Ordering::Acquire) {
        return Err("session halted by server verdict — re-link or update client".into());
    }
    let until = runtime.rate_limit_until_unix.load(Ordering::Acquire);
    if until > 0 && now_secs() < until {
        return Err("rate limited — waiting out server backoff".into());
    }
    let client = runtime
        .client_arc()
        .ok_or_else(|| "client not initialized".to_string())?;
    client.resume();
    if !client.is_socket_connected() {
        client.reconnect_immediately().await;
    }
    Ok(())
}

pub async fn disconnect_client(runtime: &BridgeRuntime) {
    if let Some(client) = runtime.client_arc() {
        client.pause().await;
    }
    runtime.connected.store(false, Ordering::SeqCst);
}

/// Cleanly halts the active account's Bot loop and releases SQLite handles so another account
/// directory can be opened inside the same process without restarting the app.
pub async fn shutdown_client(runtime: &BridgeRuntime) {
    runtime.shutting_down.store(true, Ordering::SeqCst);
    if let Some(abort) = runtime
        .bot_abort
        .write()
        .unwrap_or_else(|e| e.into_inner())
        .take()
    {
        abort.abort();
    }
    if let Some(client) = runtime
        .client
        .write()
        .unwrap_or_else(|e| e.into_inner())
        .take()
    {
        let _ = tokio::time::timeout(Duration::from_secs(2), client.shutdown()).await;
    }
    let _ = runtime
        .shared_db
        .write()
        .unwrap_or_else(|e| e.into_inner())
        .take();
    *runtime.files_dir.write().unwrap_or_else(|e| e.into_inner()) = String::new();
    runtime.voip.clear_all();
    runtime.connected.store(false, Ordering::SeqCst);
    runtime.logged_in.store(false, Ordering::SeqCst);
    runtime.terminal_stop.store(false, Ordering::SeqCst);
    runtime.rate_limit_until_unix.store(0, Ordering::SeqCst);
    runtime.contact_sync_active.store(false, Ordering::SeqCst);
    runtime.last_sync_unix.store(0, Ordering::SeqCst);
    runtime.last_verify_unix.store(0, Ordering::SeqCst);
    runtime
        .download_inflight
        .lock()
        .unwrap_or_else(|e| e.into_inner())
        .clear();
    runtime
        .wanted_media_ids
        .lock()
        .unwrap_or_else(|e| e.into_inner())
        .clear();
    runtime
        .peer_media_req_ms
        .lock()
        .unwrap_or_else(|e| e.into_inner())
        .clear();
    runtime
        .chat_ephemeral
        .write()
        .unwrap_or_else(|e| e.into_inner())
        .clear();
    runtime
        .chat_auto_dl
        .write()
        .unwrap_or_else(|e| e.into_inner())
        .clear();
    *runtime
        .android_media_ua
        .write()
        .unwrap_or_else(|e| e.into_inner()) = None;
}

pub async fn reset_socket(runtime: &BridgeRuntime) {
    if runtime.terminal_stop.load(Ordering::Acquire) {
        return;
    }
    let until = runtime.rate_limit_until_unix.load(Ordering::Acquire);
    if until > 0 && now_secs() < until {
        return;
    }
    if let Some(client) = runtime.client_arc() {
        if client.is_socket_connected() {
            return;
        }
        client.resume();
        client.reconnect_immediately().await;
    }
}

pub async fn set_ghost_presence(runtime: &BridgeRuntime, enabled: bool) {
    runtime.ghost_presence.store(enabled, Ordering::SeqCst);
    if !runtime.connected.load(Ordering::Relaxed) {
        return;
    }
    if let Some(client) = runtime.client_arc() {
        let status = if enabled {
            PresenceStatus::Unavailable
        } else {
            PresenceStatus::Available
        };
        let _ = client.presence().set(status).await;
    }
}

pub fn is_logged_in(runtime: &BridgeRuntime) -> bool {
    if let Some(client) = runtime.client_arc() {
        let snap = client.persistence_manager().get_device_snapshot();
        snap.pn.is_some() || snap.lid.is_some()
    } else {
        false
    }
}

pub fn is_connected(runtime: &BridgeRuntime) -> bool {
    runtime
        .client_arc()
        .is_some_and(|c| c.is_socket_connected() || runtime.connected.load(Ordering::Relaxed))
}

pub fn get_own_jid(runtime: &BridgeRuntime) -> String {
    let Some(client) = runtime.client_arc() else {
        return String::new();
    };
    let snap = client.persistence_manager().get_device_snapshot();
    snap.pn
        .as_ref()
        .map(|j| canonical_jid_str(&j.to_string()))
        .or_else(|| snap.lid.as_ref().map(|j| canonical_jid_str(&j.to_string())))
        .unwrap_or_default()
}

pub async fn pair_with_phone_number(runtime: &BridgeRuntime, phone: &str) -> Result<String, String> {
    if runtime
        .android_media_ua
        .read()
        .unwrap_or_else(|e| e.into_inner())
        .is_some()
    {
        return Err(
            "Phone-number pairing uses Web Chrome headers and is disabled in Android Native Companion mode. Link via QR code instead."
                .to_string(),
        );
    }
    runtime.terminal_stop.store(false, Ordering::SeqCst);
    runtime.rate_limit_until_unix.store(0, Ordering::SeqCst);
    let client = runtime
        .client_arc()
        .ok_or_else(|| "client not initialized".to_string())?;
    let digits: String = phone.chars().filter(|c| c.is_ascii_digit()).collect();
    if digits.len() < 7 {
        return Err("invalid phone number".to_string());
    }
    let opts = PairCodeOptions {
        phone_number: digits,
        show_push_notification: true,
        custom_code: None,
        ..Default::default()
    };
    client
        .pair_with_code(opts)
        .await
        .map_err(|e| format!("pair_with_code failed: {e}"))
}
