# kotlinx.serialization: core modülündeki @Serializable sınıflar (içerik modelleri ve ses planları)
-keepattributes *Annotation*, InnerClasses, Signature
-dontnote kotlinx.serialization.**
-keep,includedescriptorclasses class com.fightedu.core.**$$serializer { *; }
-keepclassmembers class com.fightedu.core.** {
    *** Companion;
}
-keepclasseswithmembers class com.fightedu.core.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclassmembers @kotlinx.serialization.Serializable class com.fightedu.core.** {
    <fields>;
}

# Kilitlenme raporlarında satır numaraları okunabilsin (kaynak dosya adları gizlenir)
-keepattributes SourceFile, LineNumberTable
-renamesourcefileattribute SourceFile
