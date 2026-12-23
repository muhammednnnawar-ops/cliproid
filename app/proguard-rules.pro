# Keep Shizuku API & Provider
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }
-dontwarn rikka.shizuku.**
-dontwarn moe.shizuku.**

# Keep HiddenApiBypass
-keep class org.lsposed.hiddenapibypass.** { *; }
-dontwarn org.lsposed.hiddenapibypass.**
-dontwarn sun.misc.Unsafe

# Keep Android hidden clipboard AIDL interfaces used via reflection
-keep class android.content.IOnPrimaryClipChangedListener { *; }
-keep class android.content.IOnPrimaryClipChangedListener$** { *; }
-keep class android.content.IClipboard { *; }
-keep class android.content.IClipboard$** { *; }
-dontwarn android.content.IClipboard**
-dontwarn android.content.IOnPrimaryClipChangedListener**
