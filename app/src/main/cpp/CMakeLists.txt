cmake_minimum_required(VERSION 3.22)
project(rexfy_native CXX)

add_library(rexfy_native SHARED native-lib.cpp)

find_library(log-lib log)
target_link_libraries(rexfy_native ${log-lib})
