package dev.mbianchi.denote.bridge

import android.content.Context

/** The JNI entry points of the Rust bridge (`bridge/src/lib.rs`). */
object NativeBridge {
    init {
        System.loadLibrary("denote_bridge")
    }

    /** Gives the bridge Android's certificate checks. Call once, before [call]. */
    external fun attach(context: Context)

    external fun call(method: String, args: String): String
}
