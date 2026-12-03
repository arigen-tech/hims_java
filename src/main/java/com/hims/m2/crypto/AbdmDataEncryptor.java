package com.hims.m2.crypto;


import org.bouncycastle.asn1.x509.AlgorithmIdentifier;
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo;
import org.bouncycastle.asn1.x9.X962Parameters;
import org.bouncycastle.asn1.x9.X9ObjectIdentifiers;
import org.bouncycastle.asn1.x9.X9ECParameters;
import org.bouncycastle.crypto.AsymmetricCipherKeyPair;
import org.bouncycastle.crypto.agreement.ECDHBasicAgreement;
import org.bouncycastle.crypto.digests.SHA256Digest;
import org.bouncycastle.crypto.ec.CustomNamedCurves;
import org.bouncycastle.crypto.generators.ECKeyPairGenerator;
import org.bouncycastle.crypto.generators.HKDFBytesGenerator;
import org.bouncycastle.crypto.params.ECDomainParameters;
import org.bouncycastle.crypto.params.ECKeyGenerationParameters;
import org.bouncycastle.crypto.params.ECPrivateKeyParameters;
import org.bouncycastle.crypto.params.ECPublicKeyParameters;
import org.bouncycastle.crypto.params.HKDFParameters;
import org.bouncycastle.util.BigIntegers;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;

/**
 * ABDM data-transfer encryption: ECDH on curve25519 + HKDF-SHA256 + AES-256-GCM.
 * A new key pair and nonce are generated for EVERY call, so a GCM IV is never reused.
 * Never log the plain text, the keys or the nonces.
 */
public final class AbdmDataEncryptor {

    private static final X9ECParameters X9 = CustomNamedCurves.getByName("curve25519");
    private static final ECDomainParameters DOMAIN =
            new ECDomainParameters(X9.getCurve(), X9.getG(), X9.getN(), X9.getH());
    private static final SecureRandom RANDOM = new SecureRandom();

    public record Encrypted(String content, String senderPublicKey, String senderNonce) { }

    private AbdmDataEncryptor() { }

    public static Encrypted encrypt(String plainText, String requesterPublicKeyB64, String requesterNonceB64) {
        try {
            // our ephemeral key pair
            ECKeyPairGenerator gen = new ECKeyPairGenerator();
            gen.init(new ECKeyGenerationParameters(DOMAIN, RANDOM));
            AsymmetricCipherKeyPair kp = gen.generateKeyPair();
            ECPrivateKeyParameters priv = (ECPrivateKeyParameters) kp.getPrivate();
            ECPublicKeyParameters pub = (ECPublicKeyParameters) kp.getPublic();

            // requester's public key (65-byte uncompressed point)
            ECPublicKeyParameters theirs = new ECPublicKeyParameters(
                    DOMAIN.getCurve().decodePoint(Base64.getDecoder().decode(requesterPublicKeyB64)), DOMAIN);

            // shared secret = X coordinate, 32 bytes
            ECDHBasicAgreement agreement = new ECDHBasicAgreement();
            agreement.init(priv);
            BigInteger secret = agreement.calculateAgreement(theirs);
            byte[] shared = BigIntegers.asUnsignedByteArray(32, secret);

            // salt = first 20 bytes, IV = last 12 bytes of (our nonce XOR their nonce)
            byte[] senderNonce = new byte[32];
            RANDOM.nextBytes(senderNonce);
            byte[] theirNonce = Base64.getDecoder().decode(requesterNonceB64);
            if (theirNonce.length != 32) throw new IllegalArgumentException("Requester nonce must be 32 bytes");
            byte[] xor = new byte[32];
            for (int i = 0; i < 32; i++) xor[i] = (byte) (senderNonce[i] ^ theirNonce[i]);
            byte[] salt = Arrays.copyOfRange(xor, 0, 20);
            byte[] iv = Arrays.copyOfRange(xor, 20, 32);

            // AES key = HKDF-SHA256(shared, salt)
            HKDFBytesGenerator hkdf = new HKDFBytesGenerator(new SHA256Digest());
            hkdf.init(new HKDFParameters(shared, salt, null));
            byte[] key = new byte[32];
            hkdf.generateBytes(key, 0, 32);

            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
            byte[] encrypted = cipher.doFinal(plainText.getBytes(StandardCharsets.UTF_8));

            Base64.Encoder b64 = Base64.getEncoder();

// the HIU reads the sender key as X.509 SubjectPublicKeyInfo (explicit curve parameters), not a raw point
            SubjectPublicKeyInfo spki = new SubjectPublicKeyInfo(
                    new AlgorithmIdentifier(X9ObjectIdentifiers.id_ecPublicKey, new X962Parameters(X9)),
                    pub.getQ().getEncoded(false));

            return new Encrypted(
                    b64.encodeToString(encrypted),
                    b64.encodeToString(spki.getEncoded()),
                    b64.encodeToString(senderNonce));
        } catch (Exception e) {
            throw new IllegalStateException("Encryption failed: " + e.getMessage(), e);
        }
    }
}