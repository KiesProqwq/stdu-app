# kotlinx.serialization 1.13.0 已自带基于 -if @Serializable 的精确 consumer rules，
# 无需通配保留全包 Companion；仅保留注解消噪。
-dontnote kotlinx.serialization.AnnotationsKt

# Release 移除低级别调试日志，减小 DEX 体积并减少运行期字符串拼接
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}

# OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**

# WebView JS Bridge（仅保留 @JavascriptInterface 标注方法）
-keepattributes *Annotation*
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# AGP 9+ 开启 R8 strictFullModeForKeepRules 后，firebase-components:16.1.0 自带的
# `-keep class * implements ComponentRegistrar` 不再隐式保留无参构造，
# 导致 ML Kit BarcodeRegistrar 注册失败，Release 包调用扫码/相册识图必抛 NPE。
-keep class * implements com.google.firebase.components.ComponentRegistrar {
    <init>();
}
