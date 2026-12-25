FROM debian:bookworm-20261218-slim@sha256:8fc23199a66929a35c183c2592c022cd5a99f07fd512fc0e1b9cee4b7329fe2c AS natives

ARG DEBIAN_SNAPSHOT=20261218T000000Z
ARG RUSTUP_VERSION=1.28.2
ARG RUSTUP_SHA256=20a06e644b0d9bd2fbdbfd52d42540bdde820ea7df86e92e533c073da0cdd43c
ARG RUST_TOOLCHAIN=1.99.1
ARG NDK_VERSION=28.2.13676358
ARG NDK_RELEASE=r28c
ARG NDK_SHA256=dfb20d396df28ca02a8c708314b814a4d961dc9074f9a161932746f815aa552f

RUN rm -f /etc/apt/sources.list.d/debian.sources \
 && printf '%s\n' \
      "deb [check-valid-until=no] http://snapshot.debian.org/archive/debian/${DEBIAN_SNAPSHOT} bookworm main" \
      "deb [check-valid-until=no] http://snapshot.debian.org/archive/debian/${DEBIAN_SNAPSHOT} bookworm-updates main" \
      "deb [check-valid-until=no] http://snapshot.debian.org/archive/debian-security/${DEBIAN_SNAPSHOT} bookworm-security main" \
      > /etc/apt/sources.list \
 && apt-get update \
 && apt-get install -y --no-install-recommends ca-certificates curl unzip git gcc libc6-dev binutils gcc-mingw-w64-x86-64 \
 && rm -rf /var/lib/apt/lists/*

ENV RUSTUP_HOME=/opt/rustup CARGO_HOME=/opt/cargo PATH=/opt/cargo/bin:$PATH
RUN curl -fsSL -o /tmp/rustup-init https://static.rust-lang.org/rustup/archive/${RUSTUP_VERSION}/x86_64-unknown-linux-gnu/rustup-init \
 && echo "${RUSTUP_SHA256}  /tmp/rustup-init" | sha256sum -c - \
 && chmod +x /tmp/rustup-init \
 && /tmp/rustup-init -y --no-modify-path --profile minimal --default-toolchain ${RUST_TOOLCHAIN} \
      -t aarch64-linux-android -t x86_64-linux-android -t x86_64-pc-windows-gnu \
 && rm /tmp/rustup-init

ENV ANDROID_NDK_HOME=/opt/android-ndk
RUN curl -fsSL -o /tmp/ndk.zip https://dl.google.com/android/repository/android-ndk-${NDK_RELEASE}-linux.zip \
 && echo "${NDK_SHA256}  /tmp/ndk.zip" | sha256sum -c - \
 && unzip -q /tmp/ndk.zip -d /opt \
 && mv /opt/android-ndk-${NDK_RELEASE} ${ANDROID_NDK_HOME} \
 && grep -q "Pkg.Revision = ${NDK_VERSION}" ${ANDROID_NDK_HOME}/source.properties \
 && rm /tmp/ndk.zip

COPY natives.sh /usr/local/bin/natives.sh
ENTRYPOINT ["natives.sh"]

FROM natives AS apk

ENV JDK_DIR=/opt/jdk ANDROID_HOME=/opt/android-sdk
COPY toolchain.sh /usr/local/bin/toolchain.sh
RUN toolchain.sh ${JDK_DIR} ${ANDROID_HOME} \
 && mkdir -p ${ANDROID_HOME}/ndk \
 && ln -s ${ANDROID_NDK_HOME} ${ANDROID_HOME}/ndk/$(sed -n 's/^Pkg.Revision = //p' ${ANDROID_NDK_HOME}/source.properties)
ENTRYPOINT []
