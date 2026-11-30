package com.ditto.runeraid.cocos;

import android.content.Context;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

/** Generic JNI boundary for the single C++ Ditto instance. Blocking calls belong on the I/O executor. */
public final class NativeDitto {
    private NativeDitto() {}

    public interface StreamListener {
        void onStreamOpen(String peer, String topic, long generation);
        void onStreamMessage(String peer, String topic, long generation, byte[] payload);
        void onStreamClosed(String peer, String topic, long generation, int status);
    }

    public interface StoreObserverListener {
        void onObserverResult(long handleId, String jsonArray);
    }

    public interface PresenceListener {
        void onPresenceGraph(String json);
    }

    private static volatile StreamListener streamListener;
    private static volatile StoreObserverListener storeObserverListener;
    private static volatile PresenceListener presenceListener;
    private static final AtomicLong nextObserverId = new AtomicLong(1L);
    private static final ConcurrentHashMap<Long, StreamListener> hubStreamListeners = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Long, StoreObserverListener> observerListeners = new ConcurrentHashMap<>();
    private static final CopyOnWriteArrayList<PresenceListener> presenceListeners = new CopyOnWriteArrayList<>();

    public static void setStreamListener(StreamListener listener) {
        streamListener = listener;
    }

    public static void setStreamListener(long hubId, StreamListener listener) {
        if (listener == null) hubStreamListeners.remove(hubId);
        else hubStreamListeners.put(hubId, listener);
    }

    public static void setStoreObserverListener(StoreObserverListener listener) {
        storeObserverListener = listener;
    }

    public static void setPresenceListener(PresenceListener listener) {
        presenceListener = listener;
    }

    public static void addPresenceListener(PresenceListener listener) {
        if (listener != null) presenceListeners.addIfAbsent(listener);
    }

    public static void removePresenceListener(PresenceListener listener) {
        presenceListeners.remove(listener);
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
            Context context) {
        open(
                persistenceDirectory,
                databaseId,
                offlineLicense,
                "",
                "",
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
        open(
                persistenceDirectory,
                databaseId,
                offlineLicense,
                "",
                "",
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

    /** Call on the Android main thread. */
    public static void open(
            String persistenceDirectory,
            String databaseId,
            String offlineLicense,
            String connectUrl,
            String developmentToken,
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
                connectUrl,
                developmentToken,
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

    public static String[] missingPermissions() {
        String[] result = nativeMissingPermissions();
        return result != null ? result : new String[0];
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

    public static long registerSubscription(String query, String argumentsJson) {
        return nativeRegisterSubscription(query, argumentsJson);
    }

    public static void cancelSubscription(long handleId) {
        nativeCancelSubscription(handleId);
    }

    public static String[] subscriptionQueries() {
        return nativeSubscriptionQueries();
    }

    public static long registerObserver(String query, String argumentsJson) {
        long handleId = nextObserverId.getAndIncrement();
        return nativeRegisterObserver(handleId, query, argumentsJson);
    }

    public static long registerObserver(
            String query, String argumentsJson, StoreObserverListener listener) {
        long handleId = nextObserverId.getAndIncrement();
        if (listener != null) observerListeners.put(handleId, listener);
        try {
            return nativeRegisterObserver(handleId, query, argumentsJson);
        } catch (Throwable t) {
            observerListeners.remove(handleId);
            throw t;
        }
    }

    public static void cancelObserver(long handleId) {
        observerListeners.remove(handleId);
        nativeCancelObserver(handleId);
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

    public static String presenceGraphJson() {
        byte[] result = nativePresenceGraphJson();
        if (result == null) return "{}";
        return new String(result, StandardCharsets.UTF_8);
    }

    public static boolean isSyncActive() {
        return nativeIsSyncActive();
    }

    public static String defaultTransportsJson() {
        byte[] result = nativeDefaultTransportsJson();
        if (result == null) return "{\"lan\":true,\"bluetoothLe\":true,\"wifiAware\":true}";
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

    public static void refreshPermissions() {
        nativeRefreshPermissions();
    }

    public static void connectTcp(String address) {
        nativeConnectTcp(address);
    }

    public static String version() {
        return nativeVersion();
    }

    public static void bindStream(String topic, boolean reliable) {
        bindStream(0L, topic, reliable);
    }

    public static void bindStream(long hubId, String topic, boolean reliable) {
        nativeBindStream(hubId, topic, reliable);
    }

    public static long connectStream(String peer, String topic, boolean reliable) {
        return connectStream(0L, peer, topic, reliable, 4000L);
    }

    /**
     * Blocking handshake. Returns maxSendSize; call from the I/O executor.
     * The stream's generation is reported to {@link #onNativeStreamOpen}.
     */
    public static long connectStream(String peer, String topic, boolean reliable, long timeoutMs) {
        return connectStream(0L, peer, topic, reliable, timeoutMs);
    }

    public static long connectStream(
            long hubId, String peer, String topic, boolean reliable, long timeoutMs) {
        return nativeConnectStream(hubId, peer, topic, reliable, timeoutMs);
    }

    /** Cancels pending connect() calls matching (peer, topic), or all if empty. */
    public static int cancelConnect(String peer, String topic) {
        return cancelConnect(0L, peer, topic);
    }

    public static int cancelConnect(long hubId, String peer, String topic) {
        return nativeCancelConnect(hubId, peer, topic);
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

    public static boolean closeStream(String peer, String topic, long expectedGeneration) {
        return nativeCloseStream(peer, topic, expectedGeneration);
    }

    public static void closeHub(long hubId) {
        hubStreamListeners.remove(hubId);
        nativeCloseHub(hubId);
    }

    /** POC-only recovery fault. Abandon retains the native stream without closing it. */
    public static boolean dropStream(String peer, String topic, long generation, boolean abandon) {
        return nativeDropStream(peer, topic, generation, abandon);
    }

    /** Current native (peer, topic) slots; abandoned fault streams are not active slots. */
    public static int activeStreamCount() {
        return nativeActiveStreamCount();
    }

    private static StreamListener listenerForHub(long hubId) {
        return hubId != 0L ? hubStreamListeners.get(hubId) : streamListener;
    }

    /** Called from an attached native thread; listeners only enqueue work. */
    public static void onNativeStreamOpen(long hubId, String peer, String topic, long generation) {
        StreamListener listener = listenerForHub(hubId);
        if (listener != null) listener.onStreamOpen(peer, topic, generation);
    }

    /** Called from an attached native thread; listeners only enqueue the owned bytes. */
    public static void onNativeStreamMessage(
            long hubId, String peer, String topic, long generation, byte[] payload) {
        StreamListener listener = listenerForHub(hubId);
        if (listener != null) listener.onStreamMessage(peer, topic, generation, payload);
    }

    /** Called from an attached native thread when a stream reaches its terminal status. */
    public static void onNativeStreamClosed(
            long hubId, String peer, String topic, long generation, int status) {
        StreamListener listener = listenerForHub(hubId);
        if (listener != null) listener.onStreamClosed(peer, topic, generation, status);
    }

    /** Called from an attached native thread when a StoreObserver delivers a query result JSON array. */
    public static void onNativeStoreObserver(long handleId, byte[] jsonBytes) {
        if (jsonBytes == null) return;
        StoreObserverListener specific = observerListeners.get(handleId);
        StoreObserverListener fallback = storeObserverListener;
        if (specific == null && fallback == null) return;
        String json = new String(jsonBytes, StandardCharsets.UTF_8);
        if (specific != null) specific.onObserverResult(handleId, json);
        else fallback.onObserverResult(handleId, json);
    }

    /** Called from an attached native thread when PresenceObserver delivers an updated PresenceGraph JSON. */
    public static void onNativePresenceGraph(byte[] jsonBytes) {
        if (jsonBytes == null) return;
        PresenceListener legacy = presenceListener;
        boolean hasSubscribers = !presenceListeners.isEmpty();
        if (legacy == null && !hasSubscribers) return;
        String json = new String(jsonBytes, StandardCharsets.UTF_8);
        if (legacy != null) legacy.onPresenceGraph(json);
        for (PresenceListener listener : presenceListeners) {
            listener.onPresenceGraph(json);
        }
    }

    public static void close() {
        streamListener = null;
        storeObserverListener = null;
        presenceListener = null;
        hubStreamListeners.clear();
        observerListeners.clear();
        presenceListeners.clear();
        nativeClose();
    }

    private static native void nativeOpen(
            String persistenceDirectory,
            String databaseId,
            String offlineLicense,
            String connectUrl,
            String developmentToken,
            String tcpServer,
            boolean listenTcp,
            boolean enableDataStreams,
            boolean startSync,
            boolean enableLan,
            boolean enableBluetoothLe,
            boolean enableWifiAware,
            String peerMetadataJson,
            Context context);

    private static native String[] nativeMissingPermissions();

    private static native byte[] nativeExecute(String query, String argumentsJson);

    private static native void nativeSetTestDqlDelayMs(long delayMs);

    private static native void nativeSetTestRegisterStreamDelayMs(long delayMs);

    private static native long nativeRegisterSubscription(String query, String argumentsJson);

    private static native void nativeCancelSubscription(long handleId);

    private static native String[] nativeSubscriptionQueries();

    private static native long nativeRegisterObserver(long handleId, String query, String argumentsJson);

    private static native void nativeCancelObserver(long handleId);

    private static native String nativeLocalPeerKey();

    private static native byte[] nativeLocalDeviceName();

    private static native void nativeSetPeerMetadata(String jsonString);

    private static native byte[] nativePresencePeersJson();

    private static native byte[] nativePresenceGraphJson();

    private static native boolean nativeIsSyncActive();

    private static native byte[] nativeDefaultTransportsJson();

    private static native void nativeSetTransports(
            boolean enableLan,
            boolean enableBluetoothLe,
            boolean enableWifiAware,
            String tcpServer,
            boolean listenTcp);

    private static native void nativeRefreshPermissions();

    private static native void nativeConnectTcp(String address);

    private static native String nativeVersion();

    private static native void nativeBindStream(long hubId, String topic, boolean reliable);

    private static native long nativeConnectStream(
            long hubId, String peer, String topic, boolean reliable, long timeoutMs);

    private static native int nativeCancelConnect(long hubId, String peer, String topic);

    private static native boolean nativeSendStream(String peer, String topic, long generation, byte[] payload);

    private static native boolean nativeCloseStream(String peer, String topic, long expectedGeneration);

    private static native void nativeCloseHub(long hubId);

    private static native boolean nativeDropStream(
            String peer, String topic, long generation, boolean abandon);

    private static native int nativeActiveStreamCount();

    private static native void nativeClose();
}
