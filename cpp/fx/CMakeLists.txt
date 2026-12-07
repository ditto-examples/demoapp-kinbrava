cmake_minimum_required(VERSION 3.16)
# C only for the tests: CApiTests.c compiles the C header (include/rrfx.h) as C99, as Swift's importer sees it.
project(rrfx C CXX)

file(GLOB RRFX_SOURCES CONFIGURE_DEPENDS ${CMAKE_CURRENT_SOURCE_DIR}/src/*.cpp)
add_library(rrfx STATIC ${RRFX_SOURCES})
target_include_directories(rrfx PUBLIC ${CMAKE_CURRENT_SOURCE_DIR} ${CMAKE_CURRENT_SOURCE_DIR}/include)
target_compile_features(rrfx PUBLIC cxx_std_17)

if(CMAKE_SOURCE_DIR STREQUAL CMAKE_CURRENT_SOURCE_DIR)
  set(RRFX_WARNINGS -Wall -Wextra -Wpedantic -Wshadow)
  target_compile_options(rrfx PRIVATE ${RRFX_WARNINGS})
  enable_testing()
  file(GLOB RRFX_TEST_SOURCES CONFIGURE_DEPENDS ${CMAKE_CURRENT_SOURCE_DIR}/tests/*.cpp
       ${CMAKE_CURRENT_SOURCE_DIR}/tests/*.c)
  add_executable(rrfx_tests ${RRFX_TEST_SOURCES})
  set_target_properties(rrfx_tests PROPERTIES C_STANDARD 99 C_STANDARD_REQUIRED ON C_EXTENSIONS OFF)
  target_compile_options(rrfx_tests PRIVATE ${RRFX_WARNINGS})
  target_link_libraries(rrfx_tests PRIVATE rrfx)
  add_test(NAME rrfx_tests COMMAND rrfx_tests)
endif()
