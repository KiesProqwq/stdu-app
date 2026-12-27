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
