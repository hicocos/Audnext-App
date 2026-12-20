package com.audnext.reader.data

import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Base64
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

internal fun androidKeys() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

fun parseCertificates(bytes: ByteArray): List<X509Certificate> {
    require(bytes.size in 1..262144) { "请选择 256 KB 以内的证书文件" }
    val certificates =
        CertificateFactory.getInstance("X.509")
            .generateCertificates(bytes.inputStream())
            .filterIsInstance<X509Certificate>()
    require(certificates.isNotEmpty()) { "未找到 X.509 证书" }
    return certificates
}

fun caBundle(bytes: ByteArray): String =
    parseCertificates(bytes).joinToString("\n") {
        it.checkValidity()
        pem("CERTIFICATE", it.encoded)
    }

private fun pem(label: String, der: ByteArray) =
    "-----BEGIN $label-----\n" +
        Base64.getMimeEncoder(64, byteArrayOf(10)).encodeToString(der) +
        "\n-----END $label-----\n"

internal fun trustedRoots(ca: String?): X509TrustManager {
    val store = ca?.let {
        val anchors = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null) }
        parseCertificates(it.toByteArray()).forEachIndexed { index, cert ->
            cert.checkValidity()
            anchors.setCertificateEntry("site-$index", cert)
        }
        anchors
    }
    val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
    factory.init(store)
    return factory.trustManagers.filterIsInstance<X509TrustManager>().single()
}
