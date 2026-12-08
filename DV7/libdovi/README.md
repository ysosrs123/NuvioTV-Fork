# libdovi prebuilt libraries

Static libraries of libdovi by quietvoid (MIT, see `LICENSE`), with the C header for each ABI. The app links them
into `libdovi_bridge.so` (`app/src/main/cpp/CMakeLists.txt`). Nothing else in the repository builds or uses them.

| Path | Size (bytes) | SHA-256 |
|---|---|---|
| `android-arm64/lib/libdovi.a` | 22,421,436 | `f1bfa001b911f166fc9520dd6017bd4b15b652cdb2929f6b42d6b7fcbe750fbd` |
| `android-armeabi-v7a/lib/libdovi.a` | 18,566,060 | `b5e713bc18fc47ba0a5bb81216e2734bdbd1c5fe75ced28594c9cec6aef8a2fc` |
| `android-x86/lib/libdovi.a` | 17,682,236 | `0bc0381a6481672c63fa88b4b1a1a6e10625542d840b91f73b56cd40424db19f` |
| `android-x86_64/lib/libdovi.a` | 22,343,284 | `614b7afde11a743b2bdf658857ded2e9844ff471a3b00888a4c022d1716d9795` |

The four `include/libdovi/rpu_parser.h` files are identical (19,318 bytes, SHA-256
`440a2a5afb5cb00ba8cf3aaa81163a9b153f2ed1b62a2b9c8cedc9943e784f5e`). `LICENSE` has SHA-256
`872a6f75427dd427e93247d450e4f65203bb931f8e07f90c36e555e41f3c1c6e`.

## What is known

- The header defines `RPU_PARSER_MAJOR 3`, `RPU_PARSER_MINOR 3`, `RPU_PARSER_PATCH 2`, so the C API is version 3.3.2.
- The archives were built with the Rust compiler at commit `254b59607d4417e9dffbc307138ae5c86280fe4c` (the same
  path is embedded in all four).
- The arm64 archive embeds crate paths for its dependencies, for example anyhow 1.0.101, bitstream-io 4.9.0,
  bitvec 1.0.1, crc 3.4.0, tinyvec 1.10.0 and libc 0.2.177. No `dolby_vision-x.y.z` path is embedded, so the
  library version is taken from the header only.
- The files were added by commit 45e0984c1 and have not changed since. The commit subject does not describe them.
  The licence file was added by 68212e89b.

## What is not recorded

The git tag or commit of libdovi that was built, where the source came from, the Rust version number, the NDK
version, the cargo flags and who built the archives. Whether the archives match the header's 3.3.2 exactly is not
proven. To make them reproducible, rebuild from a known tag and write the commands here.
