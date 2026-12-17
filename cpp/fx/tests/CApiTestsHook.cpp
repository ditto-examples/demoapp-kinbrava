// Registers the C tests (compiled as C, CApiTests.c) with the C++ runner.
#include "CTest.h"
#include "TestMain.h"

extern "C" void rrfx_c_fail(const char* file, int line, const char* expr) { rrfx_test::fail(file, line, expr); }

TEST(cApiRoundTrip) { rrfx_c_test_api_round_trip(); }
TEST(cApiInputGate) { rrfx_c_test_input_gate(); }
TEST(cApiKnockOutAndMaxima) { rrfx_c_test_knock_out_and_maxima(); }
TEST(cApiMapHandsOutEvents) { rrfx_c_test_map_hands_out_events(); }
TEST(cApiCardFlight) { rrfx_c_test_card_flight(); }
