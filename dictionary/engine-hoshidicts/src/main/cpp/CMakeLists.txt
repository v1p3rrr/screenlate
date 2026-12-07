cmake_minimum_required(VERSION 3.31)

project(screenlate_hoshidicts LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 23)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_C_STANDARD 99)
set(CMAKE_C_STANDARD_REQUIRED ON)

# Import and lookup are far too slow unoptimized, so debug builds are optimized as well.
add_compile_options(-O2)

add_subdirectory(hoshidicts)

# QuickJS-ng runs Yomitan's language code (text processors, deinflection) for languages other than Japanese.
add_library(quickjs STATIC
    quickjs/quickjs.c
    quickjs/libregexp.c
    quickjs/libunicode.c
    quickjs/dtoa.c
)
target_compile_definitions(quickjs PRIVATE _GNU_SOURCE)
target_compile_options(quickjs PRIVATE -w)
target_include_directories(quickjs PUBLIC quickjs)

add_library(screenlate_hoshidicts SHARED
    form_of.cpp
    japanese_lookup.cpp
    jni_bridge.cpp
    language/archive_split.cpp
    language/candidate_lookup.cpp
    language/form_of_table.cpp
    language/headword_list.cpp
    language/yomitan_language.cpp
)

target_include_directories(screenlate_hoshidicts PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}/hoshidicts/src
)

target_compile_options(screenlate_hoshidicts PRIVATE -fvisibility=hidden -Wall)

target_link_libraries(screenlate_hoshidicts PRIVATE
    hoshidicts
    glaze::glaze
    libdeflate_static
    libzstd_static
    quickjs
    utf8proc::utf8proc
    log
)
