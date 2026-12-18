/* The C tests' hook into the one C++ runner: C files report failures through rrfx_c_fail, and CApiTestsHook.cpp
   registers each C test function with the runner. */
#ifndef RRFX_CTEST_H
#define RRFX_CTEST_H

#ifdef __cplusplus
extern "C" {
#endif

void rrfx_c_fail(const char* file, int line, const char* expr);

/* The C tests (CApiTests.c). */
void rrfx_c_test_api_round_trip(void);
void rrfx_c_test_input_gate(void);
void rrfx_c_test_knock_out_and_maxima(void);
void rrfx_c_test_map_hands_out_events(void);
void rrfx_c_test_card_flight(void);

#ifdef __cplusplus
}
#endif

#define C_CHECK(cond)                                         \
    do {                                                      \
        if (!(cond)) rrfx_c_fail(__FILE__, __LINE__, #cond);  \
    } while (0)

#endif
