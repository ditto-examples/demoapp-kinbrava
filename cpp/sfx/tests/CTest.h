/* The C tests' hook into the one C++ runner: C files report failures through rrsfx_c_fail, and CApiTestsHook.cpp
   registers each C test function with the runner. */
#ifndef RRSFX_CTEST_H
#define RRSFX_CTEST_H

#ifdef __cplusplus
extern "C" {
#endif

void rrsfx_c_fail(const char* file, int line, const char* expr);

/* The C tests (CApiTests.c). */
void rrsfx_c_test_catalog(void);
void rrsfx_c_test_mapping(void);
void rrsfx_c_test_music_limiter_gain(void);
void rrsfx_c_test_director_null_is_safe(void);
void rrsfx_c_test_director_drains_in_pieces(void);
void rrsfx_c_test_director_raid(void);
void rrsfx_c_test_raid_host(void);
void rrsfx_c_test_raid_phone(void);
void rrsfx_c_test_rules(void);

#ifdef __cplusplus
}
#endif

#define C_CHECK(cond)                                         \
    do {                                                      \
        if (!(cond)) rrsfx_c_fail(__FILE__, __LINE__, #cond); \
    } while (0)

#endif
