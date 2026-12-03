use std::path::Path;
use std::sync::Arc;

use serde::Deserialize;
use whatsapp_rust::mobile::{
    MobileAppVersion, MobileCertificateExpiryPolicy, MobileDevice, MobileEnvironment,
    MobileLoginOptions, MobileLoginProfile, MobileNoisePrologue, MobilePlatform,
    MobileSessionError, MobileTrust, RegistrationEndpoint, RegistrationIdentity, TcpEndpoint,
};
use whatsapp_rust::store::{Backend, SqliteStore};
use whatsapp_rust::transport::{RacingTransportFactory, TokioTcpTransportFactory, TransportFactory};
use whatsapp_rust::wacore::companion_reg::CompanionQrPlatform;
use whatsapp_rust::wacore::handshake::WA_CERT_PUB_KEY;
use whatsapp_rust::wacore::libsignal::protocol::KeyPair;
use whatsapp_rust::wacore::store::traits::DeviceStore;
use whatsapp_rust::wacore::store::{Device as CoreDevice, MobileDeviceKeys};
use whatsapp_rust::wacore::time::Clock;
use whatsapp_rust::wacore_binary::{token::DICT_VERSION, Server};
use whatsapp_rust::waproto::protobuf::MessageField;
use whatsapp_rust::waproto::whatsapp as wa;
use whatsapp_rust::{
    MobileCompanionSession, MobileEphemeralKeyProvider, MobileMediaHttpProfile, Runtime,
};

pub const WHATSAPP_MOBILE_TCP_HOST: &str = "g.whatsapp.net";
pub const WHATSAPP_MOBILE_TCP_PORT_PRIMARY: u16 = 443;
pub const WHATSAPP_MOBILE_TCP_PORT_FALLBACK: u16 = 5222;

/// Immutable environment identity and anchors hashed into SQLite
/// `mobile_session_binding.environment_hash`.
///
/// WARNING: Never change these constants after shipping, or existing
/// `MobileCompanionSession` stores will fail environment-binding validation.
const MOBILE_ENVIRONMENT_ID: &str = "wupp-android-companion";
const MOBILE_REGISTRATION_ENDPOINT: &str = "https://v.whatsapp.net/v2";
/// Native WhatsApp mobile registration public key (companion login makes no registration HTTP call).
const WA_MOBILE_REGISTRATION_PUB_KEY: [u8; 32] = [
    0x8e, 0x8c, 0x0f, 0x74, 0xc3, 0xeb, 0xc5, 0xd7, 0xa6, 0x86, 0x5c, 0x6c, 0x3c, 0x84, 0x38, 0x56,
    0xb0, 0x61, 0x21, 0xcc, 0xe8, 0xea, 0x77, 0x4d, 0x22, 0xfb, 0x6f, 0x12, 0x25, 0x12, 0x30, 0x2d,
];

const MAX_PROFILE_FIELD_BYTES: usize = 256;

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
    #[serde(default)]
    device_board: Option<String>,
}

fn default_lang() -> String {
    "en".to_string()
}

fn default_country() -> String {
    "US".to_string()
}

fn sanitize_optional_text(raw: &str) -> Option<String> {
    let cleaned: String = raw
        .chars()
        .filter(|ch| !ch.is_control())
        .collect::<String>()
        .trim()
        .to_string();
    if cleaned.is_empty() {
        return None;
    }
    if cleaned.len() <= MAX_PROFILE_FIELD_BYTES {
        return Some(cleaned);
    }
    let mut end = MAX_PROFILE_FIELD_BYTES;
    while end > 0 && !cleaned.is_char_boundary(end) {
        end -= 1;
    }
    let truncated = cleaned[..end].trim().to_string();
    (!truncated.is_empty()).then_some(truncated)
}

fn sanitize_required_text(raw: &str, fallback: &str) -> String {
    sanitize_optional_text(raw).unwrap_or_else(|| fallback.to_string())
}

fn sanitize_mcc_mnc(mcc: Option<&str>, mnc: Option<&str>) -> (String, String) {
    if let (Some(raw_mcc), Some(raw_mnc)) = (mcc, mnc) {
        let mcc_trim = raw_mcc.trim();
        let mnc_trim = raw_mnc.trim();
        if mcc_trim.len() == 3
            && (2..=3).contains(&mnc_trim.len())
            && mcc_trim.bytes().all(|b| b.is_ascii_digit())
            && mnc_trim.bytes().all(|b| b.is_ascii_digit())
        {
            return (mcc_trim.to_string(), format!("{mnc_trim:0>3}"));
        }
    }
    ("000".to_string(), "000".to_string())
}

fn format_android_media_ua(
    app_version: (u32, u32, u32, u32),
    os_version: &str,
    manufacturer: &str,
    device: &str,
) -> String {
    let (p, s, t, q) = app_version;
    let mfr = manufacturer.replace(' ', "_");
    let dev = device.replace(' ', "_");
    format!("WhatsApp/{p}.{s}.{t}.{q} Android/{os_version} Device/{mfr}-{dev}")
}

/// Generates a fresh Curve25519 ephemeral keypair for every Noise XX handshake attempt.
struct OsRngEphemeralKeyProvider;

impl MobileEphemeralKeyProvider for OsRngEphemeralKeyProvider {
    fn generate(&self) -> Result<KeyPair, MobileSessionError> {
        Ok(KeyPair::generate(&mut rand::rng()))
    }
}

/// Validated native Android Companion configuration loaded from
/// `filesDir/android_companion_mode.json`.
pub struct LoadedAndroidCompanion {
    pub app_version: (u32, u32, u32, u32),
    pub os_version: String,
    pub os_build_number: String,
    pub manufacturer: String,
    pub device: String,
    pub phone_id: String,
    pub mcc: String,
    pub mnc: String,
    pub device_board: Option<String>,
    pub media_user_agent: String,
    media_http_profile: Arc<MobileMediaHttpProfile>,
    profile: MobileLoginProfile,
    device_props: wa::DeviceProps,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum CompanionPrepareOutcome {
    ProvisionedFresh,
    RestoredNative,
    MigratedLegacy { paired: bool },
}

impl LoadedAndroidCompanion {
    pub fn app_version_string(&self) -> String {
        let (p, s, t, q) = self.app_version;
        format!("{p}.{s}.{t}.{q}")
    }

    pub fn build_session(
        &self,
        identity: RegistrationIdentity,
    ) -> Result<MobileCompanionSession, String> {
        let environment = whatsapp_android_environment()?;

        // Matches upstream's live-verified `native_companion.rs` (oxidezap/whatsapp-rust#2177):
        // keep `MobileLoginOptions::default()` instead of injecting primary-phone login flags.
        let session = MobileCompanionSession::builder()
            .environment(environment)
            .profile(self.profile.clone())
            .options(MobileLoginOptions::default())
            .identity(identity)
            .device_props(self.device_props.clone())
            .qr_platform(CompanionQrPlatform::ANDROID_PHONE)
            .prologue(MobileNoisePrologue::new(DICT_VERSION))
            .ephemeral_keys(Arc::new(OsRngEphemeralKeyProvider))
            .build()
            .map_err(|e| format!("failed to build native mobile companion session: {e}"))?
            // WhatsApp's mobile flat NoiseCertificate can omit `expires`; `IfPresent` still
            // strictly verifies the WA root CA signature, static key binding, and any present expiry.
            .with_certificate_expiry_policy(MobileCertificateExpiryPolicy::IfPresent)
            .with_media_http_profile(Arc::clone(&self.media_http_profile))
            .with_pairing_display("Android".to_string())
            .map_err(|e| format!("failed to set native pairing display: {e}"))?;

        Ok(session)
    }

    pub fn build_tcp_transport_factory(
        &self,
        runtime: Arc<dyn Runtime>,
    ) -> Result<Arc<dyn TransportFactory>, String> {
        let primary = Arc::new(
            TokioTcpTransportFactory::new(
                WHATSAPP_MOBILE_TCP_HOST,
                WHATSAPP_MOBILE_TCP_PORT_PRIMARY,
            )
            .map_err(|e| format!("failed to configure primary TCP transport: {e}"))?,
        );
        let fallback = Arc::new(
            TokioTcpTransportFactory::new(
                WHATSAPP_MOBILE_TCP_HOST,
                WHATSAPP_MOBILE_TCP_PORT_FALLBACK,
            )
            .map_err(|e| format!("failed to configure fallback TCP transport: {e}"))?,
        );
        Ok(Arc::new(RacingTransportFactory::new(
            primary, fallback, runtime,
        )))
    }
}

pub fn whatsapp_android_environment() -> Result<MobileEnvironment, String> {
    let registration = RegistrationEndpoint::new(MOBILE_REGISTRATION_ENDPOINT)
        .map_err(|e| format!("invalid registration endpoint: {e}"))?;
    let connection = TcpEndpoint::new(WHATSAPP_MOBILE_TCP_HOST, WHATSAPP_MOBILE_TCP_PORT_PRIMARY)
        .map_err(|e| format!("invalid TCP endpoint: {e}"))?;
    let trust = MobileTrust::new(WA_MOBILE_REGISTRATION_PUB_KEY, WA_CERT_PUB_KEY)
        .map_err(|e| format!("invalid mobile Noise trust root: {e}"))?;
    MobileEnvironment::new(MOBILE_ENVIRONMENT_ID, registration, connection, trust)
        .map_err(|e| format!("invalid mobile environment: {e}"))
}

/// Reads `filesDir/android_companion_mode.json` and returns a validated
/// `LoadedAndroidCompanion` only when `"enabled": true` and `phoneId` is valid.
pub fn load_android_companion_config(files_dir: &str) -> Option<LoadedAndroidCompanion> {
    let path = Path::new(files_dir).join("android_companion_mode.json");
    let raw = std::fs::read_to_string(&path).ok()?;
    let parsed: AndroidCompanionFileConfig = serde_json::from_str(&raw).ok()?;
    if !parsed.enabled {
        return None;
    }
    let phone_id = sanitize_optional_text(&parsed.phone_id)?;
    let [p, s, t, q] = parsed.app_version;
    let version_str = format!("{p}.{s}.{t}.{q}");
    let app_version = MobileAppVersion::parse(&version_str).ok()?;

    let os_version = sanitize_required_text(&parsed.os_version, "14");
    let os_build_number = sanitize_required_text(&parsed.os_build_number, "UP1A.231005.007");
    let manufacturer = sanitize_required_text(&parsed.manufacturer, "Google");
    let device = sanitize_required_text(&parsed.device, "Pixel 8");
    let locale_language = sanitize_required_text(&parsed.locale_language, "en");
    let locale_country = sanitize_required_text(&parsed.locale_country, "US");
    let (mcc, mnc) = sanitize_mcc_mnc(parsed.mcc.as_deref(), parsed.mnc.as_deref());
    let device_board = parsed
        .device_board
        .as_deref()
        .and_then(sanitize_optional_text);

    let mobile_device = MobileDevice::builder()
        .manufacturer(manufacturer.clone())
        .device(device.clone())
        .os_version(os_version.clone())
        .os_build_number(os_build_number.clone())
        .phone_id(phone_id.clone())
        .locale_language(locale_language)
        .locale_country(locale_country)
        .mcc(mcc.clone())
        .mnc(mnc.clone())
        .maybe_device_board(device_board.clone())
        .build();

    let profile = MobileLoginProfile::new(MobilePlatform::Android, app_version, mobile_device).ok()?;

    let mut dp_version = wa::device_props::AppVersion::default();
    dp_version.primary = Some(p);
    dp_version.secondary = Some(s);
    dp_version.tertiary = Some(t);
    dp_version.quaternary = Some(q);

    let mut device_props = wa::DeviceProps::default();
    // The phone's Linked devices list shows this as "Android (<os>)". The official Android app
    // sends the OS version here ("Android (17)"); a literal "Android" ("Android (Android)") is
    // a label no genuine client produces. Device props are not part of the stored session
    // binding, so this only affects new links.
    device_props.os = Some(os_version.clone());
    device_props.version = MessageField::some(dp_version);
    device_props.platform_type = Some(wa::device_props::PlatformType::ANDROID_PHONE);

    let media_user_agent = format_android_media_ua((p, s, t, q), &os_version, &manufacturer, &device);
    let media_http_profile = Arc::new(MobileMediaHttpProfile::native_mms(media_user_agent.clone()).ok()?);

    Some(LoadedAndroidCompanion {
        app_version: (p, s, t, q),
        os_version,
        os_build_number,
        manufacturer,
        device,
        phone_id,
        mcc,
        mnc,
        device_board,
        media_user_agent,
        media_http_profile,
        profile,
        device_props,
    })
}

fn identity_from_device(device: &CoreDevice) -> RegistrationIdentity {
    RegistrationIdentity::from_public_keys(
        device.identity_key.public_key.public_key_bytes(),
        device.noise_key.public_key.public_key_bytes(),
    )
}

fn fresh_mobile_device_keys(clock: &dyn Clock) -> MobileDeviceKeys {
    let generated = CoreDevice::new_with_clock(clock);
    MobileDeviceKeys {
        registration_id: generated.registration_id,
        noise_key: generated.noise_key,
        identity_key: generated.identity_key,
        signed_pre_key: generated.signed_pre_key,
        signed_pre_key_id: generated.signed_pre_key_id,
        signed_pre_key_signature: generated.signed_pre_key_signature,
        adv_secret_key: generated.adv_secret_key,
    }
}

/// Provisions a fresh SQLite mobile companion namespace, restores an existing
/// upstream `MobileCompanionSession` namespace, or migrates a legacy pre-`3aedaaaa`
/// Wupp Android Companion SQLite row without forcing the user to re-link.
pub async fn prepare_mobile_companion_session(
    backend: Arc<SqliteStore>,
    cfg: &LoadedAndroidCompanion,
    clock: &dyn Clock,
) -> Result<(Arc<MobileCompanionSession>, CompanionPrepareOutcome), String> {
    let existing_opt = backend
        .load()
        .await
        .map_err(|e| format!("failed to load mobile companion device row: {e}"))?;

    let Some(mut existing) = existing_opt else {
        let keys = fresh_mobile_device_keys(clock);
        let identity = RegistrationIdentity::from_public_keys(
            keys.identity_key.public_key.public_key_bytes(),
            keys.noise_key.public_key.public_key_bytes(),
        );
        let session = Arc::new(cfg.build_session(identity)?);
        let backend_dyn: Arc<dyn Backend> = backend;
        session
            .provision(backend_dyn, keys)
            .await
            .map_err(|e| format!("failed to provision native mobile companion store: {e}"))?;
        return Ok((session, CompanionPrepareOutcome::ProvisionedFresh));
    };

    let identity = identity_from_device(&existing);
    let session = Arc::new(cfg.build_session(identity)?);

    if existing.mobile_session.is_some() {
        session
            .validate_device(&existing)
            .map_err(|e| format!("native mobile companion store validation failed: {e}"))?;
        return Ok((session, CompanionPrepareOutcome::RestoredNative));
    }

    // Legacy upgrade path: pre-3aedaaaa Wupp Android Companion stores persisted keys,
    // PN/LID, and ADV account proof without a `mobile_session_binding` row and with
    // Web-shaped `app_version_*` / `server_cert_chain` residue. Normalize residue,
    // attach the derived companion binding, validate strictly, and persist atomically.
    let mut binding = session
        .binding()
        .map_err(|e| format!("failed to derive companion session binding: {e}"))?;

    let paired = existing.pn.is_some() && existing.account.is_some();
    if paired {
        binding.companion_bootstrap_complete = true;
    }

    // Legacy non-mobile pairing persisted `Some(Jid::default())` when `lid` was absent.
    // Upstream mobile validation strictly requires `None` or a valid matching-device LID.
    let valid_lid = existing.lid.as_ref().is_some_and(|lid| {
        lid.server == Server::Lid
            && !lid.user.is_empty()
            && lid.user.bytes().all(|b| b.is_ascii_digit())
            && lid.agent == 0
            && lid.integrator == 0
            && existing.pn.as_ref().is_some_and(|pn| pn.device == lid.device)
    });
    if !valid_lid {
        existing.lid = None;
    }

    // Strip stale pre-3aedaaaa fork residue (cached Web/Android version triple and Web CertChain).
    existing.app_version_primary = 0;
    existing.app_version_secondary = 0;
    existing.app_version_tertiary = 0;
    existing.app_version_last_fetched_ms = 0;
    existing.server_cert_chain = None;
    existing.mobile_session = Some(Arc::new(binding));

    session
        .validate_device(&existing)
        .map_err(|e| format!("legacy Android companion store failed strict validation: {e}"))?;

    backend
        .save(&existing)
        .await
        .map_err(|e| format!("failed to persist migrated Android companion binding: {e}"))?;

    Ok((session, CompanionPrepareOutcome::MigratedLegacy { paired }))
}

#[cfg(test)]
mod tests {
    use std::sync::Arc;
    use std::time::{SystemTime, UNIX_EPOCH};

    use whatsapp_rust::bot::Bot;
    use whatsapp_rust::store::{SqliteDatabase, SqliteDatabaseConfig};
    use whatsapp_rust::wacore::companion_reg::CompanionQrPlatform;
    use whatsapp_rust::wacore::libsignal::protocol::KeyPair;
    use whatsapp_rust::wacore::mobile::primary::{
        build_signed_companion_identity, AdvDefaultEncoding, IdentityParameters,
    };
    use whatsapp_rust::wacore::pair::{DeviceState, PairUtils};
    use whatsapp_rust::wacore::store::traits::DeviceStore;
    use whatsapp_rust::wacore::store::{Device as CoreDevice, StoredMobileRole};
    use whatsapp_rust::wacore::time::{Clock, GlobalClock};
    use whatsapp_rust::wacore_binary::Jid;
    use whatsapp_rust::waproto::codec;
    use whatsapp_rust::waproto::whatsapp::{self as wa, client_payload as cp};
    use whatsapp_rust::{ClockedRuntime, Runtime, TokioRuntime};

    use super::{
        load_android_companion_config, prepare_mobile_companion_session, CompanionPrepareOutcome,
    };

    fn unique_temp_dir(label: &str) -> std::path::PathBuf {
        let nanos = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap()
            .as_nanos();
        let dir = std::env::temp_dir().join(format!(
            "wupp_mobile_companion_{label}_{}_{nanos}",
            std::process::id()
        ));
        let _ = std::fs::remove_dir_all(&dir);
        std::fs::create_dir_all(&dir).unwrap();
        dir
    }

    #[test]
    fn android_companion_config_is_opt_in_and_validates_mcc_mnc_and_sanitizes() {
        let dir = unique_temp_dir("cfg");
        let dir_str = dir.to_string_lossy().into_owned();

        assert!(load_android_companion_config(&dir_str).is_none());

        std::fs::write(
            dir.join("android_companion_mode.json"),
            r#"{"enabled":false,"appVersion":[2,26,47,78],"osVersion":"15","osBuildNumber":"AP4A","manufacturer":"Google","device":"Pixel 8","phoneId":"abc-123"}"#,
        )
        .unwrap();
        assert!(load_android_companion_config(&dir_str).is_none());

        std::fs::write(
            dir.join("android_companion_mode.json"),
            r#"{"enabled":true,"appVersion":[2,26,47,78],"osVersion":"15\n","osBuildNumber":"AP4A\t","manufacturer":"Google","device":"Pixel 8","phoneId":"abc-123","mcc":"410","mnc":"01","deviceBoard":"shiba"}"#,
        )
        .unwrap();
        let cfg = load_android_companion_config(&dir_str).expect("expected Android config");
        assert_eq!(cfg.app_version, (2, 26, 47, 78));
        assert_eq!(cfg.os_version, "15");
        assert_eq!(cfg.os_build_number, "AP4A");
        assert_eq!(cfg.mcc, "410");
        assert_eq!(cfg.mnc, "001");
        assert_eq!(cfg.device_board.as_deref(), Some("shiba"));
        assert_eq!(
            cfg.media_user_agent,
            "WhatsApp/2.26.47.78 Android/15 Device/Google-Pixel_8"
        );

        std::fs::write(
            dir.join("android_companion_mode.json"),
            r#"{"enabled":true,"appVersion":[2,26,47,78],"osVersion":"15","osBuildNumber":"AP4A","manufacturer":"Google","device":"Pixel 8","phoneId":"abc-123","mcc":"xx","mnc":"1"}"#,
        )
        .unwrap();
        let cfg = load_android_companion_config(&dir_str).expect("expected Android config");
        assert_eq!(cfg.mcc, "000");
        assert_eq!(cfg.mnc, "000");
        assert!(cfg.device_board.is_none());

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn fresh_provision_restore_and_version_upgrade_roundtrip_in_sqlite() {
        let dir = unique_temp_dir("provision");
        let dir_str = dir.to_string_lossy().into_owned();
        std::fs::write(
            dir.join("android_companion_mode.json"),
            r#"{"enabled":true,"appVersion":[2,26,48,5],"osVersion":"15","osBuildNumber":"AP4A","manufacturer":"Google","device":"Pixel 8","phoneId":"550e8400-e29b-41d4-a716-446655440000","mcc":"310","mnc":"260","deviceBoard":"shiba"}"#,
        )
        .unwrap();

        let cfg = load_android_companion_config(&dir_str).expect("valid config");
        let db_url = dir.join("wa_rust.db").to_string_lossy().into_owned();
        let db = SqliteDatabase::open(&db_url, SqliteDatabaseConfig::default().with_read_pool_size(1))
            .await
            .expect("open sqlite");
        let clock: Arc<dyn Clock> = Arc::new(GlobalClock);
        let backend = Arc::new(db.store(1).with_clock(Arc::clone(&clock)));

        let (session, outcome) =
            prepare_mobile_companion_session(Arc::clone(&backend), &cfg, &*clock)
                .await
                .expect("fresh provision");
        assert_eq!(outcome, CompanionPrepareOutcome::ProvisionedFresh);
        assert_eq!(session.qr_platform(), CompanionQrPlatform::ANDROID_PHONE);
        assert_eq!(session.prologue().as_bytes(), b"WA\x05\x03");

        let stored = backend.load().await.unwrap().expect("stored device");
        assert_eq!(
            stored.mobile_session.as_ref().unwrap().role,
            StoredMobileRole::Companion
        );
        assert_eq!(stored.app_version_primary, 0);

        let encoded = session.encode_attempt_payload(&stored, 0).expect("encode payload");
        let payload = codec::client_payload_decode(&encoded).expect("decode payload");
        assert!(payload.device_pairing_data.is_set());
        let pairing_props = codec::device_props_decode(
            payload
                .device_pairing_data
                .as_option()
                .and_then(|data| data.device_props.as_deref())
                .expect("pairing device props"),
        )
        .expect("decode pairing device props");
        // Android sends md5(version) as lowercase hex, then base64-decodes that
        // text (24 bytes), not the raw 16-byte digest (oxidezap/whatsapp-rust#2177).
        let build_hash = payload
            .device_pairing_data
            .as_option()
            .and_then(|data| data.build_hash.as_deref())
            .expect("pairing build hash");
        let build_hash_hex: String = build_hash.iter().map(|b| format!("{b:02x}")).collect();
        assert_eq!(build_hash_hex, "f1b73d7b9eb675ed74d3bf36e7c7b5df86fbf7d6dcdf4d3a");
        // Shows as "Android (15)" in Linked devices, like the official app.
        assert_eq!(pairing_props.os.as_deref(), Some("15"));
        assert_eq!(
            pairing_props.platform_type,
            Some(wa::device_props::PlatformType::ANDROID_PHONE)
        );
        assert!(payload.web_info.is_unset());
        assert_eq!(payload.username, None);
        assert_eq!(payload.passive, None);
        assert_eq!(payload.pull, None);
        assert_eq!(payload.product, None);
        let ua = &payload.user_agent;
        assert_eq!(ua.platform, Some(cp::user_agent::Platform::ANDROID));
        assert_eq!(ua.device_board.as_deref(), Some("shiba"));
        assert_eq!(ua.mcc.as_deref(), Some("310"));
        assert_eq!(ua.mnc.as_deref(), Some("260"));
        let ver = &ua.app_version;
        assert_eq!(ver.primary, Some(2));
        assert_eq!(ver.secondary, Some(26));
        assert_eq!(ver.tertiary, Some(48));
        assert_eq!(ver.quaternary, Some(5));

        // Verify media HTTP profile strips WA Web Origin and sets Android UA.
        let media_profile = session.media_http_profile().expect("media profile");
        let mut req = whatsapp_rust::wacore::net::HttpRequest::get(
            "https://mmg.whatsapp.net/o1/v/t62.7118-24/x",
        );
        req.headers.insert(
            "Origin".to_string(),
            whatsapp_rust::wacore::net::WHATSAPP_WEB_ORIGIN.to_string(),
        );
        let applied = media_profile.apply(req);
        assert!(!applied.headers.keys().any(|k| k.eq_ignore_ascii_case("origin")));
        assert_eq!(
            applied.headers.get("User-Agent").map(String::as_str),
            Some("WhatsApp/2.26.48.5 Android/15 Device/Google-Pixel_8")
        );

        // App version, OS, and carrier updates must still restore the same companion binding.
        std::fs::write(
            dir.join("android_companion_mode.json"),
            r#"{"enabled":true,"appVersion":[2,26,48,10],"osVersion":"16","osBuildNumber":"BP2A","manufacturer":"Google","device":"Pixel 8","phoneId":"550e8400-e29b-41d4-a716-446655440000","mcc":"234","mnc":"15"}"#,
        )
        .unwrap();
        let upgraded_cfg = load_android_companion_config(&dir_str).expect("upgraded config");
        let (restored_session, restore_outcome) =
            prepare_mobile_companion_session(Arc::clone(&backend), &upgraded_cfg, &*clock)
                .await
                .expect("restore after version bump");
        assert_eq!(restore_outcome, CompanionPrepareOutcome::RestoredNative);

        // Confirm Bot::builder() accepts the restored session + aligned ClockedRuntime.
        let runtime: Arc<dyn Runtime> = Arc::new(ClockedRuntime::new(
            Arc::new(TokioRuntime),
            Arc::clone(&clock),
        ));
        let tcp = upgraded_cfg
            .build_tcp_transport_factory(Arc::clone(&runtime))
            .expect("tcp factory");
        let backend_dyn: Arc<dyn whatsapp_rust::store::Backend> =
            Arc::clone(&backend) as Arc<dyn whatsapp_rust::store::Backend>;
        let bot = Bot::builder()
            .with_backend_arc(backend_dyn)
            .with_runtime_arc(runtime)
            .with_mobile_companion_session(restored_session, tcp)
            .build()
            .await
            .expect("bot builds with native companion session");
        let _ = bot.client().shutdown().await;

        // Confirm a Web Bot cannot accidentally open this mobile SQLite namespace.
        let web_backend: Arc<dyn whatsapp_rust::store::Backend> = Arc::new(db.store(1));
        let web_attempt = Bot::builder()
            .with_backend_arc(web_backend)
            .build()
            .await;
        assert!(web_attempt.is_err(), "Web builder must reject mobile-bound store");

        let _ = std::fs::remove_dir_all(&dir);
    }

    #[tokio::test]
    async fn legacy_pre_3aedaaaa_paired_store_migrates_cleanly_and_clears_residue() {
        let dir = unique_temp_dir("legacy_migrate");
        let dir_str = dir.to_string_lossy().into_owned();
        std::fs::write(
            dir.join("android_companion_mode.json"),
            r#"{"enabled":true,"appVersion":[2,26,48,5],"osVersion":"15","osBuildNumber":"AP4A","manufacturer":"Google","device":"Pixel 8","phoneId":"legacy-phone-id-001","mcc":"410","mnc":"01"}"#,
        )
        .unwrap();

        let cfg = load_android_companion_config(&dir_str).expect("valid config");
        let db_url = dir.join("wa_rust.db").to_string_lossy().into_owned();
        let db = SqliteDatabase::open(&db_url, SqliteDatabaseConfig::default().with_read_pool_size(1))
            .await
            .expect("open sqlite");
        let clock: Arc<dyn Clock> = Arc::new(GlobalClock);
        let backend = Arc::new(db.store(1).with_clock(Arc::clone(&clock)));

        // Build a realistic legacy pre-3aedaaaa paired Android Companion row:
        // mobile_session = None, stale Android version in app_version_*, empty default JID in lid,
        // and cryptographically valid ADV account proof.
        let mut legacy = CoreDevice::new_with_clock(&*clock);
        legacy.app_version_primary = 2;
        legacy.app_version_secondary = 26;
        legacy.app_version_tertiary = 47;
        legacy.app_version_last_fetched_ms = 1_796_000_000_000;
        legacy.pn = Some("99910000000:7@s.whatsapp.net".parse().unwrap());
        legacy.lid = Some(Jid::default()); // legacy bug when pair-success omitted lid

        let mut rng = rand::rng();
        let primary = KeyPair::generate(&mut rng);
        let signed = build_signed_companion_identity(
            &primary,
            legacy.identity_key.public_key.public_key_bytes(),
            &legacy.adv_secret_key,
            &IdentityParameters {
                raw_id: 42,
                timestamp_seconds: 1_796_000_000,
                key_index: 1,
                valid_indexes: &[0, 1],
                default_encoding: AdvDefaultEncoding::Omit,
            },
            &mut rng,
        )
        .expect("sign companion identity");
        let (proof, _) = PairUtils::do_pair_crypto(
            &DeviceState {
                identity_key: legacy.identity_key.clone(),
                noise_key: legacy.noise_key.clone(),
                adv_secret_key: legacy.adv_secret_key,
            },
            &signed.device_identity,
        )
        .expect("pair crypto");
        let account: wa::ADVSignedDeviceIdentity =
            codec::adv_signed_device_identity_decode(&proof).expect("decode proof");
        legacy.account = Some(Arc::new(account));
        backend.save(&legacy).await.expect("save legacy device");

        let (session, outcome) =
            prepare_mobile_companion_session(Arc::clone(&backend), &cfg, &*clock)
                .await
                .expect("legacy migration should succeed");
        assert_eq!(
            outcome,
            CompanionPrepareOutcome::MigratedLegacy { paired: true }
        );

        let migrated = backend.load().await.unwrap().expect("migrated device");
        let binding = migrated
            .mobile_session
            .as_ref()
            .expect("binding persisted");
        assert_eq!(binding.role, StoredMobileRole::Companion);
        assert!(binding.companion_bootstrap_complete);
        assert!(migrated.lid.is_none(), "empty legacy LID must be normalized to None");
        assert_eq!(migrated.app_version_primary, 0);
        assert_eq!(migrated.app_version_secondary, 0);
        assert_eq!(migrated.app_version_tertiary, 0);
        assert_eq!(migrated.app_version_last_fetched_ms, 0);

        // Verify paired reconnect ClientPayload matches upstream's minimal companion shape.
        let first = codec::client_payload_decode(
            &session.encode_attempt_payload(&migrated, 0).expect("attempt 0"),
        )
        .unwrap();
        assert_eq!(first.username, Some(99_910_000_000));
        assert_eq!(first.device, Some(7));
        assert!(first.device_pairing_data.is_unset());
        assert_eq!(first.passive, None);
        assert_eq!(first.pull, None);

        // Second open must take the RestoredNative path.
        let (_, second_outcome) =
            prepare_mobile_companion_session(Arc::clone(&backend), &cfg, &*clock)
                .await
                .expect("second restore");
        assert_eq!(second_outcome, CompanionPrepareOutcome::RestoredNative);

        let _ = std::fs::remove_dir_all(&dir);
    }
}
