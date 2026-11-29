# Release（R8）混淆规则。
#
# GeckoView 的 AAR 自带 proguard.txt（-keep class org.mozilla.geckoview.** 等），
# 会自动合并进来，这里只补本项目自己的部分。

# 保留注解/泛型/内部类信息：GeckoView 与 Compose 都依赖反射读取签名
-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*

# 清单里声明的组件由 AGP 自动 keep，这里显式兜底，避免换 AGP 版本后失效
-keep class com.tengwear.browser.MainActivity { <init>(...); }
-keep class com.tengwear.browser.KernelPack$* { *; }

# 枚举通过 valueOf 反序列化（SharedPreferences 里存的是名字）
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# GeckoView 含大量可选依赖（WebRTC / 崩溃上报等），缺失时只警告不报错
-dontwarn org.mozilla.**
-dontwarn mozilla.**
