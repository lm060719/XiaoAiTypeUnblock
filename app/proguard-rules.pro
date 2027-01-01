# LSPosed loads this class by name from META-INF/xposed/java_init.list.
-keep class io.mo.xatype.XiaoAiTypeModule {
    public <init>();
    public *;
}

# The hooks, compat helpers and config are installed / reflected on from Xposed,
# so keep the whole module graph from being renamed or stripped in release builds.
-keep class io.mo.xatype.** { *; }
-keep interface io.mo.xatype.** { *; }
