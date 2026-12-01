# Dzeck AI Local - R8/ProGuard rules.

# ---- JNI bridge: keep the bridge class and all native method names -------
-keep class com.dzeck.ailocal.inference.LlamaCppBridge { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}

# ---- Room ----------------------------------------------------------------
-keep class com.dzeck.ailocal.data.db.** { *; }
-dontwarn androidx.room.paging.**

# ---- kotlinx.serialization -----------------------------------------------
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.dzeck.ailocal.**$$serializer { *; }
-keepclassmembers class com.dzeck.ailocal.** {
    *** Companion;
}
-keepclasseswithmembers class com.dzeck.ailocal.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# ---- OkHttp ---------------------------------------------------------------
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# ---- Jsoup ----------------------------------------------------------------
-dontwarn org.jsoup.**

# ---- Coroutines -----------------------------------------------------------
-dontwarn kotlinx.coroutines.debug.**

# ---- Tink / errorprone (compile-time only annotations) -------------------
-dontwarn com.google.errorprone.annotations.**
-dontwarn com.google.api.client.**
-dontwarn org.joda.time.**
