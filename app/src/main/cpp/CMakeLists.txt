cmake_minimum_required(VERSION 3.22.1)
project(airfield_android LANGUAGES CXX)

add_library(airfield SHARED airfield_jni.cpp)

# Airfield3.h uses shared low-level primitives from AirfieldDSP.h at the repository root.
target_include_directories(airfield PRIVATE "${CMAKE_CURRENT_LIST_DIR}/../../../../")
target_compile_features(airfield PRIVATE cxx_std_17)
target_compile_options(airfield PRIVATE -O3 -Wall -Wextra)

find_library(log-lib log)
target_link_libraries(airfield PRIVATE ${log-lib})
