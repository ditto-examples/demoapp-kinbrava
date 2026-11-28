#include "NativeDittoFacade.h"

#include <android/log.h>

#include <algorithm>
#include <chrono>
#include <cstdint>
#include <limits>
#include <set>
#include <stdexcept>
#include <thread>
#include <utility>

namespace {

using ditto::Ditto;
using ditto::DittoConfig;
using nlohmann::json;

constexpr char kLogTag[] = "RuneRaidCocos";

std::mutex instanceMutex;
std::shared_ptr<NativeDittoFacade> activeInstance;
uint64_t lastStreamGeneration = 0;
JavaVM* javaVm = nullptr;
jclass nativeDittoClass = nullptr;
jmethodID streamOpenMethod = nullptr;
jmethodID streamMessageMethod = nullptr;
jmethodID streamClosedMethod = nullptr;

uint64_t allocateStreamGeneration() {
    std::lock_guard<std::mutex> lock(instanceMutex);
    if (lastStreamGeneration == std::numeric_limits<uint64_t>::max()) {
        throw std::runtime_error("Stream generation space exhausted");
    }
    return ++lastStreamGeneration;
}

void appendUtf8(std::string& output, uint32_t codePoint) {
    if (codePoint <= 0x7f) {
        output.push_back(static_cast<char>(codePoint));
    } else if (codePoint <= 0x7ff) {
        output.push_back(static_cast<char>(0xc0 | (codePoint >> 6)));
        output.push_back(static_cast<char>(0x80 | (codePoint & 0x3f)));
    } else if (codePoint <= 0xffff) {
        output.push_back(static_cast<char>(0xe0 | (codePoint >> 12)));
        output.push_back(static_cast<char>(0x80 | ((codePoint >> 6) & 0x3f)));
        output.push_back(static_cast<char>(0x80 | (codePoint & 0x3f)));
    } else {
        output.push_back(static_cast<char>(0xf0 | (codePoint >> 18)));
        output.push_back(static_cast<char>(0x80 | ((codePoint >> 12) & 0x3f)));
        output.push_back(static_cast<char>(0x80 | ((codePoint >> 6) & 0x3f)));
        output.push_back(static_cast<char>(0x80 | (codePoint & 0x3f)));
    }
}

/** Converts UTF-16 rather than treating JNI modified UTF-8 as ordinary JSON UTF-8. */
std::string stringFromJava(JNIEnv* env, jstring value) {
    if (value == nullptr) return std::string();
    const jsize length = env->GetStringLength(value);
    const jchar* characters = env->GetStringChars(value, nullptr);
    if (characters == nullptr) throw std::runtime_error("Could not read Java string");
    std::string result;
    result.reserve(static_cast<size_t>(length));
    for (jsize index = 0; index < length; ++index) {
        uint32_t codePoint = characters[index];
        if (codePoint >= 0xd800 && codePoint <= 0xdbff && index + 1 < length) {
            const uint32_t low = characters[index + 1];
            if (low >= 0xdc00 && low <= 0xdfff) {
                codePoint = 0x10000 + ((codePoint - 0xd800) << 10) + (low - 0xdc00);
                ++index;
            }
        }
        appendUtf8(result, codePoint);
    }
    env->ReleaseStringChars(value, characters);
    return result;
}

jbyteArray bytesToJava(JNIEnv* env, const uint8_t* data, size_t length) {
    if (length > static_cast<size_t>(INT32_MAX)) {
        throw std::runtime_error("JNI result is too large");
    }
    const jsize size = static_cast<jsize>(length);
    jbyteArray result = env->NewByteArray(size);
    if (result == nullptr) throw std::runtime_error("Could not allocate JNI result");
    if (size > 0) {
        env->SetByteArrayRegion(result, 0, size, reinterpret_cast<const jbyte*>(data));
    }
    return result;
}

jbyteArray bytesToJava(JNIEnv* env, const std::string& value) {
    return bytesToJava(env, reinterpret_cast<const uint8_t*>(value.data()), value.size());
}

std::vector<uint8_t> bytesFromJava(JNIEnv* env, jbyteArray value) {
    if (value == nullptr) return {};
    const jsize size = env->GetArrayLength(value);
    std::vector<uint8_t> result(static_cast<size_t>(size));
    if (size > 0) {
        env->GetByteArrayRegion(value, 0, size, reinterpret_cast<jbyte*>(result.data()));
    }
    return result;
}

/** Native stream threads only copy bytes and enqueue Java session tasks; no decoding or rules run here. */
void emitStreamCallback(jmethodID method, const std::string& peer, const std::string& topic,
                        uint64_t generation, const std::vector<uint8_t>* payload, int status) {
    if (javaVm == nullptr || nativeDittoClass == nullptr || method == nullptr) return;
    JNIEnv* env = nullptr;
    const bool attached = javaVm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK;
    if (attached && javaVm->AttachCurrentThread(&env, nullptr) != JNI_OK) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "Could not attach native stream callback");
        return;
    }
    try {
        jstring javaPeer = env->NewStringUTF(peer.c_str());
        jstring javaTopic = env->NewStringUTF(topic.c_str());
        jbyteArray javaPayload = payload == nullptr ? nullptr : bytesToJava(env, payload->data(), payload->size());
        const jlong javaGeneration = static_cast<jlong>(generation);
        if (payload != nullptr) {
            env->CallStaticVoidMethod(nativeDittoClass, method, javaPeer, javaTopic, javaGeneration,
                                      javaPayload);
        } else if (status >= 0) {
            env->CallStaticVoidMethod(nativeDittoClass, method, javaPeer, javaTopic, javaGeneration,
                                      static_cast<jint>(status));
        } else {
            env->CallStaticVoidMethod(nativeDittoClass, method, javaPeer, javaTopic, javaGeneration);
        }
        if (env->ExceptionCheck()) {
            env->ExceptionDescribe();
            env->ExceptionClear();
        }
        if (javaPeer != nullptr) env->DeleteLocalRef(javaPeer);
        if (javaTopic != nullptr) env->DeleteLocalRef(javaTopic);
        if (javaPayload != nullptr) env->DeleteLocalRef(javaPayload);
    } catch (const std::exception& error) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "Native stream callback failed: %s", error.what());
        if (env->ExceptionCheck()) env->ExceptionClear();
    } catch (...) {
        __android_log_print(ANDROID_LOG_ERROR, kLogTag, "Native stream callback failed");
        if (env->ExceptionCheck()) env->ExceptionClear();
    }
    if (attached) javaVm->DetachCurrentThread();
}

void throwJava(JNIEnv* env, const char* message) {
    jclass errorClass = env->FindClass("java/lang/IllegalStateException");
    if (errorClass != nullptr) env->ThrowNew(errorClass, message);
}

template <typename Function>
auto guarded(JNIEnv* env, Function function) -> decltype(function()) {
    try {
        return function();
    } catch (const std::exception& error) {
        throwJava(env, error.what());
    } catch (...) {
        throwJava(env, "Unknown native exception");
    }
    return decltype(function())();
}

} // namespace

NativeDittoFacade::NativeDittoFacade(std::shared_ptr<Ditto> ditto)
    : instance(std::move(ditto)) {}

std::shared_ptr<NativeDittoFacade> NativeDittoFacade::open(
    JNIEnv* env, jobject context, Options options) {
    if (options.persistenceDirectory.empty() || options.databaseId.empty() ||
        options.offlineLicense.empty()) {
        throw std::runtime_error("Configure dittoDatabaseId and dittoOfflineLicense first");
    }
    std::lock_guard<std::mutex> lock(instanceMutex);
    if (activeInstance) throw std::runtime_error("A C++ Ditto instance is already active");
    if (javaVm == nullptr) {
        if (env->GetJavaVM(&javaVm) != JNI_OK) throw std::runtime_error("Could not retain the Java VM");
        jclass localClass = env->FindClass("com/ditto/runeraid/cocos/NativeDitto");
        if (localClass == nullptr) throw std::runtime_error("Could not find NativeDitto");
        nativeDittoClass = static_cast<jclass>(env->NewGlobalRef(localClass));
        env->DeleteLocalRef(localClass);
        streamOpenMethod = env->GetStaticMethodID(
            nativeDittoClass, "onNativeStreamOpen", "(Ljava/lang/String;Ljava/lang/String;J)V");
        streamMessageMethod = env->GetStaticMethodID(
            nativeDittoClass, "onNativeStreamMessage",
            "(Ljava/lang/String;Ljava/lang/String;J[B)V");
        streamClosedMethod = env->GetStaticMethodID(
            nativeDittoClass, "onNativeStreamClosed",
            "(Ljava/lang/String;Ljava/lang/String;JI)V");
        if (streamOpenMethod == nullptr || streamMessageMethod == nullptr ||
            streamClosedMethod == nullptr) {
            throw std::runtime_error("Could not find NativeDitto stream callbacks");
        }
    }

    Ditto::set_minimum_log_level(ditto::LogLevel::info);
    auto config = DittoConfig::default_config()
        .set_database_id(options.databaseId)
        .set_persistence_directory(options.persistenceDirectory)
        .set_small_peers_only_connect()
        .set_android_context(context)
        .set_system_parameters({{"ngn_data_streams_enabled", options.enableDataStreams}});
    auto ditto = Ditto::open(config);
    ditto->set_offline_only_license_token(options.offlineLicense);

    ditto::TransportConfig transports;
    transports.peer_to_peer.lan.enabled = options.enableLan;
    transports.peer_to_peer.bluetooth_le.enabled = options.enableBluetoothLe;
    transports.peer_to_peer.wifi_aware.enabled = options.enableWifiAware;
    transports.peer_to_peer.awdl.enabled = options.enableAwdl;
    if (options.listenTcp) {
        transports.listen.tcp.enabled = true;
        transports.listen.tcp.interface_ip = "0.0.0.0";
        transports.listen.tcp.port = 4040;
    }
    if (!options.tcpServer.empty()) {
        transports.connect.tcp_servers.insert(options.tcpServer);
        transports.connect.retry_interval = std::chrono::milliseconds(500);
    }
    ditto->set_transport_config(transports);
    if (!options.peerMetadataJson.empty()) {
        ditto->get_presence().set_peer_metadata_json_string(options.peerMetadataJson);
    }
    if (options.startSync) ditto->get_sync().start();

    activeInstance = std::shared_ptr<NativeDittoFacade>(new NativeDittoFacade(std::move(ditto)));
    return activeInstance;
}

std::shared_ptr<NativeDittoFacade> NativeDittoFacade::current() {
    std::lock_guard<std::mutex> lock(instanceMutex);
    return activeInstance;
}

void NativeDittoFacade::closeCurrent() {
    std::shared_ptr<NativeDittoFacade> closing;
    {
        std::lock_guard<std::mutex> lock(instanceMutex);
        closing.swap(activeInstance);
    }
    if (!closing) return;

    {
        std::lock_guard<std::mutex> lock(closing->faultMutex);
        closing->closingFault.store(true);
    }
    closing->faultCv.notify_all();

    // Closing can synchronously invoke SDK callbacks. Never hold the facade mutex while calling
    // back into Ditto: a late receive/open callback must be able to observe the closed instance.
    std::vector<std::shared_ptr<ditto::SyncSubscription>> subscriptions;
    std::vector<std::shared_ptr<ditto::DittoDataStream>> streams;
    std::vector<std::shared_ptr<ditto::DittoDataStreamAcceptor>> acceptors;
    std::vector<std::shared_ptr<ditto::DittoDataStreamConnection>> pending;
    std::shared_ptr<ditto::Ditto> instance;
    {
        std::lock_guard<std::mutex> lock(closing->mutex);
        subscriptions.swap(closing->subscriptions);
        acceptors.swap(closing->acceptors);
        for (auto& entry : closing->pendingConnections) pending.push_back(std::move(entry.connection));
        closing->pendingConnections.clear();
        for (auto& entry : closing->streams) streams.push_back(std::move(entry.second.stream));
        closing->streams.clear();
        for (auto& entry : closing->abandonedStreams) {
            streams.push_back(std::move(entry.second.stream));
        }
        closing->abandonedStreams.clear();
        instance.swap(closing->instance);
    }
    for (const auto& connection : pending) connection->cancel();
    for (const auto& subscription : subscriptions) subscription->cancel();
    for (const auto& stream : streams) stream->close();
    for (const auto& acceptor : acceptors) acceptor->close();
    instance.reset();
}

void NativeDittoFacade::setTestDqlDelayMs(long long delayMs) {
    {
        std::lock_guard<std::mutex> lock(faultMutex);
        testDqlDelayMs = delayMs > 0 ? delayMs : 0;
    }
    faultCv.notify_all();
}

void NativeDittoFacade::setTestRegisterStreamDelayMs(long long delayMs) {
    {
        std::lock_guard<std::mutex> lock(faultMutex);
        testRegisterStreamDelayMs = delayMs > 0 ? delayMs : 0;
    }
    faultCv.notify_all();
}

std::string NativeDittoFacade::execute(const std::string& query,
                                       const std::string& argumentsJson) {
    long long delayMs = 0;
    {
        std::lock_guard<std::mutex> lock(faultMutex);
        delayMs = testDqlDelayMs;
        testDqlDelayMs = 0;
    }
    if (delayMs > 0) {
        std::unique_lock<std::mutex> lock(faultMutex);
        faultCv.wait_for(lock, std::chrono::milliseconds(delayMs),
                         [this] { return closingFault.load(); });
    }
    std::shared_ptr<Ditto> ditto;
    {
        std::lock_guard<std::mutex> lock(mutex);
        ditto = instance;
    }
    if (!ditto || closingFault.load()) throw std::runtime_error("C++ Ditto is not open");
    const json arguments = argumentsJson.empty() ? json(nullptr) : json::parse(argumentsJson);
    const auto result = ditto->get_store().execute(query, arguments);
    json items = json::array();
    for (const auto& item : result.items()) items.push_back(json::parse(item.json_string()));
    return items.dump();
}

void NativeDittoFacade::registerSubscription(const std::string& query,
                                             const std::string& argumentsJson) {
    std::lock_guard<std::mutex> lock(mutex);
    if (!instance) throw std::runtime_error("C++ Ditto is not open");
    const json arguments = argumentsJson.empty() ? json(nullptr) : json::parse(argumentsJson);
    subscriptions.push_back(instance->get_sync().register_subscription(query, arguments));
}

std::vector<std::string> NativeDittoFacade::subscriptionQueries() {
    std::lock_guard<std::mutex> lock(mutex);
    std::vector<std::string> queries;
    for (const auto& subscription : subscriptions) {
        queries.push_back(subscription->get_query());
    }
    return queries;
}

std::string NativeDittoFacade::localPeerKey() {
    std::lock_guard<std::mutex> lock(mutex);
    if (!instance) throw std::runtime_error("C++ Ditto is not open");
    return instance->get_presence().graph().local_peer.peer_key;
}

std::string NativeDittoFacade::localDeviceName() {
    auto ditto = this->ditto();
    if (!ditto) throw std::runtime_error("C++ Ditto is not open");
    return ditto->get_presence().graph().local_peer.device_name;
}

void NativeDittoFacade::setPeerMetadata(const std::string& jsonString) {
    auto ditto = this->ditto();
    if (!ditto) throw std::runtime_error("C++ Ditto is not open");
    ditto->get_presence().set_peer_metadata_json_string(jsonString);
}

std::string NativeDittoFacade::presencePeersJson() {
    auto ditto = this->ditto();
    if (!ditto) throw std::runtime_error("C++ Ditto is not open");
    const auto graph = ditto->get_presence().graph();
    const std::string& localKey = graph.local_peer.peer_key;
    std::map<std::string, std::set<std::string>> directTransports;
    for (const auto& conn : graph.local_peer.connections) {
        const std::string other = (conn.peer1 == localKey) ? conn.peer2 : conn.peer1;
        if (!other.empty() && !conn.connection_type.empty()) {
            directTransports[other].insert(conn.connection_type);
        }
    }
    json peers = json::array();
    for (const auto& peer : graph.remote_peers) {
        json transports = json::array();
        const auto found = directTransports.find(peer.peer_key);
        if (found != directTransports.end()) {
            for (const auto& t : found->second) transports.push_back(t);
        }
        peers.push_back({
            {"peerKey", peer.peer_key},
            {"deviceName", peer.device_name},
            {"metadata", peer.peer_metadata.is_null() ? json::object() : peer.peer_metadata},
            {"connectionsCount", peer.connections.size()},
            {"transports", transports},
        });
    }
    return peers.dump();
}

void NativeDittoFacade::setTransports(bool enableLan, bool enableBluetoothLe, bool enableWifiAware,
                                      const std::string& tcpServer, bool listenTcp) {
    auto ditto = this->ditto();
    if (!ditto) throw std::runtime_error("C++ Ditto is not open");
    ditto::TransportConfig transports;
    transports.peer_to_peer.lan.enabled = enableLan;
    transports.peer_to_peer.bluetooth_le.enabled = enableBluetoothLe;
    transports.peer_to_peer.wifi_aware.enabled = enableWifiAware;
    if (listenTcp) {
        transports.listen.tcp.enabled = true;
        transports.listen.tcp.interface_ip = "0.0.0.0";
        transports.listen.tcp.port = 4040;
    }
    if (!tcpServer.empty()) {
        transports.connect.tcp_servers.insert(tcpServer);
        transports.connect.retry_interval = std::chrono::milliseconds(500);
    }
    ditto->set_transport_config(transports);
}

void NativeDittoFacade::bindStream(const std::string& topic, bool reliable) {
    auto ditto = this->ditto();
    if (!ditto) throw std::runtime_error("C++ Ditto is not open");
    std::weak_ptr<NativeDittoFacade> weak = shared_from_this();
    auto acceptor = ditto->get_data_streams()->bind_topic(
        topic,
        [weak, topic](ditto::DittoDataStreamAcceptorCandidate candidate) {
            try {
                if (auto self = weak.lock()) self->acceptStream(topic, std::move(candidate));
            } catch (const std::exception& error) {
                __android_log_print(ANDROID_LOG_ERROR, kLogTag, "Accept on %s failed: %s",
                                    topic.c_str(), error.what());
            } catch (...) {
                __android_log_print(ANDROID_LOG_ERROR, kLogTag, "Accept on %s failed", topic.c_str());
            }
        },
        reliable ? ditto::DittoDataStreamReliability::RELIABLE
                 : ditto::DittoDataStreamReliability::UNRELIABLE);
    std::lock_guard<std::mutex> lock(mutex);
    acceptors.push_back(std::move(acceptor));
}

void NativeDittoFacade::acceptStream(
    const std::string& topic, ditto::DittoDataStreamAcceptorCandidate candidate) {
    const std::string peer = candidate.peer_key_string();
    const uint64_t generation = allocateStreamGeneration();
    std::weak_ptr<NativeDittoFacade> weak = shared_from_this();
    auto stream = candidate.open([weak, peer, topic, generation](ditto::DittoDataStreamInbound message) {
        if (auto self = weak.lock()) self->receiveStream(peer, topic, generation, message);
    });
    registerStream(peer, topic, generation, std::move(stream));
}

size_t NativeDittoFacade::connectStream(
    const std::string& peer, const std::string& topic, bool reliable) {
    auto ditto = this->ditto();
    if (!ditto) throw std::runtime_error("C++ Ditto is not open");
    ditto::DittoDataStreamConnectOptions options;
    options.reliability = reliable ? ditto::DittoDataStreamReliability::RELIABLE
                                   : ditto::DittoDataStreamReliability::UNRELIABLE;
    options.timeout_ms = 4000;
    auto connection = ditto->get_data_streams()->connect(peer, topic, options);
    uint64_t connectId = 0;
    {
        std::lock_guard<std::mutex> lock(mutex);
        if (!instance) {
            connection->cancel();
            throw std::runtime_error("C++ Ditto is not open");
        }
        connectId = nextPendingConnectId++;
        pendingConnections.push_back({connectId, {peer, topic}, connection});
    }
    struct PendingGuard {
        NativeDittoFacade* facade;
        uint64_t id;
        ~PendingGuard() {
            std::lock_guard<std::mutex> lock(facade->mutex);
            auto& vec = facade->pendingConnections;
            vec.erase(std::remove_if(vec.begin(), vec.end(),
                                     [this](const PendingConnectionEntry& e) { return e.id == id; }),
                      vec.end());
        }
    } guard{this, connectId};

    auto future = connection->get_future();
    if (future.wait_for(std::chrono::seconds(5)) != std::future_status::ready) {
        connection->cancel();
        throw std::runtime_error("Stream handshake timed out");
    }
    auto candidate = future.get();
    const uint64_t generation = allocateStreamGeneration();
    long long registerDelayMs = 0;
    if (topic == "rr_live") {
        std::lock_guard<std::mutex> lock(faultMutex);
        registerDelayMs = testRegisterStreamDelayMs;
        testRegisterStreamDelayMs = 0;
    }
    if (registerDelayMs > 0) {
        std::unique_lock<std::mutex> lock(faultMutex);
        faultCv.wait_for(lock, std::chrono::milliseconds(registerDelayMs),
                         [this] { return closingFault.load(); });
    }
    std::weak_ptr<NativeDittoFacade> weak = shared_from_this();
    auto stream = candidate.open([weak, peer, topic, generation](ditto::DittoDataStreamInbound message) {
        if (auto self = weak.lock()) self->receiveStream(peer, topic, generation, message);
    });
    const size_t maximum = stream->max_send_size();
    registerStream(peer, topic, generation, std::move(stream));
    return maximum;
}

int NativeDittoFacade::cancelConnect(const std::string& peer, const std::string& topic) {
    std::vector<std::shared_ptr<ditto::DittoDataStreamConnection>> toCancel;
    {
        std::lock_guard<std::mutex> lock(mutex);
        for (const auto& entry : pendingConnections) {
            if ((peer.empty() || entry.key.first == peer) &&
                (topic.empty() || entry.key.second == topic)) {
                toCancel.push_back(entry.connection);
            }
        }
    }
    for (const auto& connection : toCancel) {
        connection->cancel();
    }
    return static_cast<int>(toCancel.size());
}

void NativeDittoFacade::registerStream(
    const std::string& peer, const std::string& topic, uint64_t generation,
    std::shared_ptr<ditto::DittoDataStream> stream) {
    std::shared_ptr<ditto::DittoDataStream> previous;
    bool closed = false;
    bool superseded = false;
    {
        std::lock_guard<std::mutex> lock(mutex);
        closed = !instance;
        if (!closed) {
            const StreamKey key{peer, topic};
            auto& high = generationHighWater[key];
            if (generation <= high) {
                // A newer generation is already active for this (peer, topic). This one is late.
                superseded = true;
            } else {
                high = generation;
                auto& slot = streams[key];
                previous = std::move(slot.stream);
                slot.stream = stream;
                slot.generation = generation;
            }
        }
    }
    if (superseded) {
        // Do not publish this stream: the Java side would reject the older generation anyway, and
        // publishing it would let a late callback reset the newer stream's receive window.
        __android_log_print(ANDROID_LOG_WARN, kLogTag,
                            "Native stream %s for %s is stale (generation %llu); refusing it",
                            topic.c_str(), peer.c_str(),
                            static_cast<unsigned long long>(generation));
        stream->close();
        watchStream(peer, topic, generation, stream);
        return;
    }
    if (closed) {
        stream->close();
        watchStream(peer, topic, generation, stream);
        return;
    }
    if (previous && previous != stream) previous->close();
    emitStreamCallback(streamOpenMethod, peer, topic, generation, nullptr, -1);
    // Start observing after the open callback so a stream that is already closed still reports
    // open before closed. The future retains the terminal status until the watcher starts.
    watchStream(peer, topic, generation, stream);
}

void NativeDittoFacade::watchStream(
    const std::string& peer, const std::string& topic, uint64_t generation,
    const std::shared_ptr<ditto::DittoDataStream>& stream) {
    std::weak_ptr<NativeDittoFacade> weak = shared_from_this();
    std::thread([weak, peer, topic, generation, stream] {
        try {
            const ditto::DittoDataStreamStatus status = stream->wait_until_closed().get();
            if (auto self = weak.lock()) {
                self->streamClosed(peer, topic, generation, status);
            } else {
                // The Java sink is static and needs no facade. Late shutdown closes still carry
                // their unique generation, but never dereference an expired facade.
                emitStreamCallback(streamClosedMethod, peer, topic, generation, nullptr,
                                   static_cast<int>(status));
            }
        } catch (const std::exception& error) {
            __android_log_print(ANDROID_LOG_ERROR, kLogTag,
                                "Native stream close watcher failed: %s", error.what());
            // A watcher failure is terminal for that stream: unregister it and tell Java, so the
            // session does not keep treating a dead generation as open.
            if (auto self = weak.lock()) {
                self->streamClosed(peer, topic, generation, ditto::DittoDataStreamStatus::CLOSED_BY_LOCAL);
            } else {
                emitStreamCallback(streamClosedMethod, peer, topic, generation, nullptr,
                                   static_cast<int>(ditto::DittoDataStreamStatus::CLOSED_BY_LOCAL));
            }
        } catch (...) {
            __android_log_print(ANDROID_LOG_ERROR, kLogTag, "Native stream close watcher failed");
            if (auto self = weak.lock()) {
                self->streamClosed(peer, topic, generation, ditto::DittoDataStreamStatus::CLOSED_BY_LOCAL);
            } else {
                emitStreamCallback(streamClosedMethod, peer, topic, generation, nullptr,
                                   static_cast<int>(ditto::DittoDataStreamStatus::CLOSED_BY_LOCAL));
            }
        }
    }).detach();
}

void NativeDittoFacade::receiveStream(
    const std::string& peer, const std::string& topic, uint64_t generation,
    const ditto::DittoDataStreamInbound& message) {
    emitStreamCallback(streamMessageMethod, peer, topic, generation, &message.payload(), -1);
}

void NativeDittoFacade::streamClosed(
    const std::string& peer, const std::string& topic, uint64_t generation,
    ditto::DittoDataStreamStatus status) {
    {
        std::lock_guard<std::mutex> lock(mutex);
        const StreamKey key{peer, topic};
        const auto found = streams.find(key);
        if (found != streams.end() && found->second.generation == generation) {
            streams.erase(found);
        }
        for (auto it = abandonedStreams.begin(); it != abandonedStreams.end();) {
            if (it->first == key && it->second.generation == generation) {
                it = abandonedStreams.erase(it);
            } else {
                ++it;
            }
        }
    }
    emitStreamCallback(streamClosedMethod, peer, topic, generation, nullptr,
                       static_cast<int>(status));
}

bool NativeDittoFacade::sendStream(
    const std::string& peer, const std::string& topic, uint64_t expectedGeneration,
    const std::vector<uint8_t>& payload) {
    std::shared_ptr<ditto::DittoDataStream> stream;
    {
        std::lock_guard<std::mutex> lock(mutex);
        const auto found = streams.find({peer, topic});
        if (found == streams.end() || found->second.generation != expectedGeneration) return false;
        stream = found->second.stream;
    }
    if (payload.size() > stream->max_send_size()) return false;
    stream->send_and_forget(payload);
    return true;
}

bool NativeDittoFacade::dropStream(
    const std::string& peer, const std::string& topic, uint64_t expectedGeneration,
    bool abandon) {
    std::shared_ptr<ditto::DittoDataStream> stream;
    {
        std::lock_guard<std::mutex> lock(mutex);
        const StreamKey key{peer, topic};
        const auto found = streams.find(key);
        if (found == streams.end() || found->second.generation != expectedGeneration) return false;
        stream = found->second.stream;
        if (abandon) {
            abandonedStreams.push_back({key, std::move(found->second)});
        }
        streams.erase(found);
    }
    // Abandon deliberately does not close: the peer's eventual close and any intervening messages
    // arrive as real callbacks for this old generation. closeCurrent() still owns and closes it.
    if (!abandon) stream->close();
    return true;
}

size_t NativeDittoFacade::activeStreamCount() {
    std::lock_guard<std::mutex> lock(mutex);
    return streams.size();
}

std::shared_ptr<Ditto> NativeDittoFacade::ditto() {
    std::lock_guard<std::mutex> lock(mutex);
    return instance;
}

extern "C" JNIEXPORT void JNICALL
Java_com_ditto_runeraid_cocos_NativeDitto_nativeOpen(
    JNIEnv* env, jclass, jstring javaDirectory, jstring javaDatabaseId,
    jstring javaLicense, jstring javaTcpServer, jboolean listenTcp,
    jboolean enableDataStreams, jboolean startSync, jboolean enableLan,
    jboolean enableBluetoothLe, jboolean enableWifiAware, jstring javaPeerMetadataJson,
    jobject context) {
    guarded(env, [&] {
        NativeDittoFacade::Options options;
        options.persistenceDirectory = stringFromJava(env, javaDirectory);
        options.databaseId = stringFromJava(env, javaDatabaseId);
        options.offlineLicense = stringFromJava(env, javaLicense);
        options.tcpServer = stringFromJava(env, javaTcpServer);
        options.listenTcp = listenTcp == JNI_TRUE;
        options.enableDataStreams = enableDataStreams == JNI_TRUE;
        options.startSync = startSync == JNI_TRUE;
        options.enableLan = enableLan == JNI_TRUE;
        options.enableBluetoothLe = enableBluetoothLe == JNI_TRUE;
        options.enableWifiAware = enableWifiAware == JNI_TRUE;
        options.peerMetadataJson = stringFromJava(env, javaPeerMetadataJson);
        NativeDittoFacade::open(env, context, std::move(options));
    });
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_ditto_runeraid_cocos_NativeDitto_nativeExecute(
    JNIEnv* env, jclass, jstring javaQuery, jstring javaArguments) {
    return guarded(env, [&]() -> jbyteArray {
        const auto facade = NativeDittoFacade::current();
        if (!facade) throw std::runtime_error("C++ Ditto is not open");
        const auto result = facade->execute(stringFromJava(env, javaQuery),
                                            stringFromJava(env, javaArguments));
        return bytesToJava(env, result);
    });
}

extern "C" JNIEXPORT void JNICALL
Java_com_ditto_runeraid_cocos_NativeDitto_nativeSetTestDqlDelayMs(JNIEnv* env, jclass,
                                                                   jlong delayMs) {
    guarded(env, [&] {
        const auto facade = NativeDittoFacade::current();
        if (!facade) throw std::runtime_error("C++ Ditto is not open");
        facade->setTestDqlDelayMs(static_cast<long long>(delayMs));
    });
}

extern "C" JNIEXPORT void JNICALL
Java_com_ditto_runeraid_cocos_NativeDitto_nativeSetTestRegisterStreamDelayMs(JNIEnv* env, jclass,
                                                                              jlong delayMs) {
    guarded(env, [&] {
        const auto facade = NativeDittoFacade::current();
        if (!facade) throw std::runtime_error("C++ Ditto is not open");
        facade->setTestRegisterStreamDelayMs(static_cast<long long>(delayMs));
    });
}

extern "C" JNIEXPORT void JNICALL
Java_com_ditto_runeraid_cocos_NativeDitto_nativeRegisterSubscription(
    JNIEnv* env, jclass, jstring javaQuery, jstring javaArguments) {
    guarded(env, [&] {
        const auto facade = NativeDittoFacade::current();
        if (!facade) throw std::runtime_error("C++ Ditto is not open");
        facade->registerSubscription(stringFromJava(env, javaQuery),
                                     stringFromJava(env, javaArguments));
    });
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_com_ditto_runeraid_cocos_NativeDitto_nativeSubscriptionQueries(JNIEnv* env, jclass) {
    return guarded(env, [&]() -> jobjectArray {
        const auto facade = NativeDittoFacade::current();
        if (!facade) throw std::runtime_error("C++ Ditto is not open");
        const auto queries = facade->subscriptionQueries();
        jclass stringClass = env->FindClass("java/lang/String");
        jobjectArray result = env->NewObjectArray(static_cast<jsize>(queries.size()), stringClass, nullptr);
        for (size_t index = 0; index < queries.size(); ++index) {
            jstring query = env->NewStringUTF(queries[index].c_str());
            env->SetObjectArrayElement(result, static_cast<jsize>(index), query);
            env->DeleteLocalRef(query);
        }
        return result;
    });
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_ditto_runeraid_cocos_NativeDitto_nativeLocalPeerKey(JNIEnv* env, jclass) {
    return guarded(env, [&]() -> jstring {
        const auto facade = NativeDittoFacade::current();
        if (!facade) throw std::runtime_error("C++ Ditto is not open");
        return env->NewStringUTF(facade->localPeerKey().c_str());
    });
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_ditto_runeraid_cocos_NativeDitto_nativeLocalDeviceName(JNIEnv* env, jclass) {
    return guarded(env, [&]() -> jbyteArray {
        const auto facade = NativeDittoFacade::current();
        if (!facade) throw std::runtime_error("C++ Ditto is not open");
        return bytesToJava(env, facade->localDeviceName());
    });
}

extern "C" JNIEXPORT void JNICALL
Java_com_ditto_runeraid_cocos_NativeDitto_nativeSetPeerMetadata(JNIEnv* env, jclass,
                                                                jstring javaJson) {
    guarded(env, [&] {
        const auto facade = NativeDittoFacade::current();
        if (!facade) throw std::runtime_error("C++ Ditto is not open");
        facade->setPeerMetadata(stringFromJava(env, javaJson));
    });
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_ditto_runeraid_cocos_NativeDitto_nativePresencePeersJson(JNIEnv* env, jclass) {
    return guarded(env, [&]() -> jbyteArray {
        const auto facade = NativeDittoFacade::current();
        if (!facade) throw std::runtime_error("C++ Ditto is not open");
        return bytesToJava(env, facade->presencePeersJson());
    });
}

extern "C" JNIEXPORT void JNICALL
Java_com_ditto_runeraid_cocos_NativeDitto_nativeSetTransports(
    JNIEnv* env, jclass, jboolean enableLan, jboolean enableBluetoothLe,
    jboolean enableWifiAware, jstring javaTcpServer, jboolean listenTcp) {
    guarded(env, [&] {
        const auto facade = NativeDittoFacade::current();
        if (!facade) throw std::runtime_error("C++ Ditto is not open");
        facade->setTransports(enableLan == JNI_TRUE, enableBluetoothLe == JNI_TRUE,
                              enableWifiAware == JNI_TRUE, stringFromJava(env, javaTcpServer),
                              listenTcp == JNI_TRUE);
    });
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_ditto_runeraid_cocos_NativeDitto_nativeVersion(JNIEnv* env, jclass) {
    return env->NewStringUTF(Ditto::get_version().c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_com_ditto_runeraid_cocos_NativeDitto_nativeBindStream(
    JNIEnv* env, jclass, jstring javaTopic, jboolean reliable) {
    guarded(env, [&] {
        const auto facade = NativeDittoFacade::current();
        if (!facade) throw std::runtime_error("C++ Ditto is not open");
        facade->bindStream(stringFromJava(env, javaTopic), reliable == JNI_TRUE);
    });
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_ditto_runeraid_cocos_NativeDitto_nativeConnectStream(
    JNIEnv* env, jclass, jstring javaPeer, jstring javaTopic, jboolean reliable) {
    return guarded(env, [&]() -> jlong {
        const auto facade = NativeDittoFacade::current();
        if (!facade) throw std::runtime_error("C++ Ditto is not open");
        return static_cast<jlong>(facade->connectStream(
            stringFromJava(env, javaPeer), stringFromJava(env, javaTopic), reliable == JNI_TRUE));
    });
}

extern "C" JNIEXPORT jint JNICALL
Java_com_ditto_runeraid_cocos_NativeDitto_nativeCancelConnect(
    JNIEnv* env, jclass, jstring javaPeer, jstring javaTopic) {
    return guarded(env, [&]() -> jint {
        const auto facade = NativeDittoFacade::current();
        if (!facade) return 0;
        return static_cast<jint>(facade->cancelConnect(
            stringFromJava(env, javaPeer), stringFromJava(env, javaTopic)));
    });
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_ditto_runeraid_cocos_NativeDitto_nativeSendStream(
    JNIEnv* env, jclass, jstring javaPeer, jstring javaTopic, jlong expectedGeneration,
    jbyteArray javaPayload) {
    return guarded(env, [&]() -> jboolean {
        const auto facade = NativeDittoFacade::current();
        if (!facade) throw std::runtime_error("C++ Ditto is not open");
        return facade->sendStream(stringFromJava(env, javaPeer), stringFromJava(env, javaTopic),
                                  static_cast<uint64_t>(expectedGeneration),
                                  bytesFromJava(env, javaPayload)) ? JNI_TRUE : JNI_FALSE;
    });
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_ditto_runeraid_cocos_NativeDitto_nativeDropStream(
    JNIEnv* env, jclass, jstring javaPeer, jstring javaTopic, jlong expectedGeneration,
    jboolean abandon) {
    return guarded(env, [&]() -> jboolean {
        const auto facade = NativeDittoFacade::current();
        if (!facade) throw std::runtime_error("C++ Ditto is not open");
        return facade->dropStream(stringFromJava(env, javaPeer), stringFromJava(env, javaTopic),
                                  static_cast<uint64_t>(expectedGeneration), abandon == JNI_TRUE)
                   ? JNI_TRUE : JNI_FALSE;
    });
}

extern "C" JNIEXPORT jint JNICALL
Java_com_ditto_runeraid_cocos_NativeDitto_nativeActiveStreamCount(JNIEnv* env, jclass) {
    return guarded(env, [&]() -> jint {
        const auto facade = NativeDittoFacade::current();
        if (!facade) throw std::runtime_error("C++ Ditto is not open");
        return static_cast<jint>(facade->activeStreamCount());
    });
}

extern "C" JNIEXPORT void JNICALL
Java_com_ditto_runeraid_cocos_NativeDitto_nativeClose(JNIEnv* env, jclass) {
    guarded(env, [] { NativeDittoFacade::closeCurrent(); });
}
