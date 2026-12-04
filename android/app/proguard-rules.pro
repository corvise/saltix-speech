# What native code finds by name, and nothing else.

# JNA: libjnidispatch.so reads its classes, fields and methods by name.
-keep class com.sun.jna.** { *; }
# The recogniser's library is bound by JNA's direct mapping (Tinyasr.kt): each native method is the library's function
# of the same name. So is the one call of the C library that keeps the recogniser's thread on the fast cores.
-keep class io.saltix.speech.Tinyasr { *; }
-keep class io.saltix.speech.Libc { *; }
-dontwarn java.awt.**
