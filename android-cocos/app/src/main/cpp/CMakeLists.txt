cmake_minimum_required(VERSION 3.22)
project(runeraid_cocos LANGUAGES CXX)

if(NOT DEFINED COCOS2DX_ROOT_PATH)
    message(FATAL_ERROR "COCOS2DX_ROOT_PATH is required; run tools/bootstrap-cocos.py first")
endif()

set(CMAKE_MODULE_PATH ${COCOS2DX_ROOT_PATH}/cmake/Modules/)
include(CocosBuildSet)
add_subdirectory(${COCOS2DX_ROOT_PATH}/cocos ${ENGINE_BINARY_PATH}/cocos/core)

if(ANDROID_ABI STREQUAL "x86_64")
    # OpenSSL and curl ship ABI-specific configuration headers. The original pack covers three ABIs.
    set(x86_headers "${COCOS2DX_ROOT_PATH}/../x86_64/include")
    if(NOT EXISTS "${COCOS2DX_ROOT_PATH}/../x86_64/installed.json")
        message(FATAL_ERROR "Prepare the Intel dependencies with android-cocos/tools/bootstrap.py --kotlin-only --android-x86-64")
    endif()
    target_include_directories(cocos2d BEFORE PRIVATE "${x86_headers}")
endif()

option(ENABLE_DITTO_CPP "Build and link the C++ Ditto SDK bridge" ON)
set(RUNERAID_COCOS_SOURCES
    SceneAccessibility.cpp
    SoundPlayer.cpp
    MeshPage.cpp
    PlayerPage.cpp
    TournamentPage.cpp
    SettingsSheet.cpp
    RaidPage.cpp
    PlayingCard.cpp
    RaidFightHeader.cpp
    RaidBadges.cpp
    RaidMessagePanel.cpp
    RaidMonsterSprite.cpp
    LaunchSplash.cpp
    AppDelegate.cpp
    ArenaShellScene.cpp
    main.cpp
)

if(ENABLE_DITTO_CPP)
    if(NOT DEFINED DITTO_CPP_ROOT_PATH)
        message(FATAL_ERROR "DITTO_CPP_ROOT_PATH is required when ENABLE_DITTO_CPP=ON; run tools/bootstrap.py --ditto-aar first")
    endif()
    add_library(ditto_cpp SHARED IMPORTED GLOBAL)
    set_target_properties(ditto_cpp PROPERTIES
        IMPORTED_LOCATION ${DITTO_CPP_ROOT_PATH}/prefab/modules/ditto/libs/android.${ANDROID_ABI}/libditto.so
        INTERFACE_INCLUDE_DIRECTORIES ${DITTO_CPP_ROOT_PATH}/prefab/modules/ditto/include
    )
    list(APPEND RUNERAID_COCOS_SOURCES
        DittoSmoke.cpp
        NativeDittoFacade.cpp
    )
endif()

add_library(runeraid_cocos SHARED ${RUNERAID_COCOS_SOURCES})

add_subdirectory(${COCOS2DX_ROOT_PATH}/cocos/platform/android ${ENGINE_BINARY_PATH}/cocos/platform)
# The duel's hit effects, shared with the Apple apps (repo cpp/fx). Its tests build only at its own top level.
add_subdirectory(${CMAKE_CURRENT_SOURCE_DIR}/../../../../../cpp/fx ${CMAKE_BINARY_DIR}/rrfx)
# The sound rules (which cue plays, music, voice limiter, gain), shared with the Apple apps (repo cpp/sfx).
add_subdirectory(${CMAKE_CURRENT_SOURCE_DIR}/../../../../../cpp/sfx ${CMAKE_BINARY_DIR}/rrsfx)
add_subdirectory(${CMAKE_CURRENT_SOURCE_DIR}/../../../../../cpp/rules ${CMAKE_BINARY_DIR}/rrrules)
target_link_libraries(runeraid_cocos
    rrrules
    -Wl,--whole-archive cpp_android_spec -Wl,--no-whole-archive
    cocos2d
    rrfx
    rrsfx
    android # ATrace_setCounter (Task 7's per-frame latency counters)
)
if(ENABLE_DITTO_CPP)
    target_link_libraries(runeraid_cocos ditto_cpp)
endif()
target_compile_definitions(runeraid_cocos PRIVATE ENABLE_DITTO_CPP=$<BOOL:${ENABLE_DITTO_CPP}>)
target_include_directories(runeraid_cocos PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}
    ${COCOS2DX_ROOT_PATH}/cocos/audio/include
)
target_compile_features(runeraid_cocos PRIVATE cxx_std_17)
setup_cocos_app_config(runeraid_cocos)
