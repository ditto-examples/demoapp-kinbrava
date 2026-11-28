package com.ditto.runeraid.cocos;

import android.content.Context;

import java.nio.charset.StandardCharsets;

/** Generic JNI boundary for the single C++ Ditto instance. Blocking calls belong on the POC I/O executor. */
public final class NativeDitto {
    private NativeDitto() {}

    /** Call on the Android main thread. */
    public static void open(
            String persistenceDirectory,
            String databaseId,
            String offlineLicense,
            String tcpServer,
            boolean listenTcp,
            boolean enableDataStreams,
            boolean startSync,
            Context context) {
        open(
                persistenceDirectory,
                databaseId,
                offlineLicense,
                tcpServer,
                listenTcp,
                enableDataStreams,
                startSync,
                false,
                false,
                false,
                "",
                context);
    }

    /** Call on the Android main thread. */
    public static void open(
            String persistenceDirectory,
            String databaseId,
            String offlineLicense,
            String tcpServer,
            boolean listenTcp,
            boolean enableDataStreams,
            boolean startSync,
            boolean enableLan,
            boolean enableBluetoothLe,
            boolean enableWifiAware,
            String peerMetadataJson,
            Context context) {
        nativeOpen(
                persistenceDirectory,
                databaseId,
                offlineLicense,
                tcpServer,
                listenTcp,
                enableDataStreams,
                startSync,
                enableLan,
                enableBluetoothLe,
                enableWifiAware,
                peerMetadataJson,
                context);
    }

    /** Blocking. Returns a UTF-8 JSON array of selected documents (empty for writes). */
    public static String execute(String query, String argumentsJson) {
        byte[] result = nativeExecute(query, argumentsJson);
        if (result == null) throw new IllegalStateException("Native DQL returned no result");
        return new String(result, StandardCharsets.UTF_8);
    }

    /** Test-only one-shot blocking delay inside the next execute() call (Stage 4 DQL fault injection). */
    public static void setTestDqlDelayMs(long delayMs) {
        nativeSetTestDqlDelayMs(delayMs);
    }

    /** Test-only one-shot delay between generation allocation and stream registration in connectStream(). */
    public static void setTestRegisterStreamDelayMs(long delayMs) {
        nativeSetTestRegisterStreamDelayMs(delayMs);
    }

    public static void registerSubscription(String query, String argumentsJson) {
        nativeRegisterSubscription(query, argumentsJson);
    }

    public static String[] subscriptionQueries() {
        return nativeSubscriptionQueries();
    }

    public static String localPeerKey() {
        return nativeLocalPeerKey();
    }

    public static String localDeviceName() {
        byte[] result = nativeLocalDeviceName();
        if (result == null) return "";
        return new String(result, StandardCharsets.UTF_8);
    }

    public static void setPeerMetadata(String jsonString) {
        nativeSetPeerMetadata(jsonString);
    }

    public static String presencePeersJson() {
        byte[] result = nativePresencePeersJson();
        if (result == null) return "[]";
        return new String(result, StandardCharsets.UTF_8);
    }

    public static void setTransports(
            boolean enableLan,
            boolean enableBluetoothLe,
            boolean enableWifiAware,
            String tcpServer,
            boolean listenTcp) {
        nativeSetTransports(enableLan, enableBluetoothLe, enableWifiAware, tcpServer, listenTcp);
    }

    public static String version() {
        return nativeVersion();
    }

    public static void bindStream(String topic, boolean reliable) {
        nativeBindStream(topic, reliable);
    }

    /**
     * Blocking handshake. Returns maxSendSize; call from the POC I/O executor.
     * The stream's generation is reported to {@link #onNativeStreamOpen}.
     */
    public static long connectStream(String peer, String topic, boolean reliable) {
        return nativeConnectStream(peer, topic, reliable);
    }

    /** Cancels pending connect() calls matching (peer, topic), or all if empty. */
    public static int cancelConnect(String peer, String topic) {
        return nativeCancelConnect(peer, topic);
    }

    /**
     * Non-blocking raw-byte send. Wire encoding and sequence numbers belong to the session.
     *
     * @param generation the generation reported by {@link #onNativeStreamOpen}; a send against a
     *     replaced or closed stream is refused instead of going to the wrong peer.
     */
    public static boolean sendStream(String peer, String topic, long generation, byte[] payload) {
        return nativeSendStream(peer, topic, generation, payload);
    }

    /** POC-only recovery fault. Abandon retains the native stream without closing it. */
    public static boolean dropStream(String peer, String topic, long generation, boolean abandon) {
        return nativeDropStream(peer, topic, generation, abandon);
    }

    /** Current native (peer, topic) slots; abandoned fault streams are not active slots. */
    public static int activeStreamCount() {
        return nativeActiveStreamCount();
    }

    /** Called from an attached native thread; the POC only enqueues work. */
    public static void onNativeStreamOpen(String peer, String topic, long generation) {
        PocArenaSmoke.onStreamOpen(peer, topic, generation);
    }

    /** Called from an attached native thread; the POC only enqueues the owned bytes. */
    public static void onNativeStreamMessage(String peer, String topic, long generation, byte[] payload) {
        PocArenaSmoke.onStreamMessage(peer, topic, generation, payload);
    }

    /** Called from an attached native thread when a stream reaches its terminal status. */
    public static void onNativeStreamClosed(String peer, String topic, long generation, int status) {
        PocArenaSmoke.onStreamClosed(peer, topic, generation, status);
    }

    public static void close() {
        nativeClose();
    }

    private static native void nativeOpen(
            String persistenceDirectory,
            String databaseId,
            String offlineLicense,
            String tcpServer,
            boolean listenTcp,
            boolean enableDataStreams,
            boolean startSync,
            boolean enableLan,
            boolean enableBluetoothLe,
            boolean enableWifiAware,
            String peerMetadataJson,
            Context context);

    private static native byte[] nativeExecute(String query, String argumentsJson);

    private static native void nativeSetTestDqlDelayMs(long delayMs);

    private static native void nativeSetTestRegisterStreamDelayMs(long delayMs);

    private static native void nativeRegisterSubscription(String query, String argumentsJson);

    private static native String[] nativeSubscriptionQueries();

    private static native String nativeLocalPeerKey();

    private static native byte[] nativeLocalDeviceName();

    private static native void nativeSetPeerMetadata(String jsonString);

    private static native byte[] nativePresencePeersJson();

    private static native void nativeSetTransports(
            boolean enableLan,
            boolean enableBluetoothLe,
            boolean enableWifiAware,
            String tcpServer,
            boolean listenTcp);

    private static native String nativeVersion();

    private static native void nativeBindStream(String topic, boolean reliable);

    private static native long nativeConnectStream(String peer, String topic, boolean reliable);

    private static native int nativeCancelConnect(String peer, String topic);

    private static native boolean nativeSendStream(String peer, String topic, long generation, byte[] payload);

    private static native boolean nativeDropStream(
            String peer, String topic, long generation, boolean abandon);

    private static native int nativeActiveStreamCount();

    private static native void nativeClose();
}
