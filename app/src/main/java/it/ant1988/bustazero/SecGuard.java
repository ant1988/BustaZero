package it.ant1988.bustazero;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.Context;
import android.os.Debug;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.view.accessibility.AccessibilityManager;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.List;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
public class SecGuard {
  public static final String ALIAS_MAIN = "bz_hw_wrap_v1";
  public static final String ALIAS_DECOY = "bz_hw_decoy_v1";
  private static SecretKey getOrCreateKey(String alias) throws Exception {
    KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
    ks.load(null);
    if (ks.containsAlias(alias)) {
      SecretKey k = (SecretKey) ks.getKey(alias, null);
      if (k != null) return k;
    }
    KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
    KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
      .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
      .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
      .setKeySize(256).build();
    kg.init(spec);
    return kg.generateKey();
  }
  public static byte[] teeEncrypt(String alias, byte[] plain) throws Exception {
    SecretKey k = getOrCreateKey(alias);
    Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
    c.init(Cipher.ENCRYPT_MODE, k);
    byte[] iv = c.getIV();
    byte[] ct = c.doFinal(plain);
    byte[] out = new byte[1 + iv.length + ct.length];
    out[0] = (byte) iv.length;
    System.arraycopy(iv, 0, out, 1, iv.length);
    System.arraycopy(ct, 0, out, 1 + iv.length, ct.length);
    return out;
  }
  public static byte[] teeDecrypt(String alias, byte[] blob) throws Exception {
    if (blob == null || blob.length < 15) throw new IllegalArgumentException(BustaStore.tr("Blob TEE invalido","Invalid TEE blob"));
    int ivLen = blob[0] & 0xFF;
    if (ivLen < 12 || 1 + ivLen + 16 > blob.length) throw new IllegalArgumentException(BustaStore.tr("IV TEE invalido","Invalid TEE IV"));
    KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
    ks.load(null);
    SecretKey k = (SecretKey) ks.getKey(alias, null);
    if (k == null) throw new IllegalStateException(BustaStore.tr("Chiave TEE assente","Missing TEE key"));
    Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
    c.init(Cipher.DECRYPT_MODE, k, new GCMParameterSpec(128, blob, 1, ivLen));
    return c.doFinal(blob, 1 + ivLen, blob.length - 1 - ivLen);
  }
  public static void deleteKey(String alias) {
    try {
      KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
      ks.load(null);
      if (ks.containsAlias(alias)) ks.deleteEntry(alias);
    } catch (Exception ignored) {}
  }
  public static boolean isDebuggerAttached() {
    return Debug.isDebuggerConnected() || Debug.waitingForDebugger();
  }
  public static List<String> auditThreats(Context ctx) {
    List<String> out = new ArrayList<>();
    if (isDebuggerAttached()) out.add(BustaStore.tr("Debugger collegato al processo","Debugger attached to process"));
    try {
      AccessibilityManager am = (AccessibilityManager) ctx.getSystemService(Context.ACCESSIBILITY_SERVICE);
      if (am != null) {
        List<AccessibilityServiceInfo> list = am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK);
        if (list != null) {
          for (AccessibilityServiceInfo info : list) {
            String id = info.getId();
            if (id == null || id.isEmpty()) id = BustaStore.tr("Servizio sconosciuto","Unknown service");
            out.add(BustaStore.tr("Accessibilita attiva: ","Accessibility active: ") + id);
          }
        }
      }
    } catch (Exception ignored) {}
    return out;
  }
}
