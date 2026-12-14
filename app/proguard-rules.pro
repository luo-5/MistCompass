-keep class io.github.luo5.mistcompass.hook.** { *; }
-keep class * implements de.robv.android.xposed.IXposedHookLoadPackage { *; }
-keepattributes JavascriptInterface
-keep class io.github.luo5.mistcompass.ui.MapPickerActivity$MapJsBridge { *; }
-keepclassmembers class io.github.luo5.mistcompass.ui.MapPickerActivity$MapJsBridge {
    <methods>;
}
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-dontwarn de.robv.android.xposed.**
