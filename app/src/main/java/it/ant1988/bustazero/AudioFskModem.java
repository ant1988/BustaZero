package it.ant1988.bustazero;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import java.util.Arrays;
public class AudioFskModem {
  public interface Listener {
    void onLevel(int pct);
    void onStatus(String msg);
    void onPacket(byte[] pkt);
    void onTxDone();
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
  public void transmitAsync(final byte[] pkt, final Listener cb) {
    if (transmitting) return;
    transmitting = true;
    final boolean slow = slowMode;
    final int spb = slow ? 1408 : 704;
    new Thread(() -> {
      AudioTrack at = null;
      try {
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
        cb.onStatus("Errore TX: " + e.getMessage());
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
  public void startListening(final Listener cb) {
    if (listening) return;
    listening = true;
    final boolean slow = slowMode;
    final int step = slow ? 176 : 88, win = slow ? 704 : 352, lvMod = slow ? 3 : 6;
    final double scale = slow ? 0.25 : 1.0;
    new Thread(() -> {
      AudioRecord ar = null;
      try {
        int minBuf = AudioRecord.getMinBufferSize(SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        ar = new AudioRecord(MediaRecorder.AudioSource.MIC, SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(minBuf * 2, 8192));
        if (ar.getState() != AudioRecord.STATE_INITIALIZED) { cb.onStatus("Microfono non disponibile"); listening = false; return; }
        ar.startRecording();
        cb.onStatus("In ascolto FSK " + (slow ? "31b" : "63b") + " (RS-FEC + v0.2)...");
        short[] chunk = new short[step], ring = new short[win];
        int rPos = 0, uState = 0, ticks = 0, bitIdx = 0, curByte = 0, prevBit = 0, lvCnt = 0;
        int fState = 0, fLen = 0, fIdx = 0, hdrIdx = 0, sil = 0;
        int[] hdr = new int[3];
        byte[] fBuf = null;
        while (listening) {
          int n = ar.read(chunk, 0, step);
          if (n != step) continue;
          for (int i = 0; i < step; i++) { ring[rPos] = chunk[i]; rPos = (rPos + 1) % win; }
          double e0 = goertzel(ring, rPos, win, C0) * scale;
          double e1 = goertzel(ring, rPos, win, C1) * scale;
          double tot = e0 + e1;
          if (++lvCnt >= lvMod) { lvCnt = 0; cb.onLevel(Math.min(100, (int)(Math.sqrt(tot) * 2.0))); }
          boolean sig = tot > 0.35;
          if (sig) { sil = 0; } else if (fState > 0 && ++sil > 40) { fState = 0; sil = 0; }
          int bit = (e1 >= e0) ? 1 : 0;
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
                  if (b == 0xA3) { fState = 2; cb.onStatus("Sync FSK v0.2 agganciato..."); }
                  else if (b == 0xA4) { fState = 4; hdrIdx = 0; cb.onStatus("Sync FSK RS agganciato..."); }
                  else if (b != 0x55) fState = 0;
                } else if (fState == 2) {
                  if (b >= 34 && b <= 250) { fLen = b; fBuf = new byte[fLen + 3]; fBuf[0] = (byte) b; fIdx = 1; fState = 3; }
                  else fState = 0;
                } else if (fState == 3) {
                  fBuf[fIdx++] = (byte) b;
                  if (fIdx == fLen + 3) {
                    int got = ((fBuf[fLen + 1] & 0xFF) << 8) | (fBuf[fLen + 2] & 0xFF);
                    int exp = BustaCrypto.crc16(fBuf, 0, fLen + 1);
                    if (got == exp) cb.onPacket(Arrays.copyOfRange(fBuf, 1, fLen + 1));
                    else cb.onStatus("CRC errato (" + fLen + "B) - riprova");
                    fState = 0;
                  }
                } else if (fState == 4) {
                  hdr[hdrIdx++] = b;
                  if (hdrIdx == 3) {
                    int l0 = hdr[0], l1 = hdr[1], l2 = hdr[2];
                    int maj = (l0 == l1 || l0 == l2) ? l0 : (l1 == l2 ? l1 : -1);
                    if (maj >= 34 && maj <= 250) { fLen = maj; fBuf = new byte[fLen + 35]; fIdx = 0; fState = 5; }
                    else { cb.onStatus("Header RS corrotto - riprova"); fState = 0; }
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
                        cb.onStatus(corr > 0 ? ("RX RS OK (corretti " + corr + "B)") : "RX RS OK (0 errori)");
                        cb.onPacket(Arrays.copyOfRange(out, 1, fLen + 1));
                      } else cb.onStatus("CRC errato dopo RS (" + fLen + "B) - riprova");
                    } else cb.onStatus("Troppi errori RS (" + fLen + "B) - riprova");
                    fState = 0;
                  }
                }
              }
            }
          }
          prevBit = sig ? bit : 0;
        }
      } catch (Exception e) {
        cb.onStatus("Errore RX: " + e.getMessage());
      } finally {
        if (ar != null) { try { ar.stop(); ar.release(); } catch (Exception ignored) {} }
        listening = false;
        cb.onLevel(0);
        cb.onStatus("Ascolto fermo");
      }
    }).start();
  }
}
