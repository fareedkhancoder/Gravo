package com.gravo.Meher.utils;

import com.google.firebase.auth.PhoneAuthProvider;
import com.google.firebase.auth.PhoneAuthCredential;

/** Process-local holder for the short lived Firebase verification session and single-flight guard. */
public final class PhoneAuthSession {
    public static String verificationId;
    public static String phoneNumber;
    public static PhoneAuthProvider.ForceResendingToken resendToken;
    public static long resendAtElapsedRealtime;
    private static PhoneAuthCredential pendingAutomaticCredential;
    private static boolean signingIn;

    private PhoneAuthSession() { }

    public static synchronized boolean beginSignIn() {
        if (signingIn) return false;
        signingIn = true;
        return true;
    }

    public static synchronized void finishSignIn() { signingIn = false; }

    public static synchronized void queueAutomaticCredential(PhoneAuthCredential credential) {
        if (pendingAutomaticCredential == null) pendingAutomaticCredential = credential;
    }

    public static synchronized PhoneAuthCredential takeAutomaticCredential() {
        PhoneAuthCredential credential = pendingAutomaticCredential;
        pendingAutomaticCredential = null;
        return credential;
    }

    public static synchronized void clear() {
        verificationId = null;
        phoneNumber = null;
        resendToken = null;
        resendAtElapsedRealtime = 0L;
        pendingAutomaticCredential = null;
        signingIn = false;
    }

    public static synchronized boolean isSigningIn() { return signingIn; }
}
