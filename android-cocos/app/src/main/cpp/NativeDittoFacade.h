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
        std::string tcpServer;
        bool listenTcp = false;
        bool enableDataStreams = true;
        bool startSync = true;
        bool enableLan = false;
        bool enableBluetoothLe = false;
        bool enableWifiAware = false;
        bool enableAwdl = false;
        std::string peerMetadataJson;
    };

    /** Must be called on the Android main thread, or another correctly attached/class-loaded thread. */
    static std::shared_ptr<NativeDittoFacade> open(JNIEnv* env, jobject context, Options options);
    static std::shared_ptr<NativeDittoFacade> current();
    static void closeCurrent();

    /** Blocking. Call only from the POC I/O executor, never the render or rules/session thread. */
    std::string execute(const std::string& query, const std::string& argumentsJson);
    /** Test-only one-shot blocking delay inside the next execute() call (Stage 4 DQL fault injection). */
    void setTestDqlDelayMs(long long delayMs);
    /** Test-only one-shot delay between allocateStreamGeneration() and registerStream() in connectStream(). */
    void setTestRegisterStreamDelayMs(long long delayMs);

    /** Retains the registration until closeCurrent(); destruction alone does not cancel it. */
    void registerSubscription(const std::string& query, const std::string& argumentsJson);
    std::vector<std::string> subscriptionQueries();
    std::string localPeerKey();
    std::string localDeviceName();
    void setPeerMetadata(const std::string& jsonString);
    std::string presencePeersJson();
    void setTransports(bool enableLan, bool enableBluetoothLe, bool enableWifiAware,
                       const std::string& tcpServer, bool listenTcp);

    /** Raw-byte Data Streams only. Wire envelopes and session rules remain in the POC's Kotlin session. */
    void bindStream(const std::string& topic, bool reliable);
    /** Blocking handshake. Call from the POC I/O executor, then publish the result to its session executor. */
    size_t connectStream(const std::string& peer, const std::string& topic, bool reliable);
    /** Cancels in-flight connect() calls for (peer, topic), or all pending connects if peer/topic are empty. */
    int cancelConnect(const std::string& peer, const std::string& topic);
    bool sendStream(const std::string& peer, const std::string& topic,
                    uint64_t expectedGeneration, const std::vector<uint8_t>& payload);
    /** POC recovery fault: close one current stream, or retain it abandoned without closing. */
    bool dropStream(const std::string& peer, const std::string& topic,
                    uint64_t expectedGeneration, bool abandon);
    size_t activeStreamCount();

    std::shared_ptr<ditto::Ditto> ditto();

private:
    using StreamKey = std::pair<std::string, std::string>;
    struct StreamEntry {
        std::shared_ptr<ditto::DittoDataStream> stream;
        uint64_t generation = 0;
    };

    explicit NativeDittoFacade(std::shared_ptr<ditto::Ditto> ditto);
    void acceptStream(const std::string& topic, ditto::DittoDataStreamAcceptorCandidate candidate);
    void registerStream(const std::string& peer, const std::string& topic,
                        uint64_t generation, std::shared_ptr<ditto::DittoDataStream> stream);
    void watchStream(const std::string& peer, const std::string& topic, uint64_t generation,
                     const std::shared_ptr<ditto::DittoDataStream>& stream);
    void receiveStream(const std::string& peer, const std::string& topic, uint64_t generation,
                       const ditto::DittoDataStreamInbound& message);
    void streamClosed(const std::string& peer, const std::string& topic, uint64_t generation,
                      ditto::DittoDataStreamStatus status);

    struct PendingConnectionEntry {
        uint64_t id;
        StreamKey key;
        std::shared_ptr<ditto::DittoDataStreamConnection> connection;
    };

    std::mutex mutex;
    std::shared_ptr<ditto::Ditto> instance;
    std::vector<std::shared_ptr<ditto::SyncSubscription>> subscriptions;
    std::vector<std::shared_ptr<ditto::DittoDataStreamAcceptor>> acceptors;
    std::map<StreamKey, StreamEntry> streams;
    std::vector<PendingConnectionEntry> pendingConnections;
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
