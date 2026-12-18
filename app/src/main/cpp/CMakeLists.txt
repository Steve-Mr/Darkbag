cmake_minimum_required(VERSION 3.10.2)

project("darkbag")

# Opt-in ccache launcher for CI / local speedup
set(LIBJPEG_TURBO_CCACHE_ARGS "")
if(DEFINED ENV{DARKBAG_USE_CCACHE} AND "$ENV{DARKBAG_USE_CCACHE}" STREQUAL "1")
    find_program(CCACHE_PROGRAM ccache)
    if(CCACHE_PROGRAM)
        message(STATUS "Darkbag: enabling ccache (${CCACHE_PROGRAM})")
        set(CMAKE_C_COMPILER_LAUNCHER "${CCACHE_PROGRAM}")
        set(CMAKE_CXX_COMPILER_LAUNCHER "${CCACHE_PROGRAM}")
        set(LIBJPEG_TURBO_CCACHE_ARGS
            -DCMAKE_C_COMPILER_LAUNCHER=${CCACHE_PROGRAM}
            -DCMAKE_CXX_COMPILER_LAUNCHER=${CCACHE_PROGRAM}
        )
    endif()
endif()

# LibRaw Configuration
set(CMAKE_CXX_STANDARD 17)
add_definitions(-DNO_JASPER)

# Setup Halide (Host)
include(download_halide.cmake)
include_directories(${HALIDE_INCLUDE_DIR})

# --- LibTIFF (FetchContent) ---
# LibTIFF is kept because it's required for DNG writing in ColorPipe.cpp.
# TIFF output format support has been removed from the application level.
include(FetchContent)

# Disable LibTIFF optional dependencies/tools to keep build minimal
set(tiff-tools OFF CACHE BOOL "" FORCE)
set(tiff-tests OFF CACHE BOOL "" FORCE)
set(tiff-contrib OFF CACHE BOOL "" FORCE)
set(tiff-docs OFF CACHE BOOL "" FORCE)
set(tiff-install OFF CACHE BOOL "" FORCE)
set(tiff-opengl OFF CACHE BOOL "" FORCE)
set(ld-version-script OFF CACHE BOOL "" FORCE)
set(cxx OFF CACHE BOOL "" FORCE)

# Disable external dependencies finding
set(CMAKE_DISABLE_FIND_PACKAGE_JPEG ON)
set(CMAKE_DISABLE_FIND_PACKAGE_JBIG ON)
set(CMAKE_DISABLE_FIND_PACKAGE_LERC ON)
set(CMAKE_DISABLE_FIND_PACKAGE_LZMA ON)
set(CMAKE_DISABLE_FIND_PACKAGE_WebP ON)
set(CMAKE_DISABLE_FIND_PACKAGE_ZSTD ON)

FetchContent_Declare(
  libtiff
  GIT_REPOSITORY https://gitlab.com/libtiff/libtiff.git
  GIT_TAG        v4.6.0
  GIT_SHALLOW    TRUE
)

FetchContent_MakeAvailable(libtiff)
include_directories(${tiff_SOURCE_DIR}/libtiff ${tiff_BINARY_DIR}/libtiff)

# --- libjpeg-turbo (ExternalProject) ---
include(ExternalProject)
set(LIBJPEG_TURBO_SRC_DIR "${CMAKE_CURRENT_BINARY_DIR}/libjpeg-turbo-src")
set(LIBJPEG_TURBO_BUILD_DIR "${CMAKE_CURRENT_BINARY_DIR}/libjpeg-turbo-build")
set(LIBJPEG_TURBO_INSTALL_DIR "${CMAKE_CURRENT_BINARY_DIR}/libjpeg-turbo-install")

ExternalProject_Add(libjpeg-turbo
    GIT_REPOSITORY https://github.com/libjpeg-turbo/libjpeg-turbo.git
    GIT_TAG 3.0.3
    GIT_SHALLOW TRUE
    UPDATE_COMMAND ""
    PREFIX "${CMAKE_CURRENT_BINARY_DIR}/libjpeg-turbo"
    SOURCE_DIR "${LIBJPEG_TURBO_SRC_DIR}"
    BINARY_DIR "${LIBJPEG_TURBO_BUILD_DIR}"
    INSTALL_DIR "${LIBJPEG_TURBO_INSTALL_DIR}"
    CMAKE_ARGS
        -DCMAKE_TOOLCHAIN_FILE=${CMAKE_TOOLCHAIN_FILE}
        -DANDROID_ABI=${ANDROID_ABI}
        -DANDROID_PLATFORM=${ANDROID_PLATFORM}
        -DANDROID_STL=${ANDROID_STL}
        -DCMAKE_BUILD_TYPE=Release
        -DENABLE_SHARED=OFF
        -DENABLE_STATIC=ON
        -DWITH_JPEG8=ON
        -DWITH_TURBOJPEG=ON
        -DCMAKE_INSTALL_PREFIX=<INSTALL_DIR>
        ${LIBJPEG_TURBO_CCACHE_ARGS}
)
include_directories("${LIBJPEG_TURBO_INSTALL_DIR}/include")

# --- HDR+ Generator (Host Tool) ---
# We need to compile the generator for the HOST machine (x86_64), not the target (Android).
# However, CMake inside Android Studio is cross-compiling.
# To cleanly handle this, we can define the generator sources here but must ensure
# they are built with the host compiler.
#
# A common trick in Android builds is to trust that the user (or a pre-step)
# has built the generator, or use a separate CMake instance.
# BUT, for simplicity in this integration, we will rely on AOT compilation
# invoked manually or via a custom command if we can ensure the host toolchain is available.
#
# Given the constraints, we will define the generator source and use a custom command
# that invokes 'c++' (system compiler) directly to build the generator.

set(HDRPLUS_SRC_DIR "${CMAKE_CURRENT_SOURCE_DIR}/hdr-plus/src")
set(HDRPLUS_GENERATOR_SRC
    "${HDRPLUS_SRC_DIR}/hdrplus_pipeline_generator.cpp"
    "${HDRPLUS_SRC_DIR}/align.cpp"
    "${HDRPLUS_SRC_DIR}/merge.cpp"
    "${HDRPLUS_SRC_DIR}/finish.cpp"
    "${HDRPLUS_SRC_DIR}/util.cpp"
    "${HALIDE_ROOT}/share/Halide/tools/GenGen.cpp"
)

set(GENERATOR_EXEC "${CMAKE_BINARY_DIR}/hdrplus_generator")

# Create a dummy target for the library to satisfy CMake's dependency graph
# BEFORE the custom command runs.
# Removed old target definition to use the consolidated one later

set(GENERATOR_OUTPUT_DIR "${CMAKE_CURRENT_BINARY_DIR}/generated")
file(MAKE_DIRECTORY ${GENERATOR_OUTPUT_DIR})

# We use a custom command to build the generator using the HOST compiler (/usr/bin/c++)
# We link against the downloaded Halide (Host) library.
# Note: We need to set RPATH or LD_LIBRARY_PATH for the generator to run.
#
# IMPORTANT: Halide v21 uses a new registration mechanism. We need to link against libHalide_GenGen.a
# or include GenGen.cpp manually. The distribution seems to provide libHalide_GenGen.a.
# However, `GenGen.cpp` is NOT in `share/Halide/tools/` in this specific tarball layout (based on `find` output).
#
# We will check if `libHalide_GenGen.a` exists in `lib/`. The `find` output shows:
# .../lib/libHalide_GenGen.a
#
# So we link against `Halide_GenGen` (which contains the main entry point for generators).
# We remove the manual `GenGen.cpp` inclusion from the source list and link the static lib instead.

list(REMOVE_ITEM HDRPLUS_GENERATOR_SRC "${HALIDE_ROOT}/share/Halide/tools/GenGen.cpp")

add_custom_command(
    OUTPUT "${GENERATOR_EXEC}"
    COMMAND c++ -std=c++17 ${HDRPLUS_GENERATOR_SRC}
            -I"${HDRPLUS_SRC_DIR}"
            -I"${HALIDE_INCLUDE_DIR}"
            -L"${HALIDE_LIB_DIR}"
            -lHalide -lHalide_GenGen -lpthread -ldl -lz
            -Wl,-rpath,"${HALIDE_LIB_DIR}"
            -o "${GENERATOR_EXEC}"
    DEPENDS ${HDRPLUS_GENERATOR_SRC}
    COMMENT "Building Halide Generator (Host)"
)

# Run the generator to produce the target object file
# We target arm-64-android with OpenCL and Vulkan support.
# Halide profiler instrumentation is included for Debug builds; stripped in Release builds.
if(CMAKE_BUILD_TYPE STREQUAL "Debug")
    set(HALIDE_TARGET "arm-64-android-opencl-vulkan-vk_int16-profile")
else()
    set(HALIDE_TARGET "arm-64-android-opencl-vulkan-vk_int16")
endif()
set(GENERATED_HEADER "${GENERATOR_OUTPUT_DIR}/hdrplus_raw_pipeline.h")
set(GENERATED_LIB "${GENERATOR_OUTPUT_DIR}/hdrplus_raw_pipeline.a") # Static lib output
set(SINGLE_GENERATED_HEADER "${GENERATOR_OUTPUT_DIR}/hdrplus_single_pipeline.h")
set(SINGLE_GENERATED_LIB "${GENERATOR_OUTPUT_DIR}/hdrplus_single_pipeline.a")
set(FAST_GENERATED_HEADER "${GENERATOR_OUTPUT_DIR}/hdrplus_fast_pipeline.h")
set(FAST_GENERATED_LIB "${GENERATOR_OUTPUT_DIR}/hdrplus_fast_pipeline.a")
set(HIGH_GENERATED_HEADER "${GENERATOR_OUTPUT_DIR}/hdrplus_high_pipeline.h")
set(HIGH_GENERATED_LIB "${GENERATOR_OUTPUT_DIR}/hdrplus_high_pipeline.a")
set(ACCUMULATE_GENERATED_HEADER "${GENERATOR_OUTPUT_DIR}/hdrplus_accumulate_step.h")
set(ACCUMULATE_GENERATED_LIB "${GENERATOR_OUTPUT_DIR}/hdrplus_accumulate_step.a")

# Opt-in Halide AOT artifact cache (CI speedup: skips host generator build & AOT codegen on cache hit)
set(HALIDE_AOT_CACHE_SUBDIR "")
set(HALIDE_AOT_CACHE_HIT FALSE)
if(DEFINED ENV{DARKBAG_HALIDE_AOT_CACHE_DIR} AND NOT "$ENV{DARKBAG_HALIDE_AOT_CACHE_DIR}" STREQUAL "")
    set(HALIDE_AOT_CACHE_SUBDIR "$ENV{DARKBAG_HALIDE_AOT_CACHE_DIR}/${HALIDE_TARGET}")
    if(EXISTS "${HALIDE_AOT_CACHE_SUBDIR}/hdrplus_raw_pipeline.h" AND
       EXISTS "${HALIDE_AOT_CACHE_SUBDIR}/hdrplus_raw_pipeline.a" AND
       EXISTS "${HALIDE_AOT_CACHE_SUBDIR}/hdrplus_single_pipeline.h" AND
       EXISTS "${HALIDE_AOT_CACHE_SUBDIR}/hdrplus_single_pipeline.a" AND
       EXISTS "${HALIDE_AOT_CACHE_SUBDIR}/hdrplus_fast_pipeline.h" AND
       EXISTS "${HALIDE_AOT_CACHE_SUBDIR}/hdrplus_fast_pipeline.a" AND
       EXISTS "${HALIDE_AOT_CACHE_SUBDIR}/hdrplus_high_pipeline.h" AND
       EXISTS "${HALIDE_AOT_CACHE_SUBDIR}/hdrplus_high_pipeline.a" AND
       EXISTS "${HALIDE_AOT_CACHE_SUBDIR}/hdrplus_accumulate_step.h" AND
       EXISTS "${HALIDE_AOT_CACHE_SUBDIR}/hdrplus_accumulate_step.a")
        set(HALIDE_AOT_CACHE_HIT TRUE)
    endif()
endif()

if(HALIDE_AOT_CACHE_HIT)
    message(STATUS "Darkbag: reusing cached Halide AOT artifacts from ${HALIDE_AOT_CACHE_SUBDIR}")
    add_custom_command(
        OUTPUT "${GENERATED_HEADER}" "${GENERATED_LIB}"
        COMMAND ${CMAKE_COMMAND} -E copy_if_different "${HALIDE_AOT_CACHE_SUBDIR}/hdrplus_raw_pipeline.h" "${GENERATED_HEADER}"
        COMMAND ${CMAKE_COMMAND} -E copy_if_different "${HALIDE_AOT_CACHE_SUBDIR}/hdrplus_raw_pipeline.a" "${GENERATED_LIB}"
        DEPENDS "${HALIDE_AOT_CACHE_SUBDIR}/hdrplus_raw_pipeline.h" "${HALIDE_AOT_CACHE_SUBDIR}/hdrplus_raw_pipeline.a"
        COMMENT "Restoring cached hdrplus_raw_pipeline"
    )
    add_custom_command(
        OUTPUT "${SINGLE_GENERATED_HEADER}" "${SINGLE_GENERATED_LIB}"
        COMMAND ${CMAKE_COMMAND} -E copy_if_different "${HALIDE_AOT_CACHE_SUBDIR}/hdrplus_single_pipeline.h" "${SINGLE_GENERATED_HEADER}"
        COMMAND ${CMAKE_COMMAND} -E copy_if_different "${HALIDE_AOT_CACHE_SUBDIR}/hdrplus_single_pipeline.a" "${SINGLE_GENERATED_LIB}"
        DEPENDS "${HALIDE_AOT_CACHE_SUBDIR}/hdrplus_single_pipeline.h" "${HALIDE_AOT_CACHE_SUBDIR}/hdrplus_single_pipeline.a"
        COMMENT "Restoring cached hdrplus_single_pipeline"
    )
    add_custom_command(
        OUTPUT "${FAST_GENERATED_HEADER}" "${FAST_GENERATED_LIB}"
        COMMAND ${CMAKE_COMMAND} -E copy_if_different "${HALIDE_AOT_CACHE_SUBDIR}/hdrplus_fast_pipeline.h" "${FAST_GENERATED_HEADER}"
        COMMAND ${CMAKE_COMMAND} -E copy_if_different "${HALIDE_AOT_CACHE_SUBDIR}/hdrplus_fast_pipeline.a" "${FAST_GENERATED_LIB}"
        DEPENDS "${HALIDE_AOT_CACHE_SUBDIR}/hdrplus_fast_pipeline.h" "${HALIDE_AOT_CACHE_SUBDIR}/hdrplus_fast_pipeline.a"
        COMMENT "Restoring cached hdrplus_fast_pipeline"
    )
    add_custom_command(
        OUTPUT "${HIGH_GENERATED_HEADER}" "${HIGH_GENERATED_LIB}"
        COMMAND ${CMAKE_COMMAND} -E copy_if_different "${HALIDE_AOT_CACHE_SUBDIR}/hdrplus_high_pipeline.h" "${HIGH_GENERATED_HEADER}"
        COMMAND ${CMAKE_COMMAND} -E copy_if_different "${HALIDE_AOT_CACHE_SUBDIR}/hdrplus_high_pipeline.a" "${HIGH_GENERATED_LIB}"
        DEPENDS "${HALIDE_AOT_CACHE_SUBDIR}/hdrplus_high_pipeline.h" "${HALIDE_AOT_CACHE_SUBDIR}/hdrplus_high_pipeline.a"
        COMMENT "Restoring cached hdrplus_high_pipeline"
    )
    add_custom_command(
        OUTPUT "${ACCUMULATE_GENERATED_HEADER}" "${ACCUMULATE_GENERATED_LIB}"
        COMMAND ${CMAKE_COMMAND} -E copy_if_different "${HALIDE_AOT_CACHE_SUBDIR}/hdrplus_accumulate_step.h" "${ACCUMULATE_GENERATED_HEADER}"
        COMMAND ${CMAKE_COMMAND} -E copy_if_different "${HALIDE_AOT_CACHE_SUBDIR}/hdrplus_accumulate_step.a" "${ACCUMULATE_GENERATED_LIB}"
        DEPENDS "${HALIDE_AOT_CACHE_SUBDIR}/hdrplus_accumulate_step.h" "${HALIDE_AOT_CACHE_SUBDIR}/hdrplus_accumulate_step.a"
        COMMENT "Restoring cached hdrplus_accumulate_step"
    )
else()
    if(NOT "${HALIDE_AOT_CACHE_SUBDIR}" STREQUAL "")
        set(_CACHE_RAW_CMD COMMAND ${CMAKE_COMMAND} -E make_directory "${HALIDE_AOT_CACHE_SUBDIR}" COMMAND ${CMAKE_COMMAND} -E copy_if_different "${GENERATED_HEADER}" "${GENERATED_LIB}" "${HALIDE_AOT_CACHE_SUBDIR}/")
        set(_CACHE_SINGLE_CMD COMMAND ${CMAKE_COMMAND} -E make_directory "${HALIDE_AOT_CACHE_SUBDIR}" COMMAND ${CMAKE_COMMAND} -E copy_if_different "${SINGLE_GENERATED_HEADER}" "${SINGLE_GENERATED_LIB}" "${HALIDE_AOT_CACHE_SUBDIR}/")
        set(_CACHE_FAST_CMD COMMAND ${CMAKE_COMMAND} -E make_directory "${HALIDE_AOT_CACHE_SUBDIR}" COMMAND ${CMAKE_COMMAND} -E copy_if_different "${FAST_GENERATED_HEADER}" "${FAST_GENERATED_LIB}" "${HALIDE_AOT_CACHE_SUBDIR}/")
        set(_CACHE_HIGH_CMD COMMAND ${CMAKE_COMMAND} -E make_directory "${HALIDE_AOT_CACHE_SUBDIR}" COMMAND ${CMAKE_COMMAND} -E copy_if_different "${HIGH_GENERATED_HEADER}" "${HIGH_GENERATED_LIB}" "${HALIDE_AOT_CACHE_SUBDIR}/")
        set(_CACHE_ACCUM_CMD COMMAND ${CMAKE_COMMAND} -E make_directory "${HALIDE_AOT_CACHE_SUBDIR}" COMMAND ${CMAKE_COMMAND} -E copy_if_different "${ACCUMULATE_GENERATED_HEADER}" "${ACCUMULATE_GENERATED_LIB}" "${HALIDE_AOT_CACHE_SUBDIR}/")
    else()
        set(_CACHE_RAW_CMD "")
        set(_CACHE_SINGLE_CMD "")
        set(_CACHE_FAST_CMD "")
        set(_CACHE_HIGH_CMD "")
        set(_CACHE_ACCUM_CMD "")
    endif()

    add_custom_command(
        OUTPUT "${GENERATED_HEADER}" "${GENERATED_LIB}"
        COMMAND "${GENERATOR_EXEC}"
                -g hdrplus_raw_pipeline
                -f hdrplus_raw_pipeline
                -e static_library,h
                -o "${GENERATOR_OUTPUT_DIR}"
                target=${HALIDE_TARGET}
                use_optimized_schedule=true
                use_gpu=false
        ${_CACHE_RAW_CMD}
        DEPENDS "${GENERATOR_EXEC}"
        COMMENT "Running Halide Generator for ${HALIDE_TARGET}"
    )

    add_custom_command(
        OUTPUT "${SINGLE_GENERATED_HEADER}" "${SINGLE_GENERATED_LIB}"
        COMMAND "${GENERATOR_EXEC}"
                -g hdrplus_raw_pipeline
                -f hdrplus_single_pipeline
                -e static_library,h
                -o "${GENERATOR_OUTPUT_DIR}"
                target=${HALIDE_TARGET}-no_runtime
                use_optimized_schedule=true
                use_gpu=false
                single_frame_mode=true
        ${_CACHE_SINGLE_CMD}
        DEPENDS "${GENERATOR_EXEC}"
        COMMENT "Running Halide Generator for Single Frame (No Runtime)"
    )

    add_custom_command(
        OUTPUT "${FAST_GENERATED_HEADER}" "${FAST_GENERATED_LIB}"
        COMMAND "${GENERATOR_EXEC}"
                -g hdrplus_raw_pipeline
                -f hdrplus_fast_pipeline
                -e static_library,h
                -o "${GENERATOR_OUTPUT_DIR}"
                target=${HALIDE_TARGET}-no_runtime
                use_optimized_schedule=true
                use_gpu=false
                denoise_passes=0
        ${_CACHE_FAST_CMD}
        DEPENDS "${GENERATOR_EXEC}"
        COMMENT "Running Halide Generator for Fast Pipeline (No Runtime)"
    )

    add_custom_command(
        OUTPUT "${HIGH_GENERATED_HEADER}" "${HIGH_GENERATED_LIB}"
        COMMAND "${GENERATOR_EXEC}"
                -g hdrplus_raw_pipeline
                -f hdrplus_high_pipeline
                -e static_library,h
                -o "${GENERATOR_OUTPUT_DIR}"
                target=${HALIDE_TARGET}-no_runtime
                use_optimized_schedule=true
                use_gpu=false
                denoise_passes=2
        ${_CACHE_HIGH_CMD}
        DEPENDS "${GENERATOR_EXEC}"
        COMMENT "Running Halide Generator for High Pipeline (No Runtime)"
    )

    add_custom_command(
        OUTPUT "${ACCUMULATE_GENERATED_HEADER}" "${ACCUMULATE_GENERATED_LIB}"
        COMMAND "${GENERATOR_EXEC}"
                -g hdrplus_accumulate_step
                -f hdrplus_accumulate_step
                -e static_library,h
                -o "${GENERATOR_OUTPUT_DIR}"
                target=${HALIDE_TARGET}-no_runtime
        ${_CACHE_ACCUM_CMD}
        DEPENDS "${GENERATOR_EXEC}"
        COMMENT "Running Halide Generator for Accumulate Step (No Runtime)"
    )
endif()

# Update dependency target
add_custom_target(generate_hdrplus_halide DEPENDS "${GENERATED_LIB}" "${GENERATED_HEADER}" "${SINGLE_GENERATED_LIB}" "${SINGLE_GENERATED_HEADER}" "${FAST_GENERATED_LIB}" "${FAST_GENERATED_HEADER}" "${HIGH_GENERATED_LIB}" "${HIGH_GENERATED_HEADER}" "${ACCUMULATE_GENERATED_LIB}" "${ACCUMULATE_GENERATED_HEADER}")

# Expose generated files to the build
include_directories(${GENERATOR_OUTPUT_DIR})
include_directories(libraw)

# Glob all sources
file(GLOB_RECURSE LIBRAW_SOURCES
    "libraw/src/*.cpp"
)

# Filter out placeholder/conflicting files
# *_ph.cpp files are usually "placeholders" or specific implementation alternatives that conflict with the standard ones
list(FILTER LIBRAW_SOURCES EXCLUDE REGEX ".*_ph\\.cpp$")

include_directories(${CMAKE_CURRENT_SOURCE_DIR})
include_directories(color)
include_directories(rawvideo)
include_directories(rawvideo/lz4)
include_directories(gpu)

# Frozen RGB16 calibration, regenerated offline with scripts/pack_everyday.py.
# The payload is an assembler input: track changes in both CMake and Ninja.
set(EVERYDAY_BLOB "${CMAKE_CURRENT_SOURCE_DIR}/color/everyday-v1.rgb16le")
set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS "${EVERYDAY_BLOB}")
file(SHA256 "${EVERYDAY_BLOB}" EVERYDAY_SHA256)
if(NOT EVERYDAY_SHA256 STREQUAL "de7a7cc95ec211c93b739075231ff734b27cef7b95939426440f007832a598fb")
    message(FATAL_ERROR "Unexpected Everyday v1 calibration; verify with scripts/pack_everyday.py")
endif()
set_source_files_properties(color/EverydayLut.cpp PROPERTIES
    COMPILE_DEFINITIONS "DARKBAG_EVERYDAY_BLOB=\"${EVERYDAY_BLOB}\""
    OBJECT_DEPENDS "${EVERYDAY_BLOB}")

add_library(
        native-lib
        SHARED
        native-lib.cpp
        HdrPlusJNI.cpp
        HdrPlusStreamingSession.cpp
        ColorPipe.cpp
        color/ColorPipeMath.cpp
        color/EverydayLut.cpp
        color/WhiteBalanceEngine.cpp
        color/FilmEngine.cpp
        demosaic/RcdDemosaic.cpp
        sabre/SabreEngine.cpp
        sabre/TileAligner.cpp
        sabre/GpuSabreEngine.cpp
        gpu/GpuContext.cpp
        gpu/GpuProgram.cpp
        gpu/GpuLutTextureManager.cpp
        gpu/GpuInputTexture.cpp
        gpu/AHardwareBufferManager.cpp
        gpu/GpuColorPipeEngine.cpp
        gpu/GpuFilmPipeline.cpp
        gpu/GpuRcdComputeEngine.cpp
        gpu/GpuAccumulateEngine.cpp
        rawvideo/lz4/lz4.c
        rawvideo/RawVideoContainer.cpp
        rawvideo/RawVideoRecorder.cpp
        rawvideo/BayerProcessor.cpp
        rawvideo/RawVideoJNI.cpp
        rawvideo/RawVideoGLRenderer.cpp
        ${LIBRAW_SOURCES}
        "${GENERATED_LIB}"
        "${SINGLE_GENERATED_LIB}"
        "${FAST_GENERATED_LIB}"
        "${HIGH_GENERATED_LIB}"
        "${ACCUMULATE_GENERATED_LIB}"
)

# Ensure the generation happens before native-lib compilation
add_dependencies(native-lib generate_hdrplus_halide libjpeg-turbo)

find_library(
        log-lib
        log)

find_library(
        jnigraphics-lib
        jnigraphics)

find_library(
        android-lib
        android)

find_library(
        gles3-lib
        GLESv3)

find_library(
        egl-lib
        EGL)

target_link_libraries(
        native-lib
        "${GENERATED_LIB}"
        "${SINGLE_GENERATED_LIB}"
        "${FAST_GENERATED_LIB}"
        "${HIGH_GENERATED_LIB}"
        "${ACCUMULATE_GENERATED_LIB}"
        tiff
        "-L${LIBJPEG_TURBO_INSTALL_DIR}/lib"
        -lturbojpeg
        ${log-lib}
        ${jnigraphics-lib}
        ${android-lib}
        ${gles3-lib}
        ${egl-lib}
        -fopenmp
        -static-openmp)


string(REPLACE "-O2" "-O3 -ffast-math" CMAKE_C_FLAGS_RELEASE "${CMAKE_C_FLAGS_RELEASE}")
string(REPLACE "-O2" "-O3 -ffast-math" CMAKE_CXX_FLAGS_RELEASE "${CMAKE_CXX_FLAGS_RELEASE}")
string(REPLACE "-O2" "-O3 -ffast-math" CMAKE_C_FLAGS_RELWITHDEBINFO "${CMAKE_C_FLAGS_RELWITHDEBINFO}")
string(REPLACE "-O2" "-O3 -ffast-math" CMAKE_CXX_FLAGS_RELWITHDEBINFO "${CMAKE_CXX_FLAGS_RELWITHDEBINFO}")

set(CMAKE_C_FLAGS "${CMAKE_C_FLAGS} -fopenmp -O3 -ffast-math")
set(CMAKE_CXX_FLAGS "${CMAKE_CXX_FLAGS} -fopenmp -O3 -ffast-math")
