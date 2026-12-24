package it.ant1988.bustazero;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Build;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Iterator;
import java.util.Locale;
import org.json.JSONObject;
public class AppUpdater {
  public static final String REPO_BASE = "https://ant1988.github.io/BustaZero/fdroid/repo";
  public static final String INDEX_URL = REPO_BASE + "/index-v2.json";
  public static final String PKG_ID = "it.ant1988.bustazero";
  public static class ReleaseInfo {
    public final long versionCode, size;
    public final String versionName, apkUrl, sha256, whatsNew;
    public ReleaseInfo(long vc, String vn, String url, String sha, long sz, String wn) {
      versionCode = vc; versionName = vn; apkUrl = url; sha256 = sha; size = sz; whatsNew = wn;
    }
  }
  @SuppressWarnings("deprecation")
  public static long getCurrentVersionCode(Context c) {
    try {
      PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
      return Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : (long) pi.versionCode;
    } catch (Exception e) { return 0L; }
  }
  public static String getCurrentVersionName(Context c) {
    try {
      PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
      return pi.versionName != null ? pi.versionName : "?";
    } catch (Exception e) { return "?"; }
  }
  @SuppressWarnings("deprecation")
  public static void cleanupCache(Context c) {
    try {
      File t = new File(c.getCacheDir(), ApkProvider.FILE_NAME + ".tmp");
      if (t.exists()) t.delete();
      File a = new File(c.getCacheDir(), ApkProvider.FILE_NAME);
      if (a.isFile()) {
        PackageInfo pi = c.getPackageManager().getPackageArchiveInfo(a.getAbsolutePath(), 0);
        long cur = getCurrentVersionCode(c);
        long avc = (pi == null) ? -1L : (Build.VERSION.SDK_INT >= 28 ? pi.getLongVersionCode() : (long) pi.versionCode);
        if (pi == null || !c.getPackageName().equals(pi.packageName) || avc <= cur) a.delete();
      }
    } catch (Throwable ignored) {}
  }
  public static ReleaseInfo fetchLatest(boolean en) throws Exception {
    HttpURLConnection conn = (HttpURLConnection) new URL(INDEX_URL).openConnection();
    conn.setConnectTimeout(12000); conn.setReadTimeout(15000);
    conn.setRequestProperty("User-Agent", "BustaZero-Updater");
    try {
      int code = conn.getResponseCode();
      if (code != 200) throw new IOException("HTTP " + code);
      ByteArrayOutputStream bos = new ByteArrayOutputStream();
      byte[] buf = new byte[4096]; int n, total = 0;
      try (InputStream is = conn.getInputStream()) {
        while ((n = is.read(buf)) > 0) {
          total += n; if (total > 512 * 1024) throw new IOException("Index too large");
          bos.write(buf, 0, n);
        }
      }
      JSONObject root = new JSONObject(new String(bos.toByteArray(), StandardCharsets.UTF_8));
      JSONObject versions = root.getJSONObject("packages").getJSONObject(PKG_ID).getJSONObject("versions");
      ReleaseInfo best = null;
      Iterator<String> it = versions.keys();
      while (it.hasNext()) {
        JSONObject v = versions.getJSONObject(it.next());
        JSONObject man = v.getJSONObject("manifest");
        JSONObject file = v.getJSONObject("file");
        long vc = man.getLong("versionCode");
        String vn = man.optString("versionName", String.valueOf(vc));
        String fname = file.getString("name");
        String sha = file.getString("sha256").toLowerCase(Locale.ROOT);
        long sz = file.optLong("size", 0L);
        if (fname.contains("..") || fname.contains("://") || !fname.endsWith(".apk") || sha.length() != 64) continue;
        String url = fname.startsWith("/") ? (REPO_BASE + fname) : (REPO_BASE + "/" + fname);
        String wn = "";
        JSONObject wnObj = v.optJSONObject("whatsNew");
        if (wnObj != null) {
          wn = wnObj.optString(en ? "en-US" : "it-IT", "");
          if (wn.isEmpty()) wn = wnObj.optString(en ? "it-IT" : "en-US", "");
        }
        if (best == null || vc > best.versionCode) best = new ReleaseInfo(vc, vn, url, sha, sz, wn.trim());
      }
      if (best == null) throw new IOException("No release found");
      return best;
    } finally { conn.disconnect(); }
  }
  public static File downloadAndVerify(Context c, ReleaseInfo info) throws Exception {
    File dst = new File(c.getCacheDir(), ApkProvider.FILE_NAME);
    if (dst.isFile() && info.sha256.equalsIgnoreCase(sha256File(dst))) return dst;
    File tmp = new File(c.getCacheDir(), ApkProvider.FILE_NAME + ".tmp");
    if (tmp.exists()) tmp.delete();
    HttpURLConnection conn = (HttpURLConnection) new URL(info.apkUrl).openConnection();
    conn.setConnectTimeout(15000); conn.setReadTimeout(30000);
    conn.setRequestProperty("User-Agent", "BustaZero-Updater");
    try {
      int code = conn.getResponseCode();
      if (code != 200) throw new IOException("HTTP " + code);
      MessageDigest md = MessageDigest.getInstance("SHA-256");
      byte[] buf = new byte[8192]; long total = 0; int n;
      try (InputStream is = conn.getInputStream(); FileOutputStream fos = new FileOutputStream(tmp)) {
        while ((n = is.read(buf)) > 0) {
          total += n; if (total > 25L * 1024L * 1024L) throw new IOException("APK too large");
          md.update(buf, 0, n); fos.write(buf, 0, n);
        }
        fos.flush();
      }
      if (!toHex(md.digest()).equalsIgnoreCase(info.sha256)) { tmp.delete(); throw new IOException("SHA-256 mismatch"); }
      if (dst.exists()) dst.delete();
      if (!tmp.renameTo(dst)) { tmp.delete(); throw new IOException("Rename failed"); }
      return dst;
    } catch (Exception ex) { if (tmp.exists()) tmp.delete(); throw ex; } finally { conn.disconnect(); }
  }
  private static String sha256File(File f) throws Exception {
    MessageDigest md = MessageDigest.getInstance("SHA-256");
    byte[] buf = new byte[8192]; int n;
    try (FileInputStream fis = new FileInputStream(f)) { while ((n = fis.read(buf)) > 0) md.update(buf, 0, n); }
    return toHex(md.digest());
  }
  private static String toHex(byte[] b) {
    char[] h = "0123456789abcdef".toCharArray(); char[] out = new char[b.length * 2];
    for (int i = 0; i < b.length; i++) { int v = b[i] & 0xFF; out[i * 2] = h[v >>> 4]; out[i * 2 + 1] = h[v & 0x0F]; }
    return new String(out);
  }
}
