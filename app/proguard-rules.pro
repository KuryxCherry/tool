-keep class io.kuryx.pulse.BuildConfig { *; }
-keep class io.kuryx.pulse.xposed.PulseXposedEntry { *; }
-keep class io.kuryx.pulse.xposed.** { *; }
-keep class io.github.libxposed.** { *; }
-dontwarn io.github.libxposed.**
-assumenosideeffects class android.util.Log {
    public static int d(...);
    public static int v(...);
}
