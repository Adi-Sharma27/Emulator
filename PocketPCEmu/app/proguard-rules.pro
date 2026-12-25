-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class com.pocketpc.emu.bridge.** { *; }
-dontwarn org.slf4j.**
-dontwarn com.github.junrar.**
-dontwarn org.apache.commons.compress.**
