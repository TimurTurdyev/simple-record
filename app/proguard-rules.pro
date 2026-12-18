# Started by name through app_process in the shell process.
-keep class dev.timurt.simplerecord.shell.ShellMain { public static void main(java.lang.String[]); }
-keep class dev.timurt.simplerecord.shell.IShellService** { *; }
-keep class dev.timurt.simplerecord.shell.IShellCallback** { *; }
# TLS provider and crypto used by wireless debugging pairing load classes by name.
-keep class org.conscrypt.** { *; }
-keep class org.bouncycastle.** { *; }
-keep class io.github.muntashirakon.** { *; }
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn io.github.muntashirakon.**
# The speech engine's native code finds these classes and fields by name; the AAR ships no rules for them.
-keep class com.k2fsa.sherpa.onnx.** { *; }
