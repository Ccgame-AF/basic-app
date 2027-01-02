package com.example.basic;

public class NativeCheck {
    static {
        System.loadLibrary("rexfy_native");
    }

    public static native String hello();
}
