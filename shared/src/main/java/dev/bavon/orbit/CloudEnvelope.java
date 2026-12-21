package dev.bavon.orbit;

import java.nio.ByteBuffer;
import java.security.*;
import java.util.Base64;
import javax.crypto.*;
import javax.crypto.spec.*;
import static java.nio.charset.StandardCharsets.UTF_8;

/** Identical authenticated encryption on Windows and Wear OS. */
public final class CloudEnvelope {
    private final SecretKeySpec key;
    public CloudEnvelope(String pairingToken) throws GeneralSecurityException {
        byte[] secret = Base64.getDecoder().decode(pairingToken);
        if (secret.length != 32) throw new InvalidKeyException("Pairing required");
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret, "HmacSHA256"));
        key = new SecretKeySpec(mac.doFinal("Kloot cloud v1".getBytes(UTF_8)), "AES");
    }

    private Cipher cipher(int mode, String purpose, byte[] iv) throws GeneralSecurityException {
        Cipher aes = Cipher.getInstance("AES/GCM/NoPadding");
        aes.init(mode, key, new GCMParameterSpec(128, iv));
        aes.updateAAD(purpose.getBytes(UTF_8));
        return aes;
    }

    public String seal(String purpose, String value) throws GeneralSecurityException {
        byte[] iv = new byte[12];
        new SecureRandom().nextBytes(iv);
        byte[] sealed = cipher(Cipher.ENCRYPT_MODE,purpose,iv).doFinal(value.getBytes(UTF_8));
        return Base64.getUrlEncoder().withoutPadding().encodeToString(
            ByteBuffer.allocate(iv.length + sealed.length).put(iv).put(sealed).array());
    }

    public String open(String purpose, String packet) throws GeneralSecurityException {
        byte[] data = Base64.getUrlDecoder().decode(packet);
        if (data.length < 28) throw new GeneralSecurityException("Invalid envelope");
        byte[] iv = new byte[12];
        ByteBuffer.wrap(data).get(iv);
        return new String(cipher(Cipher.DECRYPT_MODE,purpose,iv).doFinal(data,12,data.length-12), UTF_8);
    }
}
