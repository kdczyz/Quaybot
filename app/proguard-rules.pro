# R8 规则（release 开启 minify + shrinkResources 后生效）。
# 目标：保留序列化/SSH/网络层的反射入口，同时裁掉 release 的调试日志。

# ---- kotlinx.serialization ----
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.dsh.remote.**$$serializer { *; }
-keepclassmembers class com.dsh.remote.** {
    *** Companion;
}
-keepclasseswithmembers class com.dsh.remote.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# ---- JSch（内部有反射/回调）----
-keep class com.jcraft.jsch.** { *; }
-dontwarn com.jcraft.jsch.**

# ---- OkHttp / Okio ----
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# ---- release 日志裁剪：保留 w/e 便于线上排障，移除 d/v/i ----
-assumenosideeffects class android.util.Log {
    public static *** d(...);
    public static *** v(...);
    public static *** i(...);
}
# ---- Tink（security-crypto 传递依赖）编译期注解 ----
-dontwarn com.google.errorprone.annotations.**
