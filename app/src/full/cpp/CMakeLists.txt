cmake_minimum_required(VERSION 3.22.1)

project("crashlab")

add_library(
    crashlab
    SHARED
    crash_lab_native.cpp
)

find_library(
    log-lib
    log
)

target_link_libraries(
    crashlab
    ${log-lib}
)

# Keep frame pointers and disable aggressive optimization pitfalls for realistic tombstone stacks
target_compile_options(
    crashlab
    PRIVATE
    -fno-omit-frame-pointer
    -O1
)
