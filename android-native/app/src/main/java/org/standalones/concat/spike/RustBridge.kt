package org.standalones.concat.spike

/** Explicit opt-in: never substitute Rust for the handwritten editor silently. */
object RustBridge {
    val available: Boolean by lazy {
        try { System.loadLibrary("concat_mobile"); true }
        catch (_: UnsatisfiedLinkError) { false }
        catch (_: SecurityException) { false }
    }
    /** Validate through the same parser as the desktop. This does not rewrite a project. */
    fun validateDocument(document: String): Boolean {
        check(available) { "Rust engine library is unavailable" }
        require(document.length <= 8 * 1024 * 1024) { "Project document too large" }
        return uniffi.concat_rust.RustBridgeNative.validateDocument(document)
    }
}
