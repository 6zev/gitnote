# Build

### Linux

It simpler to build on Linux. You will need need to install

- [Rust](https://www.rust-lang.org/tools/install)
- install the necessary targets: `rustup target add x86_64-linux-android aarch64-linux-android armv7-linux-androideabi`
- perl
- make

Go to `app/src/main/rust`, and call `make build_install`.
Don't forget to set `NDK_PATH` to the bin directory of the current ndk used by the app.
If you want to make a release build, set `DEBUG` to 0.
All C libraries are vendored by crates (openssl, libgit2, openssh).

You can now build the project like a regular Android app.

### Windows

On Windows, it's another story. The difficulty is to build openssl, because it require perl, but we can't just install the normal perl Windows version, because it will be incompatible with the build. (the error: `This perl implementation doesn't produce Unix like paths (with forward slash directory separators).  Please use an implementation that matches your building platform.`).
I think we could make it works by using a msys2 environment, but then, there is the problem of telling gradle to use this environment, and i'm not familiar with any of theses.

The recommended way to build on Windows is to install [Rust](https://www.rust-lang.org/tools/install), and use the already compiled openssl libs.
To do that,

0. Add the ndk bin path to PATH
1. open a git bash shell
2. `cd app/src/main/rust`
3. `make unzip_openssl_prebuild`
4. `make build_install` (you can add `DEBUG=0` for a release build). This will also copy the build artifacts to the jni folders

Et voilà!

### Signing

**No keystore is stored in this repository**: a keystore is a private key, so
anybody with a copy could sign an update of the app. Both the release and the
nightly builds read theirs from the environment:

| build type | app id | where the key comes from |
|---|---|---|
| `release` | `io.github.wiiznokes.gitnote` | secrets `KEY_BASE64`, `KEY_ALIAS`, `KEY_PASSWORD`, `STORE_PASSWORD` (`release.yml`) |
| `nightly`, `nightly-bis` | `...`.nightly, `...`.nightly_bis | secrets `NIGHTLY_KEY_BASE64`, `NIGHTLY_KEY_ALIAS`, `NIGHTLY_KEY_PASSWORD`, `NIGHTLY_STORE_PASSWORD` (`nightly.yml`) |
| `debug` | `...`.debug | the standard machine debug key, nothing to configure |

Locally, set the same variables and point `KEY_STORE_FILE` /
`NIGHTLY_KEY_STORE_FILE` to the keystore (absolute, or relative to the
repository root), or put it at `app/key.jks` / `app/nightly.jks` (both ignored by
git).

```bash
# generate a key (once)
keytool -genkeypair -keystore gitnote.jks -storetype PKCS12 \
  -alias gitnote -keyalg RSA -keysize 4096 -validity 10000 \
  -dname "CN=GitNote, O=GitNote, C=US"

# put it in the github secrets
base64 -w0 gitnote.jks | gh secret set KEY_BASE64
gh secret set KEY_ALIAS --body gitnote
gh secret set KEY_PASSWORD
gh secret set STORE_PASSWORD

# build a release locally with that key
KEY_STORE_FILE=/absolute/path/gitnote.jks KEY_ALIAS=gitnote \
  KEY_PASSWORD=... STORE_PASSWORD=... ./gradlew assembleRelease

# check the certificate of the built apk, it must stay the same between builds
apksigner verify --print-certs app/build/outputs/apk/release/app-release.apk
```

Keep a backup of the keystores **and** of their passwords: without them you can
not publish an update of an already installed app (the certificate has to
match), and the github secrets can not be read back.
