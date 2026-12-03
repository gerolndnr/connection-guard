package com.github.gerolndnr.connectionguard.core.update;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.interfaces.ECPublicKey;
import java.security.spec.*;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The release signing keys this build trusts: the current one and the next one, so the key can be rotated without
 * a plugin release. Separate from the Intel key, which signs unattended every hour; the release key signs only after
 * the owner approved the run. ECDSA P-256 over the exact bytes of releases.json.
 */
public final class ReleaseTrust {
    static final String RESOURCE = "/connectionguard-release-keys.pem";
    private static final Pattern PEM = Pattern.compile("-----BEGIN PUBLIC KEY-----([A-Za-z0-9+/=\\s]+)-----END PUBLIC KEY-----");
    private final List<PublicKey> keys;

    ReleaseTrust(List<PublicKey> keys) {
        if (keys.isEmpty() || keys.size() > 4) throw new IllegalArgumentException("Release trust needs one to four keys.");
        for (PublicKey key : keys) check(key);
        this.keys = Collections.unmodifiableList(new ArrayList<>(keys));
    }

    /** The keys bundled in this JAR. */
    public static ReleaseTrust pinned() {
        try (InputStream input = ReleaseTrust.class.getResourceAsStream(RESOURCE)) {
            if (input == null) throw new IOException();
            byte[] bytes = new byte[8192]; int total = 0, count;
            while ((count = input.read(bytes, total, bytes.length - total)) > 0) total += count;
            if (input.read() != -1) throw new IOException();
            return fromPem(new String(bytes, 0, total, StandardCharsets.US_ASCII));
        } catch (IOException | RuntimeException unavailable) {
            throw new IllegalStateException("Bundled release trust keys are invalid.");
        }
    }

    static ReleaseTrust fromPem(String pem) {
        List<PublicKey> keys = new ArrayList<>();
        Matcher matcher = PEM.matcher(pem);
        try {
            KeyFactory factory = KeyFactory.getInstance("EC");
            while (matcher.find())
                keys.add(factory.generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(matcher.group(1).replaceAll("\\s", "")))));
        } catch (GeneralSecurityException | IllegalArgumentException invalid) { throw new IllegalArgumentException("Invalid release key."); }
        return new ReleaseTrust(keys);
    }

    /** Throws unless one trusted key signed exactly these bytes. */
    public void verify(byte[] index, byte[] encodedSignature) throws IOException {
        if (index == null || index.length == 0 || index.length > ReleaseIndex.MAX_BYTES || encodedSignature == null
                || encodedSignature.length == 0 || encodedSignature.length > 256) throw new IOException("Release list signature rejected.");
        byte[] signature;
        try {
            signature = Base64.getDecoder().decode(new String(encodedSignature, StandardCharsets.US_ASCII).trim());
        } catch (IllegalArgumentException invalid) { throw new IOException("Release list signature rejected."); }
        if (signature.length < 64 || signature.length > 80) throw new IOException("Release list signature rejected.");
        for (PublicKey key : keys) {
            try {
                Signature verifier = Signature.getInstance("SHA256withECDSA");
                verifier.initVerify(key); verifier.update(index);
                if (verifier.verify(signature)) return;
            } catch (GeneralSecurityException | IllegalArgumentException wrongKey) { /* try the next trusted key */ }
        }
        throw new IOException("Release list signature rejected.");
    }

    private static void check(PublicKey key) {
        try {
            if (!(key instanceof ECPublicKey)) throw new GeneralSecurityException();
            AlgorithmParameters p = AlgorithmParameters.getInstance("EC"); p.init(new ECGenParameterSpec("secp256r1"));
            ECParameterSpec expected = p.getParameterSpec(ECParameterSpec.class), actual = ((ECPublicKey) key).getParams();
            if (!actual.getCurve().equals(expected.getCurve()) || !actual.getGenerator().equals(expected.getGenerator())
                    || !actual.getOrder().equals(expected.getOrder()) || actual.getCofactor() != expected.getCofactor()) throw new GeneralSecurityException();
        } catch (GeneralSecurityException invalid) { throw new IllegalArgumentException("Release keys must be ECDSA P-256."); }
    }
}
