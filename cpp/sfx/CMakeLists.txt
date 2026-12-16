cmake_minimum_required(VERSION 3.16)
# C only for the tests: CApiTests.c compiles the C header (include/rrsfx.h) as C99, as Swift's importer sees it.
project(rrsfx C CXX)

# The sound rules (cue catalog, effect and Raid mapping, music, voice limiter, gain). Pure logic, no audio I/O.
# It never links rrfx: effect events arrive as plain numbers (the kind numbers are pinned by a test that links both).
file(GLOB RRSFX_SOURCES CONFIGURE_DEPENDS ${CMAKE_CURRENT_SOURCE_DIR}/src/*.cpp)
option(RRSFX_SHARED "Build the desktop C ABI as a shared library" OFF)
if(RRSFX_SHARED)
  add_library(rrsfx SHARED ${RRSFX_SOURCES})
  set_target_properties(rrsfx PROPERTIES WINDOWS_EXPORT_ALL_SYMBOLS ON)
else()
  add_library(rrsfx STATIC ${RRSFX_SOURCES})
endif()
target_include_directories(rrsfx PUBLIC ${CMAKE_CURRENT_SOURCE_DIR} ${CMAKE_CURRENT_SOURCE_DIR}/include)
target_compile_features(rrsfx PUBLIC cxx_std_17)
# Linked into librrrules (a shared library) for Kotlin's JNI. jni/SfxJni.cpp is compiled there, not here (the glob is src/).
set_target_properties(rrsfx PROPERTIES POSITION_INDEPENDENT_CODE ON)

if(CMAKE_SOURCE_DIR STREQUAL CMAKE_CURRENT_SOURCE_DIR)
  if(MSVC)
    set(RRSFX_WARNINGS /W4)
  else()
    set(RRSFX_WARNINGS -Wall -Wextra -Wpedantic -Wshadow)
  endif()
  target_compile_options(rrsfx PRIVATE ${RRSFX_WARNINGS})
  if(NOT TARGET rrfx)
    add_subdirectory(${CMAKE_CURRENT_SOURCE_DIR}/../fx ${CMAKE_BINARY_DIR}/rrfx)
  endif()
  # Tests only: RaidHostTests drives a real rr_raid room to pin the event type strings. rrsfx itself never links rrrules.
  if(NOT TARGET rrrules)
    add_subdirectory(${CMAKE_CURRENT_SOURCE_DIR}/../rules ${CMAKE_BINARY_DIR}/rrrules)
  endif()
  enable_testing()
  file(GLOB RRSFX_TEST_SOURCES CONFIGURE_DEPENDS ${CMAKE_CURRENT_SOURCE_DIR}/tests/*.cpp
       ${CMAKE_CURRENT_SOURCE_DIR}/tests/*.c)
  add_executable(rrsfx_tests ${RRSFX_TEST_SOURCES})
  set_target_properties(rrsfx_tests PROPERTIES C_STANDARD 99 C_STANDARD_REQUIRED ON C_EXTENSIONS OFF)
  target_compile_options(rrsfx_tests PRIVATE ${RRSFX_WARNINGS})
  target_link_libraries(rrsfx_tests PRIVATE rrsfx rrfx rrrules)
  target_include_directories(rrsfx_tests PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/../rules/third_party)
  # MusicTests.everyBalanceWingHasMusic reads the real wing list: a new wing with no music fails the build.
  target_compile_definitions(rrsfx_tests PRIVATE RRSFX_BALANCE_JSON="${CMAKE_CURRENT_SOURCE_DIR}/../../balance/balance.json")
  add_test(NAME rrsfx_tests COMMAND rrsfx_tests)
endif()
