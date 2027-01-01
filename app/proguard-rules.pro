# LSPosed loads this class by name from META-INF/xposed/java_init.list.
-keep class io.mo.xatype.XiaoAiTypeModule {
    public <init>();
    public *;
}
