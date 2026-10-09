# Unified Hearthlane development environment.
#
# This Dockerfile is the monorepo-level development environment and is based on
# the former Android development Dockerfile, which is a superset of the former
# Relay development environment (Java 21 + Android SDK/NDK + Go 1.25 + gomobile
# + OpenCode tooling). It supports both:
#
#   /workspace/apps/android   (Gradle/Kotlin project)
#   /workspace/services/relay (Go module)
#
# Tool versions are intentionally unchanged from the original Android
# environment; no upgrades are introduced by the migration.

FROM eclipse-temurin:21-jdk AS java
FROM golang:1.25-bookworm AS go

FROM agents-base

USER root

ARG ANDROID_CMDLINE_TOOLS_VERSION=15859902
ARG ANDROID_NDK_VERSION=27.2.12479018
ARG GOMOBILE_VERSION=v0.0.0-20260803200217-62cee1672c8e

ENV JAVA_HOME=/opt/java/openjdk
ENV ANDROID_HOME=/opt/android-sdk
ENV ANDROID_NDK_HOME=/opt/android-sdk/ndk/${ANDROID_NDK_VERSION}

ENV GOPATH=/home/agent/go

ENV PATH="${JAVA_HOME}/bin:${PATH}:/usr/local/go/bin:${GOPATH}/bin:${ANDROID_HOME}/cmdline-tools/latest/bin:${ANDROID_HOME}/platform-tools:${ANDROID_NDK_HOME}/toolchains/llvm/prebuilt/linux-x86_64/bin"

COPY --from=java /opt/java/openjdk /opt/java/openjdk
COPY --from=go /usr/local/go /usr/local/go

RUN mkdir -p "${ANDROID_HOME}/cmdline-tools" \
    && curl -fsSL \
       "https://dl.google.com/android/repository/commandlinetools-linux-${ANDROID_CMDLINE_TOOLS_VERSION}_latest.zip" \
       -o /tmp/android-commandlinetools.zip \
    && unzip -q /tmp/android-commandlinetools.zip \
       -d /tmp/android-commandlinetools \
    && mkdir -p "${ANDROID_HOME}/cmdline-tools/latest" \
    && mv /tmp/android-commandlinetools/cmdline-tools/* \
       "${ANDROID_HOME}/cmdline-tools/latest/" \
    && rm -rf \
       /tmp/android-commandlinetools \
       /tmp/android-commandlinetools.zip \
    && yes | sdkmanager --licenses >/dev/null \
    && sdkmanager \
       "platform-tools" \
       "platforms;android-36" \
       "build-tools;36.0.0" \
       "ndk;${ANDROID_NDK_VERSION}" \
    && chown -R agent:agent "${ANDROID_HOME}" \
    && mkdir -p "${GOPATH}" \
    && chown -R agent:agent "${GOPATH}"

RUN apt-get update && apt-get install -y gh

USER agent

RUN go install golang.org/x/mobile/cmd/gomobile@${GOMOBILE_VERSION} \
    && go install golang.org/x/mobile/cmd/gobind@${GOMOBILE_VERSION} \
    && gomobile init \
    && gomobile version

WORKDIR /workspace

CMD ["opencode"]
