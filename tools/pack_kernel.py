#!/usr/bin/env python3
"""把 aapt2 产出的 split 空壳、Gecko 的 .so 和 omni.ja 合成内核包 APK。

注意：resources.arsc 必须保持 stored（Android 11+ 的安装校验要求），
所以只在原有条目上追加 lib/ 与 assets/，.so 用 deflate 压缩即可
（主包是 extractNativeLibs=true，系统会解压到应用自己的 nativeLibraryDir）。

omni.ja（Gecko 的 JS/XUL 资源包）用 stored 存放：不压缩，Gecko 可以直接 mmap
这个 zip 条目，启动更快；代价是比压缩后多占约 0.6MB。
"""
import os
import sys
import zipfile


def main() -> int:
    if len(sys.argv) < 5:
        print("usage: pack_kernel.py <base.apk> <libdir> <out.apk> <abi> [omni.ja]")
        return 2
    base, libdir, out, abi = sys.argv[1:5]
    omni = sys.argv[5] if len(sys.argv) > 5 else None

    if not os.path.isfile(base):
        print("missing base apk: %s" % base)
        return 1
    if not os.path.isdir(libdir):
        print("missing lib dir: %s" % libdir)
        return 1
    if omni and not os.path.isfile(omni):
        print("missing omni.ja: %s" % omni)
        return 1

    total = 0
    with zipfile.ZipFile(base) as src, zipfile.ZipFile(out, "w") as dst:
        for info in src.infolist():
            dst.writestr(info, src.read(info.filename), compress_type=info.compress_type)
        for name in sorted(os.listdir(libdir)):
            if not name.endswith(".so"):
                continue
            path = os.path.join(libdir, name)
            size = os.path.getsize(path)
            total += size
            dst.write(path, "lib/%s/%s" % (abi, name), compress_type=zipfile.ZIP_DEFLATED)
            print("  + lib/%s/%s (%.2f MB)" % (abi, name, size / 1048576.0))

        if omni:
            size = os.path.getsize(omni)
            total += size
            dst.write(omni, "assets/omni.ja", compress_type=zipfile.ZIP_STORED)
            print("  + assets/omni.ja (%.2f MB, stored)" % (size / 1048576.0))

    print("  payload total: %.1f MB, apk: %.1f MB"
          % (total / 1048576.0, os.path.getsize(out) / 1048576.0))
    return 0


if __name__ == "__main__":
    sys.exit(main())
