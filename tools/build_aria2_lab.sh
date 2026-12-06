#!/usr/bin/env bash
# This ARM64 lab candidate is independent of the APK builder.
set -euo pipefail

if [[ $# != 2 ]]; then
    printf 'Usage: %s ANDROID_NDK_R30 OUTPUT_DIRECTORY\n' "$0" >&2
    exit 2
fi
ndk=$(realpath "$1")
output=$(realpath -m "$2")
if ! grep -Eq '^Pkg.Revision[[:space:]]*=[[:space:]]*30\.0\.16248370[[:space:]]*$' "$ndk/source.properties"; then
    printf 'Android NDK r30 (30.0.16248370) is required.\n' >&2
    exit 2
fi

mkdir -p "$output"
stage=$(mktemp -d)
trap 'rm -rf "$stage"' EXIT
archive="$stage/aria2-1.37.0.tar.xz"
curl --fail --silent --show-error --location --retry 2 --max-time 120 -o "$archive" \
    https://github.com/aria2/aria2/releases/download/release-1.37.0/aria2-1.37.0.tar.xz
printf '60a420ad7085eb616cb6e2bdf0a7206d68ff3d37fb5a956dc44242eb2f79b66b  %s\n' "$archive" | sha256sum -c -
tar -xJf "$archive" -C "$stage"
source_dir="$stage/aria2-1.37.0"
toolchain="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
ssl_flags=(--disable-ssl)
ssl_libs=""
ssl_cflags=""
pkgdir="$stage/empty-pkgconfig"

# Upstream 1.37.0 calls these TLS-only methods unconditionally during shutdown.
python3 - "$source_dir/src/Platform.cc" <<'PY'
import sys
from pathlib import Path

path = Path(sys.argv[1])
source = path.read_text()
calls = "  SocketCore::setClientTLSContext(nullptr);\n  SocketCore::setServerTLSContext(nullptr);\n"
if source.count(calls) != 1:
    raise SystemExit("The aria2 source does not match the expected TLS cleanup.")
path.write_text(source.replace(calls, "#ifdef ENABLE_SSL\n" + calls + "#endif // ENABLE_SSL\n"))
PY

mkdir -p "$stage/compile" "$stage/empty-pkgconfig"
if [[ "${LINKDROP_ARIA_TLS:-0}" == 1 ]]; then
    openssl_archive="$stage/openssl-3.5.10.tar.gz"
    curl --fail --silent --show-error --location --retry 3 --max-time 180 -o "$openssl_archive" \
        https://github.com/openssl/openssl/releases/download/openssl-3.5.10/openssl-3.5.10.tar.gz
    printf '809c73022dfbda5dc7c6c6908cb838d59cbbace61c02f4e6b5cbf0b3c456ca03  %s\n' "$openssl_archive" | sha256sum -c -
    tar -xzf "$openssl_archive" -C "$stage"
    (
        cd "$stage/openssl-3.5.10"
        export ANDROID_NDK_ROOT="$ndk" PATH="$toolchain:$PATH"
        ./Configure android-arm64 -D__ANDROID_API__=29 no-shared no-tests no-apps no-module no-dso \
            --prefix="$stage/openssl-install" --libdir=lib >"$output/openssl-configure.log" 2>&1
        make -j 4 >"$output/openssl-compile.log" 2>&1
        make install_sw >"$output/openssl-install.log" 2>&1
    ) || { tail -60 "$output"/openssl-*.log >&2; exit 1; }
    pkgdir="$stage/openssl-install/lib/pkgconfig"
    ssl_flags=(--enable-ssl --with-openssl --without-gnutls)
    ssl_cflags="-I$stage/openssl-install/include"
    ssl_libs="-L$stage/openssl-install/lib -lssl -lcrypto -ldl"
    # Direct TLS candidate never follows redirects (including HTTPS downgrades).
    # The normal gateway resolves redirects before handing data to aria2.
    python3 - "$source_dir/src/HttpResponse.cc" <<'PY'
import sys
from pathlib import Path
p = Path(sys.argv[1])
s = p.read_text()
anchor = "void HttpResponse::processRedirect()\n{"
assert s.count(anchor) == 1
p.write_text(s.replace(anchor, anchor + '\n  throw DL_RETRY_EX("LinkDrop TLS candidate refuses redirects");'))
PY
    cp "$openssl_archive" "$output/"
    cp "$stage/openssl-3.5.10/LICENSE.txt" "$output/OPENSSL-LICENSE.txt"
fi
cd "$stage/compile"
PKG_CONFIG_PATH= PKG_CONFIG_LIBDIR="$pkgdir" OPENSSL_CFLAGS="$ssl_cflags" OPENSSL_LIBS="$ssl_libs" \
CC="$toolchain/aarch64-linux-android29-clang" CXX="$toolchain/aarch64-linux-android29-clang++" \
AR="$toolchain/llvm-ar" RANLIB="$toolchain/llvm-ranlib" STRIP="$toolchain/llvm-strip" \
CFLAGS="-O2" CXXFLAGS="-O2 -std=c++17" LDFLAGS="-static-libstdc++ -Wl,-z,max-page-size=16384" \
    "$source_dir/configure" --host=aarch64-linux-android --build=x86_64-pc-linux-gnu \
    --disable-nls "${ssl_flags[@]}" --disable-bittorrent --disable-metalink \
    --without-libxml2 --without-libexpat --without-libcares --without-libz --without-libssh2 \
    --without-sqlite3 --disable-shared >"$output/configure.log" 2>&1 || {
        tail -70 "$output/configure.log" >&2
        exit 1
    }
if [[ "${LINKDROP_ARIA_TLS:-0}" == 1 ]]; then
    grep -q "^#define HAVE_OPENSSL 1" config.h
    grep -q "^#define ENABLE_SSL 1" config.h
fi
make -j 4 >"$output/compile.log" 2>&1 || {
    tail -70 "$output/compile.log" >&2
    exit 1
}

"$toolchain/llvm-readelf" -h -lW -d src/aria2c >"$output/elf.txt"
python3 - "$output/elf.txt" <<'PY'
import re
import sys
from pathlib import Path

elf = Path(sys.argv[1]).read_text()
loads = [line for line in elf.splitlines() if line.strip().startswith("LOAD ")]
needed = set(re.findall(r"Shared library: \[([^\]]+)\]", elf))
if (not re.search(r"Machine:\s+AArch64", elf) or "/system/bin/linker64" not in elf
        or not loads or any(int(line.split()[-1], 16) < 16384 for line in loads)
        or not needed.issubset({"libc.so", "libdl.so", "libm.so", "liblog.so"})):
    raise SystemExit("Unexpected Android executable, segment alignment or runtime dependencies.")
PY

install -m 755 src/aria2c "$output/aria2c"
cp "$source_dir/COPYING" "$source_dir/LICENSE.OpenSSL" "$source_dir/AUTHORS" "$archive" "$output/"
if [[ "${LINKDROP_ARIA_TLS:-0}" == 1 ]]; then
    printf "openssl-3.5.10\nno-redirects\n" >"$output/TLS-CANDIDATE"
    (cd "$output" && sha256sum aria2c aria2-1.37.0.tar.xz openssl-3.5.10.tar.gz >SHA256SUMS)
else
    (cd "$output" && sha256sum aria2c aria2-1.37.0.tar.xz >SHA256SUMS)
fi
printf 'Prepared an unbundled lab candidate in %s\n' "$output"
