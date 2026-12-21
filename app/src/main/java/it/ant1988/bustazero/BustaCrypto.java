package it.ant1988.bustazero;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.Deflater;
import java.util.zip.Inflater;
import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;
public class BustaCrypto {
  public static final int MAX_BYTES = 250;
  public static final int HEADER_LEN = 18;
  public static final int TAG_LEN = 16;
  public static final int MAX_PLAIN = MAX_BYTES - HEADER_LEN - TAG_LEN;
  private static final byte[] KDF_SALT = "BZ2-GROUP-KDF-V1".getBytes(StandardCharsets.UTF_8);
  private static final SecureRandom SR = new SecureRandom();
  private static final Map<String, SecretKeySpec> KEY_CACHE = new HashMap<>();
  public static byte[] randomBytes(int n) { byte[] b = new byte[n]; SR.nextBytes(b); return b; }
  public static void wipe(byte[] b) { if (b != null) Arrays.fill(b, (byte) 0); }
  public static String genPassphrase() {
    String alp = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < 16; i++) { if (i > 0 && i % 4 == 0) sb.append("-"); sb.append(alp.charAt(SR.nextInt(alp.length()))); }
    return sb.toString();
  }
  private static byte[] pbkdf2(String secret, byte[] salt, int iter) throws Exception {
    PBEKeySpec spec = new PBEKeySpec(secret.toCharArray(), salt, iter, 256);
    try { return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded(); }
    finally { spec.clearPassword(); }
  }
  public static byte[] deriveKey(String secret, byte[] salt, int iter) throws Exception { return pbkdf2(secret, salt, iter); }
  public static String hashPin(String pin, byte[] salt, int iter) throws Exception {
    byte[] h = pbkdf2(pin, salt, iter);
    try { return toHex(h); } finally { wipe(h); }
  }
  public static String hashPin(String pin, byte[] salt) throws Exception { return hashPin(pin, salt, 25000); }
  public static boolean eqHex(String a, String b) {
    if (a == null || b == null || a.length() != b.length()) return false;
    return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
  }
  private static synchronized SecretKeySpec key(String pass) throws Exception {
    SecretKeySpec k = KEY_CACHE.get(pass);
    if (k != null) return k;
    if (KEY_CACHE.size() >= 32) KEY_CACHE.clear();
    byte[] dk = pbkdf2(pass, KDF_SALT, 25000);
    try { k = new SecretKeySpec(dk, "AES"); } finally { wipe(dk); }
    KEY_CACHE.put(pass, k);
    return k;
  }
  public static synchronized void clearCache() { KEY_CACHE.clear(); }
  private static byte[] deflateRaw(byte[] in) {
    Deflater d = new Deflater(Deflater.BEST_COMPRESSION, true);
    d.setInput(in); d.finish();
    ByteArrayOutputStream baos = new ByteArrayOutputStream(in.length);
    byte[] buf = new byte[256];
    while (!d.finished()) { int n = d.deflate(buf); if (n <= 0) break; baos.write(buf, 0, n); }
    d.end();
    return baos.toByteArray();
  }
  private static byte[] inflateRaw(byte[] in) throws Exception {
    Inflater inf = new Inflater(true);
    inf.setInput(in);
    ByteArrayOutputStream baos = new ByteArrayOutputStream(in.length * 2);
    byte[] buf = new byte[256];
    try {
      while (!inf.finished()) {
        int n = inf.inflate(buf);
        if (n == 0) { if (inf.needsInput() || inf.needsDictionary()) break; }
        else {
          if (baos.size() + n > 4096) throw new IllegalArgumentException("Payload compresso troppo grande");
          baos.write(buf, 0, n);
        }
      }
      return baos.toByteArray();
    } finally { inf.end(); }
  }
  public static int packedPayloadLen(String msg) {
    byte[] raw = msg.getBytes(StandardCharsets.UTF_8);
    if (raw.length < 24) return raw.length;
    byte[] comp = deflateRaw(raw);
    return Math.min(raw.length, comp.length);
  }
  public static byte[] pack(String msg, String pass, int ttl) throws Exception {
    byte[] raw = msg.getBytes(StandardCharsets.UTF_8);
    byte magic = (byte) 0xB0;
    byte[] plain = raw;
    if (raw.length >= 24) {
      byte[] comp = deflateRaw(raw);
      if (comp.length < raw.length) { plain = comp; magic = (byte) 0xB1; }
    }
    if (plain.length > MAX_PLAIN) throw new IllegalArgumentException("Troppo lungo: " + plain.length + "/" + MAX_PLAIN + "B");
    byte[] id = randomBytes(4), iv = randomBytes(12);
    byte[] aad = new byte[]{magic, (byte)(ttl & 0xFF), id[0], id[1], id[2], id[3]};
    Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
    c.init(Cipher.ENCRYPT_MODE, key(pass), new GCMParameterSpec(128, iv));
    c.updateAAD(aad);
    byte[] ct = c.doFinal(plain);
    byte[] out = new byte[HEADER_LEN + ct.length];
    System.arraycopy(aad, 0, out, 0, 6); System.arraycopy(iv, 0, out, 6, 12); System.arraycopy(ct, 0, out, 18, ct.length);
    return out;
  }
  public static String unpack(byte[] pkt, String pass) throws Exception {
    if (pkt == null || pkt.length < HEADER_LEN + TAG_LEN || pkt.length > MAX_BYTES) throw new IllegalArgumentException("Lunghezza busta non valida");
    int magic = pkt[0] & 0xFF;
    if (magic != 0xB0 && magic != 0xB1) throw new IllegalArgumentException("Header non valido");
    Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
    c.init(Cipher.DECRYPT_MODE, key(pass), new GCMParameterSpec(128, Arrays.copyOfRange(pkt, 6, 18)));
    c.updateAAD(Arrays.copyOfRange(pkt, 0, 6));
    byte[] pt = c.doFinal(Arrays.copyOfRange(pkt, 18, pkt.length));
    if (magic == 0xB1) pt = inflateRaw(pt);
    return new String(pt, StandardCharsets.UTF_8);
  }
  public static byte[] encryptBlob(byte[] plain, byte[] key32) throws Exception {
    byte[] iv = randomBytes(12);
    Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
    c.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key32, "AES"), new GCMParameterSpec(128, iv));
    byte[] ct = c.doFinal(plain);
    byte[] out = new byte[12 + ct.length];
    System.arraycopy(iv, 0, out, 0, 12); System.arraycopy(ct, 0, out, 12, ct.length);
    return out;
  }
  public static byte[] decryptBlob(byte[] blob, byte[] key32) throws Exception {
    Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
    c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key32, "AES"), new GCMParameterSpec(128, Arrays.copyOfRange(blob, 0, 12)));
    return c.doFinal(Arrays.copyOfRange(blob, 12, blob.length));
  }
  public static String packetId(byte[] pkt) {
    if (pkt == null || pkt.length < 6) return "00000000";
    return toHex(Arrays.copyOfRange(pkt, 2, 6));
  }
  public static int crc16(byte[] data, int off, int len) {
    int crc = 0xFFFF;
    for (int i = off; i < off + len; i++) {
      crc ^= (data[i] & 0xFF) << 8;
      for (int b = 0; b < 8; b++) crc = (((crc & 0x8000) != 0) ? ((crc << 1) ^ 0x1021) : (crc << 1)) & 0xFFFF;
    }
    return crc;
  }
  public static String toHex(byte[] b) {
    StringBuilder sb = new StringBuilder(b.length * 2);
    for (byte x : b) sb.append(String.format("%02X", x & 0xFF));
    return sb.toString();
  }
  public static byte[] fromHex(String s) {
    String cl = s.replaceAll("[^0-9A-Fa-f]", "");
    if (cl.length() < 2 || (cl.length() % 2) != 0) throw new IllegalArgumentException("HEX non valido");
    byte[] out = new byte[cl.length() / 2];
    for (int i = 0; i < out.length; i++) out[i] = (byte) Integer.parseInt(cl.substring(i * 2, i * 2 + 2), 16);
    return out;
  }
}
