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
  public static final int MAX_PLAIN_OBF = 202;
  public static final int MAX_PLAIN_OM = 240;
  private static final byte[] KDF_SALT = "BZ2-GROUP-KDF-V1".getBytes(StandardCharsets.UTF_8);
  private static final byte[] OBF_TAG = "BZ-OBF-V1".getBytes(StandardCharsets.UTF_8);
  private static final byte[] OBF_CHK = "BZ-OBF-CHK".getBytes(StandardCharsets.UTF_8);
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
  private static byte[] obfStream(byte[] nonce, int len) throws Exception {
    byte[] out = new byte[len];
    MessageDigest md = MessageDigest.getInstance("SHA-256");
    int pos = 0, ctr = 0;
    while (pos < len) {
      md.reset(); md.update(nonce); md.update(OBF_TAG); md.update((byte) (ctr++));
      byte[] d = md.digest();
      int cp = Math.min(d.length, len - pos);
      System.arraycopy(d, 0, out, pos, cp); pos += cp;
    }
    return out;
  }
  private static byte[] obfCheck(byte[] nonce, byte[] inner, int checkLen) throws Exception {
    MessageDigest md = MessageDigest.getInstance("SHA-256");
    md.update(OBF_CHK); md.update(nonce); md.update(inner, 0, checkLen);
    return Arrays.copyOf(md.digest(), 4);
  }
  public static byte[] obfuscatePacket(byte[] pkt) {
    if (pkt == null || pkt.length < 34 || pkt.length > 236) return pkt;
    try {
      int target = (pkt.length <= 114) ? 128 : 250;
      int inLen = target - 8;
      byte[] nonce = randomBytes(8);
      byte[] inner = new byte[inLen];
      inner[0] = 0x5A; inner[1] = (byte) pkt.length;
      System.arraycopy(pkt, 0, inner, 2, pkt.length);
      int padLen = inLen - 4 - (2 + pkt.length);
      if (padLen > 0) System.arraycopy(randomBytes(padLen), 0, inner, 2 + pkt.length, padLen);
      byte[] chk = obfCheck(nonce, inner, 2 + pkt.length);
      System.arraycopy(chk, 0, inner, inLen - 4, 4);
      byte[] ks = obfStream(nonce, inLen);
      byte[] out = new byte[target];
      System.arraycopy(nonce, 0, out, 0, 8);
      for (int i = 0; i < inLen; i++) out[8 + i] = (byte) (inner[i] ^ ks[i]);
      wipe(inner); wipe(ks);
      return out;
    } catch (Exception e) { return pkt; }
  }
  public static byte[] deobfuscatePacket(byte[] wire) {
    if (wire == null || (wire.length != 128 && wire.length != 250)) return wire;
    try {
      byte[] nonce = Arrays.copyOfRange(wire, 0, 8);
      int inLen = wire.length - 8;
      byte[] ks = obfStream(nonce, inLen);
      byte[] inner = new byte[inLen];
      for (int i = 0; i < inLen; i++) inner[i] = (byte) (wire[8 + i] ^ ks[i]);
      wipe(ks);
      if (inner[0] != 0x5A) { wipe(inner); return wire; }
      int rLen = inner[1] & 0xFF;
      if (rLen < 34 || rLen > inLen - 6) { wipe(inner); return wire; }
      byte[] chk = obfCheck(nonce, inner, 2 + rLen);
      for (int i = 0; i < 4; i++) if (inner[inLen - 4 + i] != chk[i]) { wipe(inner); return wire; }
      int m = inner[2] & 0xFF;
      if (m != 0xB0 && m != 0xB1 && m != 0xB2) { wipe(inner); return wire; }
      byte[] res = Arrays.copyOfRange(inner, 2, 2 + rLen);
      wipe(inner);
      return res;
    } catch (Exception e) { return wire; }
  }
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
          if (baos.size() + n > 4096) throw new IllegalArgumentException(BustaStore.tr("Payload compresso troppo grande","Compressed payload too large"));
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
  public static byte[] pack(String msg, String pass, int ttl) throws Exception { return pack(msg, pass, ttl, false); }
  public static byte[] pack(String msg, String pass, int ttl, boolean obfuscate) throws Exception {
    byte[] raw = msg.getBytes(StandardCharsets.UTF_8);
    byte magic = (byte) 0xB0;
    byte[] plain = raw;
    if (raw.length >= 24) {
      byte[] comp = deflateRaw(raw);
      if (comp.length < raw.length) { plain = comp; magic = (byte) 0xB1; }
    }
    int maxP = obfuscate ? MAX_PLAIN_OBF : MAX_PLAIN;
    if (plain.length > maxP) throw new IllegalArgumentException(BustaStore.tr("Troppo lungo: ","Too long: ") + plain.length + "/" + maxP + "B");
    byte[] id = randomBytes(4), iv = randomBytes(12);
    byte[] aad = new byte[]{magic, (byte)(ttl & 0xFF), id[0], id[1], id[2], id[3]};
    Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
    c.init(Cipher.ENCRYPT_MODE, key(pass), new GCMParameterSpec(128, iv));
    c.updateAAD(aad);
    byte[] ct = c.doFinal(plain);
    byte[] out = new byte[HEADER_LEN + ct.length];
    System.arraycopy(aad, 0, out, 0, 6); System.arraycopy(iv, 0, out, 6, 12); System.arraycopy(ct, 0, out, 18, ct.length);
    return obfuscate ? obfuscatePacket(out) : out;
  }
  public static boolean isClearPacket(byte[] pkt) {
    return pkt != null && pkt.length >= 34 && pkt.length <= MAX_BYTES && (pkt[0] & 0xFF) == 0xB3;
  }
  public static byte[] packClear(String msg, int ttl) {
    byte[] raw = msg.getBytes(StandardCharsets.UTF_8);
    if (raw.length == 0 || raw.length > MAX_PLAIN_OM) throw new IllegalArgumentException("OM max " + MAX_PLAIN_OM + "B");
    int total = Math.max(34, 8 + raw.length + 2);
    byte[] out = new byte[total];
    byte[] id = randomBytes(4);
    out[0] = (byte) 0xB3; out[1] = (byte) (ttl & 0xFF);
    System.arraycopy(id, 0, out, 2, 4);
    out[6] = (byte) ((raw.length >> 8) & 0xFF); out[7] = (byte) (raw.length & 0xFF);
    System.arraycopy(raw, 0, out, 8, raw.length);
    int crc = crc16(out, 0, total - 2);
    out[total - 2] = (byte) ((crc >> 8) & 0xFF); out[total - 1] = (byte) (crc & 0xFF);
    return out;
  }
  public static String unpackClear(byte[] pkt) {
    if (!isClearPacket(pkt)) throw new IllegalArgumentException(BustaStore.tr("Pacchetto OM non valido","Invalid OM packet"));
    int total = pkt.length;
    int gotCrc = ((pkt[total - 2] & 0xFF) << 8) | (pkt[total - 1] & 0xFF);
    if (gotCrc != crc16(pkt, 0, total - 2)) throw new IllegalArgumentException(BustaStore.tr("CRC OM non valido","Invalid OM CRC"));
    int tLen = ((pkt[6] & 0xFF) << 8) | (pkt[7] & 0xFF);
    if (tLen < 1 || 8 + tLen + 2 > total) throw new IllegalArgumentException(BustaStore.tr("Lunghezza OM corrotta","Corrupted OM length"));
    return new String(pkt, 8, tLen, StandardCharsets.UTF_8);
  }
  public static String unpack(byte[] pkt, String pass) throws Exception {
    if (pkt == null || pkt.length < HEADER_LEN + TAG_LEN || pkt.length > MAX_BYTES) throw new IllegalArgumentException(BustaStore.tr("Lunghezza busta non valida","Invalid envelope length"));
    int magic = pkt[0] & 0xFF;
    if (magic != 0xB0 && magic != 0xB1) throw new IllegalArgumentException(BustaStore.tr("Header non valido","Invalid header"));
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
    if (cl.length() < 2 || (cl.length() % 2) != 0) throw new IllegalArgumentException(BustaStore.tr("HEX non valido","Invalid HEX"));
    byte[] out = new byte[cl.length() / 2];
    for (int i = 0; i < out.length; i++) out[i] = (byte) Integer.parseInt(cl.substring(i * 2, i * 2 + 2), 16);
    return out;
  }
}
