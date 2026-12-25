package com.taobao.android.mnn;

// JNI signatures for the official MNN 3.6.1 Android runtime.
public final class MNNNetNative {
    static {
        System.loadLibrary("MNN");
        try {
            System.loadLibrary("MNN_CL");
        } catch (Throwable ignored) {
            // OpenCL plugin optional; falls back to CPU if unavailable on device.
        }
        System.loadLibrary("mnncore");
    }
    public static native long nativeCreateNetFromBuffer(byte[] bytes);
    public static native long nativeReleaseNet(long net);
    public static native long nativeCreateSession(long net, int backend, int threads, String[] save, String[] outputs);
    public static native int nativeRunSession(long net, long session);
    public static native long nativeGetSessionInput(long net, long session, String name);
    public static native long nativeGetSessionOutput(long net, long session, String name);
    public static native void nativeSetInputFloatData(long net, long input, float[] data);
    public static native int nativeTensorGetData(long output, float[] dest);
    public static native int[] nativeTensorGetDimensions(long tensor);
}
