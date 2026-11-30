export JAVA_HOME="/c/Program Files/Java/jdk-21"
export ANDROID_HOME="G:\Z30_APP\_aerocam\sdk"
./gradlew :app:testDebugUnitTest --console=plain "$@"
echo "EXIT=$?"
