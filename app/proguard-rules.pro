# The hooks, compat helpers and config are installed / reflected on from Xposed,
# so keep the whole module graph from being renamed or stripped in release builds.
# This also covers io.mo.xatype.XiaoAiTypeModule, which LSPosed loads by name from
# META-INF/xposed/java_init.list.
-keep class io.mo.xatype.** { *; }
-keep interface io.mo.xatype.** { *; }
