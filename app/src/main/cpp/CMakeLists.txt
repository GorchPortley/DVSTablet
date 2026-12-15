cmake_minimum_required(VERSION 3.22.1)
project(turntable LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

add_library(turntable SHARED
        jni_bridge.cpp
        engine.cpp
        player.cpp
        timestretch.cpp
        timecode.cpp
        track.cpp
        analysis.cpp
        decoder.cpp
        aaudio_device.cpp
        caiaq.cpp
        mixer.cpp
        pioneer_djm.cpp
)

# T-075 set recorder.
target_sources(turntable PRIVATE recorder.cpp)

target_include_directories(turntable PRIVATE ${CMAKE_CURRENT_SOURCE_DIR})

# -ffast-math is set in the Gradle cppFlags; keep denormals cheap too.
target_compile_options(turntable PRIVATE -Wall -Wno-unused-parameter)

# Release (RelWithDebInfo) appends -O2 to CMAKE_CXX_FLAGS; target options come
# after the config flags, so this -O3 wins.
target_compile_options(turntable PRIVATE $<$<CONFIG:RelWithDebInfo,Release>:-O3>)

target_link_libraries(turntable
        android
        log
        aaudio
)
