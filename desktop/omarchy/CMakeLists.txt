cmake_minimum_required(VERSION 3.21)
project(blacklab LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_AUTOMOC ON)
set(CMAKE_AUTORCC ON)
if(NOT CMAKE_BUILD_TYPE)
  set(CMAKE_BUILD_TYPE Release)
endif()

find_package(Qt6 REQUIRED COMPONENTS Core Gui Network Qml Quick QuickControls2 DBus WebEngineQuick Test)

# Everything but main.cpp, shared by the app and the tests, so each source
# compiles once and a new file in src/ needs no line here.
file(GLOB blacklab_sources CONFIGURE_DEPENDS src/*.cpp src/*.h)
list(REMOVE_ITEM blacklab_sources ${CMAKE_SOURCE_DIR}/src/main.cpp)
add_library(blacklab_core STATIC ${blacklab_sources})
target_include_directories(blacklab_core PUBLIC src)
target_link_libraries(blacklab_core PUBLIC
  Qt6::Core Qt6::Gui Qt6::Network Qt6::Qml Qt6::Quick Qt6::QuickControls2 Qt6::DBus)
target_compile_options(blacklab_core PUBLIC -Wall -Wextra)

add_executable(blacklab src/main.cpp src/resources.qrc)
target_link_libraries(blacklab PRIVATE blacklab_core Qt6::WebEngineQuick)
# The checkout this was built from: its desktop/companion is what the app runs
# (BLACKLAB_ROOT overrides it at run time).
get_filename_component(BLACKLAB_ROOT_DEFAULT "${CMAKE_SOURCE_DIR}/../.." ABSOLUTE)
target_compile_definitions(blacklab PRIVATE BLACKLAB_ROOT_DEFAULT="${BLACKLAB_ROOT_DEFAULT}")

# The tests load the real Main.qml, so they carry the resources too.
enable_testing()
add_executable(blacklab_tests tests/blacklab_tests.cpp src/resources.qrc)
target_link_libraries(blacklab_tests PRIVATE blacklab_core Qt6::Test)
add_test(NAME blacklab_tests COMMAND blacklab_tests)
set_tests_properties(blacklab_tests PROPERTIES ENVIRONMENT QT_QPA_PLATFORM=offscreen)

# `cmake --install build --prefix ~/.local` puts the app in the launcher
# before it is packaged; a package installs the same files under /usr.
include(GNUInstallDirs)
install(TARGETS blacklab RUNTIME DESTINATION ${CMAKE_INSTALL_BINDIR})
install(FILES share/blacklab.desktop DESTINATION ${CMAKE_INSTALL_DATADIR}/applications)
install(FILES share/blacklab.svg DESTINATION ${CMAKE_INSTALL_DATADIR}/icons/hicolor/scalable/apps)
install(FILES NOTICE DESTINATION ${CMAKE_INSTALL_DATADIR}/licenses/blacklab)
