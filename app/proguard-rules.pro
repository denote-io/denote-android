# The Rust bridge looks its native methods up by name.
-keep class dev.mbianchi.denote.bridge.NativeBridge { *; }

# Only called from Rust, so R8 sees it as unused.
-keep, includedescriptorclasses class org.rustls.platformverifier.** { *; }
