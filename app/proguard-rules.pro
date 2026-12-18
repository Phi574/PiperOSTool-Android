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
#-keepattributes SourceFile,LineNumberTable

# If you keep the line number information, uncomment this to
# hide the original source file name.
#-renamesourcefileattribute SourceFile
# Preserve runtime JavaScript bridge entry points and reflection metadata.
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
# Android parcelable creators are referenced by framework reflection.
-keepclassmembers class * implements android.os.Parcelable {
    public static final android.os.Parcelable$Creator CREATOR;
}

# app_process launches this entry point by its literal class name.
-keep class com.piperostool.privileged.server.PiperShellServer { public static void main(java.lang.String[]); }
# Native AirPlay code uses JNI names and callbacks.
-keep class io.github.jqssun.airplay.** { *; }

# The bundled archive helper references a desktop reflection type.
-dontwarn java.lang.reflect.AnnotatedType


# Preserve names used by the bundled APK editor's reflection code.
-keep class com.reandroid.** { *; }

# AppCompat's inflater implements framework callbacks called by Android at startup.
-keep class androidx.appcompat.** { *; }
-keepclassmembers class * implements android.view.LayoutInflater$Factory2 { *; }


# Avoid optimizer rewrites of Android framework callbacks and XML inflation.
-dontoptimize
