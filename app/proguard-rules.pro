# Keep Rust GLES3 JNI bridge entrypoints (matched by libhoster_ui.map)
-keep class com.tml.pockethoster.ui.rust.RustBackdropBridge {
    native <methods>;
}

# Keep Android components referenced by AndroidManifest.xml
-keep class com.tml.pockethoster.MainActivity { *; }
-keep class com.tml.pockethoster.provider.ServerDocumentsProvider { *; }
-keep class com.tml.pockethoster.service.ServerHostService { *; }
-keep class com.tml.pockethoster.service.WorkshopBridgeService { *; }
-keep class com.tml.pockethoster.service.InstallService { *; }
-keep class com.tml.pockethoster.service.InstallActionReceiver { *; }
