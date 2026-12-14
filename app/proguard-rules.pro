# Monocal has no libraries and uses no reflection, so the rules the Android plugin writes for the
# manifest (activities, the widget receiver, the two services) are all it needs.

# Keep crash traces readable: real file names and line numbers, at the cost of a few kilobytes.
-keepattributes SourceFile,LineNumberTable
-dontobfuscate
