# ShizukuAccess calls this private method by name.
-keepclassmembers class rikka.shizuku.Shizuku {
    private static *** newProcess(...);
}
