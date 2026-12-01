mod android_http;
mod client;
mod contacts_groups;
mod events;
mod jid_helpers;
mod jni_api;
mod messaging;
mod meta_db;
mod runtime;
mod voip;

use std::cell::Cell;
use std::sync::Once;

static LOG_INIT: Once = Once::new();

thread_local! {
    static IN_BRIDGE_LOG: Cell<bool> = const { Cell::new(false) };
}

struct DualBridgeLogger {
    android: android_logger::AndroidLogger,
}

fn redact_long_digits(input: &str) -> String {
    let mut out = String::with_capacity(input.len());
    let mut run = String::new();
    for ch in input.chars() {
        if ch.is_ascii_digit() {
            run.push(ch);
        } else {
            if run.len() >= 8 {
                out.push_str("<redacted:");
                out.push_str(&run.len().to_string());
                out.push_str("d>");
            } else {
                out.push_str(&run);
            }
            run.clear();
            out.push(ch);
        }
    }
    if run.len() >= 8 {
        out.push_str("<redacted:");
        out.push_str(&run.len().to_string());
        out.push_str("d>");
    } else {
        out.push_str(&run);
    }
    out
}

impl log::Log for DualBridgeLogger {
    fn enabled(&self, metadata: &log::Metadata) -> bool {
        metadata.level() <= log::Level::Info
    }

    fn log(&self, record: &log::Record) {
        if !self.enabled(record.metadata()) {
            return;
        }
        self.android.log(record);

        let level = record.level();
        let target = record.target();
        let should_forward = level <= log::Level::Warn
            || (level == log::Level::Info
                && (target.starts_with("whatsapp_rust")
                    || target.starts_with("wacore")
                    || target.starts_with("Client")
                    || target.starts_with("Socket")
                    || target.starts_with("Handshake")));
        if !should_forward {
            return;
        }
        IN_BRIDGE_LOG.with(|flag| {
            if flag.get() {
                return;
            }
            flag.set(true);
            if let Some(rt) = crate::runtime::BridgeRuntime::get() {
                let raw = format!("{}", record.args());
                let safe = redact_long_digits(&raw);
                rt.emit_log(format!("[SDK/{level}/{target}] {safe}"));
            }
            flag.set(false);
        });
    }

    fn flush(&self) {
        self.android.flush();
    }
}

pub(crate) fn init_android_logger() {
    LOG_INIT.call_once(|| {
        let android = android_logger::AndroidLogger::new(
            android_logger::Config::default()
                .with_max_level(log::LevelFilter::Info)
                .with_tag("WuppRustBridge"),
        );
        let _ = log::set_boxed_logger(Box::new(DualBridgeLogger { android }));
        log::set_max_level(log::LevelFilter::Info);
    });
}
