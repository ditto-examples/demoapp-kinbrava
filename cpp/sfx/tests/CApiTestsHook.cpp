// Registers the C tests (compiled as C, CApiTests.c) with the C++ runner.
#include "CTest.h"
#include "TestMain.h"

extern "C" void rrsfx_c_fail(const char* file, int line, const char* expr) { rrsfx_test::fail(file, line, expr); }

TEST(cApiCatalog) { rrsfx_c_test_catalog(); }
TEST(cApiMapping) { rrsfx_c_test_mapping(); }
TEST(cApiMusicLimiterGain) { rrsfx_c_test_music_limiter_gain(); }
TEST(rrsfx_c_director_null_is_safe) { rrsfx_c_test_director_null_is_safe(); }
TEST(rrsfx_c_director_drains_in_pieces) { rrsfx_c_test_director_drains_in_pieces(); }
TEST(rrsfx_c_director_raid) { rrsfx_c_test_director_raid(); }
TEST(rrsfx_c_raid_host) { rrsfx_c_test_raid_host(); }
TEST(rrsfx_c_raid_phone) { rrsfx_c_test_raid_phone(); }
TEST(rrsfx_c_rules) { rrsfx_c_test_rules(); }
