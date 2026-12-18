package dev.timurt.simplerecord.core.adb

import dev.timurt.simplerecord.core.logging.Logger
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.io.File
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.cert.Certificate
import java.security.cert.CertificateFactory
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date

/** RSA key and self-signed certificate the phone remembers after pairing. Kept in app-private storage. */
class AdbIdentity(private val dir: File) {
    val privateKey: PrivateKey
    val certificate: Certificate

    init {
        val keyFile = File(dir, "adb_key.pk8")
        val certFile = File(dir, "adb_cert.der")
        if (keyFile.exists() && certFile.exists()) {
            privateKey = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes()))
            certificate = CertificateFactory.getInstance("X.509").generateCertificate(certFile.inputStream())
        } else {
            dir.mkdirs()
            val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            val now = System.currentTimeMillis()
            val name = X500Name("CN=Simple Record")
            val holder = JcaX509v3CertificateBuilder(
                name, BigInteger.valueOf(now), Date(now - DAY_MS), Date(now + VALIDITY_MS), name, pair.public,
            ).build(JcaContentSignerBuilder("SHA256withRSA").build(pair.private))
            privateKey = pair.private
            certificate = JcaX509CertificateConverter().getCertificate(holder)
            keyFile.writeBytes(privateKey.encoded)
            certFile.writeBytes(certificate.encoded)
            log.i { "new adb identity created" }
        }
    }

    private companion object {
        val log = Logger("AdbIdentity")
        const val DAY_MS = 24L * 60 * 60 * 1000
        const val VALIDITY_MS = 20L * 365 * DAY_MS
    }
}
