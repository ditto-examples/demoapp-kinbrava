#pragma once
// rrsfx: which sound plays for every duel effect, Raid moment and screen, and how loud. Pure rules, no audio I/O;
// the Apple and Cocos players ask it and play files named by cue id. C API for Swift: include/rrsfx.h.
#include <string_view>

namespace rrsfx {

// ── The cue catalog (generated from audio/<set>/<set>.json into src/CatalogData.inc) ──────────────────────────────

enum class Category { Music, Sting, Effect, Ui };

struct Cue {
    const char* id;     // "sfx.hit.fire": the file name in each app, without the extension
    Category category;
    float gainDb;       // base gain
    bool loop;          // music loops; nothing else does
    int durationMs;     // the approved take's length
};

// Every cue, in catalog order; *count gets how many (count may be NULL).
const Cue* catalog(int* count);
// A cue's index in the catalog, or -1 for an unknown id.
int cueIndex(std::string_view id);
// The cue at an index, or nullptr when out of range.
const Cue* cueAt(int index);

} // namespace rrsfx
