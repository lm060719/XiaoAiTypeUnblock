# LSPosed loads this class by name from META-INF/xposed/java_init.list.
-keep class org.conscrypt.OpenSSLProvider { public <init>(); }
-keep class org.conscrypt.Conscrypt { public static *** exportKeyingMaterial(...); }
-keep class io.mo.xatype.XiaoAiTypeModule {
    public <init>();
    public *;
}
