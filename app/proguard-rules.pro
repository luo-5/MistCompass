-keep class io.github.luo5.mistcompass.hook.** { *; }
-keep class * implements de.robv.android.xposed.IXposedHookLoadPackage { *; }
# Android manifest components (including the tile and debug provider) are roots
# in AAPT's generated rules. Only annotated bridge methods are called by JS.
-keepattributes RuntimeVisibleAnnotations
-keepclassmembers class io.github.luo5.mistcompass.ui.MapPickerActivity$MapJsBridge {
    @android.webkit.JavascriptInterface <methods>;
}
-dontwarn de.robv.android.xposed.**
