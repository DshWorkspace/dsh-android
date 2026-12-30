#!/usr/bin/env bash
# 本地测试版始终复用首次签名，避免升级时需要删除应用数据。
set -euo pipefail
cd "$(dirname "$0")/.."
umask 077
mkdir -p .signing artifacts .runtime
stage=$(mktemp -d .runtime/package-XXXXXX)
trap 'rm -rf -- "$stage"' EXIT

# 只取不依赖 npm 的独立命令。下载和校验成功后才替换本地缓存。
tools=4a8c79deb214402415ee06561d70ec5160c17121
digest=6a23123137932025d1f00eea274c102a1169c33612426f275b3ba867de093301
info=.runtime/build-info.mjs
if ! [[ -f "$info" ]] || ! echo "$digest  $info" | sha256sum --check --status; then
    curl -fsSL "https://raw.githubusercontent.com/DshWorkspace/dsh-plugin-tools/$tools/build-info.mjs" -o "$stage/build-info.mjs"
    echo "$digest  $stage/build-info.mjs" | sha256sum --check
    mv "$stage/build-info.mjs" "$info"
fi
node "$info" capture "$stage"
if [[ ! -e .signing/dsh.p12 && ! -e .signing/password ]]; then
    openssl rand -hex 32 > .signing/password
    keytool -genkeypair -keystore .signing/dsh.p12 -storetype PKCS12 -alias dsh \
        -keyalg RSA -keysize 3072 -validity 10000 -storepass:file .signing/password \
        -dname "CN=DSH Android Local"
fi
test -s .signing/dsh.p12 && test -s .signing/password || {
    echo "本地签名文件不完整，请恢复配套的 keystore 和密码。" >&2
    exit 1
}
"${GRADLE_BIN:-./gradlew}" :app:testReleaseUnitTest :app:lintRelease :app:assembleRelease
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
"$sdk/build-tools/36.0.0/apksigner" verify --verbose app/build/outputs/apk/release/app-release.apk
install -m 644 app/build/outputs/apk/release/app-release.apk "$stage/dsh-android.apk"
node "$info" record "$stage" "$stage" dsh-android.apk
mv "$stage/dsh-android.apk" "$stage/build-info.json" artifacts/
sha256sum artifacts/dsh-android.apk
