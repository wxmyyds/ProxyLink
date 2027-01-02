# Loaded by name from META-INF/xposed/java_init.list, not from an Android component.
-keep class io.github.wxmyyds.proxylink.HotspotHook { *; }

# Invoked by Android app_process, only for a confirmed subscription addition.
-keep class io.github.wxmyyds.proxylink.SubscriptionWriter {
    public static void main(java.lang.String[]);
}
