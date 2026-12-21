# Builds openrar's C interface as one static library for the Rust bridge.
cmake_minimum_required(VERSION 3.22)
project(hatch_openrar C CXX)

set(OPENRAR_DIR "" CACHE PATH "openrar's source folder")
set(OPENRAR_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(OPENRAR_FOREIGN_FORMATS ON CACHE BOOL "" FORCE)
add_subdirectory(${OPENRAR_DIR} openrar EXCLUDE_FROM_ALL)

# openrar's own shared library is openrar_core plus these two files.
add_library(hatch_openrar STATIC
    ${OPENRAR_DIR}/src/archive/buffer_archive.cpp
    ${OPENRAR_DIR}/src/dll/dll_api.cpp)
target_include_directories(hatch_openrar PRIVATE ${OPENRAR_DIR}/src/wasm)
target_link_libraries(hatch_openrar PUBLIC openrar_core)
install(TARGETS hatch_openrar openrar_core ARCHIVE DESTINATION lib)
