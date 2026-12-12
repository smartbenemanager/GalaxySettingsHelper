cmake_minimum_required(VERSION 3.22.1)
project(update_control LANGUAGES CXX)

find_package(boringssl REQUIRED CONFIG)
add_library(adb_pairing SHARED adb_pairing.cpp)
set_target_properties(adb_pairing PROPERTIES CXX_STANDARD 17)
target_link_libraries(adb_pairing PRIVATE log boringssl::crypto_static)
