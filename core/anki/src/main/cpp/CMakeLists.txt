cmake_minimum_required(VERSION 3.31)

project(screenlate_xz LANGUAGES C)

# Decompression is CPU-bound, so debug builds compile liblzma with optimization too (-O2 per upstream XZ recommendation).
set(CMAKE_BUILD_TYPE Release)
set(CMAKE_C_FLAGS_RELEASE "-O2 -DNDEBUG" CACHE STRING "" FORCE)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

# Static decoder-only liblzma with POSIX multithreading (0BSD).
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(BUILD_TESTING OFF CACHE BOOL "" FORCE)
set(XZ_THREADS "posix" CACHE STRING "" FORCE)
set(XZ_ENCODERS "" CACHE STRING "" FORCE)
set(XZ_MICROLZMA_ENCODER OFF CACHE BOOL "" FORCE)
set(XZ_MICROLZMA_DECODER OFF CACHE BOOL "" FORCE)
set(XZ_LZIP_DECODER OFF CACHE BOOL "" FORCE)
set(XZ_NLS OFF CACHE BOOL "" FORCE)
set(XZ_DOC OFF CACHE BOOL "" FORCE)
set(XZ_DOXYGEN OFF CACHE BOOL "" FORCE)
set(XZ_TOOL_XZ OFF CACHE BOOL "" FORCE)
set(XZ_TOOL_XZDEC OFF CACHE BOOL "" FORCE)
set(XZ_TOOL_LZMADEC OFF CACHE BOOL "" FORCE)
set(XZ_TOOL_LZMAINFO OFF CACHE BOOL "" FORCE)
set(XZ_TOOL_SYMLINKS OFF CACHE BOOL "" FORCE)
set(XZ_TOOL_SYMLINKS_LZMA OFF CACHE BOOL "" FORCE)
set(XZ_TOOL_SCRIPTS OFF CACHE BOOL "" FORCE)

add_subdirectory(xz EXCLUDE_FROM_ALL)

add_library(screenlate_xz SHARED native_xz.c)

target_include_directories(screenlate_xz PRIVATE xz/src/liblzma/api)
target_compile_options(screenlate_xz PRIVATE -fvisibility=hidden -Wall -Wextra)
target_link_libraries(screenlate_xz PRIVATE liblzma)
target_link_options(screenlate_xz PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL)
