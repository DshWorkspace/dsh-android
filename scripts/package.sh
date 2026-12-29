#!/usr/bin/env bash
# 本地测试版始终复用首次签名，避免升级时需要删除应用数据。
set -euo pipefail
cd "$(dirname "$0")/.."
umask 077
mkdir -p .signing artifacts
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
install -m 644 app/build/outputs/apk/release/app-release.apk artifacts/dsh-android.apk
sha256sum artifacts/dsh-android.apk
