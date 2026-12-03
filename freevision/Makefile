# SPDX-License-Identifier: Apache-2.0
ifeq ($(origin CC),default)
CC = clang
endif
ifeq ($(origin CXX),default)
CXX = clang++
endif
ifeq ($(origin AR),default)
UNAME_S := $(shell uname -s)
ifeq ($(UNAME_S),Darwin)
AR = /usr/bin/ar
else
AR = ar
endif
endif

CFLAGS ?= -std=c11 -Wall -Wextra -Werror -Wpedantic -O2
CXXFLAGS ?= -std=c++17 -Wall -Wextra -Werror -Wpedantic -O2
CPPFLAGS += -Isrc/main/cpp/include
LDFLAGS += -lm

BUILD_DIR = build
LIB = $(BUILD_DIR)/libfreevision.a
TEST_BIN = $(BUILD_DIR)/test_freevision
CPP17_SRC = $(BUILD_DIR)/cpp17_smoke.cpp
CPP17_BIN = $(BUILD_DIR)/test_cpp17

HDRS = \
	src/main/cpp/include/freevision/pframe_gate.h \
	src/main/cpp/include/freevision/dpu_planes.h \
	src/main/cpp/include/freevision/ndk_mock.h

OBJS = \
	$(BUILD_DIR)/pframe_gate.o \
	$(BUILD_DIR)/dpu_planes.o \
	$(BUILD_DIR)/freevision_jni.o

.PHONY: all lib test clean

all: lib

$(BUILD_DIR):
	mkdir -p $(BUILD_DIR)

$(BUILD_DIR)/pframe_gate.o: src/main/cpp/src/pframe_gate.c $(HDRS) | $(BUILD_DIR)
	$(CC) $(CPPFLAGS) $(CFLAGS) -c src/main/cpp/src/pframe_gate.c -o $@

$(BUILD_DIR)/dpu_planes.o: src/main/cpp/src/dpu_planes.c $(HDRS) | $(BUILD_DIR)
	$(CC) $(CPPFLAGS) $(CFLAGS) -c src/main/cpp/src/dpu_planes.c -o $@

$(BUILD_DIR)/freevision_jni.o: src/main/cpp/src/freevision_jni.c $(HDRS) | $(BUILD_DIR)
	$(CC) $(CPPFLAGS) $(CFLAGS) -c src/main/cpp/src/freevision_jni.c -o $@

$(LIB): $(OBJS)
	$(AR) rcs $@ $(OBJS)

lib: $(LIB)

$(TEST_BIN): tests/test_freevision.c $(LIB) | $(BUILD_DIR)
	$(CC) $(CPPFLAGS) $(CFLAGS) tests/test_freevision.c $(LIB) $(LDFLAGS) -o $@

$(CPP17_SRC): $(HDRS) | $(BUILD_DIR)
	@printf '#include "freevision/pframe_gate.h"\n#include "freevision/dpu_planes.h"\n#include "freevision/ndk_mock.h"\nint main() {\n    fv_pframe_gate_config_t p = fv_pframe_gate_default_config(640U, 384U);\n    fv_cpu_sad_config_t c = fv_cpu_sad_default_config();\n    fv_dpu_config_t d = fv_dpu_default_config();\n    return (p.width == 640U && c.tile_size == 16U && d.writeback_reserved_planes == 1U) ? 0 : 1;\n}\n' > $@

$(CPP17_BIN): $(CPP17_SRC) $(LIB)
	$(CXX) $(CPPFLAGS) $(CXXFLAGS) $(CPP17_SRC) $(LIB) $(LDFLAGS) -o $@

test: $(TEST_BIN) $(CPP17_BIN)
	./$(TEST_BIN)
	./$(CPP17_BIN)

clean:
	rm -rf $(BUILD_DIR)
