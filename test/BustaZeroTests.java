import android.content.Context;
import android.content.SharedPreferences;
import it.ant1988.bustazero.*;
import java.io.*;
import java.nio.file.Files;
import java.security.KeyPair;
import java.util.*;
public class BustaZeroTests {
  static class MemPrefs implements SharedPreferences {
    final Map<String, Object> data = new HashMap<>();
    boolean failNextCommit = false;
    public boolean getBoolean(String k, boolean d) { Object v = data.get(k); return v instanceof Boolean ? (Boolean) v : d; }
    public String getString(String k, String d) { Object v = data.get(k); return v instanceof String ? (String) v : d; }
    public int getInt(String k, int d) { Object v = data.get(k); return v instanceof Integer ? (Integer) v : d; }
    public long getLong(String k, long d) { Object v = data.get(k); return v instanceof Long ? (Long) v : d; }
    public Editor edit() {
      final Map<String, Object> staged = new HashMap<>(data);
      return new Editor() {
        public Editor putBoolean(String k, boolean v) { staged.put(k, v); return this; }
        public Editor putString(String k, String v) { staged.put(k, v); return this; }
        public Editor putInt(String k, int v) { staged.put(k, v); return this; }
        public Editor putLong(String k, long v) { staged.put(k, v); return this; }
        public Editor remove(String k) { staged.remove(k); return this; }
        public Editor clear() { staged.clear(); return this; }
        public boolean commit() { if (failNextCommit) { failNextCommit = false; return false; } data.clear(); data.putAll(staged); return true; }
      };
    }
  }
  static class MemContext extends Context {
    final File dir; final Map<String, MemPrefs> prefs = new HashMap<>();
    MemContext(File d) { dir = d; }
    public File getFilesDir() { return dir; }
    public SharedPreferences getSharedPreferences(String name, int mode) { return prefs.computeIfAbsent(name, k -> new MemPrefs()); }
    MemPrefs cfg() { return (MemPrefs) getSharedPreferences("bz_cfg_v2", MODE_PRIVATE); }
  }
  static void eq(Object a, Object b, String m) { if (!Objects.equals(a, b)) throw new AssertionError(m + " expected=" + a + " actual=" + b); }
  static void check(boolean c, String m) { if (!c) throw new AssertionError(m); }
  static void delTree(File f) { if (f == null || !f.exists()) return; if (f.isDirectory()) { File[] c = f.listFiles(); if (c != null) for (File x : c) delTree(x); } f.delete(); }
  static void testClearDuplicateAndStore() {
    BustaStore.Vault v = new BustaStore.Vault();
    MessageService svc = new MessageService(v, () -> {});
    byte[] pkt = BustaCrypto.packClear("sample", 4);
    eq(MessageService.Status.ACCEPTED, svc.receive(pkt, "MULO:10.0.0.2").status, "first receive");
    eq(MessageService.Status.DUPLICATE, svc.receive(pkt, "BT:Peer").status, "second receive");
    eq(1, v.entries.size(), "store size");
    eq("sample", v.entries.get(0).text, "clear text");
  }
  static void testEncryptedAndObfuscatedRoundTrip() throws Exception {
    BustaStore.Vault va = new BustaStore.Vault(); va.upsertKey("Team", "secret-pass-42", true); va.obfuscatePackets = true;
    BustaStore.Vault vb = new BustaStore.Vault(); vb.upsertKey("Team", "secret-pass-42", true);
    MessageService sa = new MessageService(va, () -> {});
    MessageService sb = new MessageService(vb, () -> {});
    MessageService.SendResult sr = sa.send("ciao bustazero cifrato", "AUTO", false);
    check(sr.ok, "send ok");
    byte[] wire = BustaCrypto.fromHex(sr.entry.hex);
    MessageService.ReceiveResult rr = sb.receive(wire, "MULO:10.0.0.3");
    eq(MessageService.Status.ACCEPTED, rr.status, "rx ok");
    eq("ciao bustazero cifrato", rr.entry.text, "decrypted text");
    eq(MessageService.Status.DUPLICATE, sb.receive(wire, "BT:Peer").status, "dup encrypted");
    eq(1, vb.entries.size(), "single entry");
  }
  static void testUnknownRoomRelayOnAndOff() throws Exception {
    byte[] wire = BustaCrypto.pack("hidden relay msg", "other-room-key-99", 8, true);
    BustaStore.Vault v = new BustaStore.Vault(); v.upsertKey("Principale", "my-local-key-11", true);
    v.blindRelay = false;
    MessageService svc = new MessageService(v, () -> {});
    eq(MessageService.Status.DROPPED_RELAY_OFF, svc.receive(wire, "MULO:10.0.0.4").status, "relay off drop");
    eq(0, v.entries.size(), "empty when relay off");
    v.blindRelay = true;
    MessageService.ReceiveResult rr = svc.receive(wire, "MULO:10.0.0.4");
    eq(MessageService.Status.ACCEPTED, rr.status, "relay on accept");
    eq("RELAY", rr.entry.status, "relay status");
    v.upsertKey("Amico", "other-room-key-99", false);
    eq(1, svc.recheckRelays(), "recheck decrypts relay");
    eq("hidden relay msg", v.entries.get(0).text, "recheck text");
  }
  static void testFailedSaveRollback() {
    BustaStore.Vault v = new BustaStore.Vault(); v.upsertKey("Principale", "key-123456", true);
    MessageService svc = new MessageService(v, () -> { throw new IOException("disk full"); });
    check(!svc.send("draft kept", "AUTO", true).ok, "send fails on io error");
    eq(0, v.entries.size(), "send rolled back");
    byte[] pkt = BustaCrypto.packClear("incoming", 4);
    eq(MessageService.Status.SAVE_FAILED, svc.receive(pkt, "AUTO").status, "rx fails on io error");
    eq(0, v.entries.size(), "rx rolled back");
  }
  static void testEcdhPacketDetected() throws Exception {
    KeyPair kp = EcdhHelper.generateKeyPair();
    byte[] pkt = EcdhHelper.packPub(kp.getPublic(), "Alice", 2);
    BustaStore.Vault v = new BustaStore.Vault();
    MessageService svc = new MessageService(v, () -> {});
    MessageService.ReceiveResult r = svc.receive(pkt, "MULO:10.0.0.5");
    eq(MessageService.Status.ECDH, r.status, "ecdh status");
    eq("Alice", r.ecdhLabel, "ecdh label");
    check(r.ecdhFp != null && !r.ecdhFp.isEmpty(), "ecdh fp");
  }
  static void testVaultWriteAndReadFailures() throws Exception {
    File d1 = Files.createTempDirectory("bz-t1-").toFile();
    try {
      MemContext ctx = new MemContext(d1);
      BustaStore.UnlockResult ur = BustaStore.setup(ctx, "1234", "9999", "4321", "room-secret-key");
      MessageService svc = new MessageService(ur.vault, () -> BustaStore.saveVault(ctx, ur.vault, ur.key, false));
      check(svc.send("first msg", "AUTO", false).ok, "first msg saved");
      File blocker = new File(d1, "buste_vault.bin.tmp"); check(blocker.mkdir(), "mkdir blocker");
      check(!svc.send("second msg", "AUTO", false).ok, "second msg fails with blocker");
      eq(1, ur.vault.entries.size(), "memory matches disk after rollback");
      check(blocker.delete(), "remove blocker");
      BustaStore.UnlockResult reloaded = BustaStore.openWithPin(ctx, "1234", false);
      eq(1, reloaded.vault.entries.size(), "first msg survived");
      eq("first msg", reloaded.vault.entries.get(0).text, "first msg intact");
      check(svc.send("second msg", "AUTO", false).ok, "retry succeeds");
      eq(2, BustaStore.openWithPin(ctx, "1234", false).vault.entries.size(), "stored once on retry");
      for (boolean decoy : new boolean[]{false, true}) {
        File vf = new File(d1, decoy ? "buste_decoy.bin" : "buste_vault.bin");
        byte[] orig = Files.readAllBytes(vf.toPath());
        byte[] half = Arrays.copyOf(orig, orig.length / 2);
        Files.write(vf.toPath(), half);
        boolean threw = false;
        try { BustaStore.openWithPin(ctx, decoy ? "4321" : "1234", decoy); } catch (IOException ex) { threw = true; }
        check(threw, "truncated vault throws (decoy=" + decoy + ")");
        eq((long) half.length, vf.length(), "truncated file untouched");
      }
    } finally { delTree(d1); }
  }
  static void testAtomicPinUpdate() throws Exception {
    File d = Files.createTempDirectory("bz-t2-").toFile();
    try {
      MemContext ctx = new MemContext(d);
      BustaStore.UnlockResult ur = BustaStore.setup(ctx, "1234", "9999", "", "room-secret-key");
      MessageService svc = new MessageService(ur.vault, () -> BustaStore.saveVault(ctx, ur.vault, ur.key, false));
      check(svc.send("pin test msg", "AUTO", false).ok, "saved msg");
      ctx.cfg().failNextCommit = true;
      boolean threw = false;
      try { BustaStore.updatePins(ctx, "5678", "", "", ur.key); } catch (IOException ex) { threw = true; }
      check(threw, "failed commit throws");
      check(BustaStore.checkUnlockPin(ctx, "1234"), "old pin still accepted");
      check(!BustaStore.checkUnlockPin(ctx, "5678"), "new pin not active");
      eq("pin test msg", BustaStore.openWithPin(ctx, "1234", false).vault.entries.get(0).text, "old pin opens vault");
      BustaStore.updatePins(ctx, "5678", "", "", ur.key);
      check(!BustaStore.checkUnlockPin(ctx, "1234"), "old pin rejected after change");
      check(BustaStore.checkUnlockPin(ctx, "5678"), "new pin accepted");
      eq("pin test msg", BustaStore.openWithPin(ctx, "5678", false).vault.entries.get(0).text, "new pin opens vault");
    } finally { delTree(d); }
  }
  static void testTwoPeerExpiryAntiZombie() throws Exception {
    File da = Files.createTempDirectory("bz-pa-").toFile();
    try {
      final long[] clk = { System.currentTimeMillis() };
      MemContext ctxA = new MemContext(da);
      BustaStore.UnlockResult ura = BustaStore.setup(ctxA, "1234", "9999", "", "room-key-123");
      ura.vault.localExpireHours = 1; ura.vault.defaultTtlHours = 4;
      BustaStore.saveVault(ctxA, ura.vault, ura.key, false);
      BustaStore.Vault vb = new BustaStore.Vault(); vb.localExpireHours = 0; vb.defaultTtlHours = 4;
      MessageService sa = new MessageService(ura.vault, new Object(), () -> BustaStore.saveVault(ctxA, ura.vault, ura.key, false), () -> clk[0]);
      MessageService sb = new MessageService(vb, new Object(), () -> {}, () -> clk[0]);
      check(sa.send("hello zombie test", "AUTO", true).ok, "A sends OM");
      for (byte[] p : sa.collectOutgoingPackets().packets) eq(MessageService.Status.ACCEPTED, sb.receive(p, "MULO:10.0.0.1").status, "B gets M");
      for (byte[] p : sb.collectOutgoingPackets().packets) eq(MessageService.Status.DUPLICATE, sa.receive(p, "MULO:10.0.0.2").status, "A dedups M");
      clk[0] += 2L * 3600_000L;
      eq(1, BustaStore.purgeExpired(ura.vault, clk[0]), "A expires M");
      BustaStore.saveVault(ctxA, ura.vault, ura.key, false);
      BustaStore.UnlockResult ura2 = BustaStore.openWithPin(ctxA, "1234", false);
      eq(0, ura2.vault.entries.size(), "A empty after reload");
      MessageService sa2 = new MessageService(ura2.vault, new Object(), () -> BustaStore.saveVault(ctxA, ura2.vault, ura2.key, false), () -> clk[0]);
      for (byte[] p : sb.collectOutgoingPackets().packets) eq(MessageService.Status.EXPIRED_IGNORED, sa2.receive(p, "MULO:10.0.0.2").status, "A blocks zombie M");
      eq(0, ura2.vault.entries.size(), "M did not resurrect");
      byte[] freshSameText = BustaCrypto.packClear("hello zombie test", 4);
      eq(MessageService.Status.ACCEPTED, sa2.receive(freshSameText, "MULO:10.0.0.2").status, "new id same text accepted");
      eq(1, ura2.vault.entries.size(), "new message stored");
    } finally { delTree(da); }
  }
  static void testStageRecoveryMainAndDecoy() throws Exception {
    File d = Files.createTempDirectory("bz-stg-").toFile();
    try {
      MemContext ctx = new MemContext(d);
      File mainF = new File(d, "buste_vault.bin");
      check(mainF.mkdir(), "block main");
      boolean threw = false;
      try { BustaStore.setup(ctx, "1234", "9999", "", "room-key-stg"); } catch (IOException ex) { threw = true; }
      check(threw, "setup move fails when blocked");
      check(new File(d, "buste_vault.bin.stage").isFile(), "main stage preserved");
      check(mainF.delete(), "unblock main");
      BustaStore.UnlockResult ur = BustaStore.openWithPin(ctx, "1234", false);
      check(ur.vault != null && !new File(d, "buste_vault.bin.stage").exists(), "main stage recovered and consumed");
      File decF = new File(d, "buste_decoy.bin");
      check(decF.mkdir(), "block decoy");
      threw = false;
      try { BustaStore.updatePins(ctx, "", "", "4321", ur.key); } catch (IOException ex) { threw = true; }
      check(threw, "decoy move fails when blocked");
      check(new File(d, "buste_decoy.bin.stage").isFile(), "decoy stage preserved");
      check(decF.delete(), "unblock decoy");
      BustaStore.UnlockResult ud = BustaStore.openWithPin(ctx, "4321", true);
      check(ud.vault != null && !new File(d, "buste_decoy.bin.stage").exists(), "decoy stage recovered and consumed");
    } finally { delTree(d); }
  }
  public static void main(String[] args) throws Exception {
    Object[][] tests = {
      {"clear_duplicate_and_store", (Runnable) () -> testClearDuplicateAndStore()},
      {"encrypted_obfuscated_roundtrip", (Runnable) () -> { try { testEncryptedAndObfuscatedRoundTrip(); } catch (Exception e) { throw new RuntimeException(e); } }},
      {"unknown_room_relay_on_off", (Runnable) () -> { try { testUnknownRoomRelayOnAndOff(); } catch (Exception e) { throw new RuntimeException(e); } }},
      {"failed_save_rollback", (Runnable) () -> testFailedSaveRollback()},
      {"ecdh_packet_detected", (Runnable) () -> { try { testEcdhPacketDetected(); } catch (Exception e) { throw new RuntimeException(e); } }},
      {"vault_write_and_read_failures", (Runnable) () -> { try { testVaultWriteAndReadFailures(); } catch (Exception e) { throw new RuntimeException(e); } }},
      {"atomic_pin_update", (Runnable) () -> { try { testAtomicPinUpdate(); } catch (Exception e) { throw new RuntimeException(e); } }},
      {"two_peer_expiry_anti_zombie", (Runnable) () -> { try { testTwoPeerExpiryAntiZombie(); } catch (Exception e) { throw new RuntimeException(e); } }},
      {"stage_recovery_main_and_decoy", (Runnable) () -> { try { testStageRecoveryMainAndDecoy(); } catch (Exception e) { throw new RuntimeException(e); } }}
    };
    int passed = 0;
    for (Object[] t : tests) { ((Runnable) t[1]).run(); passed++; System.out.println("[PASS] " + t[0]); }
    if (passed == 0) throw new AssertionError("Empty test suite");
    System.out.println("TOTAL: " + passed + "/" + tests.length + " passed");
  }
}
