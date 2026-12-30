-dontobfuscate
-dontoptimize
-keepattributes *
# Reached by name, by Android or by Shizuku.
-keep class dev.doorman.** { *; }
-keep class rikka.** { *; }
-keep class moe.shizuku.** { *; }
-keep class org.lsposed.** { *; }
# Parts of Android that the libraries above call without it being in the SDK.
-dontwarn dalvik.**
-dontwarn libcore.**
-dontwarn sun.**
-dontwarn android.**
# Finding the fold: these come from the phone.
-keep class androidx.window.** { *; }
-dontwarn androidx.window.extensions.**
-dontwarn androidx.window.sidecar.**
