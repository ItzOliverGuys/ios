// Licensed to the .NET Foundation under one or more agreements.
// The .NET Foundation licenses this file to you under the MIT license.

package net.dot.android.crypto;

import android.net.http.X509TrustManagerExtensions;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import javax.net.ssl.X509TrustManager;

/**
 * This class is meant to replace the built-in X509TrustManager.
 * Its sole responsibility is to invoke the C# code in the SslStream
 * class during TLS handshakes to perform the validation of the remote
 * peer's certificate.
 */
public final class DotnetProxyTrustManager implements X509TrustManager {
    private final long sslStreamProxyHandle;

    private final X509TrustManager platform;
    private final X509TrustManagerExtensions extensions;
    private final String targetHost;

    // .NET 10 and 11 resolve different constructors and native callback signatures via JNI.
    public DotnetProxyTrustManager(long handle) {
        sslStreamProxyHandle = handle;
        platform = null;
        extensions = null;
        targetHost = null;
    }

    public DotnetProxyTrustManager(long handle, X509TrustManager platform, String targetHost) {
        sslStreamProxyHandle = handle;
        this.platform = platform;
        extensions = new X509TrustManagerExtensions(platform);
        this.targetHost = targetHost;
    }

    public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
        String error = null;
        if (platform != null) {
            try {
                platform.checkClientTrusted(chain, authType);
            } catch (CertificateException failure) {
                error = failure.toString();
            }
        }
        checkManagedTrust(error);
    }

    public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
        String error = null;
        if (platform != null) {
            try {
                if (targetHost == null) platform.checkServerTrusted(chain, authType);
                else extensions.checkServerTrusted(chain, authType, targetHost);
            } catch (CertificateException failure) {
                error = failure.toString();
            }
        }
        checkManagedTrust(error);
    }

    private void checkManagedTrust(String error) throws CertificateException {
        boolean trusted = platform == null ? verifyRemoteCertificate(sslStreamProxyHandle)
                : verifyRemoteCertificate(sslStreamProxyHandle, error);
        if (!trusted) throw new CertificateException();
    }

    public X509Certificate[] getAcceptedIssuers() {
        return new X509Certificate[0];
    }

    static native boolean verifyRemoteCertificate(long sslStreamProxyHandle);
    static native boolean verifyRemoteCertificate(long sslStreamProxyHandle, String platformError);
}
