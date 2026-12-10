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
