package it.ant1988.bustazero;
import android.graphics.Bitmap;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
public class QrEncoder {
  public static class Result {
    public final boolean[][] mod;
    public final int version, size;
    public final String mode;
    Result(boolean[][] m, int v, int s, String md) { mod = m; version = v; size = s; mode = md; }
  }
  private static final String ALNUM = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ $%*+-./:";
  private static final int[][] EC_L = {
    null,
    {7, 1, 19, 0, 0}, {10, 1, 34, 0, 0}, {15, 1, 55, 0, 0}, {20, 1, 80, 0, 0},
    {26, 1, 108, 0, 0}, {18, 2, 68, 0, 0}, {20, 2, 78, 0, 0}, {24, 2, 97, 0, 0},
    {30, 2, 116, 0, 0}, {18, 2, 68, 2, 69}, {20, 4, 81, 0, 0}, {24, 2, 92, 2, 93},
    {26, 4, 107, 0, 0}
  };
  private static boolean isAlnum(String s) {
    for (int i = 0; i < s.length(); i++) if (ALNUM.indexOf(s.charAt(i)) < 0) return false;
    return true;
  }
  private static int[] alignCoords(int v) {
    if (v == 1) return new int[0];
    int last = 10 + 4 * v;
    if (v <= 6) return new int[]{6, last};
    return new int[]{6, 8 + 2 * v, last};
  }
  private static void appendBits(int val, int n, int[] buf, int[] len) {
    for (int i = n - 1; i >= 0; i--) buf[len[0]++] = (val >> i) & 1;
  }
  public static Result encode(String text) {
    boolean alnum = isAlnum(text);
    byte[] raw = text.getBytes(StandardCharsets.UTF_8);
    int ver = -1;
    for (int v = 1; v < EC_L.length; v++) {
      int[] t = EC_L[v];
      int dataCapBits = (t[1] * t[2] + t[3] * t[4]) * 8;
      int ccBits = alnum ? (v <= 9 ? 9 : 11) : (v <= 9 ? 8 : 16);
      int payloadBits = alnum ? ((text.length() / 2) * 11 + (text.length() % 2) * 6) : (raw.length * 8);
      if (4 + ccBits + payloadBits <= dataCapBits) { ver = v; break; }
    }
    if (ver < 0) throw new IllegalArgumentException(BustaStore.tr("Testo troppo lungo per QR v1-13","Text too long for QR v1-13"));
    int[] t = EC_L[ver];
    int ecLen = t[0], g1 = t[1], d1 = t[2], g2 = t[3], d2 = t[4];
    int totalData = g1 * d1 + g2 * d2, maxBits = totalData * 8;
    int[] bits = new int[maxBits + 32]; int[] bLen = {0};
    if (alnum) {
      appendBits(2, 4, bits, bLen);
      appendBits(text.length(), ver <= 9 ? 9 : 11, bits, bLen);
      for (int i = 0; i < text.length(); i += 2) {
        int v0 = ALNUM.indexOf(text.charAt(i));
        if (i + 1 < text.length()) appendBits(v0 * 45 + ALNUM.indexOf(text.charAt(i + 1)), 11, bits, bLen);
        else appendBits(v0, 6, bits, bLen);
      }
    } else {
      appendBits(4, 4, bits, bLen);
      appendBits(raw.length, ver <= 9 ? 8 : 16, bits, bLen);
      for (byte b : raw) appendBits(b & 0xFF, 8, bits, bLen);
    }
    int term = Math.min(4, maxBits - bLen[0]);
    for (int i = 0; i < term; i++) bits[bLen[0]++] = 0;
    while ((bLen[0] & 7) != 0) bits[bLen[0]++] = 0;
    byte[] dataBytes = new byte[totalData];
    int nBytes = bLen[0] / 8;
    for (int i = 0; i < nBytes; i++) {
      int v = 0; for (int k = 0; k < 8; k++) v = (v << 1) | bits[i * 8 + k];
      dataBytes[i] = (byte) v;
    }
    for (int i = nBytes, pad = 0; i < totalData; i++, pad ^= 1) dataBytes[i] = (byte) (pad == 0 ? 0xEC : 0x11);
    int nBlk = g1 + g2;
    byte[][] dBlks = new byte[nBlk][], eBlks = new byte[nBlk][];
    int off = 0;
    for (int i = 0; i < nBlk; i++) {
      int dl = (i < g1) ? d1 : d2;
      dBlks[i] = Arrays.copyOfRange(dataBytes, off, off + dl); off += dl;
      byte[] cw = ReedSolomon.encode(dBlks[i], ecLen);
      eBlks[i] = Arrays.copyOfRange(cw, dl, dl + ecLen);
    }
    int maxD = Math.max(d1, d2);
    byte[] stream = new byte[totalData + nBlk * ecLen]; int sp = 0;
    for (int i = 0; i < maxD; i++) for (int b = 0; b < nBlk; b++) if (i < dBlks[b].length) stream[sp++] = dBlks[b][i];
    for (int i = 0; i < ecLen; i++) for (int b = 0; b < nBlk; b++) stream[sp++] = eBlks[b][i];
    int s = 17 + 4 * ver;
    boolean[][] fn = new boolean[s][s], base = new boolean[s][s];
    drawFinder(base, fn, 0, 0, s); drawFinder(base, fn, 0, s - 7, s); drawFinder(base, fn, s - 7, 0, s);
    for (int i = 8; i < s - 8; i++) { fn[6][i] = fn[i][6] = true; base[6][i] = base[i][6] = (i % 2 == 0); }
    int[] ac = alignCoords(ver);
    for (int r : ac) for (int c : ac) {
      if ((r < 9 && c < 9) || (r < 9 && c > s - 10) || (r > s - 10 && c < 9)) continue;
      for (int dr = -2; dr <= 2; dr++) for (int dc = -2; dc <= 2; dc++) {
        fn[r + dr][c + dc] = true;
        base[r + dr][c + dc] = (Math.max(Math.abs(dr), Math.abs(dc)) != 1);
      }
    }
    for (int i = 0; i <= 8; i++) { fn[8][i] = fn[i][8] = true; }
    for (int i = s - 8; i < s; i++) { fn[8][i] = fn[i][8] = true; }
    base[s - 8][8] = true;
    if (ver >= 7) {
      int rem = ver << 12;
      for (int i = 17; i >= 12; i--) if (((rem >> i) & 1) != 0) rem ^= (0x1F25 << (i - 12));
      int vBits = (ver << 12) | rem;
      for (int i = 0; i < 18; i++) {
        boolean d = ((vBits >> i) & 1) != 0; int a = i / 3, b = s - 11 + (i % 3);
        fn[a][b] = fn[b][a] = true; base[a][b] = base[b][a] = d;
      }
    }
    int bitIdx = 0, totalBits = stream.length * 8;
    for (int col = s - 1, dir = -1; col > 0; col -= 2) {
      if (col == 6) col--;
      for (int step = 0; step < s; step++) {
        int r = (dir < 0) ? (s - 1 - step) : step;
        for (int dx = 0; dx < 2; dx++) {
          int c = col - dx;
          if (!fn[r][c]) {
            boolean dark = false;
            if (bitIdx < totalBits) dark = (((stream[bitIdx >> 3] & 0xFF) >> (7 - (bitIdx & 7))) & 1) != 0;
            base[r][c] = dark; bitIdx++;
          }
        }
      }
      dir = -dir;
    }
    boolean[][] best = null; int bestPen = Integer.MAX_VALUE;
    for (int m = 0; m < 8; m++) {
      boolean[][] cand = new boolean[s][s];
      for (int r = 0; r < s; r++) for (int c = 0; c < s; c++) cand[r][c] = fn[r][c] ? base[r][c] : (base[r][c] ^ maskBit(m, r, c));
      writeFormat(cand, s, m);
      int pen = penalty(cand, s);
      if (pen < bestPen) { bestPen = pen; best = cand; }
    }
    return new Result(best, ver, s, alnum ? "ALNUM" : "BYTE");
  }
  private static void drawFinder(boolean[][] b, boolean[][] fn, int r0, int c0, int s) {
    for (int dr = -1; dr <= 7; dr++) for (int dc = -1; dc <= 7; dc++) {
      int r = r0 + dr, c = c0 + dc;
      if (r < 0 || c < 0 || r >= s || c >= s) continue;
      fn[r][c] = true;
      if (dr >= 0 && dr <= 6 && dc >= 0 && dc <= 6) {
        int d = Math.max(Math.abs(dr - 3), Math.abs(dc - 3));
        b[r][c] = (d != 2);
      } else b[r][c] = false;
    }
  }
  private static boolean maskBit(int m, int r, int c) {
    switch (m) {
      case 0: return ((r + c) & 1) == 0;
      case 1: return (r & 1) == 0;
      case 2: return (c % 3) == 0;
      case 3: return ((r + c) % 3) == 0;
      case 4: return (((r / 2) + (c / 3)) & 1) == 0;
      case 5: return ((r * c) & 1) + ((r * c) % 3) == 0;
      case 6: return ((((r * c) & 1) + ((r * c) % 3)) & 1) == 0;
      default: return ((((r + c) & 1) + ((r * c) % 3)) & 1) == 0;
    }
  }
  private static void writeFormat(boolean[][] m, int s, int mask) {
    int data = (1 << 3) | mask, rem = data << 10;
    for (int i = 14; i >= 10; i--) if (((rem >> i) & 1) != 0) rem ^= (0x537 << (i - 10));
    int fmt = ((data << 10) | rem) ^ 0x5412;
    int[] c1r = {0,1,2,3,4,5,7,8,8,8,8,8,8,8,8}, c1c = {8,8,8,8,8,8,8,8,7,5,4,3,2,1,0};
    for (int i = 0; i < 15; i++) {
      boolean d = ((fmt >> i) & 1) != 0;
      m[c1r[i]][c1c[i]] = d;
      if (i < 8) m[8][s - 1 - i] = d; else m[s - 15 + i][8] = d;
    }
    m[s - 8][8] = true;
  }
  private static int penalty(boolean[][] m, int s) {
    int pen = 0, dark = 0;
    for (int r = 0; r < s; r++) {
      int run = 1;
      for (int c = 0; c < s; c++) {
        if (m[r][c]) dark++;
        if (c > 0) { if (m[r][c] == m[r][c - 1]) run++; else { if (run >= 5) pen += run - 2; run = 1; } }
      }
      if (run >= 5) pen += run - 2;
    }
    for (int c = 0; c < s; c++) {
      int run = 1;
      for (int r = 1; r < s; r++) {
        if (m[r][c] == m[r - 1][c]) run++; else { if (run >= 5) pen += run - 2; run = 1; }
      }
      if (run >= 5) pen += run - 2;
    }
    for (int r = 0; r < s - 1; r++) for (int c = 0; c < s - 1; c++) {
      boolean b = m[r][c]; if (b == m[r][c + 1] && b == m[r + 1][c] && b == m[r + 1][c + 1]) pen += 3;
    }
    pen += Math.abs(dark * 100 / (s * s) - 50) / 5 * 10;
    return pen;
  }
  public static Bitmap toBitmap(Result qr, int targetPx) {
    int quiet = 4, total = qr.size + quiet * 2;
    int scale = Math.max(2, targetPx / total);
    int dim = total * scale;
    int[] px = new int[dim * dim];
    Arrays.fill(px, 0xFFFFFFFF);
    for (int r = 0; r < qr.size; r++) for (int c = 0; c < qr.size; c++) {
      if (!qr.mod[r][c]) continue;
      int y0 = (r + quiet) * scale, x0 = (c + quiet) * scale;
      for (int dy = 0; dy < scale; dy++) {
        int row = (y0 + dy) * dim + x0;
        for (int dx = 0; dx < scale; dx++) px[row + dx] = 0xFF000000;
      }
    }
    Bitmap bmp = Bitmap.createBitmap(dim, dim, Bitmap.Config.ARGB_8888);
    bmp.setPixels(px, 0, dim, 0, 0, dim, dim);
    return bmp;
  }
}
