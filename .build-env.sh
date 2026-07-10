# Build environment for this fork. Source it before running make, e.g.:
#   source .build-env.sh && make GOMOBILE_TARGET=android/arm64 libtailscale
#   (cd android && ./gradlew assembleDebug -Parm64Only)
#
# JAVA_HOME points at Homebrew's openjdk@17 (Apple Silicon). Adjust it if you
# install the JDK elsewhere or build on another machine. The Android SDK is
# assumed to be at the macOS default location.
export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
export PATH="$JAVA_HOME/bin:$PATH"
export ANDROID_SDK_ROOT=$HOME/Library/Android/sdk
export ANDROID_HOME=$ANDROID_SDK_ROOT
