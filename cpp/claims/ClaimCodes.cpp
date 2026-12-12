#include "Sha256.hpp"
#include "rrclaims.h"
#include <algorithm>
#include <string_view>

namespace {
constexpr std::string_view alphabet = "23456789ABCDEFGHJKMNPQRSTUVWXYZ";
constexpr int base = static_cast<int>(alphabet.size());
int weighted_sum(std::string_view code) {
    int sum = 0;
    for (size_t i = 0; i < code.size(); ++i) {
        auto value = alphabet.find(code[i]);
        if (value == alphabet.npos)
            return -1;
        sum += static_cast<int>((1 + i) * value);
    }
    return sum;
}
} // namespace

const char *rr_claim_alphabet() { return alphabet.data(); }
const char *rr_claim_salt() { return "runeraid-claim-v1:"; }
int32_t rr_claim_rounds() { return 50000; }
int32_t rr_claim_check(const char *bytes, int32_t size) {
    if (!bytes || size != 10)
        return 0;
    const int sum = weighted_sum({bytes, 10});
    return sum < 0 ? 0 : alphabet[((base - sum % base) * 17) % base];
}
int32_t rr_claim_body(const char *cleaned, int32_t size, char out[12]) {
    if (!cleaned || !out || (size != 11 && size != 13))
        return 0;
    std::string_view body(cleaned, size);
    if (size == 13) {
        if (body.substr(0, 2) != "RR")
            return 0;
        body.remove_prefix(2);
    }
    int sum = weighted_sum(body);
    if (sum < 0 || sum % base)
        return 0;
    std::copy(body.begin(), body.end(), out);
    out[11] = 0;
    return 1;
}
int32_t rr_claim_draw(const uint8_t *random, int32_t size, char out[17]) {
    if (!random || !out)
        return 0;
    char body[11];
    int used = 0;
    for (int i = 0; i < size && used < 10; ++i)
        if (random[i] < base * 8)
            body[used++] = alphabet[random[i] % base];
    if (used != 10)
        return 0;
    body[10] = static_cast<char>(rr_claim_check(body, 10));
    return rr_claim_display(body, 11, out);
}

namespace {
bool separator(std::string_view c) {
    static constexpr std::string_view symbols[] = {
        " ", "\t", "\n", "\r", "\v", "\f", "\x1c", "\x1d", "\x1e", "\x1f", " ",        " ",        " ",
        " ", " ",  " ",  " ",  " ",  " ",  " ",    " ",    " ",    " ",    u8"\u2028", u8"\u2029", " ",
        " ", "　", "-",  "‐",  "‑",  "‒",  "–",    "—",    "_",    ".",    "·"};
    return std::find(std::begin(symbols), std::end(symbols), c) != std::end(symbols);
}
std::string_view next_character(std::string_view &s) {
    size_t n = 1;
    while (n < s.size() && (static_cast<unsigned char>(s[n]) & 0xc0) == 0x80)
        ++n;
    auto c = s.substr(0, n);
    s.remove_prefix(n);
    return c;
}
void display_body(std::string_view body, char *out) {
    size_t pos = 0;
    if (!body.empty()) {
        std::copy_n("RR-", 3, out);
        pos = 3;
        for (size_t i = 0; i < body.size(); ++i) {
            if (i == 4 || i == 8)
                out[pos++] = '-';
            out[pos++] = body[i];
        }
    }
    out[pos] = 0;
}
} // namespace

int32_t rr_claim_parse(const char *text, int32_t size, char out[12]) {
    if (!text || size < 0 || !out)
        return 0;
    char cleaned[13];
    size_t count = 0;
    std::string_view input{text, static_cast<size_t>(size)};
    while (!input.empty()) {
        auto c = next_character(input);
        if (separator(c))
            continue;
        if (c.size() != 1 || count == sizeof(cleaned))
            return 0;
        cleaned[count++] = c[0];
    }
    return rr_claim_body(cleaned, count, out);
}
int32_t rr_claim_display(const char *body, int32_t n, char out[17]) {
    char checked[12];
    if (!out || !rr_claim_body(body, n, checked))
        return 0;
    display_body(checked, out);
    return 1;
}
int32_t rr_claim_typing(const char *text, int32_t size, rr_claim_typed *output, char *rejected,
                        int32_t capacity) {
    if (!text || size < 0 || !output || !rejected || capacity <= size)
        return 0;
    *output = {};
    std::string_view input{text, static_cast<size_t>(size)};
    while (!input.empty()) {
        auto rest = input;
        if (!separator(next_character(rest)))
            break;
        input = rest;
    }
    bool prefix = false;
    if (input.size() > 2 && input.substr(0, 2) == "RR") {
        auto next = input.substr(2);
        if (separator(next_character(next))) {
            input.remove_prefix(2);
            prefix = true;
        }
    }
    char kept[14]{};
    size_t n = 0, bad = 0;
    while (!input.empty()) {
        auto c = next_character(input);
        if (separator(c))
            continue;
        if (c.size() == 1 && alphabet.find(c[0]) != alphabet.npos) {
            if (n < sizeof(kept))
                kept[n++] = c[0];
        } else if (std::string_view(rejected, bad).find(c) == std::string_view::npos) {
            std::copy(c.begin(), c.end(), rejected + bad);
            bad += c.size();
        }
    }
    rejected[bad] = 0;
    std::string_view body{kept, n};
    char checked[12]{};
    if (!prefix && body.substr(0, 2) == "RR" && !(n == 11 && rr_claim_body(kept, n, checked)))
        body.remove_prefix(2);
    body = body.substr(0, 11);
    std::copy(body.begin(), body.end(), output->body);
    display_body(body, output->display);
    output->state = body.empty()                                       ? 0
                    : body.size() < 11                                 ? 1
                    : rr_claim_body(body.data(), body.size(), checked) ? 2
                                                                       : 3;
    return 1;
}
int32_t rr_sha256_hex(const uint8_t *data, int32_t n, int32_t rounds, char out[65]) {
    if (n < 0 || (!data && n) || rounds < 1 || !out)
        return 0;
    uint8_t digest[32];
    rr_claims::sha256(data, n, digest);
    for (int r = 1; r < rounds; ++r)
        rr_claims::sha256(digest, 32, digest);
    constexpr char digits[] = "0123456789abcdef";
    for (size_t i = 0; i < 32; ++i) {
        out[2 * i] = digits[digest[i] >> 4];
        out[2 * i + 1] = digits[digest[i] & 15];
    }
    out[64] = 0;
    return 1;
}
int32_t rr_claim_digest(const char *text, int32_t n, char out[65]) {
    char body[12];
    if (!rr_claim_parse(text, n, body))
        return 0;
    const std::string_view salt = rr_claim_salt();
    uint8_t message[64];
    if (salt.size() + 11 > sizeof(message))
        return 0;
    std::copy(salt.begin(), salt.end(), message);
    std::copy_n(body, 11, message + salt.size());
    return rr_sha256_hex(message, salt.size() + 11, rr_claim_rounds(), out);
}
