# Runtime loaders

These are the first device-validation loaders for the glibc and musl
compatibility tiers. They are not the bionic runtime; bionic binaries always
use the device's `/system/bin/linker64`.

## Provenance

- glibc loader: Debian 12 `libc6:arm64` 2.36-9+deb12u14,
  `/lib/ld-linux-aarch64.so.1`.
- musl loader: Debian 12 `musl:arm64` 1.2.3-1,
  `/lib/ld-musl-aarch64.so.1`.
- Matching runtime libraries are under
  `app/src/main/assets/runtime/{glibc,musl}`. They are copied into
  `$PREFIX/lib/{glibc,musl}` on first use.

The licenses are in `app/src/main/assets/runtime/LICENSE-glibc.txt` and
`LICENSE-musl.txt`. Source and build information:
- https://www.gnu.org/software/libc/
- https://musl.libc.org/

## Checksums

```
17538b8f9889a470c061f69a8fea8124da89627311cd16546c133a89f09056df  glibc/ld-linux-aarch64.so.1
e4ac8ae1d81e4865e3aadedb962879cf9415903b3f2ba81ec75e9962b86ab8b0  glibc/libc.so.6
e5e9474a683596d59cc9e13246bc83878433e53c3befbabd73e3da9ccb5fe174  glibc/libdl.so.2
3c4cb3be0b974edf05f023f85ab15107fb5afc2687163593d0d4cf8e80c17b39  glibc/libm.so.6
434dcd27f22fc8bf236c0c00541a1e503d302aa796c333729a2cd15a4cfe4814  glibc/libpthread.so.0
5f3769c75e5eca6ff14f2c7a22bcc8cfeeef31da9545434a281a5fdd1f66d6f0  glibc/libresolv.so.2
41d135537fba3875ebccccace6e4bb5e546941877376504b3921e663f83e42e7  glibc/librt.so.1
4fe353b2b485ffc2905b400ca8ab364b88d402ca11adec3553cb5f8928bb01b9  musl/ld-musl-aarch64.so.1
4fe353b2b485ffc2905b400ca8ab364b88d402ca11adec3553cb5f8928bb01b9  musl/libc.so
```

The `musl/libc.so` asset is a copy of the musl loader because musl's loader is
also its libc. The build script copies the loaders into the APK native library
directory as `libgloader.so` and `libmloader.so`.

## Rebuild requirements

`scripts/build_native.py` requires `aarch64-linux-gnu-gcc` and `musl-gcc`.
The first is the host cross compiler; the second is provided by the Debian
`musl-tools` package. The build fails if these vendored files are missing, so
a release is never produced with an incomplete runtime tier.
