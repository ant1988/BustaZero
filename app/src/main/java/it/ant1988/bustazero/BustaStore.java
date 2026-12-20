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
  public static final int MAX_RELAYS = 50;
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
    public boolean blindRelay = true;
    public int defaultTtlHours = 8;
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
  private static SharedPreferences sp(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }
  public static boolean isSetupDone(Context c) { return sp(c).getBoolean("setup", false); }
  public static boolean isWiped(Context c) { return sp(c).getBoolean("wiped", false); }
  public static String now() { return new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date()); }
  public static void setup(Context c, String uPin, String pPin, String pass) throws Exception {
    byte[] salt = BustaCrypto.randomBytes(16);
    byte[] vKey = BustaCrypto.randomBytes(32);
    String uh = BustaCrypto.hashPin(uPin, salt);
    String ph = BustaCrypto.hashPin(pPin, salt);
    sp(c).edit().putBoolean("setup", true).putBoolean("wiped", false).putString("salt", BustaCrypto.toHex(salt)).putString("uh", uh).putString("ph", ph).putString("vk", BustaCrypto.toHex(vKey)).commit();
    Vault v = new Vault(); v.upsertKey("Principale", pass, true);
    saveVault(c, v);
  }
  public static void updatePins(Context c, String uPin, String pPin) throws Exception {
    String sh = sp(c).getString("salt", null);
    byte[] salt = (sh == null) ? BustaCrypto.randomBytes(16) : BustaCrypto.fromHex(sh);
    SharedPreferences.Editor ed = sp(c).edit().putString("salt", BustaCrypto.toHex(salt));
    if (uPin != null && !uPin.isEmpty()) ed.putString("uh", BustaCrypto.hashPin(uPin, salt));
    if (pPin != null && !pPin.isEmpty()) ed.putString("ph", BustaCrypto.hashPin(pPin, salt));
    ed.commit();
  }
  public static boolean checkUnlockPin(Context c, String pin) {
    if (pin == null || pin.length() < 4 || isWiped(c) || !isSetupDone(c)) return false;
    try { return BustaCrypto.eqHex(BustaCrypto.hashPin(pin, BustaCrypto.fromHex(sp(c).getString("salt", ""))), sp(c).getString("uh", "")); }
    catch (Exception e) { return false; }
  }
  public static boolean checkPanicPin(Context c, String pin) {
    if (pin == null || pin.length() < 4 || isWiped(c) || !isSetupDone(c)) return false;
    try { return BustaCrypto.eqHex(BustaCrypto.hashPin(pin, BustaCrypto.fromHex(sp(c).getString("salt", ""))), sp(c).getString("ph", "")); }
    catch (Exception e) { return false; }
  }
  public static int purgeExpiredRelays(Vault v) {
    long nowMs = System.currentTimeMillis();
    int removed = 0;
    Iterator<Entry> it = v.entries.iterator();
    while (it.hasNext()) {
      Entry e = it.next();
      if ("RELAY".equals(e.status) && e.createdMs > 0) {
        long ttlMs = (long) Math.max(1, e.ttlHours) * 3600_000L;
        if (nowMs - e.createdMs > ttlMs) { it.remove(); removed++; }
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
  public static Vault loadVault(Context c) {
    Vault v = new Vault();
    String vk = sp(c).getString("vk", null);
    File f = new File(c.getFilesDir(), VAULT);
    if (vk == null || !f.exists()) return v;
    try (FileInputStream fis = new FileInputStream(f)) {
      byte[] enc = new byte[(int) f.length()];
      int n = fis.read(enc);
      if (n <= 12) return v;
      byte[] dec = BustaCrypto.decryptBlob(enc, BustaCrypto.fromHex(vk));
      JSONObject root = new JSONObject(new String(dec, StandardCharsets.UTF_8));
      v.pass = root.optString("pass", "");
      v.activeKeyName = root.optString("activeKey", "Principale");
      v.blindRelay = root.optBoolean("blindRelay", true);
      v.defaultTtlHours = Math.max(1, root.optInt("ttlHours", 8));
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
      if (purgeExpiredRelays(v) > 0) saveVault(c, v);
    } catch (Exception ignored) {}
    return v;
  }
  public static void saveVault(Context c, Vault v) {
    String vk = sp(c).getString("vk", null);
    if (vk == null) return;
    try {
      v.getActivePass();
      JSONObject root = new JSONObject();
      root.put("pass", v.pass);
      root.put("activeKey", v.activeKeyName);
      root.put("blindRelay", v.blindRelay);
      root.put("ttlHours", v.defaultTtlHours);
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
      byte[] enc = BustaCrypto.encryptBlob(root.toString().getBytes(StandardCharsets.UTF_8), BustaCrypto.fromHex(vk));
      File tmp = new File(c.getFilesDir(), VAULT + ".tmp");
      try (FileOutputStream fos = new FileOutputStream(tmp)) { fos.write(enc); fos.flush(); }
      tmp.renameTo(new File(c.getFilesDir(), VAULT));
    } catch (Exception ignored) {}
  }
  private static void shred(File f) {
    if (f == null || !f.exists()) return;
    try (FileOutputStream fos = new FileOutputStream(f)) { fos.write(BustaCrypto.randomBytes((int) Math.max(128, f.length()))); fos.flush(); } catch (Exception ignored) {}
    f.delete();
  }
  public static void panicWipe(Context c) {
    BustaCrypto.clearCache();
    shred(new File(c.getFilesDir(), VAULT));
    shred(new File(c.getFilesDir(), "buste_queue.json"));
    c.getSharedPreferences("bz_cfg", Context.MODE_PRIVATE).edit().clear().commit();
    byte[] newVk = BustaCrypto.randomBytes(32);
    sp(c).edit().putBoolean("wiped", false).putString("vk", BustaCrypto.toHex(newVk)).commit();
    Vault v = new Vault(); v.upsertKey("Principale", BustaCrypto.genPassphrase(), true);
    saveVault(c, v);
  }
  public static void hardLockWipe(Context c) {
    BustaCrypto.clearCache();
    shred(new File(c.getFilesDir(), VAULT));
    shred(new File(c.getFilesDir(), "buste_queue.json"));
    c.getSharedPreferences("bz_cfg", Context.MODE_PRIVATE).edit().clear().commit();
    sp(c).edit().clear().putBoolean("wiped", true).commit();
  }
}
