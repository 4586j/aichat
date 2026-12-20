# ProGuard rules for QiYi Companion

# Kotlinx Serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.qiyi.companion.**$$serializer { *; }
-keepclassmembers class com.qiyi.companion.** {
    *** Companion;
}
-keepclasseswithmembers class com.qiyi.companion.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Room Entities & DAOs
-keep class com.qiyi.companion.data.db.** { *; }
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class *
-keep @androidx.room.Dao interface *

# OkHttp & Coroutines
-dontwarn okhttp3.**
-dontwarn okio.**
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}

# Security Crypto / Tink
-keepclassmembers class * extends com.google.crypto.tink.shaded.protobuf.GeneratedMessageLite { *; }
-dontwarn com.google.crypto.tink.**

# JSch SSH reflection-loaded algorithms, ciphers, KEX, and key types
-keep class com.jcraft.jsch.** { *; }
-dontwarn com.jcraft.jsch.**
-dontwarn org.bouncycastle.**
-dontwarn com.sun.jna.**

# Kotlin Metadata & Serialization reflection safety
-keepattributes Signature, Exceptions, InnerClasses, EnclosingMethod
-keep class kotlinx.serialization.json.JsonObject
-keep class kotlinx.serialization.json.JsonArray
-keep class kotlinx.serialization.json.JsonPrimitive
-keep class kotlinx.serialization.json.JsonElement
-keep class kotlinx.serialization.json.JsonNull
-dontwarn kotlinx.serialization.**

# Strip verbose debug logs in Release builds
-assumenosideeffects class android.util.Log {
    public static int d(...);
    public static int v(...);
}
