// SPDX-License-Identifier: AGPL-3.0-or-later
// SPDX-FileCopyrightText: 2026 Jareer Abdullah and Concat contributors

//! The two things UniFFI cannot carry: the app's `Context` (which cpal's
//! AAudio host reads through ndk-context to size its buffers) and a
//! `Surface` (whose ANativeWindow the render thread draws on). Both are
//! plain JNI functions on `org.standalones.concat.spike.ConcatNative`, which the
//! Kotlin side reaches after `System.loadLibrary("concat_mobile")`.

use jni_sys::{JNIEnv, jclass, jlong, jobject};

/// `ConcatNative.init(context)`: logcat, and the JavaVM and Context for
/// ndk-context. Once per process; later calls do nothing.
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_org_standalones_concat_spike_ConcatNative_init(
    env: *mut JNIEnv,
    _class: jclass,
    context: jobject,
) {
    static ONCE: std::sync::Once = std::sync::Once::new();
    ONCE.call_once(|| {
        android_logger::init_once(
            android_logger::Config::default()
                .with_max_level(log::LevelFilter::Info)
                .with_tag("cipcit"),
        );
        // SAFETY: env is the calling thread's JNIEnv, valid for this call.
        unsafe {
            let functions = &**env;
            let mut vm = std::ptr::null_mut();
            let get_vm = functions.GetJavaVM.expect("GetJavaVM");
            if get_vm(env, &mut vm) != 0 || vm.is_null() {
                log::error!("no JavaVM");
                return;
            }
            let global = functions.NewGlobalRef.expect("NewGlobalRef")(env, context);
            ndk_context::initialize_android_context(vm.cast(), global.cast());
        }
        log::info!("concat-spike {} native side up", env!("CARGO_PKG_VERSION"));
    });
}

/// `ConcatNative.windowFromSurface(surface)`: the Surface's ANativeWindow
/// with one reference acquired, as a long, or 0. `Engine.attachSurface`
/// takes that reference over.
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_org_standalones_concat_spike_ConcatNative_windowFromSurface(
    env: *mut JNIEnv,
    _class: jclass,
    surface: jobject,
) -> jlong {
    // SAFETY: env and surface are this call's own arguments.
    let window = unsafe { ndk_sys::ANativeWindow_fromSurface(env.cast(), surface.cast()) };
    window as jlong
}

/// Check a bounded UTF-16 project document with the desktop parser. Never mutates disk.
#[unsafe(no_mangle)]
pub unsafe extern "system" fn Java_uniffi_concat_1rust_RustBridgeNative_validateDocument(
    env: *mut JNIEnv,
    _object: jobject,
    document: jni_sys::jstring,
) -> jni_sys::jboolean {
    if env.is_null() || document.is_null() {
        return 0;
    }
    // SAFETY: JVM supplies the valid thread-local environment and string.
    let functions = unsafe { &**env };
    let (Some(length), Some(get), Some(release)) = (
        functions.GetStringLength,
        functions.GetStringChars,
        functions.ReleaseStringChars,
    ) else {
        return 0;
    };
    let len = unsafe { length(env, document) };
    if !(1..=8 * 1024 * 1024).contains(&len) {
        return 0;
    }
    let ptr = unsafe { get(env, document, std::ptr::null_mut()) };
    if ptr.is_null() {
        return 0;
    }
    // Release the JVM-owned buffer before parsing or calling the model reader.
    let decoded = std::panic::catch_unwind(|| {
        String::from_utf16(unsafe { std::slice::from_raw_parts(ptr, len as usize) })
    });
    unsafe { release(env, document, ptr) };
    let Ok(Ok(text)) = decoded else {
        return 0;
    };
    let accepted = std::panic::catch_unwind(|| {
        serde_json::from_str::<serde_json::Value>(&text)
            .ok()
            .and_then(|value| concat_project::doc::from_document(&value))
            .is_some()
    })
    .unwrap_or(false);
    u8::from(accepted)
}
