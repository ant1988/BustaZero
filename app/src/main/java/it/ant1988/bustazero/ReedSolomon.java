package it.ant1988.bustazero;
import java.util.Arrays;
public class ReedSolomon {
  public static final int NSYM = 16;
  private static final int[] EXP = new int[512];
  private static final int[] LOG = new int[256];
  static {
    int x = 1;
    for (int i = 0; i < 255; i++) { EXP[i] = x; LOG[x] = i; x <<= 1; if ((x & 0x100) != 0) x ^= 0x11D; }
    for (int i = 255; i < 512; i++) EXP[i] = EXP[i - 255];
  }
  private static int mul(int a, int b) { return (a == 0 || b == 0) ? 0 : EXP[LOG[a] + LOG[b]]; }
  private static int div(int a, int b) { if (b == 0) throw new ArithmeticException(); return a == 0 ? 0 : EXP[(LOG[a] + 255 - LOG[b]) % 255]; }
  private static int[] polyMul(int[] p, int[] q) {
    int[] r = new int[p.length + q.length - 1];
    for (int i = 0; i < p.length; i++) for (int j = 0; j < q.length; j++) r[i + j] ^= mul(p[i], q[j]);
    return r;
  }
  private static int polyEval(int[] p, int x) {
    int y = p[0];
    for (int i = 1; i < p.length; i++) y = mul(y, x) ^ p[i];
    return y;
  }
  private static int[] genPoly(int nsym) {
    int[] g = {1};
    for (int i = 0; i < nsym; i++) g = polyMul(g, new int[]{1, EXP[i]});
    return g;
  }
  public static byte[] encode(byte[] data, int nsym) {
    int[] gen = genPoly(nsym), buf = new int[data.length + nsym];
    for (int i = 0; i < data.length; i++) buf[i] = data[i] & 0xFF;
    for (int i = 0; i < data.length; i++) {
      int c = buf[i];
      if (c != 0) for (int j = 1; j < gen.length; j++) buf[i + j] ^= mul(gen[j], c);
    }
    byte[] out = new byte[data.length + nsym];
    System.arraycopy(data, 0, out, 0, data.length);
    for (int i = 0; i < nsym; i++) out[data.length + i] = (byte) buf[data.length + i];
    return out;
  }
  public static int decode(byte[] msg, int nsym) {
    int n = msg.length;
    if (n <= nsym || n > 255) return -1;
    int[] mInt = new int[n], synd = new int[nsym];
    for (int i = 0; i < n; i++) mInt[i] = msg[i] & 0xFF;
    int maxS = 0;
    for (int i = 0; i < nsym; i++) { synd[i] = polyEval(mInt, EXP[i]); maxS |= synd[i]; }
    if (maxS == 0) return 0;
    int[] C = new int[nsym + 1], B = new int[nsym + 1];
    C[0] = 1; B[0] = 1;
    int L = 0, m = 1, b = 1;
    for (int r = 0; r < nsym; r++) {
      int d = synd[r];
      for (int i = 1; i <= L; i++) d ^= mul(C[i], synd[r - i]);
      if (d == 0) { m++; } else {
        int[] T = C.clone();
        int coef = div(d, b);
        for (int i = 0; i <= nsym - m; i++) if (B[i] != 0) C[i + m] ^= mul(coef, B[i]);
        if (2 * L <= r) { L = r + 1 - L; B = T; b = d; m = 1; } else { m++; }
      }
    }
    if (L == 0 || L > nsym / 2) return -1;
    int[] errIdx = new int[L]; int found = 0;
    for (int idx = 0; idx < n; idx++) {
      int p = n - 1 - idx, xInv = EXP[(255 - p) % 255], ev = C[0], xp = xInv;
      for (int k = 1; k <= L; k++) { ev ^= mul(C[k], xp); xp = mul(xp, xInv); }
      if (ev == 0) { if (found >= L) return -1; errIdx[found++] = idx; }
    }
    if (found != L) return -1;
    int[] omega = new int[L];
    for (int i = 0; i < L; i++) {
      int sum = 0;
      for (int j = 0; j <= i; j++) sum ^= mul(C[j], synd[i - j]);
      omega[i] = sum;
    }
    for (int e = 0; e < L; e++) {
      int idx = errIdx[e], p = n - 1 - idx, x = EXP[p], xInv = EXP[(255 - p) % 255], xInv2 = mul(xInv, xInv);
      int num = 0, xp = 1;
      for (int k = 0; k < L; k++) { num ^= mul(omega[k], xp); xp = mul(xp, xInv); }
      int den = 0; xp = 1;
      for (int k = 1; k <= L; k += 2) { den ^= mul(C[k], xp); xp = mul(xp, xInv2); }
      if (den == 0) return -1;
      msg[idx] = (byte) ((msg[idx] & 0xFF) ^ div(mul(x, num), den));
    }
    for (int i = 0; i < n; i++) mInt[i] = msg[i] & 0xFF;
    for (int i = 0; i < nsym; i++) if (polyEval(mInt, EXP[i]) != 0) return -1;
    return L;
  }
  public static byte[] encodeInterleaved(byte[] data) {
    int d0 = (data.length + 1) / 2;
    byte[] cw0 = encode(Arrays.copyOfRange(data, 0, d0), NSYM);
    byte[] cw1 = encode(Arrays.copyOfRange(data, d0, data.length), NSYM);
    byte[] out = new byte[cw0.length + cw1.length];
    int p = 0;
    for (int i = 0; i < cw0.length; i++) { out[p++] = cw0[i]; if (i < cw1.length) out[p++] = cw1[i]; }
    return out;
  }
  public static int decodeInterleaved(byte[] encoded, int dataLen, byte[] outData) {
    int d0 = (dataLen + 1) / 2, d1 = dataLen - d0, n0 = d0 + NSYM, n1 = d1 + NSYM;
    if (encoded.length != n0 + n1 || outData.length != dataLen) return -1;
    byte[] cw0 = new byte[n0], cw1 = new byte[n1];
    int p = 0;
    for (int i = 0; i < n0; i++) { cw0[i] = encoded[p++]; if (i < n1) cw1[i] = encoded[p++]; }
    int c0 = decode(cw0, NSYM); if (c0 < 0) return -1;
    int c1 = decode(cw1, NSYM); if (c1 < 0) return -1;
    System.arraycopy(cw0, 0, outData, 0, d0);
    System.arraycopy(cw1, 0, outData, d0, d1);
    return c0 + c1;
  }
}
