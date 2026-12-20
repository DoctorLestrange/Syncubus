# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# If your project uses WebView with JS, uncomment the following
# and specify the fully qualified class name to the JavaScript interface
# class:
#-keepclassmembers class fqcn.of.javascript.interface.for.webview {
#   public *;
#}

# Uncomment this to preserve the line number information for
# debugging stack traces.
# Preserve line numbers for release crash reports logged to SyncLog.
-keepattributes SourceFile,LineNumberTable
-keepattributes Signature, InnerClasses, EnclosingMethod, *Annotation*

# If you keep the line number information, uncomment this to
# hide the original source file name.
#-renamesourcefileattribute SourceFile

# don't change names or run aggressive R8 optimizations/class merging —
# this is open source, native librclone.so dominates APK size, and AGP 9
# removes proguard-android.txt (which previously supplied -dontoptimize).
-dontobfuscate
-dontoptimize

# ignore okhttp conscrypt warning
-dontwarn okhttp3.internal.platform.ConscryptPlatform

# keep model classes
# -keep public class ca.pkay.rcloneexplorer.RcloneRcd.*
# Explicit Jackson keep rules (independent of Retrofit/other consumer rules).
-keep public class * extends com.fasterxml.jackson.core.type.TypeReference
-keep class com.fasterxml.jackson.annotation.** { *; }
-keep class com.fasterxml.jackson.databind.ObjectMapper { *; }
-keep class ca.pkay.rcloneexplorer.** { *; }
-keep class de.felixnuesse.** { *; }
-keep class io.github.x0b.safdav.** { *; }

# Keep AndroidX startup/lifecycle/WorkManager entry points and Fragment no-arg constructors.
# R8 full mode (default in AGP 9) strips `<init>()` when a consumer rule only keeps the class name.
-keep class androidx.startup.** { *; }
-keep class androidx.lifecycle.ProcessLifecycleInitializer { *; }
-keep class androidx.work.WorkManagerInitializer { *; }
-keep class * extends androidx.room.RoomDatabase {
    void <init>();
}
-keep class * extends androidx.work.InputMerger {
    public <init>();
}
-keep public class * implements com.bumptech.glide.module.GlideModule {
    public <init>();
}
-keep public class * extends com.fasterxml.jackson.core.type.TypeReference {
    <init>();
}
-keepclassmembers class * extends androidx.fragment.app.Fragment {
    public <init>();
}


-dontwarn org.bouncycastle.jsse.BCSSLParameters
-dontwarn org.bouncycastle.jsse.BCSSLSocket
-dontwarn org.bouncycastle.jsse.provider.BouncyCastleJsseProvider
-dontwarn org.bouncycastle.**
-keep class org.bouncycastle.crypto.** { *; }
-dontwarn org.conscrypt.Conscrypt$Version
-dontwarn org.conscrypt.Conscrypt
-dontwarn org.conscrypt.ConscryptHostnameVerifier
-dontwarn org.openjsse.javax.net.ssl.SSLParameters
-dontwarn org.openjsse.javax.net.ssl.SSLSocket
-dontwarn org.openjsse.net.ssl.OpenJSSE
