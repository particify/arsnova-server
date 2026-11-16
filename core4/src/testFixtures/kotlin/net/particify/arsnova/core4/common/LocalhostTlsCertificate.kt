/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.common

import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Date
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.springframework.boot.ssl.SslBundle
import org.springframework.boot.ssl.SslStoreBundle

private const val KEY_SIZE = 2048
private val KEY_PASSWORD = "test".toCharArray()

/**
 * A self-signed certificate for [host], `localhost` unless given: an [SSLContext] for a test server
 * to present it, and an [SslBundle] for a client which trusts it and nothing else.
 */
class LocalhostTlsCertificate(private val host: String = "localhost") {
  private val keyStore = KeyStore.getInstance(KeyStore.getDefaultType())

  val clientSslBundle: SslBundle

  init {
    val keyPair =
        KeyPairGenerator.getInstance("RSA").apply { initialize(KEY_SIZE) }.generateKeyPair()
    val certificate = selfSign(keyPair)
    keyStore.load(null, null)
    keyStore.setKeyEntry(host, keyPair.private, KEY_PASSWORD, arrayOf(certificate))
    val trustStore = KeyStore.getInstance(KeyStore.getDefaultType())
    trustStore.load(null, null)
    trustStore.setCertificateEntry(host, certificate)
    clientSslBundle = SslBundle.of(SslStoreBundle.of(null, null, trustStore))
  }

  fun serverSslContext(): SSLContext {
    val keyManagers =
        KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
            .apply { init(keyStore, KEY_PASSWORD) }
            .keyManagers
    return SSLContext.getInstance("TLS").apply { init(keyManagers, null, null) }
  }

  private fun selfSign(keyPair: KeyPair): X509Certificate {
    val now = Instant.now()
    val name = X500Name("CN=$host")
    val builder =
        JcaX509v3CertificateBuilder(
                name,
                BigInteger.ONE,
                Date.from(now.minus(1, ChronoUnit.DAYS)),
                Date.from(now.plus(1, ChronoUnit.DAYS)),
                name,
                keyPair.public)
            .addExtension(
                Extension.subjectAlternativeName,
                false,
                GeneralNames(GeneralName(GeneralName.dNSName, host)))
    val signer = JcaContentSignerBuilder("SHA256WithRSA").build(keyPair.private)
    return JcaX509CertificateConverter().getCertificate(builder.build(signer))
  }
}
