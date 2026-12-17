-keepattributes Signature,InnerClasses,EnclosingMethod,SourceFile,LineNumberTable

-keep class com.linkly.protocol.** { *; }
-keep class com.linkly.app.MainActivity { *; }
-keep class com.linkly.app.net.LinklyConnectionService { *; }
-keep class com.linkly.app.net.LinklyTransportManager { *; }
-keep class com.linkly.app.pen.PenCanvasView { *; }
-keep class com.linkly.app.BuildConfig { *; }

# Jetpack Compose & Kotlin Coroutines (R8 Full Mode safe)
-keepclassmembers class * {
    @androidx.compose.runtime.Composable <methods>;
}
-keep class androidx.navigation.** { *; }
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler
-dontwarn kotlinx.coroutines.**

# Google Code Scanner / ML Kit / Play Services
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.common.annotation.KeepName { *; }
-keepclassmembers class * {
    @com.google.android.gms.common.annotation.KeepName *;
}
-dontwarn com.google.mlkit.**
-dontwarn com.google.android.gms.**

# OkHttp & Okio
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn java.lang.invoke.StringConcatFactory
