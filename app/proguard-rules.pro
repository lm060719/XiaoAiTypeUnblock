# Conscrypt's KitKat and pre-KitKat socket adapters reference hidden platform
# types absent from android.jar. The app requires API 26 or newer.
-dontwarn com.android.org.conscrypt.SSLParametersImpl
-dontwarn org.apache.harmony.xnet.provider.jsse.SSLParametersImpl

# Wireless ADB pairing uses these Conscrypt entry points via reflection.
-keep class org.conscrypt.OpenSSLProvider { public <init>(); }
-keep class org.conscrypt.Conscrypt { public static *** exportKeyingMaterial(...); }

# LSPosed loads this class by name from META-INF/xposed/java_init.list.
-keep class io.mo.xatype.XiaoAiTypeModule {
    public <init>();
    public *;
}
