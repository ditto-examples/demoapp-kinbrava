#pragma once
#include <cmath>
#include <cstdio>

namespace rrsfx_test {
void add(const char* name, void (*fn)());
void fail(const char* file, int line, const char* expr);
struct Registrar {
    Registrar(const char* name, void (*fn)()) { add(name, fn); }
};
} // namespace rrsfx_test

#define TEST(name)                                                        \
    static void name();                                                   \
    static rrsfx_test::Registrar registrar_##name(#name, name);            \
    static void name()
#define CHECK(cond) do { if (!(cond)) rrsfx_test::fail(__FILE__, __LINE__, #cond); } while (0)
#define CHECK_NEAR(a, b, eps) \
    do { if (!(std::fabs((double)(a) - (double)(b)) <= (double)(eps))) rrsfx_test::fail(__FILE__, __LINE__, #a " ~ " #b); } while (0)
