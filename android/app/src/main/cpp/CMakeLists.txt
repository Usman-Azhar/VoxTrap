# Builds whisper.cpp, ggml and our JNI bridge into ONE shared library: libvoxwhisper.so
#
# The layout follows android/third_party/whisper.cpp/examples/whisper.android:
# its CMakeLists compiles src/whisper.cpp plus the JNI file into a shared library
# and links ggml. That example file is older than the whisper.cpp copied into
# third_party (it lists a "src/aneforge/whisper-aneforge.cpp" and calls deprecated
# whisper_init* names), so this file uses the same structure with the sources and
# API that exist in THIS checkout (include/whisper.h).

cmake_minimum_required(VERSION 3.22)

project(voxwhisper C CXX)

# android/app/src/main/cpp -> android/third_party/whisper.cpp
set(WHISPER_DIR "${CMAKE_CURRENT_LIST_DIR}/../../../../third_party/whisper.cpp")

if (NOT EXISTS "${WHISPER_DIR}/include/whisper.h")
    message(FATAL_ERROR "whisper.cpp not found at ${WHISPER_DIR}")
endif()

# ---------------------------------------------------------------------------
# Optimisation
# ---------------------------------------------------------------------------
# ggml is unusably slow without optimisation and a Debug build is unoptimised
# (-O0) by default. Force the Release flags for Debug as well, exactly as the
# chunk asks. This only changes the Debug configuration.
set(CMAKE_C_FLAGS_DEBUG   "-O3 -DNDEBUG")
set(CMAKE_CXX_FLAGS_DEBUG "-O3 -DNDEBUG")

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Static ggml is compiled into the shared library below, so make sure every
# object is position independent.
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

# ---------------------------------------------------------------------------
# ARM flags, copied from examples/whisper.android
# ---------------------------------------------------------------------------
# The example builds its arm64-v8a variant ("whisper_v8fp16_va") with
# -march=armv8.2-a+fp16 and its armeabi-v7a variant ("whisper_vfpv4") with
# -mfpu=neon-vfpv4. We only ship arm64-v8a (see abiFilters in build.gradle.kts).
if (ANDROID_ABI STREQUAL "arm64-v8a")
    set(WHISPER_ARM_FLAGS "-march=armv8.2-a+fp16")
elseif (ANDROID_ABI STREQUAL "armeabi-v7a")
    set(WHISPER_ARM_FLAGS "-mfpu=neon-vfpv4")
else()
    set(WHISPER_ARM_FLAGS "")
endif()

if (WHISPER_ARM_FLAGS)
    add_compile_options(${WHISPER_ARM_FLAGS})
    # ggml adds its own -march; give it the same value so both agree.
    if (ANDROID_ABI STREQUAL "arm64-v8a")
        set(GGML_CPU_ARM_ARCH "armv8.2-a+fp16" CACHE STRING "" FORCE)
    endif()
endif()

# ---------------------------------------------------------------------------
# ggml (built from the vendored copy, no downloads)
# ---------------------------------------------------------------------------
# One .so only, so everything is static and linked into voxwhisper at the end.
set(BUILD_SHARED_LIBS   OFF CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL     OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE         OFF CACHE BOOL "" FORCE)  # cross-compiling: never -march=native
set(GGML_OPENMP         OFF CACHE BOOL "" FORCE)  # avoid a libomp dependency
set(GGML_CCACHE         OFF CACHE BOOL "" FORCE)
set(GGML_LTO            OFF CACHE BOOL "" FORCE)
set(GGML_BUILD_TESTS    OFF CACHE BOOL "" FORCE)
set(GGML_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(GGML_CPU            ON  CACHE BOOL "" FORCE)

# ggml's CMakeLists runs "git rev-parse" only to print a commit label. Point the
# lookup at a placeholder so the build never touches git (and the call is
# already ERROR_QUIET, so the label just becomes "unknown").
set(GIT_EXE "git-disabled-for-voxwhisper" CACHE FILEPATH "" FORCE)

add_subdirectory("${WHISPER_DIR}/ggml" "${CMAKE_CURRENT_BINARY_DIR}/ggml")

# ---------------------------------------------------------------------------
# whisper.cpp + our JNI bridge -> libvoxwhisper.so
# ---------------------------------------------------------------------------
# Source list taken from third_party/whisper.cpp/src/CMakeLists.txt (the
# "whisper" target) and the whisper.android example's SOURCE_FILES. The aneforge
# file is not optional: src/whisper.cpp calls whisper_aneforge_* unconditionally.
add_library(voxwhisper SHARED
    voxwhisper_jni.cpp
    "${WHISPER_DIR}/src/whisper.cpp"
    "${WHISPER_DIR}/src/aneforge/whisper-aneforge.cpp"
)

target_include_directories(voxwhisper PRIVATE
    "${WHISPER_DIR}/include"
    "${WHISPER_DIR}/src"
    "${WHISPER_DIR}/ggml/include"
)

# whisper_version() returns this macro, so it must be defined.
target_compile_definitions(voxwhisper PRIVATE WHISPER_VERSION="1.9.6")

# ggml (PUBLIC) brings in ggml-base, the CPU backend and its include paths and
# GGML_USE_CPU define. "log" is for __android_log_print in the JNI file. Nothing
# else: no network library, no extra dependency.
target_link_libraries(voxwhisper
    ggml
    log
)
