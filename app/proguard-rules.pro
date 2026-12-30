# Quy tắc R8 / ProGuard tối ưu, giữ đúng các điểm gọi JNI của OpenCV và ONNX Runtime.
# (Room, CameraX, Jetpack Compose đã có sẵn consumer-rules trong AAR.)

# 1. OpenCV Android SDK (JNI native methods & core/dnn/objdetect/android classes)
-keepclasseswithmembernames,includedescriptorclasses class org.opencv.** {
    native <methods>;
}
-keep class org.opencv.android.OpenCVLoader { *; }
-keep class org.opencv.android.Utils { *; }
-keep class org.opencv.core.Mat { *; }
-keep class org.opencv.core.MatOfDouble { *; }
-keep class org.opencv.core.Core { *; }
-keep class org.opencv.core.CvType { *; }
-keep class org.opencv.core.Rect { *; }
-keep class org.opencv.core.Scalar { *; }
-keep class org.opencv.core.Size { *; }
-keep class org.opencv.dnn.** { *; }
-keep class org.opencv.imgcodecs.Imgcodecs { *; }
-keep class org.opencv.imgproc.Imgproc { *; }
-keep class org.opencv.objdetect.** { *; }
-dontwarn org.opencv.**

# 2. ONNX Runtime Android (JNI native methods & Java API classes)
-keepclasseswithmembernames,includedescriptorclasses class ai.onnxruntime.** {
    native <methods>;
}
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**
