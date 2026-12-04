#ifndef RUNERAID_NATIVE_DITTO_FACADE_H
#define RUNERAID_NATIVE_DITTO_FACADE_H

#include <Ditto.h>

#include <jni.h>

#include <atomic>
#include <condition_variable>
#include <cstdint>
#include <map>
#include <memory>
#include <mutex>
#include <string>
#include <utility>
#include <vector>

/** One process-wide C++ Ditto instance, with blocking store calls made by the caller's I/O thread. */
class NativeDittoFacade : public std::enable_shared_from_this<NativeDittoFacade> {
public:
    struct Options {
        std::string persistenceDirectory;
        std::string databaseId;
        std::string offlineLicense;
        std::string connectUrl;
        std::string developmentToken;
        std::string tcpServer;
        bool listenTcp = false;
        bool enableDataStreams = true;
        bool startSync = true;
        bool enableLan = true;
        bool enableBluetoothLe = true;
        bool enableWifiAware = true;
        bool enableAwdl = true;
        std::string peerMetadataJson;
    };

    /** Must be called on the Android main thread, or another correctly attached/class-loaded thread. */
    static std::shared_ptr<NativeDittoFacade> open(JNIEnv* env, jobject context, Options options);
    static std::shared_ptr<NativeDittoFacade> current();
    static void closeCurrent();
    static jobjectArray missingPermissions(JNIEnv* env);

    /** Blocking. Call only from the I/O executor, never the render or rules/session thread. */
    std::string execute(const std::string& query, const std::string& argumentsJson);
    /** Test-only one-shot blocking delay inside the next execute() call (Stage 4 DQL fault injection). */
    void setTestDqlDelayMs(long long delayMs);
    /** Test-only one-shot delay between allocateStreamGeneration() and registerStream() in connectStream(). */
    void setTestRegisterStreamDelayMs(long long delayMs);

    /** Retains the registration until cancelSubscription() or closeCurrent(). */
    int64_t registerSubscription(const std::string& query, const std::string& argumentsJson);
    void cancelSubscription(int64_t handleId);
    std::vector<std::string> subscriptionQueries();

    /** Retains the observer until cancelObserver() or closeCurrent(). */
    int64_t registerObserver(int64_t handleId, const std::string& query, const std::string& argumentsJson);
    void cancelObserver(int64_t handleId);

    std::string localPeerKey();
    std::string localDeviceName();
    void setPeerMetadata(const std::string& jsonString);
    std::string presencePeersJson();
    std::string presenceGraphJson();
    bool isSyncActive();
    std::string defaultTransportsJson();
    void setTransports(bool enableLan, bool enableBluetoothLe, bool enableWifiAware,
                       const std::string& tcpServer, bool listenTcp);
    void refreshPermissions();
    void connectTcp(const std::string& address);

    /** Raw-byte Data Streams only. Wire envelopes and session rules remain in Kotlin. */
    void bindStream(uint64_t hubId, const std::string& topic, bool reliable);
    /** Blocking handshake. Call from the I/O executor, then publish the result to its session executor. */
    size_t connectStream(uint64_t hubId, const std::string& peer, const std::string& topic, bool reliable,
                         long long timeoutMs = 4000);
    /** Cancels in-flight connect() calls for (peer, topic), or all pending connects if peer/topic are empty. */
    int cancelConnect(uint64_t hubId, const std::string& peer, const std::string& topic);
    bool sendStream(const std::string& peer, const std::string& topic,
                    uint64_t expectedGeneration, const std::vector<uint8_t>& payload);
    /** Closes one active stream (expectedGeneration == 0 closes whichever generation is active). */
    bool closeStream(const std::string& peer, const std::string& topic, uint64_t expectedGeneration = 0);
    /** Non-closing teardown for a single StreamHub: cancels its pending connects and closes its streams and acceptors without closing Ditto. */
    void closeHub(uint64_t hubId);
    /** POC recovery fault: close one current stream, or retain it abandoned without closing. */
    bool dropStream(const std::string& peer, const std::string& topic,
                    uint64_t expectedGeneration, bool abandon);
    size_t activeStreamCount();

    std::shared_ptr<ditto::Ditto> ditto();

private:
    using StreamKey = std::pair<std::string, std::string>;
    struct StreamEntry {
        uint64_t hubId = 0;
        std::shared_ptr<ditto::DittoDataStream> stream;
        uint64_t generation = 0;
    };
    struct AcceptorEntry {
        uint64_t hubId = 0;
        std::string topic;
        std::shared_ptr<ditto::DittoDataStreamAcceptor> acceptor;
    };

    explicit NativeDittoFacade(std::shared_ptr<ditto::Ditto> ditto);
    void startObservingPresence();
    void emitPresenceGraph(const ditto::PresenceGraph& graph);
    void emitStoreObserver(int64_t handleId, const ditto::QueryResult& result);
    void acceptStream(uint64_t hubId, const std::string& topic,
                      ditto::DittoDataStreamAcceptorCandidate candidate);
    void registerStream(uint64_t hubId, const std::string& peer, const std::string& topic,
                        uint64_t generation, std::shared_ptr<ditto::DittoDataStream> stream);
    void watchStream(uint64_t hubId, const std::string& peer, const std::string& topic, uint64_t generation,
                     const std::shared_ptr<ditto::DittoDataStream>& stream);
    void receiveStream(uint64_t hubId, const std::string& peer, const std::string& topic, uint64_t generation,
                       const ditto::DittoDataStreamInbound& message);
    void streamClosed(uint64_t hubId, const std::string& peer, const std::string& topic, uint64_t generation,
                      ditto::DittoDataStreamStatus status);

    struct PendingConnectionEntry {
        uint64_t id;
        uint64_t hubId = 0;
        StreamKey key;
        std::shared_ptr<ditto::DittoDataStreamConnection> connection;
    };

    std::mutex mutex;
    std::shared_ptr<ditto::Ditto> instance;
    bool defaultLan = true;
    bool defaultBluetoothLe = true;
    bool defaultWifiAware = true;
    std::map<int64_t, std::shared_ptr<ditto::SyncSubscription>> subscriptions;
    int64_t nextSubscriptionId = 1;
    std::map<int64_t, std::shared_ptr<ditto::StoreObserver>> storeObservers;
    int64_t nextObserverId = 1;
    ditto::PresenceObserver presenceObserver;
    std::vector<AcceptorEntry> acceptors;
    std::map<StreamKey, StreamEntry> streams;
    std::vector<PendingConnectionEntry> pendingConnections;
    std::vector<uint64_t> closedHubs;
    uint64_t nextPendingConnectId = 1;
    /** Test-only half-open streams. Their real callbacks retain their original generation. */
    std::vector<std::pair<StreamKey, StreamEntry>> abandonedStreams;
    /**
     * The highest generation ever registered for a (peer, topic). A generation that arrives late
     * (after a newer one has already been registered) is refused, so an out-of-order accept/connect
     * completion can never replace a newer active stream.
     */
    std::map<StreamKey, uint64_t> generationHighWater;
    long long testDqlDelayMs = 0;
    long long testRegisterStreamDelayMs = 0;
    std::mutex faultMutex;
    std::condition_variable faultCv;
    std::atomic<bool> closingFault{false};
};

#endif
