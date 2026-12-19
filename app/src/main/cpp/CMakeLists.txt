cmake_minimum_required(VERSION 3.22.1)
project(pockethoster_coreclr LANGUAGES CXX)

add_library(
    pockethoster_coreclr
    SHARED
    coreclr_host.cpp
)

target_compile_features(pockethoster_coreclr PRIVATE cxx_std_17)

find_library(log-lib log)

target_link_libraries(
    pockethoster_coreclr
    PRIVATE
    ${log-lib}
    dl
)
