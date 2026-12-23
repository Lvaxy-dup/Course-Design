# 只瘦身不改名：解析层用到了一些反射/序列化，保留类名最省心。
-keepnames class com.dshaness.coursetable.** { *; }

# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class com.dshaness.coursetable.data.** {
    *** Companion;
}

# PdfBox-Android（包名是 com.tom_roush.pdfbox）
-dontwarn org.apache.pdfbox.**
-dontwarn org.bouncycastle.**
# JPXFilter 引用了可选的 JPEG2000 解码器，我们不解码这种图像，缺了也无所谓
-dontwarn com.gemalto.jp2.**
-keep class com.tom_roush.pdfbox.** { *; }
