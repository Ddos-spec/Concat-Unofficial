package uniffi.concat_rust

/** Isolated handwritten JNI entry point; generated UniFFI classes are separate. */
internal object RustBridgeNative {
    external fun validateDocument(document: String): Boolean
}
