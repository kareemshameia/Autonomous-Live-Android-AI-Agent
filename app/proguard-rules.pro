# SkyDroid ProGuard / R8 Hardening Rules (v1.0.0)

# OkHttp3 & Okio
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-keepnames class okhttp3.internal.publicsuffix.PublicSuffixDatabase

# Kotlin Coroutines
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-keepclassmembers class kotlinx.coroutines.** {
    volatile <fields>;
}

# Preserve SkyDroid Service entry points
-keep class com.skydroid.agent.engine.AgentAccessibilityService { *; }
-keep class com.skydroid.agent.voice.AgentForegroundService { *; }
-keep class com.skydroid.agent.ui.overlay.OverlayHostService { *; }
-keep class com.skydroid.agent.ui.app.MainActivity { *; }

# Strip verbose debug logs in release builds
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
