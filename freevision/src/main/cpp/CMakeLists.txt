# SPDX-License-Identifier: Apache-2.0
cmake_minimum_required(VERSION 3.16)
project(freevision VERSION 0.1.0 LANGUAGES C CXX)

set(CMAKE_C_STANDARD 11)
set(CMAKE_C_STANDARD_REQUIRED ON)
set(CMAKE_C_EXTENSIONS OFF)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

set(FV_CORE_SOURCES
    src/pframe_gate.c
    src/dpu_planes.c
)

if(ANDROID)
    add_library(freevision SHARED
        ${FV_CORE_SOURCES}
        src/freevision_jni.c
        src/dpu_tx_android.cpp
    )
    find_library(ANDROID_NDK_LIB android REQUIRED)
    find_library(MEDIANDK_LIB mediandk REQUIRED)
    find_library(LOG_LIB log REQUIRED)
    target_link_libraries(freevision PUBLIC ${ANDROID_NDK_LIB} ${MEDIANDK_LIB} ${LOG_LIB} m)
    target_link_options(freevision PRIVATE -Wl,-z,max-page-size=16384)
else()
    add_library(freevision STATIC
        ${FV_CORE_SOURCES}
    )
    target_link_libraries(freevision PUBLIC m)
endif()

target_include_directories(freevision
    PUBLIC
        $<BUILD_INTERFACE:${CMAKE_CURRENT_SOURCE_DIR}/include>
        $<INSTALL_INTERFACE:include>
)

target_compile_options(freevision PRIVATE
    -Wall
    -Wextra
    -Werror
    -Wpedantic
)

if(NOT ANDROID)
    include(CTest)
    get_filename_component(FV_MODULE_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/../../.." ABSOLUTE)
    set(FV_HOST_TEST_SRC "${FV_MODULE_ROOT}/tests/test_freevision.c")
    if(BUILD_TESTING AND EXISTS "${FV_HOST_TEST_SRC}")
        add_executable(test_freevision "${FV_HOST_TEST_SRC}")
        target_link_libraries(test_freevision PRIVATE freevision)
        target_compile_options(test_freevision PRIVATE
            -Wall
            -Wextra
            -Werror
            -Wpedantic
        )
        add_test(NAME test_freevision COMMAND test_freevision)
    endif()
endif()
