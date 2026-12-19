# OpenCV memanggil kelas/field Java lewat JNI, jangan di-rename atau dibuang.
-keep class org.opencv.** { *; }

# SmartCropper: native (JNI) + view, jangan di-rename.
-keep class me.pqpo.smartcropperlib.** { *; }
