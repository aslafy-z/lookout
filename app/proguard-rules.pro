# Bouncy Castle registers its providers and JSSE classes by name, through reflection.
-keep class org.bouncycastle.** { *; }
-dontwarn org.bouncycastle.**

# Protobuf lite reads message fields by reflection on their generated names.
-keep class * extends com.google.protobuf.GeneratedMessageLite { *; }
