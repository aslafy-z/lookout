# Bouncy Castle registers its algorithms, its certificate code and its JSSE classes by name, through reflection.
# What its two providers never name is left to R8, which keeps what the rest reaches: the post-quantum provider
# apart from them, and the formats of messages, timestamps and enrolment.
-keep class !org.bouncycastle.pqc.**,!org.bouncycastle.oer.**,!org.bouncycastle.its.**,!org.bouncycastle.cms.**,!org.bouncycastle.tsp.**,!org.bouncycastle.est.**,!org.bouncycastle.dvcs.**,!org.bouncycastle.mime.**,!org.bouncycastle.cbor.**,!org.bouncycastle.cert.**,org.bouncycastle.** { *; }
# The provider builds a reader for the keys of each post-quantum scheme, which holds them all: no kubeconfig or
# talosconfig has such a key.
-assumenosideeffects class org.bouncycastle.jce.provider.BouncyCastleProvider { private void loadPQCKeys(); }
-dontwarn org.bouncycastle.**

# Protobuf lite reads message fields by reflection on their generated names.
-keep class * extends com.google.protobuf.GeneratedMessageLite { *; }
