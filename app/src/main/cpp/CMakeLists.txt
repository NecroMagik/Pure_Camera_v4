cmake_minimum_required(VERSION 3.22.1)
project("purecam4")

add_library(${CMAKE_PROJECT_NAME} SHARED
        native-lib.cpp
)

find_library(log-lib log)
find_library(android-lib android)
find_library(jnigraphics-lib jnigraphics)
find_library(gles3-lib GLESv3)
find_library(egl-lib EGL)

target_link_libraries(${CMAKE_PROJECT_NAME}
        ${log-lib}
        ${android-lib}
        ${jnigraphics-lib}
        ${gles3-lib}
        ${egl-lib}
)