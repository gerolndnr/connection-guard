import java.io.*;
import java.math.BigInteger;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.spec.X509EncodedKeySpec;
import java.util.UUID;
import javax.crypto.*;
import javax.crypto.spec.*;

/** An online-mode login: handshake, login start, encryption with a real shared secret, join at the session server, then login success. */
public class Client {
    public static void main(String[] args) throws Exception {
        String host = args[0]; int port = Integer.parseInt(args[1]); String session = args[2]; String name = args[3];
        String joinIp = args.length > 4 ? args[4] : null;
        UUID uuid = UUID.nameUUIDFromBytes(("cg-session-check:" + name).getBytes(StandardCharsets.UTF_8));
        try (Socket socket = new Socket(host, port)) {
            socket.setSoTimeout(15_000);
            DataInputStream in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
            OutputStream out = socket.getOutputStream();
            ByteArrayOutputStream p = new ByteArrayOutputStream();
            varInt(p, 0x00); varInt(p, 774); string(p, host); p.write(port >> 8); p.write(port); varInt(p, 2);
            send(out, p.toByteArray());
            p.reset(); varInt(p, 0x00); string(p, name); uuid(p, uuid);
            send(out, p.toByteArray());
            DataInputStream request = new DataInputStream(new ByteArrayInputStream(read(in, false)));
            int id = varInt(request);
            if (id != 0x01) throw new IllegalStateException("expected an encryption request, got 0x" + Integer.toHexString(id));
            string(request);
            byte[] key = bytes(request), token = bytes(request);
            PublicKey publicKey = KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(key));
            byte[] secret = new byte[16]; new SecureRandom().nextBytes(secret);
            MessageDigest sha1 = MessageDigest.getInstance("SHA-1"); sha1.update(secret); sha1.update(key);
            String serverId = new BigInteger(sha1.digest()).toString(16);
            String join = "{\"accessToken\":\"test\",\"selectedProfile\":\"" + uuid.toString().replace("-", "") + "\",\"serverId\":\"" + serverId
                    + "\",\"name\":\"" + name + "\"" + (joinIp == null ? "" : ",\"join_ip\":\"" + joinIp + "\"") + "}";
            HttpResponse<String> joined = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(session + "/session/minecraft/join"))
                    .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(join)).build(), HttpResponse.BodyHandlers.ofString());
            if (joined.statusCode() != 204) throw new IllegalStateException("join refused: " + joined.statusCode());
            Cipher rsa = Cipher.getInstance("RSA"); rsa.init(Cipher.ENCRYPT_MODE, publicKey);
            byte[] encryptedSecret = rsa.doFinal(secret);
            rsa.init(Cipher.ENCRYPT_MODE, publicKey);
            byte[] encryptedToken = rsa.doFinal(token);
            p.reset(); varInt(p, 0x01); varInt(p, encryptedSecret.length); p.write(encryptedSecret); varInt(p, encryptedToken.length); p.write(encryptedToken);
            send(out, p.toByteArray());
            Cipher decrypt = Cipher.getInstance("AES/CFB8/NoPadding"), encrypt = Cipher.getInstance("AES/CFB8/NoPadding");
            decrypt.init(Cipher.DECRYPT_MODE, new SecretKeySpec(secret, "AES"), new IvParameterSpec(secret));
            encrypt.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(secret, "AES"), new IvParameterSpec(secret));
            in = new DataInputStream(new CipherInputStream(socket.getInputStream(), decrypt));
            out = new CipherOutputStream(socket.getOutputStream(), encrypt);
            boolean compressed = false;
            while (true) {
                DataInputStream packet = new DataInputStream(new ByteArrayInputStream(read(in, compressed)));
                id = varInt(packet);
                if (id == 0x03) { varInt(packet); compressed = true; continue; }
                if (id == 0x00) { System.out.println("{\"name\":\"" + name + "\",\"outcome\":\"disconnected during login\"}"); return; }
                if (id == 0x02) break;
            }
            p.reset(); varInt(p, 0x03);
            byte[] ack = p.toByteArray();
            ByteArrayOutputStream framed = new ByteArrayOutputStream();
            if (compressed) { varInt(framed, ack.length + 1); varInt(framed, 0); } else varInt(framed, ack.length);
            framed.write(ack); out.write(framed.toByteArray()); out.flush();
            System.out.println("{\"name\":\"" + name + "\",\"outcome\":\"logged in\"}");
            Thread.sleep(2_000);
        }
    }

    static void send(OutputStream out, byte[] packet) throws IOException {
        ByteArrayOutputStream framed = new ByteArrayOutputStream(); varInt(framed, packet.length); framed.write(packet);
        out.write(framed.toByteArray()); out.flush();
    }
    static byte[] read(DataInputStream in, boolean compressed) throws IOException {
        int length = varInt(in); byte[] frame = new byte[length]; in.readFully(frame);
        if (!compressed) return frame;
        DataInputStream f = new DataInputStream(new ByteArrayInputStream(frame));
        int size = varInt(f);
        byte[] rest = f.readAllBytes();
        if (size == 0) return rest;
        java.util.zip.Inflater inflater = new java.util.zip.Inflater(); inflater.setInput(rest);
        byte[] data = new byte[size];
        try { inflater.inflate(data); } catch (java.util.zip.DataFormatException bad) { throw new IOException(bad); }
        return data;
    }
    static void varInt(OutputStream out, int value) throws IOException {
        while ((value & ~0x7F) != 0) { out.write((value & 0x7F) | 0x80); value >>>= 7; }
        out.write(value);
    }
    static int varInt(DataInputStream in) throws IOException {
        int value = 0, shift = 0, b;
        do { b = in.readUnsignedByte(); value |= (b & 0x7F) << shift; shift += 7; } while ((b & 0x80) != 0);
        return value;
    }
    static void string(OutputStream out, String value) throws IOException {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8); varInt(out, bytes.length); out.write(bytes);
    }
    static String string(DataInputStream in) throws IOException { return new String(bytes(in), StandardCharsets.UTF_8); }
    static byte[] bytes(DataInputStream in) throws IOException { byte[] b = new byte[varInt(in)]; in.readFully(b); return b; }
    static void uuid(OutputStream out, UUID uuid) throws IOException {
        DataOutputStream d = new DataOutputStream(out); d.writeLong(uuid.getMostSignificantBits()); d.writeLong(uuid.getLeastSignificantBits());
    }
}
