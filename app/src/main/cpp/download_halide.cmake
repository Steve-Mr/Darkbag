cmake_minimum_required(VERSION 3.10)

include(ExternalProject)

set(HALIDE_URL "https://github.com/halide/Halide/releases/download/v21.0.0/Halide-21.0.0-x86-64-linux-b629c80de18f1534ec71fddd8b567aa7027a0876.tar.gz")
set(HALIDE_SHA256 "b629c80de18f1534ec71fddd8b567aa7027a0876") # SHA256 might not be exact match if hash in filename is commit hash. Let's assume URL is correct.

# Define the download and extraction directory (opt-in persistent cache dir via DARKBAG_HALIDE_CACHE_DIR)
if(DEFINED ENV{DARKBAG_HALIDE_CACHE_DIR} AND NOT "$ENV{DARKBAG_HALIDE_CACHE_DIR}" STREQUAL "")
    set(HALIDE_BASE_DIR "$ENV{DARKBAG_HALIDE_CACHE_DIR}")
    file(MAKE_DIRECTORY "${HALIDE_BASE_DIR}")
else()
    set(HALIDE_BASE_DIR "${CMAKE_BINARY_DIR}")
endif()
set(HALIDE_ROOT "${HALIDE_BASE_DIR}/halide_distrib")

if(NOT EXISTS "${HALIDE_ROOT}/lib/libHalide.so")
    set(MAX_RETRIES 3)
    set(RETRY_COUNT 0)
    set(DOWNLOAD_SUCCESS FALSE)

    while(RETRY_COUNT LESS MAX_RETRIES AND NOT DOWNLOAD_SUCCESS)
        math(EXPR RETRY_COUNT "${RETRY_COUNT} + 1")
        message(STATUS "Downloading Halide (Attempt ${RETRY_COUNT}/${MAX_RETRIES}) from ${HALIDE_URL}...")
        file(DOWNLOAD "${HALIDE_URL}" "${HALIDE_BASE_DIR}/halide.tar.gz"
             STATUS download_status
             LOG download_log
             TIMEOUT 300
             INACTIVITY_TIMEOUT 60)

        list(GET download_status 0 status_code)
        if(status_code EQUAL 0)
            set(DOWNLOAD_SUCCESS TRUE)
        else()
            list(GET download_status 1 error_message)
            message(WARNING "Download attempt ${RETRY_COUNT} failed: ${error_message}")
            if(RETRY_COUNT LESS MAX_RETRIES)
                execute_process(COMMAND ${CMAKE_COMMAND} -E sleep 3)
            endif()
        endif()
    endwhile()

    if(NOT DOWNLOAD_SUCCESS)
        message(FATAL_ERROR "Error downloading Halide after ${MAX_RETRIES} attempts: ${download_log}")
    endif()

    message(STATUS "Extracting Halide...")
    execute_process(
        COMMAND ${CMAKE_COMMAND} -E tar xzf "${HALIDE_BASE_DIR}/halide.tar.gz"
        WORKING_DIRECTORY "${HALIDE_BASE_DIR}"
    )

    # Rename extracted directory to 'halide_distrib' if needed, or find where it extracted
    # The tarball typically extracts to a folder named like 'Halide-21.0.0-...'
    # We will simply glob to find it and move/symlink to HALIDE_ROOT
    file(GLOB EXTRACTED_DIR "${HALIDE_BASE_DIR}/Halide-21.0.0-x86-64-linux*")
    if(IS_DIRECTORY "${EXTRACTED_DIR}")
        file(RENAME "${EXTRACTED_DIR}" "${HALIDE_ROOT}")
    else()
        message(WARNING "Could not determine extracted Halide directory. Please check extraction.")
    endif()

    file(REMOVE "${HALIDE_BASE_DIR}/halide.tar.gz")
endif()

set(HALIDE_INCLUDE_DIR "${HALIDE_ROOT}/include")
set(HALIDE_LIB_DIR "${HALIDE_ROOT}/lib")
set(HALIDE_CMAKE_DIR "${HALIDE_ROOT}/lib/cmake/Halide")

message(STATUS "Halide setup at ${HALIDE_ROOT}")
