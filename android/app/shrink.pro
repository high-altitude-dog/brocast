# Only takes unused code out (R13, 26 Dec 2026). Nothing is renamed, so crash reports stay readable, and nothing is rewritten: build.gradle.kts uses
# proguard-android.txt, which has -dontoptimize, so the timing code (Playout, Renderer, Flow, Nudge) is the same bytecode as without it.
-dontobfuscate

# The engine host: its native half calls these by name.
-keep class to.holepunch.bare.kit.** { *; }

# The visualiser page calls the app through @JavascriptInterface methods.
-keepclassmembers class * { @android.webkit.JavascriptInterface <methods>; }

# So a report names the file and the line (StopPlan.kt).
-keepattributes SourceFile,LineNumberTable
