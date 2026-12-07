#include "TestMain.h"
#include "rrfx/Words.h"

#include <string>

using namespace rrfx;

TEST(wordsAreTheEffectWords) {
    CHECK(std::string(words::blocked()) == "BLOCKED!");
    CHECK(std::string(words::shield()) == "SHIELD");
    CHECK(std::string(words::noPower()) == "NO POWER");
    CHECK(std::string(words::knockOut()) == "K.O.!");
    CHECK(std::string(words::reflect()) == "REFLECT");
    CHECK(std::string(words::weaknessSuffix()) == " x3!");
    CHECK(reflectAmount(1200) == "REFLECT -1,200");
    CHECK(reflectAmount(5) == "REFLECT -5");
}

TEST(groupedIntAndUpper) {
    CHECK(groupedInt(0) == "0");
    CHECK(groupedInt(999) == "999");
    CHECK(groupedInt(1000) == "1,000");
    CHECK(groupedInt(-1234567) == "-1,234,567");
    CHECK(upper("Fire bolt 2") == "FIRE BOLT 2");
}
