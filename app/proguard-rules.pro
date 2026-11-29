# ================= eSpeak NG 内置朗读引擎 =================
#
# ⚠️ 这一条不能删：libttsespeak.so 里的 JNI 是**静态绑定**，
#    符号名写死成 Java_com_reecedunn_espeak_SpeechSynthesis_<方法名>。
#    一旦 R8 把这个类改名/把 native 方法改名，加载 so 时就是
#    UnsatisfiedLinkError —— 而且只在 release 包里炸，debug 包看不出来。
-keep class com.reecedunn.espeak.** { *; }
-keepclasseswithmembernames class com.reecedunn.espeak.** {
    native <methods>;
}
# native 回调 nativeSynthCallback 由 C 层按名字找，同样必须保名。
-keepclassmembers class com.reecedunn.espeak.SpeechSynthesis {
    private void nativeSynthCallback(byte[]);
}

# ================= 本项目 =================
-keep class com.webook.watch.tts.** { *; }
