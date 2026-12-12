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
        if (value == alphabet.npos) return -1;
        sum += static_cast<int>((1 + i) * value);
    }
    return sum;
}
}

const char *rr_claim_alphabet() { return alphabet.data(); }
const char *rr_claim_salt() { return "runeraid-claim-v1:"; }
int32_t rr_claim_rounds() { return 50000; }
int32_t rr_claim_check(const char *bytes, int32_t size) {
    if (!bytes || size != 10) return 0;
    const int sum = weighted_sum({bytes, 10});
    return sum < 0 ? 0 : alphabet[((base - sum % base) * 17) % base];
}
int32_t rr_claim_body(const char *cleaned, int32_t size, char out[12]) {
    if (!cleaned || !out || (size != 11 && size != 13)) return 0;
    std::string_view body(cleaned, size);
    if (size == 13) {
        if (body.substr(0, 2) != "RR") return 0;
        body.remove_prefix(2);
    }
    int sum = weighted_sum(body);
    if (sum < 0 || sum % base) return 0;
    std::copy(body.begin(), body.end(), out);
    out[11] = 0;
    return 1;
}
int32_t rr_claim_draw(const uint8_t *random, int32_t size, char out[17]) {
    if (!random || !out) return 0;
    char body[11];
    int used = 0;
    for (int i = 0; i < size && used < 10; ++i)
        if (random[i] < base * 8) body[used++] = alphabet[random[i] % base];
    if (used != 10) return 0;
    body[10] = static_cast<char>(rr_claim_check(body, 10));
    std::copy_n("RR-", 3, out);
    std::copy_n(body, 4, out + 3);
    out[7] = '-';
    std::copy_n(body + 4, 4, out + 8);
    out[12] = '-';
    std::copy_n(body + 8, 3, out + 13);
    out[16] = 0;
    return 1;
}
