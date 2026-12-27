# R8 rules for the release build. Most libraries (CameraX, OkHttp, Compose, lifecycle) bring
# their own keep rules, and the app uses no reflection of its own.

# ML Kit creates its registrars by name. Its own rule keeps the classes, but since Android
# Gradle plugin 9 that no longer keeps their constructors, and the app crashed on launch.
-keep class * implements com.google.firebase.components.ComponentRegistrar { <init>(); }
