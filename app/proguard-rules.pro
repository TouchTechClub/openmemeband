# R8 rules for release builds. AGP's default rules (proguard-android-optimize.txt) already keep what
# saved settings need (enum values/valueOf), and every library brings its own rules, so add one here
# only for something R8 can't see, and say what.

# Shared logs and crash traces are read without a mapping file. Optimizing merges classes, inlines
# methods and renumbers lines even when names are kept, so R8 only removes unused code and resources.
-dontobfuscate
-dontoptimize
-keepattributes SourceFile,LineNumberTable
