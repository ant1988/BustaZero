package it.ant1988.bustazero;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
public class StegoPng {
  private static final byte[] TAG = "BZ-STEGO-V1".getBytes(StandardCharsets.UTF_8);
  private static byte[] stream(byte[] salt, int len) throws Exception {
    byte[] out = new byte[len];
    MessageDigest md = MessageDigest.getInstance("SHA-256");
    int pos = 0, ctr = 0;
    while (pos < len) {
      md.reset(); md.update(salt); md.update(TAG); md.update((byte) (ctr++));
      byte[] d = md.digest();
      int cp = Math.min(d.length, len - pos);
      System.arraycopy(d, 0, out, pos, cp); pos += cp;
    }
    return out;
  }
  public static Bitmap generateCover() {
    int w = 480, h = 320;
    int[] px = new int[w * h];
    byte[] seed = BustaCrypto.randomBytes(4);
    double ph1 = (seed[0] & 0xFF) / 40.0, ph2 = (seed[1] & 0xFF) / 40.0;
    int rBase = 24 + (seed[2] & 0x3F), bBase = 48 + (seed[3] & 0x3F);
    for (int y = 0; y < h; y++) {
      double ny = (double) y / h;
      for (int x = 0; x < w; x++) {
        double nx = (double) x / w;
        double wave = 14.0 * Math.sin(nx * 6.0 + ph1) * Math.cos(ny * 5.0 + ph2);
        int r = Math.max(0, Math.min(255, (int) (rBase + nx * 70 + wave)));
        int g = Math.max(0, Math.min(255, (int) (55 + ny * 95 - wave * 0.5)));
        int b = Math.max(0, Math.min(255, (int) (bBase + (1.0 - nx) * 85 + ny * 40)));
        px[y * w + x] = 0xFF000000 | (r << 16) | (g << 8) | b;
      }
    }
    Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
    bmp.setPixels(px, 0, w, 0, 0, w, h);
    return bmp;
  }
  public static Bitmap decodeForCover(InputStream is) throws Exception {
    ByteArrayOutputStream baos = new ByteArrayOutputStream();
    byte[] buf = new byte[8192]; int n;
    while ((n = is.read(buf)) > 0) {
      if (baos.size() + n > 16 * 1024 * 1024) throw new IllegalArgumentException(BustaStore.tr("Immagine troppo grande (max 16MB)","Image too large (max 16MB)"));
      baos.write(buf, 0, n);
    }
    byte[] raw = baos.toByteArray();
    BitmapFactory.Options o = new BitmapFactory.Options();
    o.inJustDecodeBounds = true;
    BitmapFactory.decodeByteArray(raw, 0, raw.length, o);
    if (o.outWidth < 32 || o.outHeight < 32) throw new IllegalArgumentException(BustaStore.tr("Immagine non valida o troppo piccola","Invalid or too small image"));
    int sample = 1;
    while ((o.outWidth / sample) > 1280 || (o.outHeight / sample) > 1280) sample *= 2;
    BitmapFactory.Options o2 = new BitmapFactory.Options();
    o2.inSampleSize = sample; o2.inPreferredConfig = Bitmap.Config.ARGB_8888; o2.inMutable = true;
    Bitmap bmp = BitmapFactory.decodeByteArray(raw, 0, raw.length, o2);
    if (bmp == null) throw new IllegalArgumentException(BustaStore.tr("Impossibile decodificare immagine","Unable to decode image"));
    return bmp;
  }
  public static Bitmap embed(Bitmap src, byte[] pkt) throws Exception {
    if (pkt == null || pkt.length < 34 || pkt.length > BustaCrypto.MAX_BYTES) throw new IllegalArgumentException(BustaStore.tr("Busta non valida","Invalid envelope"));
    Bitmap out = src.copy(Bitmap.Config.ARGB_8888, true);
    int w = out.getWidth(), h = out.getHeight();
    byte[] salt = BustaCrypto.randomBytes(4);
    byte[] body = new byte[4 + pkt.length + 2];
    body[0] = 0x53; body[1] = 0x54;
    body[2] = (byte) ((pkt.length >> 8) & 0xFF); body[3] = (byte) (pkt.length & 0xFF);
    System.arraycopy(pkt, 0, body, 4, pkt.length);
    int crc = BustaCrypto.crc16(body, 0, 4 + pkt.length);
    body[4 + pkt.length] = (byte) ((crc >> 8) & 0xFF); body[5 + pkt.length] = (byte) (crc & 0xFF);
    byte[] ks = stream(salt, body.length);
    byte[] total = new byte[4 + body.length];
    System.arraycopy(salt, 0, total, 0, 4);
    for (int i = 0; i < body.length; i++) total[4 + i] = (byte) (body[i] ^ ks[i]);
    int totalBits = total.length * 8;
    if (w * h * 3 < totalBits) throw new IllegalArgumentException(BustaStore.tr("Immagine troppo piccola per contenere la busta","Image too small to hold envelope"));
    int needPx = (totalBits + 2) / 3;
    int rows = (needPx + w - 1) / w;
    int[] px = new int[w * rows];
    out.getPixels(px, 0, w, 0, 0, w, rows);
    for (int b = 0; b < totalBits; b++) {
      int bit = ((total[b >> 3] & 0xFF) >> (7 - (b & 7))) & 1;
      int p = b / 3, ch = b % 3;
      int c = px[p] | 0xFF000000;
      int shift = (ch == 0) ? 16 : (ch == 1 ? 8 : 0);
      c = (c & ~(1 << shift)) | (bit << shift);
      px[p] = c;
    }
    out.setPixels(px, 0, w, 0, 0, w, rows);
    return out;
  }
  private static byte[] readBytesFromPixels(int[] px, int byteOff, int byteLen) {
    byte[] out = new byte[byteLen];
    int bitStart = byteOff * 8, totalBits = byteLen * 8;
    for (int i = 0; i < totalBits; i++) {
      int b = bitStart + i;
      int p = b / 3, ch = b % 3;
      int shift = (ch == 0) ? 16 : (ch == 1 ? 8 : 0);
      int bit = (px[p] >> shift) & 1;
      out[i >> 3] = (byte) ((out[i >> 3] << 1) | bit);
    }
    return out;
  }
  public static byte[] extract(InputStream is) throws Exception {
    BitmapFactory.Options o = new BitmapFactory.Options();
    o.inScaled = false; o.inPreferredConfig = Bitmap.Config.ARGB_8888;
    Bitmap bmp = BitmapFactory.decodeStream(is, null, o);
    if (bmp == null) throw new IllegalArgumentException(BustaStore.tr("File immagine non valido","Invalid image file"));
    int w = bmp.getWidth(), h = bmp.getHeight();
    if (w * h * 3 < 64) throw new IllegalArgumentException(BustaStore.tr("Immagine troppo piccola","Image too small"));
    int maxPx = Math.min(w * h, (264 * 8 + 2) / 3);
    int rows = (maxPx + w - 1) / w;
    int[] px = new int[w * rows];
    bmp.getPixels(px, 0, w, 0, 0, w, rows);
    bmp.recycle();
    byte[] headEnc = readBytesFromPixels(px, 0, 8);
    byte[] salt = Arrays.copyOfRange(headEnc, 0, 4);
    byte[] ksHead = stream(salt, 4);
    byte[] hdr = new byte[4];
    for (int i = 0; i < 4; i++) hdr[i] = (byte) (headEnc[4 + i] ^ ksHead[i]);
    if (hdr[0] != 0x53 || hdr[1] != 0x54) throw new IllegalArgumentException(BustaStore.tr("Nessuna busta nascosta trovata in questo PNG","No hidden envelope found in this PNG"));
    int pktLen = ((hdr[2] & 0xFF) << 8) | (hdr[3] & 0xFF);
    if (pktLen < 34 || pktLen > BustaCrypto.MAX_BYTES) throw new IllegalArgumentException(BustaStore.tr("Lunghezza stego corrotta","Corrupted stego length"));
    int bodyLen = 4 + pktLen + 2;
    if (w * h * 3 < (4 + bodyLen) * 8) throw new IllegalArgumentException(BustaStore.tr("Immagine troncata","Truncated image"));
    byte[] encBody = readBytesFromPixels(px, 4, bodyLen);
    byte[] ks = stream(salt, bodyLen);
    byte[] body = new byte[bodyLen];
    for (int i = 0; i < bodyLen; i++) body[i] = (byte) (encBody[i] ^ ks[i]);
    int gotCrc = ((body[4 + pktLen] & 0xFF) << 8) | (body[5 + pktLen] & 0xFF);
    int expCrc = BustaCrypto.crc16(body, 0, 4 + pktLen);
    if (gotCrc != expCrc) throw new IllegalArgumentException(BustaStore.tr("CRC stego non valido (immagine ricompressa?)","Invalid stego CRC (recompressed image?)"));
    return Arrays.copyOfRange(body, 4, 4 + pktLen);
  }
}
