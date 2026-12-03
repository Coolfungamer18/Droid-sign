cmake_minimum_required(VERSION 3.22.1)
project("droidsign_native")

add_library(
    droidsign_native
    SHARED
    droidsign_native.cpp
)

find_library(log-lib log)

target_link_libraries(
    droidsign_native
    ${log-lib}
)
