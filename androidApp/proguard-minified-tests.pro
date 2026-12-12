# Rules of the `minified` build type only, never of release (issue #82).
#
# The instrumented tests run against the minified build replay the protocol vectors through
# ProtocolCodec. R8 inlines and removes its methods in the app, which the test APK, linked
# against the app's mapping, then cannot call. Keeping these two entry points changes nothing
# else: the serializers they reach are shrunk and obfuscated as in release.
-keep class com.randompic.protocol.ProtocolCodec {
    public static final com.randompic.protocol.ProtocolCodec INSTANCE;
    public final byte[] encode(com.randompic.protocol.NetMessage);
    public final com.randompic.protocol.NetMessage decode(byte[]);
}

# The test APK does not carry the libraries the app already ships (androidx.tracing, Kotlin's
# standard library): it calls the app's copy, where R8 removed what the app does not use. Keep
# what the test runner (androidx.test) and ProtocolVectorsOnDeviceTest call, or the
# instrumentation crashes at start ("Process crashed", CI run 48870856336). Only these methods
# are kept: the rest of these libraries is shrunk as in release.
# scripts/check-minified-test-references.py lists what is missing, without a device.
# A Kotlin facade (StringsKt) inherits its methods from file parts (StringsKt__StringsJVMKt):
# the `**` keeps the method where it is declared.
-keep class androidx.tracing.Trace {
    public static <methods>;
}
-keep class kotlin.jvm.internal.Lambda {
    <init>(int);
}
-keep class kotlin.LazyKt** {
    public static kotlin.Lazy lazy(kotlin.jvm.functions.Function0);
}
-keep class kotlin.collections.MapsKt** {
    public static int mapCapacity(int);
}
-keep class kotlin.io.CloseableKt** {
    public static void closeFinally(java.io.Closeable, java.lang.Throwable);
}
-keep class kotlin.io.TextStreamsKt** {
    public static java.lang.String readText(java.io.Reader);
}
-keep class kotlin.ranges.RangesKt** {
    public static int coerceAtLeast(int, int);
}
-keep class kotlin.text.StringsKt** {
    public static boolean endsWith$default(java.lang.String, java.lang.String, boolean, int, java.lang.Object);
}
-keep class kotlin.collections.CollectionsKt** {
    public static int collectionSizeOrDefault(java.lang.Iterable, int);
}
