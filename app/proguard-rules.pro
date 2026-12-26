-keep class com.simple.storage.** { *; }

# Services are created by the framework from the manifest; keep them and their members.
-keep class com.simple.storage.CacheAccessibilityService { *; }
-keep class com.simple.storage.CleanSchedulerService { *; }

# Shizuku: ShizukuHelper calls Shizuku.newProcess through reflection, and the provider
# and AIDL/Binder classes are looked up by name.
-keep class com.simple.storage.ShizukuHelper { *; }
-keep class rikka.shizuku.** { *; }
-keep interface rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }
-keep interface moe.shizuku.** { *; }
-keep class * implements android.os.IInterface { *; }
-keepclassmembers class * implements android.os.Parcelable {
    public static final ** CREATOR;
}
-dontwarn rikka.shizuku.**
-dontwarn moe.shizuku.**
