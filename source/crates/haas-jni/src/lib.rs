use std::panic::{catch_unwind, AssertUnwindSafe};
use std::sync::{Arc, Mutex};
use std::time::Instant;

use haas_core::HaasModel;
use jni::objects::{JClass, JShortArray, JString};
use jni::sys::{jdouble, jint, jstring};
use jni::JNIEnv;
use serde_json::{json, Value};

#[cfg(all(target_os = "android", panic = "abort"))]
compile_error!("Android JNI requires panic unwinding for error containment");

struct Engine {
    model: HaasModel,
    workers: rayon::ThreadPool,
}

static MODEL: Mutex<Option<Arc<Engine>>> = Mutex::new(None);
const MAX_SAMPLES: jint = 30 * 16_000;
const FAILURE: &str = r#"{"ok":false,"error":"Native operation failed"}"#;

fn load_engine(path: &str, threads: jint) -> Option<Engine> {
    if !(1..=16).contains(&threads) {
        return None;
    }
    let model = HaasModel::load(path).ok()?;
    let workers = rayon::ThreadPoolBuilder::new()
        .num_threads(threads as usize)
        .thread_name(|i| format!("HaasWorker-{i}"))
        .build()
        .ok()?;
    Some(Engine { model, workers })
}

fn read_rss_mb() -> f64 {
    #[cfg(not(windows))]
    {
        if let Ok(status) = std::fs::read_to_string("/proc/self/status") {
            for line in status.lines() {
                if let Some(rest) = line.strip_prefix("VmRSS:") {
                    if let Some(kb) = rest
                        .split_whitespace()
                        .next()
                        .and_then(|s| s.parse::<f64>().ok())
                    {
                        return kb / 1024.0;
                    }
                }
            }
        }
    }
    0.0
}

fn checked_sample_count(length: jint) -> Option<usize> {
    (1..=MAX_SAMPLES)
        .contains(&length)
        .then_some(length as usize)
}

fn guarded_reply(action: impl FnOnce() -> Option<Value>) -> String {
    catch_unwind(AssertUnwindSafe(|| action().map(|v| v.to_string())))
        .ok()
        .flatten()
        .unwrap_or_else(|| FAILURE.to_owned())
}

fn jni_reply<'local>(
    mut env: JNIEnv<'local>,
    action: impl FnOnce(&mut JNIEnv<'local>) -> Option<Value>,
) -> jstring {
    let body = guarded_reply(|| action(&mut env));
    catch_unwind(AssertUnwindSafe(|| {
        if env.exception_check().unwrap_or(true) {
            return std::ptr::null_mut();
        }
        env.new_string(body)
            .map(|s| s.into_raw())
            .unwrap_or(std::ptr::null_mut())
    }))
    .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_studioyebisu_haasandroid_HaasNative_nativeLoadModel(
    env: JNIEnv,
    _class: JClass,
    path: JString,
    threads: jint,
) -> jstring {
    jni_reply(env, |env| {
        let path_str: String = env.get_string(&path).ok()?.into();
        let start = Instant::now();
        let engine = Arc::new(load_engine(&path_str, threads)?);
        let count = engine.workers.current_num_threads();
        let old = MODEL.lock().ok()?.replace(engine);
        drop(old);
        Some(json!({
            "ok": true,
            "load_ms": start.elapsed().as_secs_f64() * 1000.0,
            "rss_mb": read_rss_mb(),
            "threads": count,
        }))
    })
}

#[no_mangle]
pub extern "system" fn Java_com_studioyebisu_haasandroid_HaasNative_nativeTranscribePcm16(
    env: JNIEnv,
    _class: JClass,
    pcm16: JShortArray,
) -> jstring {
    jni_reply(env, |env| {
        let len = checked_sample_count(env.get_array_length(&pcm16).ok()?)?;
        let engine = MODEL.lock().ok()?.clone()?;
        let mut raw = vec![0i16; len];
        env.get_short_array_region(&pcm16, 0, &mut raw).ok()?;
        let wave: Vec<f32> = raw.into_iter().map(|s| (s as f32) / 32768.0).collect();
        let res = engine
            .workers
            .install(|| engine.model.transcribe_pcm16k(&wave))
            .ok()?;
        Some(json!({
            "ok": true,
            "text": res.text,
            "audio_sec": res.audio_seconds,
            "elapsed_ms": res.elapsed_ms,
            "rtf_x": res.rtf_x,
            "rss_mb": read_rss_mb(),
        }))
    })
}

#[no_mangle]
pub extern "system" fn Java_com_studioyebisu_haasandroid_HaasNative_nativeGetRssMb(
    _env: JNIEnv,
    _class: JClass,
) -> jdouble {
    catch_unwind(read_rss_mb).unwrap_or(0.0)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn accepts_only_bounded_pcm_segments() {
        for n in [jint::MIN, -1, 0, MAX_SAMPLES + 1, jint::MAX] {
            assert_eq!(checked_sample_count(n), None);
        }
        for n in [1, 16_000, 24 * 16_000, MAX_SAMPLES] {
            assert_eq!(checked_sample_count(n), Some(n as usize));
        }
    }

    #[test]
    fn worker_panic_returns_a_generic_error_and_next_request_recovers() {
        let pool = rayon::ThreadPoolBuilder::new()
            .num_threads(1)
            .build()
            .unwrap();
        let failure = guarded_reply(|| pool.install(|| panic!("test-only private details")));
        assert_eq!(failure, FAILURE);
        assert_eq!(guarded_reply(|| None), FAILURE);
        let next = guarded_reply(|| pool.install(|| Some(json!({"ok":true}))));
        assert_eq!(next, r#"{"ok":true}"#);
    }
}
