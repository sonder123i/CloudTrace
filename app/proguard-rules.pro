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
-keep class com.baidu.** {*;}
-keep class vi.com.** {*;}
-keep class com.baidu.vi.** {*;}
-dontwarn com.baidu.**

# OkHttp platform used only on JVM and when Conscrypt and other security providers are available.
-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# 发布包剥离调试日志，避免坐标等敏感信息进入 logcat（debug 不受影响）
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}

# 云迹 Lab 的 LSPosed 模块入口：assets/xposed_init 用类名反射加载，不能被 R8 改名/裁剪。标准版没有这些类。
-keep class com.zcshou.gogogo.lab.hook.** { *; }
-keep class com.zcshou.gogogo.lab.LabMapCenter { *; }
-keep class com.zcshou.gogogo.lab.LabMapCenter$* { *; }
-dontwarn de.robv.android.xposed.**
