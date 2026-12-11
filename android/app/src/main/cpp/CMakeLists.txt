cmake_minimum_required(VERSION 3.22.1)
project(droidbrew C)

add_library(uinput SHARED uinput.c)
target_link_libraries(uinput log)
