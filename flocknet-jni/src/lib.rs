use flock_net::{Hooks, InputEvent, NetConfig, Os, Platform, Rect, Service};
use jni::{
    objects::{JObject, JString},
    sys::{jboolean, jint, jstring},
    JNIEnv,
};
use serde_json::{json, Value};
use std::{
    collections::VecDeque,
    ptr::null_mut,
    sync::{
        atomic::{AtomicBool, AtomicU64, AtomicU8, Ordering},
        Arc, Condvar, Mutex, OnceLock,
    },
    time::{Duration, Instant},
};

#[derive(Default)]
struct Model {
    x: f64,
    y: f64,
    w: i32,
    h: i32,
    controlled: bool,
}
impl Model {
    fn position(&mut self, x: f64, y: f64) -> Value {
        self.x = if x.is_finite() {
            x.clamp(0., (self.w - 1).max(0) as f64)
        } else {
            self.x
        };
        self.y = if y.is_finite() {
            y.clamp(0., (self.h - 1).max(0) as f64)
        } else {
            self.y
        };
        json!({"cursor":{"x":self.x,"y":self.y,"visible":true}})
    }
    fn control_warp(&mut self, x: f64, y: f64) -> Value {
        // Android cannot capture, so netcore only warps on an accepted Enter and
        // on the matching local() return. Record both boundaries before publish(),
        // including sessions that begin and end between status snapshots.
        self.controlled = !self.controlled;
        let position = self.position(x, y);
        if self.controlled {
            position
        } else {
            json!({"cursor":{"visible":false}})
        }
    }
    fn action(&mut self, event: &InputEvent) -> Value {
        match event {
            InputEvent::Motion { dx, dy } => self.position(self.x + dx, self.y + dy),
            _ => serde_json::to_value(event).unwrap(),
        }
    }
}
#[derive(Default)]
struct Android {
    model: Mutex<Model>,
    ready: Mutex<(bool, String)>,
    /// App files directory: received files land under it until Kotlin stores them.
    dir: Mutex<String>,
    /// App cache folder for received images, handed to the Kotlin side one by one.
    stage: Mutex<String>,
    outgoing: Mutex<Value>,
    outgoing_blocked: AtomicBool,
    input_mode: AtomicU8,
}
impl Android {
    fn report_input_mode(&self, korean: bool) {
        self.input_mode
            .store(if korean { 2 } else { 1 }, Ordering::SeqCst);
    }
    fn offer(&self, text: &str) -> bool {
        let Ok(value) = serde_json::from_str::<Value>(text) else {
            return false;
        };
        let Some(object) = value.as_object() else {
            return false;
        };
        if object.len() != 1 {
            return false;
        }
        let valid = object.get("text").is_some_and(Value::is_string)
            || object
                .get("image")
                .and_then(Value::as_str)
                .is_some_and(|p| std::path::Path::new(p).is_absolute())
            || object
                .get("files")
                .and_then(Value::as_array)
                .is_some_and(|files| {
                    files.iter().all(|p| {
                        p.as_str()
                            .is_some_and(|p| std::path::Path::new(p).is_absolute())
                    })
                });
        if valid {
            *self.outgoing.lock().unwrap() = value;
        }
        valid
    }
}
struct Runtime {
    service: Option<Service>,
    platform: Arc<Android>,
    base: String,
}
static RUNTIME: OnceLock<Mutex<Runtime>> = OnceLock::new();
static ACTIONS: OnceLock<Actions> = OnceLock::new();
const RETAINED_ACTIONS: usize = 32;

#[derive(Default)]
struct Actions {
    pending: Mutex<VecDeque<String>>,
    ready: Condvar,
}

impl Actions {
    fn push(&self, value: Value) {
        self.pending.lock().unwrap().push_back(value.to_string());
        self.ready.notify_one();
    }

    fn reset(&self, value: Option<Value>) {
        // Drop both queued payloads and the allocation retained after a burst.
        *self.pending.lock().unwrap() = value.into_iter().map(|v| v.to_string()).collect();
        self.ready.notify_one();
    }

    fn next(&self, timeout: Duration) -> Option<String> {
        let deadline = Instant::now() + timeout;
        loop {
            let mut pending = self.pending.lock().unwrap();
            if let Some(action) = pending.pop_front() {
                if pending.is_empty() && pending.capacity() > RETAINED_ACTIONS {
                    pending.shrink_to(RETAINED_ACTIONS);
                }
                return Some(action);
            }
            let left = deadline.saturating_duration_since(Instant::now());
            if left.is_zero() {
                return None;
            }
            pending = self.ready.wait_timeout(pending, left).unwrap().0;
            drop(pending);
        }
    }
}
fn runtime() -> &'static Mutex<Runtime> {
    RUNTIME.get_or_init(|| {
        Mutex::new(Runtime {
            service: None,
            platform: Arc::new(Android::default()),
            base: String::new(),
        })
    })
}
fn queue() -> &'static Actions {
    ACTIONS.get_or_init(Actions::default)
}
fn push(v: Value) {
    queue().push(v);
}
impl Platform for Android {
    fn input_mode(&self) -> Option<bool> {
        match self.input_mode.load(Ordering::SeqCst) {
            1 => Some(false),
            2 => Some(true),
            _ => None,
        }
    }
    fn set_input_mode(&self, korean: bool) {
        let mode = if korean { 2 } else { 1 };
        if self.input_mode.swap(mode, Ordering::SeqCst) != mode {
            push(json!({"input_mode": korean}));
        }
    }
    fn os(&self) -> Os {
        Os::Android
    }
    fn displays(&self) -> Vec<Rect> {
        let m = self.model.lock().unwrap();
        vec![Rect::new(0., 0., m.w.max(1) as f64, m.h.max(1) as f64)]
    }
    fn cursor(&self) -> Option<(f64, f64)> {
        let m = self.model.lock().unwrap();
        Some((m.x, m.y))
    }
    fn warp(&self, x: f64, y: f64) {
        push(self.model.lock().unwrap().control_warp(x, y));
    }
    fn start_capture(&self, _: std::sync::mpsc::Sender<InputEvent>) -> anyhow::Result<()> {
        anyhow::bail!("Android receives only")
    }
    fn stop_capture(&self) {}
    fn inject(&self, ev: &InputEvent) {
        push(self.model.lock().unwrap().action(ev));
    }
    fn set_clipboard_text(&self, text: &str) {
        push(json!({"clipboard": {"text": text}}));
    }
    fn set_clipboard_image_png(&self, png: &[u8]) {
        let stage = self.stage.lock().unwrap().clone();
        if let Some(path) = stage_image(&stage, png) {
            push(json!({"clipboard": {"image": path}}));
        }
    }
    fn set_clipboard_files(&self, files: &[std::path::PathBuf]) {
        push(json!({"clipboard": {"files": files}}));
    }
    fn clipboard_text(&self) -> Option<String> {
        if self.outgoing_blocked.load(Ordering::Relaxed) {
            return None;
        }
        self.outgoing
            .lock()
            .unwrap()
            .get("text")?
            .as_str()
            .map(str::to_owned)
    }
    fn clipboard_files(&self) -> Vec<std::path::PathBuf> {
        if self.outgoing_blocked.load(Ordering::Relaxed) {
            return Vec::new();
        }
        self.outgoing
            .lock()
            .unwrap()
            .get("files")
            .and_then(Value::as_array)
            .map(|files| {
                files
                    .iter()
                    .filter_map(Value::as_str)
                    .map(Into::into)
                    .collect()
            })
            .unwrap_or_default()
    }
    fn clipboard_image_png(&self) -> Option<Vec<u8>> {
        use std::io::Read;
        if self.outgoing_blocked.load(Ordering::Relaxed) {
            return None;
        }
        let outgoing = self.outgoing.lock().unwrap();
        let path = outgoing.get("image")?.as_str()?;
        let file = std::fs::File::open(path).ok()?;
        let mut bytes = Vec::new();
        file.take((MAX_IMAGE_BYTES + 1) as u64)
            .read_to_end(&mut bytes)
            .ok()?;
        if bytes.is_empty() || bytes.len() > MAX_IMAGE_BYTES {
            None
        } else {
            Some(bytes)
        }
    }
    fn ready(&self) -> Result<(), String> {
        let r = self.ready.lock().unwrap();
        if r.0 {
            Ok(())
        } else {
            Err(r.1.clone())
        }
    }
}
/// The largest image put on the clipboard (the Kotlin side keeps the same cap).
const MAX_IMAGE_BYTES: usize = 32 * 1024 * 1024;
const STAGED_PREFIX: &str = "incoming-";
static STAGED_COUNT: AtomicU64 = AtomicU64::new(0);
/// Writes the PNG into the staging folder under a name of its own (temp file, then
/// rename) and returns its path. Too large or empty images, and a missing folder, are
/// dropped.
fn stage_image(dir: &str, png: &[u8]) -> Option<String> {
    if dir.is_empty() || png.is_empty() || png.len() > MAX_IMAGE_BYTES {
        return None;
    }
    let dir = std::path::Path::new(dir);
    std::fs::create_dir_all(dir).ok()?;
    let n = STAGED_COUNT.fetch_add(1, Ordering::Relaxed);
    let stamp = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map_or(0, |d| d.as_nanos());
    let name = format!("{STAGED_PREFIX}{stamp}-{n}.png");
    let tmp = dir.join(format!("{name}.tmp"));
    let path = dir.join(name);
    std::fs::write(&tmp, png).ok()?;
    if std::fs::rename(&tmp, &path).is_err() {
        let _ = std::fs::remove_file(&tmp);
        return None;
    }
    Some(path.to_string_lossy().into_owned())
}
/// Removes every staged image (and half-written one) that nobody picked up.
fn clear_stage(dir: &str) {
    if dir.is_empty() {
        return;
    }
    if let Ok(entries) = std::fs::read_dir(dir) {
        for e in entries.flatten() {
            if e.file_name().to_string_lossy().starts_with(STAGED_PREFIX) {
                let _ = std::fs::remove_file(e.path());
            }
        }
    }
}
/// Where netcore saves received files when the platform names no folder.
fn received_root(base: &str) -> std::path::PathBuf {
    std::path::Path::new(base)
        .join("flockswitch")
        .join("received")
}
fn clear_received(base: &str) {
    if base.is_empty() {
        return;
    }
    let _ = std::fs::remove_dir_all(received_root(base));
    let _ = std::fs::remove_file(std::path::Path::new(base).join("clipboard-incoming.png"));
}
fn string(env: &mut JNIEnv, s: JString) -> String {
    env.get_string(&s).map(Into::into).unwrap_or_default()
}
fn java(env: &JNIEnv, s: Option<String>) -> jstring {
    s.and_then(|s| env.new_string(s).ok())
        .map(|s| s.into_raw())
        .unwrap_or(null_mut())
}
// Both JNI entry points use the same sub-only config boundary.
#[cfg(test)]
fn android_config(text: &str, base: &str) -> serde_json::Result<NetConfig> {
    android_config_migrating(text, base).map(|(c, _)| c)
}
/// Like `android_config`; the flag says the one-time default-key migration (2.2) ran, so
/// the app must save `hangul_defaults`. Android keeps no key rules of its own (the master's
/// come with its settings): the migration only records the marker.
fn android_config_migrating(text: &str, base: &str) -> serde_json::Result<(NetConfig, bool)> {
    let value: Value = serde_json::from_str(text)?;
    let mut c: NetConfig = serde_json::from_value(value.clone())?;
    // Only the app supplies owner permission; serde deliberately skips this field.
    c.policy = flock_net::SharePolicy {
        text: value["policy"]["text"].as_bool().unwrap_or(false),
        files: value["policy"]["files"].as_bool().unwrap_or(false),
        images: value["policy"]["images"].as_bool().unwrap_or(false),
    };
    c.role = flock_net::Role::Sub;
    c.config_dir = base.into();
    // Kotlin migrates and saves the owner's text choice. Never bypass it with a
    // desktop migration or a legacy global switch. The master still gates each kind.
    c.text_carried = false;
    c.text_permission_checked = true;
    c.receive_clipboard = true;
    c.share_clipboard = true;
    // Android stages files for Kotlin; SAF tree URIs are not native filesystem paths.
    c.received_dir = None;
    c.image_as_file = false;
    let migrated = c.apply_hangul_defaults();
    Ok((c, migrated))
}
fn announce_migration(c: &NetConfig, migrated: bool) {
    if migrated {
        push(json!({"hangul_defaults": c.hangul_defaults}));
    }
}
fn android_hooks() -> Hooks {
    Hooks {
        switch_logitech: Box::new(|ch| push(json!({"switch":ch}))),
        on_paired: Box::new(|p| push(json!({"paired":p}))),
        on_unpaired: Box::new(|id| push(json!({"unpaired":id}))),
        on_peer_changed: Box::new(|p| push(json!({"peer_changed":p}))),
        ..Hooks::default()
    }
}
#[no_mangle]
pub extern "system" fn Java_io_github_wwhalefe_flockswitch_net_NetBridge_start(
    mut env: JNIEnv,
    _: JObject,
    config: JString,
    base: JString,
    stage: JString,
    name: JString,
    w: jint,
    h: jint,
) -> jstring {
    let config = string(&mut env, config);
    let base = string(&mut env, base);
    let stage = string(&mut env, stage);
    let name = string(&mut env, name);
    let result = (|| -> anyhow::Result<()> {
        let (mut c, migrated) = android_config_migrating(&config, &base)?;
        if c.name.is_empty() {
            c.name = name;
        }
        let mut r = runtime().lock().unwrap();
        if let Some(s) = r.service.take() {
            s.stop();
        }
        queue().reset(None);
        announce_migration(&c, migrated);
        // Leftovers of an earlier run (images nobody took, files netcore saved).
        clear_stage(&stage);
        clear_received(&base);
        *r.platform.model.lock().unwrap() = Model {
            w,
            h,
            ..Default::default()
        };
        *r.platform.dir.lock().unwrap() = base.clone();
        *r.platform.stage.lock().unwrap() = stage;
        r.base = base;
        r.platform
            .outgoing_blocked
            .store(!c.receive_clipboard, Ordering::Relaxed);
        r.service = Some(Service::start(c, r.platform.clone(), android_hooks())?);
        Ok(())
    })();
    java(&env, result.err().map(|e| e.to_string()))
}
#[no_mangle]
pub extern "system" fn Java_io_github_wwhalefe_flockswitch_net_NetBridge_stop(
    _: JNIEnv,
    _: JObject,
) {
    let mut r = runtime().lock().unwrap();
    if let Some(s) = r.service.take() {
        s.stop();
    }
    queue().reset(Some(json!({"cursor":{"visible":false}})));
    // The queue was emptied, so images staged for it will never be picked up.
    clear_stage(&r.platform.stage.lock().unwrap());
    clear_received(&r.platform.dir.lock().unwrap());
}
#[no_mangle]
pub extern "system" fn Java_io_github_wwhalefe_flockswitch_net_NetBridge_setInputMode(
    _: JNIEnv,
    _: JObject,
    korean: jboolean,
) {
    runtime()
        .lock()
        .unwrap()
        .platform
        .report_input_mode(korean != 0);
}
#[no_mangle]
pub extern "system" fn Java_io_github_wwhalefe_flockswitch_net_NetBridge_setScreen(
    _: JNIEnv,
    _: JObject,
    w: jint,
    h: jint,
) {
    let r = runtime().lock().unwrap();
    let mut m = r.platform.model.lock().unwrap();
    m.w = w.max(1);
    m.h = h.max(1);
    let (x, y) = (m.x, m.y);
    let cursor = m.position(x, y);
    // The overlay must follow the clamped position now, not at the next move.
    if m.controlled {
        push(cursor);
    }
}
#[no_mangle]
pub extern "system" fn Java_io_github_wwhalefe_flockswitch_net_NetBridge_setReady(
    mut env: JNIEnv,
    _: JObject,
    ok: jboolean,
    reason: JString,
) {
    let reason = if reason.is_null() {
        "Accessibility service is disconnected".into()
    } else {
        string(&mut env, reason)
    };
    *runtime().lock().unwrap().platform.ready.lock().unwrap() = (ok != 0, reason);
}
#[no_mangle]
pub extern "system" fn Java_io_github_wwhalefe_flockswitch_net_NetBridge_updateConfig(
    mut env: JNIEnv,
    _: JObject,
    c: JString,
) {
    let text = string(&mut env, c);
    let r = runtime().lock().unwrap();
    if let (Ok((c, migrated)), Some(s)) = (android_config_migrating(&text, &r.base), &r.service) {
        announce_migration(&c, migrated);
        r.platform
            .outgoing_blocked
            .store(!c.receive_clipboard, Ordering::Relaxed);
        let _ = s.update_config(c);
    }
}
#[no_mangle]
pub extern "system" fn Java_io_github_wwhalefe_flockswitch_net_NetBridge_request(
    mut env: JNIEnv,
    _: JObject,
    c: JString,
) {
    let text = string(&mut env, c);
    let r = runtime().lock().unwrap();
    if let (Ok(req), Some(s)) = (serde_json::from_str(&text), &r.service) {
        let _ = s.request(req);
    }
}
/// Redials the master now (after unlock, screen on or a network change).
#[no_mangle]
pub extern "system" fn Java_io_github_wwhalefe_flockswitch_net_NetBridge_reconnect(
    _: JNIEnv,
    _: JObject,
) {
    let r = runtime().lock().unwrap();
    if let Some(s) = &r.service {
        let _ = s.reconnect();
    }
}
/// Replaces the app's offered clipboard, even while the service is stopped.
#[no_mangle]
pub extern "system" fn Java_io_github_wwhalefe_flockswitch_net_NetBridge_offerClipboard(
    mut env: JNIEnv,
    _: JObject,
    c: JString,
) {
    let text = string(&mut env, c);
    let r = runtime().lock().unwrap();
    if r.platform.offer(&text) {
        if let Some(s) = &r.service {
            let _ = s.offer_clipboard();
        }
    }
}
/// Sends edited key rules (a JSON object "<src>><dst>" -> rules) to the master.
#[no_mangle]
pub extern "system" fn Java_io_github_wwhalefe_flockswitch_net_NetBridge_sendKeyRules(
    mut env: JNIEnv,
    _: JObject,
    c: JString,
) {
    let text = string(&mut env, c);
    let r = runtime().lock().unwrap();
    if let (Ok(keys), Some(s)) = (serde_json::from_str(&text), &r.service) {
        let _ = s.send_key_rules(keys);
    }
}
#[no_mangle]
pub extern "system" fn Java_io_github_wwhalefe_flockswitch_net_NetBridge_status(
    env: JNIEnv,
    _: JObject,
) -> jstring {
    let r = runtime().lock().unwrap();
    java(
        &env,
        Some(
            r.service
                .as_ref()
                .map(|s| serde_json::to_string(&s.status()).unwrap())
                .unwrap_or_else(|| "{\"running\":false}".into()),
        ),
    )
}
#[no_mangle]
pub extern "system" fn Java_io_github_wwhalefe_flockswitch_net_NetBridge_nextAction(
    env: JNIEnv,
    _: JObject,
    ms: jint,
) -> jstring {
    let action = queue().next(Duration::from_millis(ms.clamp(0, 5000) as u64));
    java(&env, action)
}
#[cfg(test)]
mod tests {
    use super::*;
    static GLOBAL_ACTIONS: Mutex<()> = Mutex::new(());

    #[test]
    fn input_mode_reports_and_pushes_only_changes() {
        let _guard = GLOBAL_ACTIONS.lock().unwrap();
        queue().reset(None);
        let p = Android::default();
        assert_eq!(p.input_mode(), None);
        p.report_input_mode(false);
        assert_eq!(p.input_mode(), Some(false));
        assert!(queue().next(Duration::ZERO).is_none());
        p.set_input_mode(false);
        assert!(queue().next(Duration::ZERO).is_none());
        p.set_input_mode(true);
        assert_eq!(p.input_mode(), Some(true));
        assert_eq!(
            queue().next(Duration::ZERO).unwrap(),
            r#"{"input_mode":true}"#
        );
        p.set_input_mode(true);
        assert!(queue().next(Duration::ZERO).is_none());
        p.report_input_mode(false);
        assert_eq!(p.input_mode(), Some(false));
    }

    #[test]
    fn app_policy_is_explicit_and_denied_by_default() {
        let c = android_config(
            r#"{"policy":{"text":true,"files":true,"images":false}}"#,
            "",
        )
        .unwrap();
        assert!(c.policy.text && c.policy.files);
        assert!(!c.policy.images);
        let c = android_config("{}", "").unwrap();
        assert!(!c.policy.text && !c.policy.files && !c.policy.images);
    }

    #[test]
    fn offered_clipboard_replaces_previous_content_and_ignores_invalid_json() {
        let p = Android::default();
        assert!(p.offer(r#"{"text":"hello"}"#));
        assert_eq!(p.clipboard_text().as_deref(), Some("hello"));
        assert!(p.clipboard_files().is_empty());
        for invalid in [
            "bad",
            "[]",
            r#"{"files":[1]}"#,
            r#"{"image":"relative"}"#,
            r#"{"text":"a","files":[]}"#,
        ] {
            assert!(!p.offer(invalid));
            assert_eq!(p.clipboard_text().as_deref(), Some("hello"));
        }
        assert!(p.offer(r#"{"files":["/tmp/a","/tmp/b"]}"#));
        assert_eq!(
            p.clipboard_files(),
            vec![std::path::PathBuf::from("/tmp/a"), "/tmp/b".into()]
        );
        assert_eq!(p.clipboard_text(), None);
        p.outgoing_blocked.store(true, Ordering::Relaxed);
        assert!(p.clipboard_files().is_empty());
        assert!(p.offer(r#"{"text":"retained"}"#));
        assert_eq!(p.clipboard_text(), None);
        p.outgoing_blocked.store(false, Ordering::Relaxed);
        assert_eq!(p.clipboard_text().as_deref(), Some("retained"));
    }

    #[test]
    fn return_warp_hides_cursor_even_when_status_misses_the_session() {
        let _guard = GLOBAL_ACTIONS.lock().unwrap();
        let platform = Android::default();
        for consume_enter_first in [true, false] {
            queue().reset(None);
            platform.warp(0., 0.);
            if consume_enter_first {
                let enter = queue().next(Duration::ZERO).unwrap();
                assert_eq!(
                    serde_json::from_str::<Value>(&enter).unwrap()["cursor"]["visible"],
                    true
                );
            }

            // netcore calls warp again from local(), even if neither JNI consumer
            // observed the intervening controlled status.
            platform.warp(0., 0.);
            if !consume_enter_first {
                let enter = queue().next(Duration::ZERO).unwrap();
                assert_eq!(
                    serde_json::from_str::<Value>(&enter).unwrap()["cursor"]["visible"],
                    true
                );
            }
            let leave = queue().next(Duration::ZERO).unwrap();
            assert_eq!(
                serde_json::from_str::<Value>(&leave).unwrap()["cursor"]["visible"],
                false
            );
            assert_eq!(queue().next(Duration::ZERO), None);
        }
    }

    #[test]
    fn motion_and_key_release_preserve_control_boundary_order() {
        let _guard = GLOBAL_ACTIONS.lock().unwrap();
        queue().reset(None);
        let platform = Android {
            model: Mutex::new(Model {
                w: 100,
                h: 50,
                ..Default::default()
            }),
            ..Default::default()
        };
        let key = |down| InputEvent::Key { usage: 4, down };
        platform.warp(0., 10.);
        platform.inject(&key(true));
        platform.inject(&InputEvent::Motion { dx: 20., dy: 5. });
        platform.warp(0., 15.);
        platform.inject(&key(false));
        platform.warp(99., 25.);
        platform.warp(99., 25.);

        for expected in [
            json!({"cursor":{"x":0.,"y":10.,"visible":true}}),
            json!({"type":"Key","usage":4,"down":true}),
            json!({"cursor":{"x":20.,"y":15.,"visible":true}}),
            json!({"cursor":{"visible":false}}),
            json!({"type":"Key","usage":4,"down":false}),
            json!({"cursor":{"x":99.,"y":25.,"visible":true}}),
            json!({"cursor":{"visible":false}}),
        ] {
            let action = queue().next(Duration::ZERO).unwrap();
            assert_eq!(serde_json::from_str::<Value>(&action).unwrap(), expected);
        }
        assert_eq!(queue().next(Duration::ZERO), None);
    }

    #[test]
    fn staged_images_respect_the_size_guard() {
        let dir = std::env::temp_dir().join(format!("flockswitch-stage-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        let d = dir.to_str().unwrap();
        let path = stage_image(d, b"\x89PNG data").unwrap();
        assert_eq!(std::fs::read(&path).unwrap(), b"\x89PNG data");
        // Every image gets a file of its own, so a second cannot overwrite the first.
        let second = stage_image(d, b"second").unwrap();
        assert_ne!(path, second);
        assert_eq!(std::fs::read(&path).unwrap(), b"\x89PNG data");
        std::fs::write(dir.join("keep.txt"), b"x").unwrap();
        clear_stage(d);
        assert!(!std::path::Path::new(&path).exists());
        assert!(!std::path::Path::new(&second).exists());
        assert!(dir.join("keep.txt").exists());
        assert!(stage_image(d, &[]).is_none());
        assert!(stage_image(d, &vec![0; MAX_IMAGE_BYTES + 1]).is_none());
        assert!(stage_image("", b"x").is_none());
        assert!(stage_image("/nonexistent-flockswitch-dir", b"x").is_none());
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn empty_actions_respect_the_deadline() {
        let actions = Actions::default();
        for timeout in [Duration::ZERO, Duration::from_millis(5)] {
            let start = Instant::now();
            assert_eq!(actions.next(timeout), None);
            assert!(start.elapsed() >= timeout);
        }
    }

    #[test]
    fn actions_preserve_order_and_stop_releases_the_backlog() {
        let actions = Actions::default();
        for i in 0..1024 {
            actions.push(json!({"clipboard":{"text":format!("payload-{i}")}}));
        }
        for i in 0..2 {
            let action = actions.next(Duration::ZERO).unwrap();
            assert_eq!(
                serde_json::from_str::<Value>(&action).unwrap()["clipboard"]["text"],
                format!("payload-{i}")
            );
        }
        let hide = json!({"cursor":{"visible":false}});
        actions.reset(Some(hide.clone()));
        assert_eq!(actions.pending.lock().unwrap().len(), 1);
        assert!(actions.pending.lock().unwrap().capacity() < 1024);
        assert_eq!(actions.next(Duration::ZERO), Some(hide.to_string()));
        actions.reset(None);
        assert_eq!(actions.pending.lock().unwrap().capacity(), 0);
        assert_eq!(actions.next(Duration::ZERO), None);
    }

    #[test]
    fn drained_bursts_retain_at_most_thirty_two_slots() {
        let actions = Actions::default();
        for i in 0..1024 {
            actions.push(json!({"type":"Key","usage":i,"down":true}));
        }
        assert!(actions.pending.lock().unwrap().capacity() >= 1024);
        for i in 0..1024 {
            let action = actions.next(Duration::ZERO).unwrap();
            assert_eq!(serde_json::from_str::<Value>(&action).unwrap()["usage"], i);
        }
        let pending = actions.pending.lock().unwrap();
        assert!(pending.is_empty());
        assert!(pending.capacity() <= RETAINED_ACTIONS);
    }

    #[test]
    fn input_and_stop_wake_an_idle_consumer() {
        for stop in [false, true] {
            let actions = Actions::default();
            let (tx, rx) = std::sync::mpsc::channel();
            std::thread::scope(|scope| {
                let waiter = scope.spawn(|| {
                    let _ = tx.send(());
                    actions.next(Duration::from_secs(5))
                });
                rx.recv_timeout(Duration::from_secs(1)).unwrap();
                let value = json!({"cursor":{"visible":!stop}});
                if stop {
                    actions.reset(Some(value.clone()));
                } else {
                    actions.push(value.clone());
                }
                assert_eq!(waiter.join().unwrap(), Some(value.to_string()));
            });
        }
    }
    #[test]
    fn android_config_always_receives_and_preserves_consent() {
        for role in ["master", "sub"] {
            let c = android_config(
                &format!(r#"{{"on":true,"notice_accepted":true,"role":"{role}"}}"#),
                "/tmp/android",
            )
            .unwrap();
            assert_eq!(c.role, flock_net::Role::Sub);
            assert!(c.on && c.notice_accepted);
            assert_eq!(c.config_dir, std::path::PathBuf::from("/tmp/android"));
        }
        let legacy = android_config(r#"{"on":true}"#, "/tmp/android").unwrap();
        assert_eq!(legacy.role, flock_net::Role::Sub);
        assert!(!legacy.notice_accepted);
    }

    #[test]
    fn hangul_defaults_marker_is_handed_to_the_app_once() {
        let _guard = GLOBAL_ACTIONS.lock().unwrap();
        queue().reset(None);
        let (c, migrated) = android_config_migrating(r#"{"on":true}"#, "/tmp/android").unwrap();
        assert!(migrated);
        announce_migration(&c, migrated);
        assert_eq!(c.hangul_defaults, flock_net::HANGUL_DEFAULTS);
        let action: Value = serde_json::from_str(&queue().next(Duration::ZERO).unwrap()).unwrap();
        assert_eq!(
            action,
            json!({"hangul_defaults": flock_net::HANGUL_DEFAULTS})
        );
        // Saved by the app, it is not announced again.
        let (again, migrated) = android_config_migrating(
            &format!(r#"{{"hangul_defaults":{}}}"#, flock_net::HANGUL_DEFAULTS),
            "/tmp/android",
        )
        .unwrap();
        announce_migration(&again, migrated);
        assert!(!migrated);
        assert_eq!(again.hangul_defaults, flock_net::HANGUL_DEFAULTS);
        assert_eq!(queue().next(Duration::ZERO), None);
    }

    #[test]
    fn paused_peer_change_reaches_the_app() {
        let _guard = GLOBAL_ACTIONS.lock().unwrap();
        queue().reset(None);
        let p = flock_net::PeerConfig {
            id: "master".into(),
            paused: true,
            ..Default::default()
        };
        (android_hooks().on_peer_changed)(p);
        let action: Value = serde_json::from_str(&queue().next(Duration::ZERO).unwrap()).unwrap();
        assert_eq!(action["peer_changed"]["paused"], true);
    }

    #[test]
    fn reports_its_single_display() {
        let platform = Android {
            model: Mutex::new(Model {
                w: 1080,
                h: 2400,
                ..Default::default()
            }),
            ..Default::default()
        };
        assert_eq!(platform.displays(), vec![Rect::new(0., 0., 1080., 2400.)]);
    }

    #[test]
    fn peer_change_hook_queues_the_updated_peer() {
        let _guard = GLOBAL_ACTIONS.lock().unwrap();
        let p = flock_net::PeerConfig {
            id: "master".into(),
            fingerprint: "trusted".into(),
            last_addr: "10.0.0.2:47160".into(),
            ..Default::default()
        };
        (android_hooks().on_peer_changed)(p.clone());
        let mut q = queue().pending.lock().unwrap();
        let action: Value = serde_json::from_str(&q.pop_front().unwrap()).unwrap();
        assert_eq!(action, json!({"peer_changed":p}));
    }
    #[test]
    fn clamp_and_motion() {
        let mut m = Model {
            w: 100,
            h: 50,
            ..Default::default()
        };
        assert_eq!(
            m.position(-2., 80.),
            json!({"cursor":{"x":0.,"y":49.,"visible":true}})
        );
        m.action(&InputEvent::Motion {
            dx: 200.,
            dy: -100.,
        });
        assert_eq!((m.x, m.y), (99., 0.));
        m.position(f64::NAN, f64::INFINITY);
        assert_eq!((m.x, m.y), (99., 0.));
    }
    #[test]
    fn events_keep_core_schema() {
        let mut m = Model::default();
        assert_eq!(
            m.action(&InputEvent::Key {
                usage: 4,
                down: true
            }),
            json!({"type":"Key","usage":4,"down":true})
        );
        assert_eq!(
            m.action(&InputEvent::Button {
                button: flock_net::MouseButton::Left,
                down: false
            }),
            json!({"type":"Button","button":"Left","down":false})
        );
        assert_eq!(
            m.action(&InputEvent::Scroll { dx: 0.5, dy: -1. }),
            json!({"type":"Scroll","dx":0.5,"dy":-1.})
        );
    }

    #[test]
    fn owner_permissions_are_independent_of_the_legacy_text_switch() {
        let c = android_config(r#"{"share_clipboard":false,"policy":{"text":true,"images":true,"files":true},"share_images":true,"share_files":true}"#, "/tmp/android").unwrap();
        assert!(c.receives_text() && c.receives_images() && c.receives_files());
        let mut c = android_config(r#"{"share_clipboard":false,"policy":{"images":true,"files":true},"share_images":true,"share_files":true}"#, "/tmp/android").unwrap();
        assert!(!c.receives_text());
        assert!(c.receives_images() && c.receives_files());
        // A master can disable text without stopping the other kinds.
        flock_net::MasterSettings {
            share_clipboard: false,
            share_images: true,
            share_files: true,
            ..Default::default()
        }
        .apply_to(&mut c);
        assert!(!c.receives_text() && c.receives_images() && c.receives_files());
        let mut denied =
            android_config(r#"{"notice_accepted":true,"text_carried":true}"#, "").unwrap();
        assert!(!denied.receives_text());
        assert!(!denied.carry_text_permission());
        assert!(!Android::default().image_file_paste());
    }

    #[test]
    fn received_files_are_handed_to_the_app_and_stop_cleans_only_staging() {
        let _guard = GLOBAL_ACTIONS.lock().unwrap();
        queue().reset(None);
        let base = std::env::temp_dir().join(format!("flockswitch-recv-{}", std::process::id()));
        let root = received_root(base.to_str().unwrap());
        std::fs::create_dir_all(&root).unwrap();
        let file = root.join("a.txt");
        std::fs::write(&file, b"a").unwrap();
        let outside = base.join("outside.txt");
        std::fs::write(&outside, b"x").unwrap();
        Android::default().set_clipboard_files(std::slice::from_ref(&file));
        let event = queue().next(Duration::ZERO).unwrap();
        assert_eq!(
            serde_json::from_str::<Value>(&event).unwrap(),
            json!({"clipboard":{"files":[file]}})
        );
        assert!(file.exists());
        clear_received(base.to_str().unwrap());
        assert!(!file.exists());
        assert!(outside.exists());
        let _ = std::fs::remove_dir_all(&base);
    }

    #[test]
    fn offered_image_reads_a_file_with_a_bounded_size() {
        let path =
            std::env::temp_dir().join(format!("flockswitch-offer-{}.png", std::process::id()));
        let p = Android::default();
        std::fs::write(&path, b"png").unwrap();
        assert!(p.offer(&json!({"image":path}).to_string()));
        assert_eq!(p.clipboard_image_png(), Some(b"png".to_vec()));
        std::fs::File::create(&path)
            .unwrap()
            .set_len((MAX_IMAGE_BYTES + 1) as u64)
            .unwrap();
        assert_eq!(p.clipboard_image_png(), None);
        std::fs::remove_file(&path).unwrap();
        assert_eq!(p.clipboard_image_png(), None);
    }

    #[test]
    fn rotating_a_controlled_screen_publishes_the_clamped_cursor() {
        let _guard = GLOBAL_ACTIONS.lock().unwrap();
        let mut m = Model {
            w: 100,
            h: 50,
            ..Default::default()
        };
        m.control_warp(90., 40.);
        m.w = 50;
        m.h = 100;
        let (x, y) = (m.x, m.y);
        assert_eq!(
            m.position(x, y),
            json!({"cursor":{"x":49.,"y":40.,"visible":true}})
        );
    }
}
