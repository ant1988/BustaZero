package it.ant1988.bustazero;
import android.content.Context;
import android.content.SharedPreferences;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;
import org.json.JSONArray;
import org.json.JSONObject;
public class BustaStore {
  private static final String PREFS = "bz_cfg_v2";
  private static final String VAULT = "buste_vault.bin";
  private static final String DECOY_VAULT = "buste_decoy.bin";
  public static final int MAX_RELAYS = 50;
  public static final int PIN_ITER = 100000;
  public static final int LEGACY_ITER = 25000;
  public static class KeyProfile {
    public String name, pass;
    public KeyProfile() {}
    public KeyProfile(String n, String p) { name = n; pass = p; }
  }
  public static class Entry {
    public String id, text, hex, channel, status, time, room = "";
    public boolean incoming;
    public int bytes, ttlHours = 8;
    public long createdMs = 0;
  }
  public static class Vault {
    public String pass = "", activeKeyName = "Principale";
    public boolean blindRelay = true, obfuscatePackets = true;
    public int defaultTtlHours = 8, localExpireHours = 0;
    public List<KeyProfile> keys = new ArrayList<>();
    public List<Entry> entries = new ArrayList<>();
    public KeyProfile getActiveKey() {
      for (KeyProfile k : keys) if (k.name.equals(activeKeyName)) return k;
      if (!keys.isEmpty()) { activeKeyName = keys.get(0).name; return keys.get(0); }
      KeyProfile def = new KeyProfile("Principale", pass == null ? "" : pass);
      keys.add(def); activeKeyName = def.name; return def;
    }
    public String getActivePass() { KeyProfile k = getActiveKey(); pass = k.pass; return k.pass; }
    public void upsertKey(String name, String keyPass, boolean activate) {
      String n = name.trim();
      for (KeyProfile k : keys) {
        if (k.name.equalsIgnoreCase(n)) { k.pass = keyPass; if (activate) { activeKeyName = k.name; pass = keyPass; } return; }
      }
      keys.add(new KeyProfile(n, keyPass));
      if (activate) { activeKeyName = n; pass = keyPass; }
    }
    public int countRelays() {
      int c = 0; for (Entry e : entries) if ("RELAY".equals(e.status)) c++; return c;
    }
  }
  public static class UnlockResult {
    public Vault vault;
    public byte[] key;
    public boolean teeBacked;
  }
  private static SharedPreferences sp(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }
  public static boolean isSetupDone(Context c) { return sp(c).getBoolean("setup", false); }
  public static boolean isWiped(Context c) { return sp(c).getBoolean("wiped", false); }
  public static boolean isLegalAccepted(Context c) { return sp(c).getBoolean("legalAck", false); }
  public static void setLegalAccepted(Context c, boolean ok) { sp(c).edit().putBoolean("legalAck", ok).commit(); }
  public static volatile boolean en = false;
  public static String tr(String it, String e) { return en ? e : it; }
  public static String getLang(Context c) { String d = java.util.Locale.getDefault().getLanguage().toLowerCase(java.util.Locale.ROOT).startsWith("it") ? "it" : "en"; String r = sp(c).getString("lang", d); en = "en".equals(r); return r; }
  public static void setLang(Context c, String l) { String v = "en".equals(l) ? "en" : "it"; en = "en".equals(v); sp(c).edit().putString("lang", v).commit(); }
  public static boolean isDefaultClearMode(Context c) { return sp(c).getBoolean("defClear", true); }
  public static void setDefaultClearMode(Context c, boolean on) { sp(c).edit().putBoolean("defClear", on).commit(); }
  public static boolean isLockOnPause(Context c) { return sp(c).getBoolean("lockPause", true); }
  public static void setLockOnPause(Context c, boolean on) { sp(c).edit().putBoolean("lockPause", on).commit(); }
  public static int getAutoLockSec(Context c) { return sp(c).getInt("lockSec", 60); }
  public static void setAutoLockSec(Context c, int sec) { sp(c).edit().putInt("lockSec", Math.max(0, sec)).commit(); }
  public static boolean hasDuressPin(Context c) { String dh = sp(c).getString("dh", ""); return dh != null && !dh.isEmpty(); }
  public static String now() { return new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date()); }
  public static boolean isCooldownActive(Context c) { return System.currentTimeMillis() < sp(c).getLong("lockUntil", 0L); }
  public static void resetPinFails(Context c) { sp(c).edit().putInt("fails", 0).putLong("lockUntil", 0L).commit(); }
  public static void recordPinFail(Context c) {
    int f = sp(c).getInt("fails", 0) + 1;
    long until = 0L;
    if (f >= 5) { int sec = Math.min(60, 5 * (1 << Math.min(4, f - 5))); until = System.currentTimeMillis() + sec * 1000L; }
    sp(c).edit().putInt("fails", f).putLong("lockUntil", until).commit();
  }
  public static String getSecurityBadge(Context c, boolean decoy) {
    boolean tee = sp(c).getBoolean(decoy ? "dtee" : "tee", false);
    int it = sp(c).getInt(decoy ? "dwiter" : "witer", PIN_ITER);
    return (tee ? "TEE+PIN" : "PIN-Wrap") + " " + (it / 1000) + "k";
  }
  private static boolean wrapAndStoreKey(Context c, boolean decoy, String pin, byte[] vaultKey) throws Exception {
    byte[] wsalt = BustaCrypto.randomBytes(16);
    byte[] kek = BustaCrypto.deriveKey(pin, wsalt, PIN_ITER);
    byte[] pinBlob;
    try { pinBlob = BustaCrypto.encryptBlob(vaultKey, kek); } finally { BustaCrypto.wipe(kek); }
    byte[] packed;
    boolean teeOk = false;
    try {
      byte[] tee = SecGuard.teeEncrypt(decoy ? SecGuard.ALIAS_DECOY : SecGuard.ALIAS_MAIN, pinBlob);
      packed = new byte[1 + tee.length]; packed[0] = 0x02;
      System.arraycopy(tee, 0, packed, 1, tee.length);
      teeOk = true;
    } catch (Exception ex) {
      packed = new byte[1 + pinBlob.length]; packed[0] = 0x01;
      System.arraycopy(pinBlob, 0, packed, 1, pinBlob.length);
    } finally { BustaCrypto.wipe(pinBlob); }
    SharedPreferences.Editor ed = sp(c).edit();
    if (!decoy) {
      ed.putString("wvk", BustaCrypto.toHex(packed)).putString("wsalt", BustaCrypto.toHex(wsalt))
        .putInt("witer", PIN_ITER).putBoolean("tee", teeOk).putBoolean("postPanic", false).remove("vk");
    } else {
      ed.putString("wdvk", BustaCrypto.toHex(packed)).putString("dwsalt", BustaCrypto.toHex(wsalt))
        .putInt("dwiter", PIN_ITER).putBoolean("dtee", teeOk).putBoolean("dPostPanic", false).remove("dvk");
    }
    ed.commit();
    return teeOk;
  }
  private static byte[] unwrapStoredKey(Context c, boolean decoy, String pin) throws Exception {
    String wHex = sp(c).getString(decoy ? "wdvk" : "wvk", null);
    String sHex = sp(c).getString(decoy ? "dwsalt" : "wsalt", null);
    int iter = sp(c).getInt(decoy ? "dwiter" : "witer", PIN_ITER);
    if (wHex == null || sHex == null) throw new IllegalStateException(BustaStore.tr("Chiave vault non trovata","Vault key not found"));
    byte[] packed = BustaCrypto.fromHex(wHex);
    if (packed.length < 30) throw new IllegalArgumentException(BustaStore.tr("Chiave vault corrotta","Corrupted vault key"));
    byte mode = packed[0];
    byte[] payload = Arrays.copyOfRange(packed, 1, packed.length);
    byte[] pinBlob = (mode == 0x02) ? SecGuard.teeDecrypt(decoy ? SecGuard.ALIAS_DECOY : SecGuard.ALIAS_MAIN, payload) : payload;
    byte[] kek = BustaCrypto.deriveKey(pin, BustaCrypto.fromHex(sHex), iter);
    try { return BustaCrypto.decryptBlob(pinBlob, kek); }
    finally { BustaCrypto.wipe(kek); BustaCrypto.wipe(pinBlob); }
  }
  public static Vault buildDefaultDecoyVault() {
    Vault dv = new Vault();
    String kp = BustaCrypto.genPassphrase();
    dv.upsertKey(BustaStore.tr("Spesa & Note","Groceries & Notes"), kp, true);
    dv.blindRelay = false;
    String[] notes = {
      BustaStore.tr("Pane, olio EVO, caffe, carta forno, detersivo piatti","Bread, olive oil, coffee, baking paper, dish soap"),
      BustaStore.tr("Ricordarsi revisione auto e controllo pressione gomme","Remember car inspection and tire pressure check"),
      BustaStore.tr("Passare in farmacia prima delle 19:00","Stop by pharmacy before 19:00")
    };
    String[] times = {"09:14:22", "12:40:05", "17:05:48"};
    long base = System.currentTimeMillis() - 7200_000L;
    for (int i = 0; i < notes.length; i++) {
      try {
        byte[] pkt = BustaCrypto.pack(notes[i], kp, 24);
        Entry e = new Entry();
        e.id = BustaCrypto.packetId(pkt); e.text = notes[i]; e.hex = BustaCrypto.toHex(pkt);
        e.channel = "AUTO"; e.room = BustaStore.tr("Spesa & Note","Groceries & Notes"); e.status = (pkt[0] == (byte) 0xB1) ? "CODA·Z" : "CODA";
        e.time = times[i]; e.incoming = false; e.bytes = pkt.length; e.createdMs = base + i * 1800_000L; e.ttlHours = 24;
        dv.entries.add(e);
      } catch (Exception ignored) {}
    }
    return dv;
  }
  public static UnlockResult setup(Context c, String uPin, String pPin, String dPin, String pass) throws Exception {
    SecGuard.deleteKey(SecGuard.ALIAS_MAIN);
    SecGuard.deleteKey(SecGuard.ALIAS_DECOY);
    shred(new File(c.getFilesDir(), VAULT));
    shred(new File(c.getFilesDir(), DECOY_VAULT));
    byte[] salt = BustaCrypto.randomBytes(16);
    byte[] vKey = BustaCrypto.randomBytes(32);
    String uh = BustaCrypto.hashPin(uPin, salt, PIN_ITER);
    String ph = BustaCrypto.hashPin(pPin, salt, PIN_ITER);
    boolean legAck = isLegalAccepted(c); String curLang = getLang(c);
    SharedPreferences.Editor ed = sp(c).edit().clear().putBoolean("legalAck", legAck).putString("lang", curLang)
      .putBoolean("setup", true).putBoolean("wiped", false)
      .putBoolean("lockPause", true).putInt("lockSec", 60)
      .putString("salt", BustaCrypto.toHex(salt))
      .putString("uh", uh).putInt("ui", PIN_ITER)
      .putString("ph", ph).putInt("pi", PIN_ITER);
    if (dPin != null && !dPin.isEmpty()) ed.putString("dh", BustaCrypto.hashPin(dPin, salt, PIN_ITER)).putInt("di", PIN_ITER);
    ed.commit();
    boolean tee = wrapAndStoreKey(c, false, uPin, vKey);
    Vault v = new Vault(); v.upsertKey("Principale", pass, true);
    saveVault(c, v, vKey, false);
    if (dPin != null && !dPin.isEmpty()) {
      byte[] dKey = BustaCrypto.randomBytes(32);
      try { wrapAndStoreKey(c, true, dPin, dKey); saveVault(c, buildDefaultDecoyVault(), dKey, true); }
      finally { BustaCrypto.wipe(dKey); }
    }
    UnlockResult res = new UnlockResult(); res.vault = v; res.key = vKey; res.teeBacked = tee;
    return res;
  }
  public static UnlockResult openWithPin(Context c, String pin, boolean decoy) throws Exception {
    UnlockResult res = new UnlockResult();
    String wKeyPref = decoy ? "wdvk" : "wvk";
    String legPref = decoy ? "dvk" : "vk";
    String ppPref = decoy ? "dPostPanic" : "postPanic";
    String wHex = sp(c).getString(wKeyPref, null);
    String legHex = sp(c).getString(legPref, null);
    boolean postPanic = sp(c).getBoolean(ppPref, false);
    if (postPanic || (wHex == null && legHex == null)) {
      byte[] nk = BustaCrypto.randomBytes(32);
      boolean tee = wrapAndStoreKey(c, decoy, pin, nk);
      Vault v = decoy ? buildDefaultDecoyVault() : new Vault();
      if (!decoy) v.upsertKey("Principale", BustaCrypto.genPassphrase(), true);
      saveVault(c, v, nk, decoy);
      res.vault = v; res.key = nk; res.teeBacked = tee;
      return res;
    }
    if (wHex == null && legHex != null) {
      byte[] vk = BustaCrypto.fromHex(legHex);
      boolean tee = wrapAndStoreKey(c, decoy, pin, vk);
      String sh = sp(c).getString("salt", null);
      if (sh != null) {
        byte[] salt = BustaCrypto.fromHex(sh);
        SharedPreferences.Editor ed = sp(c).edit();
        if (!decoy) { ed.putString("uh", BustaCrypto.hashPin(pin, salt, PIN_ITER)).putInt("ui", PIN_ITER); }
        else { ed.putString("dh", BustaCrypto.hashPin(pin, salt, PIN_ITER)).putInt("di", PIN_ITER); }
        if (!decoy && !hasDuressPin(c)) { ed.remove("dvk"); shred(new File(c.getFilesDir(), DECOY_VAULT)); }
        ed.commit();
      }
      res.key = vk; res.teeBacked = tee;
      res.vault = loadVault(c, vk, decoy);
      return res;
    }
    byte[] vk = unwrapStoredKey(c, decoy, pin);
    res.key = vk; res.teeBacked = sp(c).getBoolean(decoy ? "dtee" : "tee", false);
    res.vault = loadVault(c, vk, decoy);
    return res;
  }
  public static void updatePins(Context c, String uPin, String pPin, String dPin, byte[] currentMainKey) throws Exception {
    String sh = sp(c).getString("salt", null);
    byte[] salt = (sh == null) ? BustaCrypto.randomBytes(16) : BustaCrypto.fromHex(sh);
    boolean hasU = uPin != null && !uPin.isEmpty();
    boolean hasP = pPin != null && !pPin.isEmpty();
    boolean hasD = dPin != null && !dPin.isEmpty();
    if (hasU && ((!hasP && checkPanicPin(c, uPin)) || (!hasD && checkDuressPin(c, uPin)))) throw new IllegalArgumentException(BustaStore.tr("PIN Sblocco uguale a Panico o Civetta","Unlock PIN matches Panic or Decoy"));
    if (hasP && ((!hasU && checkUnlockPin(c, pPin)) || (!hasD && checkDuressPin(c, pPin)))) throw new IllegalArgumentException(BustaStore.tr("PIN Panico uguale a Sblocco o Civetta","Panic PIN matches Unlock or Decoy"));
    if (hasD && ((!hasU && checkUnlockPin(c, dPin)) || (!hasP && checkPanicPin(c, dPin)))) throw new IllegalArgumentException(BustaStore.tr("PIN Civetta uguale a Sblocco o Panico","Decoy PIN matches Unlock or Panic"));
    SharedPreferences.Editor ed = sp(c).edit().putString("salt", BustaCrypto.toHex(salt));
    if (hasU) ed.putString("uh", BustaCrypto.hashPin(uPin, salt, PIN_ITER)).putInt("ui", PIN_ITER);
    if (hasP) ed.putString("ph", BustaCrypto.hashPin(pPin, salt, PIN_ITER)).putInt("pi", PIN_ITER);
    if (hasD) ed.putString("dh", BustaCrypto.hashPin(dPin, salt, PIN_ITER)).putInt("di", PIN_ITER);
    ed.commit();
    if (hasU && currentMainKey != null) wrapAndStoreKey(c, false, uPin, currentMainKey);
    if (hasD) {
      SecGuard.deleteKey(SecGuard.ALIAS_DECOY);
      shred(new File(c.getFilesDir(), DECOY_VAULT));
      byte[] dKey = BustaCrypto.randomBytes(32);
      try { wrapAndStoreKey(c, true, dPin, dKey); saveVault(c, buildDefaultDecoyVault(), dKey, true); }
      finally { BustaCrypto.wipe(dKey); }
    }
  }
  public static void clearDuressPin(Context c) {
    SecGuard.deleteKey(SecGuard.ALIAS_DECOY);
    shred(new File(c.getFilesDir(), DECOY_VAULT));
    sp(c).edit().remove("dh").remove("di").remove("dvk").remove("wdvk").remove("dwsalt").remove("dwiter").remove("dtee").remove("dPostPanic").commit();
  }
  public static boolean checkUnlockPin(Context c, String pin) {
    if (pin == null || pin.length() < 4 || isWiped(c) || !isSetupDone(c)) return false;
    try {
      int it = sp(c).getInt("ui", LEGACY_ITER);
      return BustaCrypto.eqHex(BustaCrypto.hashPin(pin, BustaCrypto.fromHex(sp(c).getString("salt", "")), it), sp(c).getString("uh", ""));
    } catch (Exception e) { return false; }
  }
  public static boolean checkDuressPin(Context c, String pin) {
    if (pin == null || pin.length() < 4 || isWiped(c) || !isSetupDone(c) || !hasDuressPin(c)) return false;
    try {
      int it = sp(c).getInt("di", LEGACY_ITER);
      return BustaCrypto.eqHex(BustaCrypto.hashPin(pin, BustaCrypto.fromHex(sp(c).getString("salt", "")), it), sp(c).getString("dh", ""));
    } catch (Exception e) { return false; }
  }
  public static boolean checkPanicPin(Context c, String pin) {
    if (pin == null || pin.length() < 4 || isWiped(c) || !isSetupDone(c)) return false;
    try {
      int it = sp(c).getInt("pi", LEGACY_ITER);
      return BustaCrypto.eqHex(BustaCrypto.hashPin(pin, BustaCrypto.fromHex(sp(c).getString("salt", "")), it), sp(c).getString("ph", ""));
    } catch (Exception e) { return false; }
  }
  public static int purgeExpired(Vault v) {
    long nowMs = System.currentTimeMillis();
    int removed = 0;
    Iterator<Entry> it = v.entries.iterator();
    while (it.hasNext()) {
      Entry e = it.next();
      if (e.createdMs <= 0) continue;
      if ("RELAY".equals(e.status)) {
        long ttlMs = (long) Math.max(1, e.ttlHours) * 3600_000L;
        if (nowMs - e.createdMs > ttlMs) { it.remove(); removed++; }
      } else if (v.localExpireHours > 0) {
        long locMs = (long) v.localExpireHours * 3600_000L;
        if (nowMs - e.createdMs > locMs) { it.remove(); removed++; }
      }
    }
    int relays = v.countRelays();
    if (relays > MAX_RELAYS) {
      int drop = relays - MAX_RELAYS;
      Iterator<Entry> it2 = v.entries.iterator();
      while (it2.hasNext() && drop > 0) {
        if ("RELAY".equals(it2.next().status)) { it2.remove(); drop--; removed++; }
      }
    }
    return removed;
  }
  public static Vault loadVault(Context c, byte[] vKey, boolean decoy) {
    Vault v = new Vault();
    String fname = decoy ? DECOY_VAULT : VAULT;
    File f = new File(c.getFilesDir(), fname);
    if (vKey == null || !f.exists()) return v;
    try (FileInputStream fis = new FileInputStream(f)) {
      byte[] enc = new byte[(int) f.length()];
      int n = fis.read(enc);
      if (n <= 12) return v;
      byte[] dec = BustaCrypto.decryptBlob(enc, vKey);
      JSONObject root;
      try { root = new JSONObject(new String(dec, StandardCharsets.UTF_8)); } finally { BustaCrypto.wipe(dec); }
      v.pass = root.optString("pass", "");
      v.activeKeyName = root.optString("activeKey", "Principale");
      v.blindRelay = root.optBoolean("blindRelay", !decoy);
      v.obfuscatePackets = root.optBoolean("obf", true);
      v.defaultTtlHours = Math.max(1, root.optInt("ttlHours", 8));
      v.localExpireHours = Math.max(0, root.optInt("localExp", 0));
      JSONArray karr = root.optJSONArray("keys");
      if (karr != null) {
        for (int i = 0; i < karr.length(); i++) {
          JSONObject ko = karr.getJSONObject(i);
          String kn = ko.optString("n", ""), kp = ko.optString("p", "");
          if (!kn.isEmpty() && !kp.isEmpty()) v.keys.add(new KeyProfile(kn, kp));
        }
      }
      if (v.keys.isEmpty() && !v.pass.isEmpty()) v.keys.add(new KeyProfile("Principale", v.pass));
      v.getActivePass();
      JSONArray arr = root.optJSONArray("entries");
      if (arr != null) {
        for (int i = 0; i < arr.length(); i++) {
          JSONObject o = arr.getJSONObject(i);
          Entry e = new Entry();
          e.id = o.optString("id"); e.text = o.optString("text"); e.hex = o.optString("hex");
          e.channel = o.optString("ch"); e.status = o.optString("st"); e.time = o.optString("t");
          e.room = o.optString("rm", "Principale");
          e.incoming = o.optBoolean("in"); e.bytes = o.optInt("b");
          e.createdMs = o.optLong("ts", 0L); e.ttlHours = Math.max(1, o.optInt("ttl", 8));
          v.entries.add(e);
        }
      }
      if (purgeExpired(v) > 0) saveVault(c, v, vKey, decoy);
    } catch (Exception ignored) {}
    return v;
  }
  public static void saveVault(Context c, Vault v, byte[] vKey, boolean decoy) {
    if (vKey == null) return;
    String fname = decoy ? DECOY_VAULT : VAULT;
    try {
      v.getActivePass();
      JSONObject root = new JSONObject();
      root.put("pass", v.pass);
      root.put("activeKey", v.activeKeyName);
      root.put("blindRelay", v.blindRelay);
      root.put("obf", v.obfuscatePackets);
      root.put("ttlHours", v.defaultTtlHours);
      root.put("localExp", v.localExpireHours);
      JSONArray karr = new JSONArray();
      for (KeyProfile k : v.keys) {
        JSONObject ko = new JSONObject(); ko.put("n", k.name); ko.put("p", k.pass); karr.put(ko);
      }
      root.put("keys", karr);
      JSONArray arr = new JSONArray();
      for (Entry e : v.entries) {
        JSONObject o = new JSONObject();
        o.put("id", e.id); o.put("text", e.text); o.put("hex", e.hex);
        o.put("ch", e.channel); o.put("st", e.status); o.put("t", e.time);
        o.put("rm", e.room); o.put("in", e.incoming); o.put("b", e.bytes);
        o.put("ts", e.createdMs); o.put("ttl", e.ttlHours);
        arr.put(o);
      }
      root.put("entries", arr);
      byte[] plain = root.toString().getBytes(StandardCharsets.UTF_8);
      byte[] enc;
      try { enc = BustaCrypto.encryptBlob(plain, vKey); } finally { BustaCrypto.wipe(plain); }
      File tmp = new File(c.getFilesDir(), fname + ".tmp");
      try (FileOutputStream fos = new FileOutputStream(tmp)) { fos.write(enc); fos.flush(); }
      tmp.renameTo(new File(c.getFilesDir(), fname));
    } catch (Exception ignored) {}
  }
  private static void shred(File f) {
    if (f == null || !f.exists()) return;
    try (FileOutputStream fos = new FileOutputStream(f)) { fos.write(BustaCrypto.randomBytes((int) Math.max(128, f.length()))); fos.flush(); } catch (Exception ignored) {}
    f.delete();
  }
  public static void wipeDecoyOnly(Context c) {
    BustaCrypto.clearCache();
    SecGuard.deleteKey(SecGuard.ALIAS_DECOY);
    shred(new File(c.getFilesDir(), DECOY_VAULT));
    sp(c).edit().remove("dvk").remove("wdvk").remove("dwsalt").remove("dwiter").putBoolean("dPostPanic", true).commit();
  }
  public static void panicWipe(Context c) {
    BustaCrypto.clearCache();
    SecGuard.deleteKey(SecGuard.ALIAS_MAIN);
    shred(new File(c.getFilesDir(), VAULT));
    shred(new File(c.getFilesDir(), "buste_queue.json"));
    c.getSharedPreferences("bz_cfg", Context.MODE_PRIVATE).edit().clear().commit();
    sp(c).edit().remove("vk").remove("wvk").remove("wsalt").remove("witer").putBoolean("postPanic", true).putBoolean("wiped", false).commit();
  }
  public static void hardLockWipe(Context c) {
    BustaCrypto.clearCache();
    SecGuard.deleteKey(SecGuard.ALIAS_MAIN);
    SecGuard.deleteKey(SecGuard.ALIAS_DECOY);
    shred(new File(c.getFilesDir(), VAULT));
    shred(new File(c.getFilesDir(), DECOY_VAULT));
    shred(new File(c.getFilesDir(), "buste_queue.json"));
    c.getSharedPreferences("bz_cfg", Context.MODE_PRIVATE).edit().clear().commit();
    sp(c).edit().clear().putBoolean("wiped", true).commit();
  }
}
