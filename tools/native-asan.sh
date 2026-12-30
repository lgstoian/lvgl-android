#!/usr/bin/env sh
# AddressSanitizer run of the host-side native tests.
#
# Run inside a Linux environment (WSL2 on Windows, or any Linux checkout):
#
#   sh tools/native-asan.sh
#
# The same build is what CI's `native` job runs (NATIVE_TESTS_ASAN=ON), so a
# memory bug is caught locally before a release rather than by the first CI run.
# The tests are the production UI kit compiled with the host compiler: this
# finds the same stack-use-after-scope / use-after-free classes the device
# cannot report.
set -eu

REPO_ROOT="$(CDPATH= cd -- "$(dirname -- "$0")/.." && pwd)"
cd "$REPO_ROOT"

if ! command -v cmake >/dev/null 2>&1; then
  echo "=== cmake not found; install cmake + ninja + gcc in this environment"
  exit 1
fi
if ! command -v ninja >/dev/null 2>&1; then
  echo "=== ninja not found; install ninja (or use -G 'Unix Makefiles')"
  exit 1
fi

# A GCC without libasan fails at link time with "cannot find -lasan", which is
# not a useful message; fail here with the reason instead.
libasan="$(gcc -print-file-name=libasan.so 2>/dev/null || true)"
case "$libasan" in
  */libasan.so)
    if [ ! -e "$libasan" ]; then
      echo "=== this gcc has no AddressSanitizer runtime (libasan.so not found)"
      echo "    install libasan (e.g. apt install libasan5 gcc) or use clang"
      exit 1
    fi
    ;;
  *) ;;
esac

# A separate directory from the Windows/other build: a CMake cache records the
# absolute source path, so sharing one between two environments fails.
BUILD_DIR="native-tests/build-asan-linux"
cmake -S native-tests -B "$BUILD_DIR" -G Ninja \
  -DCMAKE_BUILD_TYPE=Debug \
  -DNATIVE_TESTS_ASAN=ON
cmake --build "$BUILD_DIR" -j "$(nproc 2>/dev/null || echo 2)"

echo "=== running native tests under AddressSanitizer"
"$BUILD_DIR/native_tests"
echo "=== ASan: OK"
