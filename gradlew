#!/usr/bin/env sh
# Minimal POSIX Gradle wrapper bootstrap script for CI/local use
APP_HOME=$(pwd -P)
CLASSPATH="$APP_HOME/gradle/wrapper/gradle-wrapper.jar"
if [ ! -f "$CLASSPATH" ]; then
  mkdir -p "$APP_HOME/gradle/wrapper"
  GRADLE_VERSION="8.7"
  JAR_URL="https://raw.githubusercontent.com/gradle/gradle/v${GRADLE_VERSION}/gradle/wrapper/gradle-wrapper.jar"
  if command -v curl >/dev/null 2>&1; then
    curl -fsSL "$JAR_URL" -o "$CLASSPATH"
  elif command -v wget >/dev/null 2>&1; then
    wget -qO "$CLASSPATH" "$JAR_URL"
  else
    echo "Error: curl or wget required to bootstrap gradle-wrapper.jar" >&2
    exit 1
  fi
fi
exec java -Xmx2048m -classpath "$CLASSPATH" org.gradle.wrapper.GradleWrapperMain "$@"
