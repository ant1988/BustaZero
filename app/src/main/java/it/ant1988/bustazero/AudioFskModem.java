package it.ant1988.bustazero;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
public class AudioFskModem {
  public interface Listener {
    void onSignal(int pct, boolean lock, int toneHz);
    void onStatus(String msg);
    void onPacket(byte[] pkt, int rsCorrected);
    void onTxDone();
  }
  public static class WavDecodeResult {
    public byte[] pkt;
    public int corrected = -1;
    public String mode = "";
    public String error = "";
  }
  private static final int SR = 44100;
  private static final double F0 = 1200.0;
  private static final double F1 = 2200.0;
  private static final double C0 = 2.0 * Math.cos(2.0 * Math.PI * F0 / SR);
  private static final double C1 = 2.0 * Math.cos(2.0 * Math.PI * F1 / SR);
  private volatile boolean listening = false;
  private volatile boolean transmitting = false;
  private volatile boolean slowMode = false;
  public boolean isListening() { return listening; }
  public boolean isTransmitting() { return transmitting; }
  public boolean isSlowMode() { return slowMode; }
  public void setSlowMode(boolean slow) { slowMode = slow; }
  public void stopAll() { listening = false; transmitting = false; }
  public void stopListening() { listening = false; }
  public static short[] buildPcm(byte[] pkt, boolean slow) {
    int spb = slow ? 1408 : 704;
    byte[] body = new byte[pkt.length + 3];
    body[0] = (byte) pkt.length;
    System.arraycopy(pkt, 0, body, 1, pkt.length);
    int crc = BustaCrypto.crc16(body, 0, pkt.length + 1);
    body[pkt.length + 1] = (byte) ((crc >> 8) & 0xFF);
    body[pkt.length + 2] = (byte) (crc & 0xFF);
    byte[] rs = ReedSolomon.encodeInterleaved(body);
    byte[] frame = new byte[5 + rs.length];
    frame[0] = 0x55; frame[1] = (byte) 0xA4;
    frame[2] = (byte) pkt.length; frame[3] = (byte) pkt.length; frame[4] = (byte) pkt.length;
    System.arraycopy(rs, 0, frame, 5, rs.length);
    int lead = 22050, trail = 7938;
    short[] pcm = new short[lead + frame.length * 10 * spb + trail];
    double phase = 0.0; int idx = 0;
    for (int i = 0; i < lead; i++) { pcm[idx++] = (short)(Math.sin(phase) * 26000); phase += 2.0 * Math.PI * F1 / SR; }
    for (byte fb : frame) {
      int v = fb & 0xFF;
      int[] bits = new int[10];
      bits[0] = 0;
      for (int b = 0; b < 8; b++) bits[b + 1] = (v >> b) & 1;
      bits[9] = 1;
      for (int bit : bits) {
        double step = 2.0 * Math.PI * (bit == 1 ? F1 : F0) / SR;
        for (int s = 0; s < spb; s++) {
          pcm[idx++] = (short)(Math.sin(phase) * 26000);
          phase += step;
          if (phase > 6.283185307179586) phase -= 6.283185307179586;
        }
      }
    }
    for (int i = 0; i < trail; i++) { pcm[idx++] = (short)(Math.sin(phase) * 26000); phase += 2.0 * Math.PI * F1 / SR; }
    return pcm;
  }
  private static void putIntLE(byte[] b, int o, int v) { b[o]=(byte)(v&0xFF); b[o+1]=(byte)((v>>8)&0xFF); b[o+2]=(byte)((v>>16)&0xFF); b[o+3]=(byte)((v>>24)&0xFF); }
  private static void putShortLE(byte[] b, int o, int v) { b[o]=(byte)(v&0xFF); b[o+1]=(byte)((v>>8)&0xFF); }
  private static int u16(byte[] b, int o) { return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8); }
  private static int u32(byte[] b, int o) { return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8) | ((b[o + 2] & 0xFF) << 16) | ((b[o + 3] & 0xFF) << 24); }
  public static byte[] encodeWav(byte[] pkt, boolean slow) {
    short[] pcm = buildPcm(pkt, slow);
    int dataLen = pcm.length * 2;
    byte[] w = new byte[44 + dataLen];
    w[0]=82; w[1]=73; w[2]=70; w[3]=70; putIntLE(w, 4, 36 + dataLen);
    w[8]=87; w[9]=65; w[10]=86; w[11]=69;
    w[12]=102; w[13]=109; w[14]=116; w[15]=32; putIntLE(w, 16, 16);
    putShortLE(w, 20, 1); putShortLE(w, 22, 1); putIntLE(w, 24, SR); putIntLE(w, 28, SR * 2); putShortLE(w, 32, 2); putShortLE(w, 34, 16);
    w[36]=100; w[37]=97; w[38]=116; w[39]=97; putIntLE(w, 40, dataLen);
    int p = 44;
    for (short s : pcm) { w[p++] = (byte)(s & 0xFF); w[p++] = (byte)((s >> 8) & 0xFF); }
    return w;
  }
  public void transmitAsync(final byte[] pkt, final Listener cb) {
    if (transmitting) return;
    transmitting = true;
    final boolean slow = slowMode;
    new Thread(() -> {
      AudioTrack at = null;
      try {
        short[] pcm = buildPcm(pkt, slow);
        int minBuf = AudioTrack.getMinBufferSize(SR, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
        at = new AudioTrack.Builder()
          .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
          .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(SR).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
          .setBufferSizeInBytes(Math.max(minBuf, 8192))
          .setTransferMode(AudioTrack.MODE_STREAM).build();
        at.play();
        cb.onStatus("TX FSK " + (slow ? "31b" : "63b") + " RS " + pkt.length + "B (" + String.format("%.1f", pcm.length / (double) SR) + "s)...");
        for (int off = 0; off < pcm.length && transmitting; off += 4096) {
          at.write(pcm, off, Math.min(4096, pcm.length - off));
        }
      } catch (Exception e) {
        cb.onStatus(BustaStore.tr("Errore TX: ","TX error: ") + e.getMessage());
      } finally {
        if (at != null) { try { at.stop(); at.release(); } catch (Exception ignored) {} }
        transmitting = false;
        cb.onTxDone();
      }
    }).start();
  }
  private static double goertzel(short[] ring, int pos, int win, double coeff) {
    double s0, s1 = 0, s2 = 0;
    for (int i = 0; i < win; i++) {
      double x = ring[(pos + i) % win] / 32768.0;
      s0 = x + coeff * s1 - s2;
      s2 = s1; s1 = s0;
    }
    return s1 * s1 + s2 * s2 - coeff * s1 * s2;
  }
  private static class Demod {
    final int step, win, lvMod;
    final double scale;
    final short[] ring;
    int rPos = 0, uState = 0, ticks = 0, bitIdx = 0, curByte = 0, prevBit = 0, lvCnt = 0;
    int fState = 0, fLen = 0, fIdx = 0, hdrIdx = 0, sil = 0;
    final int[] hdr = new int[3];
    byte[] fBuf = null;
    Demod(boolean slow) {
      step = slow ? 176 : 88; win = slow ? 704 : 352; lvMod = slow ? 3 : 6; scale = slow ? 0.25 : 1.0;
      ring = new short[win];
    }
    void processStep(short[] chunk, int off, Listener cb) {
      for (int i = 0; i < step; i++) { ring[rPos] = chunk[off + i]; rPos = (rPos + 1) % win; }
      double e0 = goertzel(ring, rPos, win, C0) * scale;
      double e1 = goertzel(ring, rPos, win, C1) * scale;
      double tot = e0 + e1;
      boolean sig = tot > 0.35;
      int bit = (e1 >= e0) ? 1 : 0;
      if (++lvCnt >= lvMod) { lvCnt = 0; if (cb != null) cb.onSignal(Math.min(100, (int)(Math.sqrt(tot) * 2.0)), sig, bit == 1 ? 2200 : 1200); }
      if (sig) { sil = 0; } else if (fState > 0 && ++sil > 40) { fState = 0; sil = 0; }
      if (uState == 0) {
        if (sig && prevBit == 1 && bit == 0) { uState = 1; ticks = 4; }
      } else if (uState == 1) {
        if (--ticks == 0) { if (bit == 0) { uState = 2; ticks = 8; bitIdx = 0; curByte = 0; } else { uState = 0; } }
      } else if (uState == 2) {
        if (--ticks == 0) {
          curByte |= (bit << bitIdx);
          if (++bitIdx == 8) { uState = 3; ticks = 8; } else { ticks = 8; }
        }
      } else if (uState == 3) {
        if (--ticks == 0) {
          uState = 0;
          if (bit == 1 || fState >= 2) {
            int b = curByte & 0xFF;
            if (fState == 0) { if (b == 0x55) fState = 1; }
            else if (fState == 1) {
              if (b == 0xA3) { fState = 2; if (cb != null) cb.onStatus(BustaStore.tr("Sync FSK v0.2 agganciato...","FSK v0.2 sync locked...")); }
              else if (b == 0xA4) { fState = 4; hdrIdx = 0; if (cb != null) cb.onStatus(BustaStore.tr("Sync FSK RS agganciato...","FSK RS sync locked...")); }
              else if (b != 0x55) fState = 0;
            } else if (fState == 2) {
              if (b >= 34 && b <= 250) { fLen = b; fBuf = new byte[fLen + 3]; fBuf[0] = (byte) b; fIdx = 1; fState = 3; }
              else fState = 0;
            } else if (fState == 3) {
              fBuf[fIdx++] = (byte) b;
              if (fIdx == fLen + 3) {
                int got = ((fBuf[fLen + 1] & 0xFF) << 8) | (fBuf[fLen + 2] & 0xFF);
                int exp = BustaCrypto.crc16(fBuf, 0, fLen + 1);
                if (got == exp) { if (cb != null) cb.onPacket(Arrays.copyOfRange(fBuf, 1, fLen + 1), -1); }
                else if (cb != null) cb.onStatus(BustaStore.tr("CRC errato (","Bad CRC (") + fLen + BustaStore.tr("B) - riprova","B) - retry"));
                fState = 0;
              }
            } else if (fState == 4) {
              hdr[hdrIdx++] = b;
              if (hdrIdx == 3) {
                int l0 = hdr[0], l1 = hdr[1], l2 = hdr[2];
                int maj = (l0 == l1 || l0 == l2) ? l0 : (l1 == l2 ? l1 : -1);
                if (maj >= 34 && maj <= 250) { fLen = maj; fBuf = new byte[fLen + 35]; fIdx = 0; fState = 5; }
                else { if (cb != null) cb.onStatus(BustaStore.tr("Header RS corrotto - riprova","Corrupted RS header - retry")); fState = 0; }
              }
            } else if (fState == 5) {
              fBuf[fIdx++] = (byte) b;
              if (fIdx == fBuf.length) {
                int dataLen = fLen + 3;
                byte[] out = new byte[dataLen];
                int corr = ReedSolomon.decodeInterleaved(fBuf, dataLen, out);
                if (corr >= 0 && (out[0] & 0xFF) == fLen) {
                  int got = ((out[fLen + 1] & 0xFF) << 8) | (out[fLen + 2] & 0xFF);
                  int exp = BustaCrypto.crc16(out, 0, fLen + 1);
                  if (got == exp) {
                    if (cb != null) {
                      cb.onStatus(corr > 0 ? ("RX RS OK (" + corr + BustaStore.tr("/16B corretti)","/16B fixed)")) : BustaStore.tr("RX RS OK (0/16 errori)","RX RS OK (0/16 errors)"));
                      cb.onPacket(Arrays.copyOfRange(out, 1, fLen + 1), corr);
                    }
                  } else if (cb != null) cb.onStatus(BustaStore.tr("CRC errato dopo RS (","Bad CRC after RS (") + fLen + "B)");
                } else if (cb != null) cb.onStatus(BustaStore.tr("Troppi errori RS (","Too many RS errors (") + fLen + "B)");
                fState = 0;
              }
            }
          }
        }
      }
      prevBit = sig ? bit : 0;
    }
  }
  private static WavDecodeResult tryDemod(short[] pcm, boolean slow) {
    final WavDecodeResult res = new WavDecodeResult();
    res.mode = slow ? "31b" : "63b";
    Demod d = new Demod(slow);
    Listener l = new Listener() {
      public void onSignal(int p, boolean k, int h) {}
      public void onStatus(String m) { if (res.pkt == null) res.error = m; }
      public void onPacket(byte[] pkt, int c) { res.pkt = pkt; res.corrected = c; res.error = ""; }
      public void onTxDone() {}
    };
    for (int off = 0; off + d.step <= pcm.length && res.pkt == null; off += d.step) d.processStep(pcm, off, l);
    return res;
  }
  public static WavDecodeResult decodeWav(byte[] wav) {
    WavDecodeResult err = new WavDecodeResult();
    if (wav == null || wav.length < 44 || wav[0]!=82 || wav[1]!=73 || wav[2]!=70 || wav[3]!=70 || wav[8]!=87 || wav[9]!=65 || wav[10]!=86 || wav[11]!=69) {
      err.error = BustaStore.tr("File WAV PCM non valido","Invalid PCM WAV file"); return err;
    }
    int pos = 12, fmt = 0, ch = 0, sr = 0, bps = 0, dOff = -1, dLen = 0;
    while (pos + 8 <= wav.length) {
      String id = new String(wav, pos, 4, StandardCharsets.US_ASCII);
      int sz = u32(wav, pos + 4);
      if (sz < 0 || pos + 8 + sz > wav.length) sz = Math.max(0, wav.length - pos - 8);
      if ("fmt ".equals(id) && sz >= 16) { fmt = u16(wav, pos + 8); ch = u16(wav, pos + 10); sr = u32(wav, pos + 12); bps = u16(wav, pos + 22); }
      else if ("data".equals(id)) { dOff = pos + 8; dLen = sz; break; }
      pos += 8 + sz + (sz & 1);
    }
    if (fmt != 1 || ch < 1 || sr < 8000 || (bps != 8 && bps != 16) || dOff < 0 || dLen <= 0) {
      err.error = BustaStore.tr("WAV non supportato (serve PCM 8/16-bit)","Unsupported WAV (needs 8/16-bit PCM)"); return err;
    }
    int bpsBytes = bps / 8, fb = ch * bpsBytes, frames = dLen / fb;
    short[] src = new short[frames];
    for (int i = 0; i < frames; i++) {
      int sum = 0, base = dOff + i * fb;
      for (int c = 0; c < ch; c++) {
        int o = base + c * bpsBytes;
        sum += (bps == 16) ? (short)((wav[o] & 0xFF) | ((wav[o + 1] & 0xFF) << 8)) : (((wav[o] & 0xFF) - 128) << 8);
      }
      src[i] = (short)(sum / ch);
    }
    short[] pcm = src;
    if (sr != SR) {
      int outLen = (int)((long) frames * SR / sr);
      pcm = new short[outLen];
      for (int i = 0; i < outLen; i++) {
        double si = (double) i * sr / SR; int i0 = (int) si, i1 = Math.min(frames - 1, i0 + 1); double f = si - i0;
        pcm[i] = (short)(src[i0] * (1.0 - f) + src[i1] * f);
      }
    }
    WavDecodeResult r63 = tryDemod(pcm, false);
    if (r63.pkt != null) return r63;
    WavDecodeResult r31 = tryDemod(pcm, true);
    if (r31.pkt != null) return r31;
    err.error = !r31.error.isEmpty() ? r31.error : (!r63.error.isEmpty() ? r63.error : BustaStore.tr("Nessuna busta FSK trovata nel WAV","No FSK envelope found in WAV"));
    return err;
  }
  public void startListening(final Listener cb) {
    if (listening) return;
    listening = true;
    final boolean slow = slowMode;
    new Thread(() -> {
      AudioRecord ar = null;
      try {
        Demod demod = new Demod(slow);
        int minBuf = AudioRecord.getMinBufferSize(SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        ar = new AudioRecord(MediaRecorder.AudioSource.MIC, SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(minBuf * 2, 8192));
        if (ar.getState() != AudioRecord.STATE_INITIALIZED) { cb.onStatus(BustaStore.tr("Microfono non disponibile","Microphone unavailable")); listening = false; return; }
        ar.startRecording();
        cb.onStatus(BustaStore.tr("In ascolto FSK ","Listening FSK ") + (slow ? "31b" : "63b") + " (RS-FEC + v0.2)...");
        short[] chunk = new short[demod.step];
        while (listening) {
          int n = ar.read(chunk, 0, demod.step);
          if (n == demod.step) demod.processStep(chunk, 0, cb);
        }
      } catch (Exception e) {
        cb.onStatus(BustaStore.tr("Errore RX: ","RX error: ") + e.getMessage());
      } finally {
        if (ar != null) { try { ar.stop(); ar.release(); } catch (Exception ignored) {} }
        listening = false;
        cb.onSignal(0, false, 0);
        cb.onStatus(BustaStore.tr("Ascolto fermo","Listening stopped"));
      }
    }).start();
  }
}
