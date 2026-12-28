# Reflection used for the RFCOMM channel-1 fallback on cheap clones
-keepclassmembers class android.bluetooth.BluetoothDevice { *; }

# Remove unused code, but keep names and line numbers, so a crash report from a released build can be
# read as it is. The source is public, so there is nothing to hide.
-dontobfuscate
-keepattributes SourceFile,LineNumberTable
