#include "NativeDittoFacade.h"

#include <Ditto.h>

#include <android/log.h>
#include <jni.h>

#include <chrono>
#include <condition_variable>
#include <cstdint>
#include <deque>
#include <functional>
#include <future>
#include <memory>
#include <mutex>
#include <stdexcept>
#include <string>
#include <thread>
#include <utility>
#include <vector>

namespace {

using ditto::Ditto;
using ditto::DittoDataStream;
using ditto::DittoDataStreamAcceptorCandidate;
using ditto::DittoDataStreamArguments;
using ditto::DittoDataStreamCandidate;
using ditto::DittoDataStreamConnectOptions;
using ditto::DittoDataStreamInbound;
using ditto::DittoDataStreamReliability;
using ditto::DittoDataStreamSendStatus;
using ditto::QueryResult;
using nlohmann::json;

constexpr char kLogTag[] = "RuneRaidCocos";
constexpr char kDocumentId[] = "rogue-mage-v1";
constexpr char kTopic[] = "rr_cpp_smoke";
constexpr size_t kMessageCount = 5;
constexpr size_t kMessageSize = 4096;
constexpr size_t kUnreliableMessageSize = 1024;

void logInfo(const std::string& message) {
    __android_log_print(ANDROID_LOG_INFO, kLogTag, "DITTO_CPP_SMOKE %s", message.c_str());
}

void logFailure(const std::string& mode, const std::string& message) {
    __android_log_print(ANDROID_LOG_ERROR, kLogTag, "DITTO_CPP_SMOKE FAIL mode=%s: %s",
                        mode.c_str(), message.c_str());
}

std::string stringFromJava(JNIEnv* env, jstring value) {
    if (value == nullptr) return std::string();
    const char* characters = env->GetStringUTFChars(value, nullptr);
    if (characters == nullptr) throw std::runtime_error("Could not read Java string");
    std::string result(characters);
    env->ReleaseStringUTFChars(value, characters);
    return result;
}

template <typename Future>
void ready(Future& future, int seconds = 30) {
    if (future.wait_for(std::chrono::seconds(seconds)) != std::future_status::ready) {
        throw std::runtime_error("Operation timed out");
    }
}

json onlyDocument(const QueryResult& result) {
    if (result.item_count() != 1) {
        throw std::runtime_error("Expected exactly one smoke document, got " +
                                 std::to_string(result.item_count()));
    }
    return json::parse(result.get_item(0).json_string());
}

void verifyDocument(const json& document, int sequence) {
    if (document.at("_id").get<std::string>() != kDocumentId ||
        document.at("sequence").get<int>() != sequence ||
        document.at("source").get<std::string>() != "cpp" ||
        document.at("payload").get<std::string>() != "parameterized-dql") {
        throw std::runtime_error("Smoke document content mismatch: " + document.dump());
    }
}

struct ObservationState {
    std::mutex mutex;
    std::condition_variable changed;
    size_t callbacks = 0;
    std::string latest;
    std::thread::id callbackThread;
};

std::shared_ptr<ditto::StoreObserver> observeDocument(
    const std::shared_ptr<Ditto>& ditto,
    const std::shared_ptr<ObservationState>& state) {
    return ditto->get_store().register_observer(
        "SELECT * FROM cppSmoke WHERE _id = :id",
        json{{"id", kDocumentId}},
        [state](QueryResult result) {
            std::lock_guard<std::mutex> lock(state->mutex);
            state->callbacks += 1;
            state->callbackThread = std::this_thread::get_id();
            state->latest = result.item_count() == 0
                ? std::string()
                : result.get_item(0).json_string();
            state->changed.notify_all();
        });
}

void waitForObservation(const std::shared_ptr<ObservationState>& state, int sequence) {
    std::unique_lock<std::mutex> lock(state->mutex);
    const bool observed = state->changed.wait_for(lock, std::chrono::seconds(10), [&] {
        if (state->latest.empty()) return false;
        const auto document = json::parse(state->latest);
        return document.value("sequence", 0) == sequence;
    });
    if (!observed) throw std::runtime_error("Observer did not deliver the expected document");
    logInfo("observer callbacks=" + std::to_string(state->callbacks) +
            " callbackThread=" + std::to_string(std::hash<std::thread::id>()(state->callbackThread)));
}

void runDql(const std::shared_ptr<Ditto>& ditto, const std::string& mode) {
    const auto state = std::make_shared<ObservationState>();
    auto observer = observeDocument(ditto, state);
    if (mode == "write") {
        const json document = {
            {"_id", kDocumentId},
            {"sequence", 1},
            {"source", "cpp"},
            {"payload", "parameterized-dql"},
        };
        ditto->get_store().execute(
            "INSERT INTO cppSmoke DOCUMENTS (:document) ON ID CONFLICT DO UPDATE",
            json{{"document", document}});
        verifyDocument(onlyDocument(ditto->get_store().execute(
            "SELECT * FROM cppSmoke WHERE _id = :id", json{{"id", kDocumentId}})), 1);
        waitForObservation(state, 1);

        ditto->get_store().execute(
            "UPDATE cppSmoke SET sequence = :sequence WHERE _id = :id",
            json{{"sequence", 2}, {"id", kDocumentId}});
        verifyDocument(onlyDocument(ditto->get_store().execute(
            "SELECT * FROM cppSmoke WHERE _id = :id", json{{"id", kDocumentId}})), 2);
        waitForObservation(state, 2);
        logInfo("PASS mode=write parameterized DQL and observer update; restart with mode=verify");
    } else if (mode == "verify") {
        verifyDocument(onlyDocument(ditto->get_store().execute(
            "SELECT * FROM cppSmoke WHERE _id = :id", json{{"id", kDocumentId}})), 2);
        waitForObservation(state, 2);
        logInfo("PASS mode=verify document survived process restart without a write");
    } else {
        throw std::runtime_error("Unknown DQL mode");
    }
    observer->cancel();
}

class Inbox {
public:
    void receive(DittoDataStreamInbound message) {
        std::lock_guard<std::mutex> lock(mutex);
        if (messages.size() == 64) {
            overflow = true;
        } else {
            messages.push_back(std::move(message));
        }
        changed.notify_one();
    }

    std::deque<DittoDataStreamInbound> take(std::chrono::milliseconds timeout) {
        std::unique_lock<std::mutex> lock(mutex);
        changed.wait_for(lock, timeout, [&] { return overflow || !messages.empty(); });
        if (overflow) throw std::runtime_error("Receive queue overflow");
        std::deque<DittoDataStreamInbound> pending;
        pending.swap(messages);
        return pending;
    }

private:
    std::mutex mutex;
    std::condition_variable changed;
    std::deque<DittoDataStreamInbound> messages;
    bool overflow = false;
};

struct Accepted {
    std::shared_ptr<DittoDataStream> stream;
    DittoDataStreamArguments arguments;
};

DittoDataStreamArguments bytes(std::initializer_list<uint8_t> values) {
    return std::make_shared<const std::vector<uint8_t>>(values);
}

std::vector<uint8_t> payload(size_t sequence, size_t size) {
    std::vector<uint8_t> result(size);
    for (size_t index = 0; index < 8; ++index) {
        result[index] = static_cast<uint8_t>(static_cast<uint64_t>(sequence) >> (56 - 8 * index));
    }
    for (size_t index = 8; index < result.size(); ++index) {
        result[index] = static_cast<uint8_t>(index);
    }
    return result;
}

void runStreamServer(const std::shared_ptr<Ditto>& ditto,
                     DittoDataStreamReliability reliability) {
    auto inbox = std::make_shared<Inbox>();
    auto opened = std::make_shared<std::promise<Accepted>>();
    auto once = std::make_shared<std::once_flag>();
    auto incoming = opened->get_future();
    auto acceptor = ditto->get_data_streams()->bind_topic(
        kTopic,
        [inbox, opened, once](DittoDataStreamAcceptorCandidate candidate) {
            std::call_once(*once, [&] {
                try {
                    auto arguments = candidate.arguments();
                    auto stream = candidate.open(
                        [inbox](DittoDataStreamInbound message) {
                            inbox->receive(std::move(message));
                        },
                        bytes({'c', 'p', 'p'}));
                    opened->set_value(Accepted{std::move(stream), std::move(arguments)});
                } catch (...) {
                    opened->set_exception(std::current_exception());
                }
            });
        },
        reliability);
    logInfo("server bound topic; local peer=" +
            ditto->get_presence().graph().local_peer.peer_key);
    ready(incoming);
    auto accepted = incoming.get();
    if (!accepted.arguments || *accepted.arguments != std::vector<uint8_t>({'p', 'i', 'n', 'g'})) {
        throw std::runtime_error("Request handshake bytes mismatch");
    }
    acceptor->close();
    size_t echoed = 0;
    const auto deadline = std::chrono::steady_clock::now() + std::chrono::seconds(30);
    while (echoed < kMessageCount && std::chrono::steady_clock::now() < deadline) {
        auto pending = inbox->take(std::chrono::milliseconds(100));
        for (const auto& message : pending) {
            accepted.stream->send_and_forget(message.payload());
            echoed += 1;
        }
    }
    if (echoed != kMessageCount) throw std::runtime_error("Server echo timed out");
    auto closed = accepted.stream->close_async();
    ready(closed, 10);
    closed.get();
    logInfo("PASS mode=server echoed=" + std::to_string(echoed) + " raw-byte messages");
}

std::string firstRemotePeer(const std::shared_ptr<Ditto>& ditto) {
    const auto deadline = std::chrono::steady_clock::now() + std::chrono::seconds(30);
    while (std::chrono::steady_clock::now() < deadline) {
        const auto graph = ditto->get_presence().graph();
        if (!graph.remote_peers.empty()) return graph.remote_peers.front().peer_key;
        std::this_thread::sleep_for(std::chrono::milliseconds(100));
    }
    throw std::runtime_error("No remote peer discovered over TCP");
}

DittoDataStreamCandidate connectWithRouteRetry(
    const std::shared_ptr<Ditto>& ditto,
    const std::string& peer,
    DittoDataStreamConnectOptions options) {
    const auto deadline = std::chrono::steady_clock::now() + std::chrono::seconds(30);
    while (true) {
        try {
            auto connection = ditto->get_data_streams()->connect(peer, kTopic, options);
            auto connected = connection->get_future();
            ready(connected, 10);
            return connected.get();
        } catch (const ditto::DittoError& error) {
            const std::string message(error.what());
            const bool routeNotReady = message.find("InvalidTarget") != std::string::npos ||
                message.find("PeerNotFound") != std::string::npos;
            if (!routeNotReady || std::chrono::steady_clock::now() >= deadline) throw;
            std::this_thread::sleep_for(std::chrono::milliseconds(250));
        }
    }
}

void runStreamClient(const std::shared_ptr<Ditto>& ditto,
                     DittoDataStreamReliability reliability) {
    logInfo("client local peer=" + ditto->get_presence().graph().local_peer.peer_key);
    const auto peer = firstRemotePeer(ditto);
    logInfo("client selected remote peer=" + peer);
    DittoDataStreamConnectOptions options;
    options.reliability = reliability;
    options.timeout_ms = 10000;
    options.arguments = bytes({'p', 'i', 'n', 'g'});
    auto candidate = connectWithRouteRetry(ditto, peer, options);
    auto reply = candidate.arguments();
    if (!reply || *reply != std::vector<uint8_t>({'c', 'p', 'p'})) {
        throw std::runtime_error("Reply handshake bytes mismatch");
    }
    auto inbox = std::make_shared<Inbox>();
    auto stream = candidate.open([inbox](DittoDataStreamInbound message) {
        inbox->receive(std::move(message));
    });
    const auto maximum = stream->max_send_size();
    const size_t messageSize = reliability == DittoDataStreamReliability::UNRELIABLE
        ? kUnreliableMessageSize
        : kMessageSize;
    logInfo("client max_send_size=" + std::to_string(maximum) +
            " payload=" + std::to_string(messageSize));
    if (messageSize > maximum) {
        throw std::runtime_error("Payload exceeds max_send_size");
    }
    for (size_t sequence = 0; sequence < kMessageCount; ++sequence) {
        const auto expected = payload(sequence, messageSize);
        auto operation = stream->send(expected);
        auto status = operation->await_status_change();
        ready(status, 10);
        if (status.get() != DittoDataStreamSendStatus::SENT) {
            throw std::runtime_error("Tracked send did not reach SENT");
        }
        bool matched = false;
        const auto deadline = std::chrono::steady_clock::now() + std::chrono::seconds(10);
        while (!matched && std::chrono::steady_clock::now() < deadline) {
            auto pending = inbox->take(std::chrono::milliseconds(100));
            for (const auto& message : pending) {
                if (message.payload() != expected) throw std::runtime_error("Echo bytes mismatch");
                matched = true;
            }
        }
        if (!matched) throw std::runtime_error("Echo timed out; unreliable delivery may be lost");
    }
    auto closed = stream->close_async();
    ready(closed, 10);
    closed.get();
    logInfo("PASS mode=client verified=" + std::to_string(kMessageCount) +
            " raw-byte echoes of " + std::to_string(messageSize) + " bytes");
}

void runBindFailureCheck(const std::shared_ptr<Ditto>& ditto, const std::string& mode) {
    try {
        auto acceptor = ditto->get_data_streams()->bind_topic(
            kTopic, [](DittoDataStreamAcceptorCandidate) {});
        throw std::runtime_error("Bind unexpectedly succeeded without the required configuration");
    } catch (const ditto::DittoError& error) {
        const std::string message(error.what());
        if (message.find("ngn_data_streams_enabled=true") == std::string::npos) throw;
        logInfo("PASS mode=" + mode + " bind failed closed: " + message);
    }
}

void runWorker(const std::shared_ptr<Ditto>& ditto, const std::string& mode) {
    try {
        if (mode == "write" || mode == "verify") {
            runDql(ditto, mode);
        } else if (mode == "disabled" || mode == "noSync") {
            runBindFailureCheck(ditto, mode);
        } else {
            const bool unreliable = mode.find("unreliable") == 0;
            const auto reliability = unreliable
                ? DittoDataStreamReliability::UNRELIABLE
                : DittoDataStreamReliability::RELIABLE;
            if (mode.find("Server") != std::string::npos) {
                runStreamServer(ditto, reliability);
            } else {
                runStreamClient(ditto, reliability);
            }
        }
    } catch (const std::exception& error) {
        logFailure(mode, error.what());
    } catch (...) {
        logFailure(mode, "Unknown native exception");
    }
}

bool supportedMode(const std::string& mode) {
    return mode == "write" || mode == "verify" || mode == "disabled" || mode == "noSync" ||
        mode == "reliableServer" || mode == "reliableClient" ||
        mode == "unreliableServer" || mode == "unreliableClient";
}

} // namespace

extern "C" JNIEXPORT void JNICALL
Java_com_ditto_runeraid_cocos_PocNetworkingLauncher_nativeStartDittoSmoke(
    JNIEnv* env,
    jobject,
    jstring javaMode,
    jstring javaDirectory,
    jstring javaDatabaseId,
    jstring javaLicense,
    jstring javaTcpServer,
    jobject context) {
    try {
        const auto mode = stringFromJava(env, javaMode);
        if (!supportedMode(mode)) throw std::runtime_error("Unsupported smoke mode: " + mode);
        const auto directory = stringFromJava(env, javaDirectory);
        const auto databaseId = stringFromJava(env, javaDatabaseId);
        const auto license = stringFromJava(env, javaLicense);
        const auto tcpServer = stringFromJava(env, javaTcpServer);
        if (directory.empty() || databaseId.empty() || license.empty()) {
            throw std::runtime_error("Configure dittoDatabaseId and dittoOfflineLicense first");
        }

        if (NativeDittoFacade::current()) {
            logInfo("ignored mode=" + mode + "; an instance is already active");
            return;
        }
        logInfo("starting mode=" + mode + " thread=" +
                std::to_string(std::hash<std::thread::id>()(std::this_thread::get_id())));
        NativeDittoFacade::Options options;
        options.persistenceDirectory = directory + "/ditto-cpp-smoke";
        options.databaseId = databaseId;
        options.offlineLicense = license;
        options.listenTcp = mode.find("Server") != std::string::npos;
        options.enableDataStreams = mode != "disabled";
        options.startSync = mode != "noSync";
        if (mode.find("Client") != std::string::npos) {
            options.tcpServer = tcpServer.empty() ? "10.0.2.2:4040" : tcpServer;
        }
        auto facade = NativeDittoFacade::open(env, context, std::move(options));
        auto ditto = facade->ditto();
        logInfo(std::string("opened SDK=") + Ditto::get_version().c_str() +
                (mode == "noSync" ? "; sync deliberately not started" : "; sync started"));
        std::thread(runWorker, std::move(ditto), mode).detach();
    } catch (const std::exception& error) {
        logFailure("open", error.what());
    } catch (...) {
        logFailure("open", "Unknown native exception");
    }
}
