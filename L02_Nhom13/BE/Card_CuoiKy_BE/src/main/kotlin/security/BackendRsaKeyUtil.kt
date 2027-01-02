package com.example.security

import java.io.File
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec

object BackendRsaKeyUtil {
    private const val PRIVATE_KEY_FILE = "backend_private.key"
    private const val PUBLIC_KEY_FILE = "backend_public.key"

    fun ensureKeyPairExists() {
        val privateKeyFile = File(PRIVATE_KEY_FILE)
        val publicKeyFile = File(PUBLIC_KEY_FILE)
        if (privateKeyFile.exists() && publicKeyFile.exists()) return

        val keyGen = KeyPairGenerator.getInstance("RSA")
        keyGen.initialize(512)
        val pair = keyGen.generateKeyPair()
        privateKeyFile.writeBytes(pair.private.encoded)
        publicKeyFile.writeBytes(pair.public.encoded)
    }

    fun loadPrivateKey(): PrivateKey {
        val bytes = File(PRIVATE_KEY_FILE).readBytes()
        return KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(bytes))
    }

    fun loadPublicKey(): PublicKey {
        val bytes = File(PUBLIC_KEY_FILE).readBytes()
        return KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(bytes))
    }

    fun signAdminCommand(message: ByteArray): ByteArray {
        val privateKey = loadPrivateKey()
        val signature = Signature.getInstance("SHA1withRSA")
        signature.initSign(privateKey)
        signature.update(message)
        return signature.sign()
    }
}
