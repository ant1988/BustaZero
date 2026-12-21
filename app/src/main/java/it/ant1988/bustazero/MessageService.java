package it.ant1988.bustazero;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.*;
public class MessageService {
  public interface Clock { long nowMs(); }
  public interface Saver { void save() throws IOException; }
  public enum Status { ACCEPTED, DUPLICATE, EXPIRED_IGNORED, DROPPED_RELAY_OFF, ECDH, INVALID, SAVE_FAILED }
  public static class SendResult {
    public final boolean ok;
    public final BustaStore.Entry entry;
    public final String error;
    public SendResult(boolean o, BustaStore.Entry e, String err) { ok = o; entry = e; error = err; }
  }
  public static class ReceiveResult {
    public final Status status;
    public final BustaStore.Entry entry;
    public final String id, roomLabel, error, ecdhFp, ecdhLabel;
    public final int wireBytes;
    public final boolean isClear;
    public ReceiveResult(Status st, BustaStore.Entry e, String id, String rm, String err, String fp, String lbl, int wb, boolean clr) {
      status = st; entry = e; this.id = id; roomLabel = rm; error = err; ecdhFp = fp; ecdhLabel = lbl; wireBytes = wb; isClear = clr;
    }
    static ReceiveResult simple(Status st, String id, boolean clr) { return new ReceiveResult(st, null, id, "", "", "", "", 0, clr); }
    static ReceiveResult accepted(BustaStore.Entry e, String rm, int wb, boolean clr) { return new ReceiveResult(Status.ACCEPTED, e, e.id, rm, "", "", "", wb, clr); }
    static ReceiveResult ecdh(String id, String fp, String lbl, int wb) { return new ReceiveResult(Status.ECDH, null, id, "", "", fp, lbl, wb, false); }
    static ReceiveResult invalid(String err) { return new ReceiveResult(Status.INVALID, null, "", "", err, "", "", 0, false); }
    static ReceiveResult saveFailed(String id, String err, boolean clr) { return new ReceiveResult(Status.SAVE_FAILED, null, id, "", err, "", "", 0, clr); }
  }
  public static class CollectResult {
    public final List<byte[]> packets;
    public final boolean purged;
    public CollectResult(List<byte[]> p, boolean pg) { packets = p; purged = pg; }
  }
  private final BustaStore.Vault vault;
  private final Object lock;
  private final Saver saver;
  private final Clock clock;
  public MessageService(BustaStore.Vault v, Saver s) { this(v, new Object(), s, System::currentTimeMillis); }
  public MessageService(BustaStore.Vault v, Object lk, Saver s, Clock clk) { vault = v; lock = lk == null ? new Object() : lk; saver = s; clock = clk == null ? System::currentTimeMillis : clk; }
  private static String fmtTime(long ms) { return new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date(ms)); }
  public static BustaStore.KeyProfile findKeyAndDecrypt(BustaStore.Vault v, byte[] inner, BustaStore.Entry target, boolean wasObf) {
    BustaStore.KeyProfile act = v.getActiveKey();
    List<BustaStore.KeyProfile> order = new ArrayList<>();
    if (act != null) order.add(act);
    for (BustaStore.KeyProfile k : v.keys) if (k != act) order.add(k);
    for (BustaStore.KeyProfile k : order) {
      if (k.pass == null || k.pass.isEmpty()) continue;
      try {
        String pt = BustaCrypto.unpack(inner, k.pass);
        target.text = pt; target.room = k.name;
        boolean z = (inner[0] == (byte) 0xB1);
        target.status = z ? (wasObf ? "RX·ZO" : "RX·Z") : (wasObf ? "RX·O" : "RX OK");
        return k;
      } catch (Exception ignored) {}
    }
    return null;
  }
  public SendResult send(String rawText, String channel, boolean clearMode) {
    String txt = rawText == null ? "" : rawText.trim();
    if (txt.isEmpty()) return new SendResult(false, null, "");
    long now = clock.nowMs();
    try {
      BustaStore.Entry e = new BustaStore.Entry();
      synchronized (lock) {
        byte[] wire;
        if (clearMode) {
          wire = BustaCrypto.packClear(txt, vault.defaultTtlHours);
          e.id = BustaCrypto.packetId(wire); e.text = txt; e.hex = BustaCrypto.toHex(wire);
          e.channel = channel; e.room = "OM-CHIARO"; e.status = "OM·TX";
        } else {
          BustaStore.KeyProfile act = vault.getActiveKey();
          boolean obf = vault.obfuscatePackets;
          wire = BustaCrypto.pack(txt, act.pass, vault.defaultTtlHours, obf);
          byte[] inner = BustaCrypto.deobfuscatePacket(wire);
          boolean z = (inner[0] == (byte) 0xB1);
          e.id = BustaCrypto.packetId(inner); e.text = txt; e.hex = BustaCrypto.toHex(wire);
          e.channel = channel; e.room = act.name;
          e.status = z ? (obf ? "CODA·ZO" : "CODA·Z") : (obf ? "CODA·O" : "CODA");
        }
        e.time = fmtTime(now); e.incoming = false; e.bytes = wire.length;
        e.createdMs = now; e.ttlHours = vault.defaultTtlHours;
        vault.entries.add(e);
        try { if (saver != null) saver.save(); }
        catch (Exception saveEx) { vault.entries.remove(vault.entries.size() - 1); return new SendResult(false, null, saveEx.getMessage()); }
      }
      return new SendResult(true, e, "");
    } catch (Exception ex) { return new SendResult(false, null, ex.getMessage()); }
  }
  public ReceiveResult receive(byte[] wire, String channel) {
    if (wire == null || wire.length < 2) return ReceiveResult.invalid("Empty packet");
    byte[] inner = BustaCrypto.deobfuscatePacket(wire);
    boolean wasObf = (inner != wire);
    String id = BustaCrypto.packetId(inner);
    if (EcdhHelper.isEcdhPacket(inner)) {
      try { EcdhHelper.Packet ep = EcdhHelper.parse(inner); return ReceiveResult.ecdh(id, ep.fp, ep.label, wire.length); }
      catch (Exception ex) { return ReceiveResult.invalid(ex.getMessage()); }
    }
    boolean autoCh = channel != null && (channel.startsWith("MULO") || channel.startsWith("BT"));
    long now = clock.nowMs();
    if (BustaCrypto.isClearPacket(inner)) {
      String pt;
      try { pt = BustaCrypto.unpackClear(inner); }
      catch (Exception ex) { return ReceiveResult.invalid(ex.getMessage()); }
      synchronized (lock) {
        if (autoCh && vault.isExpiredId(id, now)) return ReceiveResult.simple(Status.EXPIRED_IGNORED, id, true);
        for (BustaStore.Entry x : vault.entries) if (id.equals(x.id)) return ReceiveResult.simple(Status.DUPLICATE, id, true);
        BustaStore.Entry e = new BustaStore.Entry();
        e.id = id; e.text = pt; e.hex = BustaCrypto.toHex(inner); e.channel = channel; e.room = "OM-CHIARO"; e.status = "OM·RX";
        e.time = fmtTime(now); e.incoming = true; e.bytes = inner.length; e.createdMs = now;
        e.ttlHours = Math.max(1, inner[1] & 0xFF);
        vault.entries.add(e);
        try { if (saver != null) saver.save(); }
        catch (Exception saveEx) { vault.entries.remove(vault.entries.size() - 1); return ReceiveResult.saveFailed(id, saveEx.getMessage(), true); }
        return ReceiveResult.accepted(e, "OM-CHIARO", inner.length, true);
      }
    }
    synchronized (lock) {
      if (autoCh && vault.isExpiredId(id, now)) return ReceiveResult.simple(Status.EXPIRED_IGNORED, id, false);
      for (BustaStore.Entry x : vault.entries) if (id.equals(x.id)) return ReceiveResult.simple(Status.DUPLICATE, id, false);
      List<BustaStore.Entry> prevEntries = new ArrayList<>(vault.entries);
      LinkedHashMap<String, Long> prevExp = new LinkedHashMap<>(vault.expiredIds);
      BustaStore.Entry e = new BustaStore.Entry();
      e.id = id; e.hex = BustaCrypto.toHex(wire); e.channel = channel; e.time = fmtTime(now);
      e.incoming = true; e.bytes = wire.length; e.createdMs = now;
      e.ttlHours = Math.max(1, inner.length > 1 ? (inner[1] & 0xFF) : 8);
      BustaStore.KeyProfile matched = findKeyAndDecrypt(vault, inner, e, wasObf);
      String roomLabel;
      if (matched != null) { roomLabel = matched.name; vault.entries.add(e); }
      else if (vault.blindRelay) {
        e.text = BustaStore.tr("[Busta cifrata · Mulo cieco DTN · TTL ","[Encrypted envelope · Blind Mulo DTN · TTL ") + e.ttlHours + "h]";
        e.room = "RELAY"; e.status = "RELAY";
        vault.entries.add(e); BustaStore.purgeExpired(vault, now); roomLabel = "RELAY";
      } else { return ReceiveResult.simple(Status.DROPPED_RELAY_OFF, id, false); }
      try { if (saver != null) saver.save(); }
      catch (Exception ex) { vault.entries = prevEntries; vault.expiredIds = prevExp; return ReceiveResult.saveFailed(id, ex.getMessage(), false); }
      return ReceiveResult.accepted(e, roomLabel, wire.length, false);
    }
  }
  public int recheckRelays() {
    int dec = 0;
    synchronized (lock) {
      for (BustaStore.Entry e : vault.entries) {
        if (!"RELAY".equals(e.status)) continue;
        try {
          byte[] wire = BustaCrypto.fromHex(e.hex);
          byte[] inner = BustaCrypto.deobfuscatePacket(wire);
          if (findKeyAndDecrypt(vault, inner, e, inner != wire) != null) dec++;
        } catch (Exception ignored) {}
      }
      if (dec > 0 && saver != null) { try { saver.save(); } catch (Exception ignored) {} }
    }
    return dec;
  }
  public CollectResult collectOutgoingPackets() {
    List<byte[]> out = new ArrayList<>();
    boolean purged = false;
    synchronized (lock) {
      if (BustaStore.purgeExpired(vault, clock.nowMs()) > 0) {
        if (saver != null) { try { saver.save(); purged = true; } catch (Exception ignored) {} } else purged = true;
      }
      for (BustaStore.Entry e : vault.entries) {
        if ("RELAY".equals(e.status) && !vault.blindRelay) continue;
        try { out.add(BustaCrypto.fromHex(e.hex)); } catch (Exception ignored) {}
      }
    }
    return new CollectResult(out, purged);
  }
}
