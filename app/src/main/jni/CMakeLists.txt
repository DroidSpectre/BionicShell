cmake_minimum_required(VERSION 3.22.1)
project(bionicshell C)

add_library(pty SHARED pty.c)
target_compile_options(pty PRIVATE -Wall -Wextra)

add_executable(launcher launcher.c)
target_compile_options(launcher PRIVATE -Wall -Wextra)
set_target_properties(launcher PROPERTIES
    PREFIX ""
    OUTPUT_NAME "liblauncher"
    SUFFIX ".so")
