package dev.mbianchi.denote.bridge

/** The single JNI entry point of the Rust bridge (`bridge/src/lib.rs`). */
object NativeBridge {
    init {
        System.loadLibrary("denote_bridge")
    }

    external fun call(method: String, args: String): String
}
