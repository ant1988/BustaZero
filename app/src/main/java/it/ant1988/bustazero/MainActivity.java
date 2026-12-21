package it.ant1988.bustazero;
import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.util.*;
public class MainActivity extends Activity {
  private static final int REQ_PERM_MIC = 101, REQ_PERM_BT = 102, REQ_SAVE_WAV = 201, REQ_OPEN_WAV = 202, REQ_SAVE_PNG = 203, REQ_ENABLE_BT = 204, REQ_PICK_COVER = 205, REQ_SAVE_STEGO = 206, REQ_OPEN_STEGO = 207;
  private final AudioFskModem modem = new AudioFskModem();
  private final MuloTransport mulo = new MuloTransport();
  private final BtTransport bt = new BtTransport();
  private final Object vaultLock = new Object();
  private final Handler lockHandler = new Handler(Looper.getMainLooper());
  private BustaStore.Vault vault = new BustaStore.Vault();
  private byte[] activeVaultKey = null;
  private boolean decoyMode = false, suppressNextPauseLock = false, clearMode = true;
  private String activeCh = "AUTO", muloInfo = "Mulo fermo · 0 peer", btInfo = "BT fermo · usa dispositivi associati", apkUrl = "", lastRsBadge = "RS --";
  private byte[] pendingWavPkt = null, pendingStegoPkt = null;
  private Bitmap pendingQrBmp = null, pendingStegoBmp = null;
  private String pendingStegoBase = "foto";
  private Runnable pendingBtAction = null;
  private KeyPair ecdhPair = null;
  private byte[] ecdhMyPkt = null;
  private boolean ecdhAnnounce = false;
  private final Set<String> seenEcdhIds = new HashSet<>();
  private final Map<String, TextView> railBtns = new LinkedHashMap<>();
  private LinearLayout headerBox, msgList, composer, opzBox, calcOverlay, setupOverlay;
  private ScrollView chatScroll, opzScroll;
  private EditText msgInput;
  private TextView byteCounter, audioStatus, muloStatus, btStatus, calcDisp;
  private VuMeterView vuMeter;
  private Button listenBtn, modeBtn;
  private String calcExpr = "0", calcOp = "", calcPin = "";
  private double calcAcc = 0;
  private boolean calcReset = false;
  private final Runnable lockTask = () -> { if (isVaultUnlocked() && !modem.isTransmitting() && !modem.isListening() && !suppressNextPauseLock) lockToCalc(); };
  private final AudioFskModem.Listener modemCb = new AudioFskModem.Listener() {
    public void onSignal(int pct, boolean lock, int hz) { runOnUiThread(() -> { if (vuMeter != null) vuMeter.updateSignal(pct, lock, hz); }); }
    public void onStatus(String msg) { runOnUiThread(() -> { if (audioStatus != null) audioStatus.setText(msg); }); }
    public void onPacket(byte[] pkt, int rsCorr) {
      runOnUiThread(() -> {
        lastRsBadge = rsCorr >= 0 ? ("RS " + rsCorr + "/16 OK") : "v0.2 OK";
        if (vuMeter != null) vuMeter.setRsBadge(lastRsBadge);
        ingestPacket(pkt, "AUDIO");
      });
    }
    public void onTxDone() { runOnUiThread(() -> { if (audioStatus != null) audioStatus.setText("TX FSK completata"); resetIdleTimer(); }); }
  };
  private final MuloTransport.Listener muloCb = new MuloTransport.Listener() {
    public void onMuloStatus(String s) { muloInfo = s; runOnUiThread(() -> { if (muloStatus != null) muloStatus.setText(muloInfo + (apkUrl.isEmpty() ? "" : "\nAPK: " + apkUrl)); }); }
    public void onPeerUpdate(int count, String info) { muloInfo = "Mulo attivo (" + count + " peer) · " + info; runOnUiThread(() -> { if (muloStatus != null) muloStatus.setText(muloInfo + (apkUrl.isEmpty() ? "" : "\nAPK: " + apkUrl)); }); }
    public void onPacketReceived(byte[] pkt, String fromIp) { runOnUiThread(() -> ingestPacket(pkt, "MULO:" + fromIp)); }
    public List<byte[]> getLocalPackets() { return collectLocalPackets(); }
  };
  private final BtTransport.Listener btCb = new BtTransport.Listener() {
    public void onBtStatus(String s) { btInfo = s; runOnUiThread(() -> { if (btStatus != null) btStatus.setText(btInfo); }); }
    public void onBtPacket(byte[] pkt, String peer) { runOnUiThread(() -> ingestPacket(pkt, "BT:" + peer)); }
    public List<byte[]> getLocalPackets() { return collectLocalPackets(); }
  };
  private void hardenField(EditText et) {
    et.setImeOptions(et.getImeOptions() | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
    et.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
  }
  private boolean isCalcIconEnabled() {
    ComponentName cn = new ComponentName(this, "it.ant1988.bustazero.LauncherCalc");
    return getPackageManager().getComponentEnabledSetting(cn) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED;
  }
  private void setCalcIcon(boolean useCalc) {
    PackageManager pm = getPackageManager();
    ComponentName defC = new ComponentName(this, "it.ant1988.bustazero.LauncherDefault");
    ComponentName calC = new ComponentName(this, "it.ant1988.bustazero.LauncherCalc");
    ComponentName onC = useCalc ? calC : defC, offC = useCalc ? defC : calC;
    pm.setComponentEnabledSetting(onC, PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP);
    pm.setComponentEnabledSetting(offC, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP);
  }
  private int maxPlainLimit() { return clearMode ? BustaCrypto.MAX_PLAIN_OM : (vault.obfuscatePackets ? BustaCrypto.MAX_PLAIN_OBF : BustaCrypto.MAX_PLAIN); }
  private void updateModeUi() {
    if (modeBtn != null) {
      modeBtn.setText(clearMode ? "OM" : "AES");
      modeBtn.setBackground(box(clearMode ? 0xFF7C2D12 : 0xFF132620, clearMode ? 0xFFF97316 : 0xFF10B981, 8));
      modeBtn.setTextColor(clearMode ? 0xFFFDBA74 : 0xFF10B981);
    }
    if (msgInput != null) msgInput.setHint(clearMode ? "IN CHIARO OM (non cifrato, max 240B)..." : "Messaggio AES-256 (auto-ZIP + opaco)...");
  }
  private void showLegalWarning(final boolean blocking) {
    String txt = "BustaZero e software open-source (GPLv3) senza server ne account, pensato per resilienza offline, privacy e sperimentazione tecnica.\n\n" + "- Di default l app parte in modalita OM (In Chiaro) per rispettare le norme radioamatoriali.\n" + "- Puoi attivare la cifratura AES-256 dal tasto OM/AES o impostarla come predefinita in OPZ, sotto tua esclusiva responsabilita.\n" + "- Sulle bande radioamatoriali (OM) e PMR446 la cifratura e vietata: usa AES solo su canali consentiti (audio/WAV locale, Wi-Fi, Bluetooth, QR/PNG o bande ISM libere).\n" + "- L utente e l unico responsabile del rispetto delle leggi vigenti; gli sviluppatori declinano ogni responsabilita.";
    AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle("WARNING · Avviso Legale").setMessage(txt).setCancelable(!blocking)
      .setPositiveButton(blocking ? "Sono consapevole e accetto" : "Chiudi", (d, w) -> { if (blocking) BustaStore.setLegalAccepted(this, true); });
    if (blocking) b.setNegativeButton("Esci", (d, w) -> { if (isVaultUnlocked()) lockToCalc(); finishAffinity(); });
    b.show();
  }
  private void updateByteCounter() {
    if (msgInput == null || byteCounter == null) return;
    String txt = msgInput.getText().toString();
    int raw = txt.getBytes(StandardCharsets.UTF_8).length;
    int lim = maxPlainLimit();
    if (clearMode) {
      byteCounter.setText(raw + "/" + lim + "·OM");
      byteCounter.setTextColor(raw > lim ? 0xFFEF4444 : 0xFFF59E0B);
      return;
    }
    int eff = BustaCrypto.packedPayloadLen(txt);
    boolean z = eff < raw;
    byteCounter.setText(eff + "/" + lim + (z ? "Z" : ""));
    byteCounter.setTextColor(eff > lim ? 0xFFEF4444 : (z ? 0xFF10B981 : 0xFF94A3B8));
  }
  private void saveActiveVault() {
    if (activeVaultKey != null) BustaStore.saveVault(this, vault, activeVaultKey, decoyMode);
  }
  private boolean isVaultUnlocked() {
    return activeVaultKey != null && calcOverlay != null && setupOverlay != null && calcOverlay.getVisibility() != View.VISIBLE && setupOverlay.getVisibility() != View.VISIBLE;
  }
  private void resetIdleTimer() {
    lockHandler.removeCallbacks(lockTask);
    if (!isVaultUnlocked() || !BustaStore.isSetupDone(this) || BustaStore.isWiped(this)) return;
    int sec = BustaStore.getAutoLockSec(this);
    if (sec > 0) lockHandler.postDelayed(lockTask, sec * 1000L);
  }
  public void onUserInteraction() { super.onUserInteraction(); resetIdleTimer(); }
  private void lockToCalc() {
    lockHandler.removeCallbacks(lockTask);
    modem.stopAll(); mulo.stopAll(); bt.stopServer(); apkUrl = "";
    ecdhPair = null; ecdhMyPkt = null; ecdhAnnounce = false; seenEcdhIds.clear();
    BustaCrypto.clearCache();
    synchronized (vaultLock) { BustaCrypto.wipe(activeVaultKey); activeVaultKey = null; vault = new BustaStore.Vault(); }
    decoyMode = false; clearMode = BustaStore.isDefaultClearMode(this); updateModeUi();
    if (msgInput != null) msgInput.setText("");
    calcExpr = "0"; calcOp = ""; calcPin = ""; calcReset = false;
    if (calcDisp != null) calcDisp.setText("0");
    if (calcOverlay != null) calcOverlay.setVisibility(View.VISIBLE);
    renderHeader(); renderMessages();
  }
  private void unlockWithPin(String pin, boolean asDecoy) {
    try {
      BustaStore.UnlockResult ur = BustaStore.openWithPin(this, pin, asDecoy);
      BustaStore.resetPinFails(this);
      synchronized (vaultLock) {
        BustaCrypto.wipe(activeVaultKey);
        activeVaultKey = ur.key;
        vault = ur.vault;
      }
      decoyMode = asDecoy;
      calcExpr = "0"; calcOp = ""; calcPin = ""; calcReset = false;
      if (calcDisp != null) calcDisp.setText("0");
      calcOverlay.setVisibility(View.GONE);
      clearMode = BustaStore.isDefaultClearMode(this); selectChannel("AUTO"); renderMessages(); buildOpz(); updateModeUi(); updateByteCounter(); resetIdleTimer();
      if (!asDecoy && !BustaStore.isLegalAccepted(this)) showLegalWarning(true);
    } catch (Exception ex) {
      Toast.makeText(this, "Errore sblocco vault: " + ex.getMessage(), Toast.LENGTH_LONG).show();
    }
  }
  private byte[] ecdhWirePacket() {
    if (ecdhMyPkt == null) return null;
    return vault.obfuscatePackets ? BustaCrypto.obfuscatePacket(ecdhMyPkt) : ecdhMyPkt;
  }
  private List<byte[]> collectLocalPackets() {
    List<byte[]> out = new ArrayList<>();
    boolean purged = false;
    synchronized (vaultLock) {
      if (activeVaultKey == null) return out;
      if (BustaStore.purgeExpired(vault) > 0) { saveActiveVault(); purged = true; }
      for (BustaStore.Entry e : vault.entries) {
        if ("RELAY".equals(e.status) && !vault.blindRelay) continue;
        try { out.add(BustaCrypto.fromHex(e.hex)); } catch (Exception ignored) {}
      }
    }
    if (ecdhAnnounce && ecdhMyPkt != null) out.add(ecdhWirePacket());
    if (purged) runOnUiThread(() -> { renderHeader(); renderMessages(); });
    return out;
  }
  private int dp(int v) { return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()); }
  private GradientDrawable box(int bg, int stroke, int rad) {
    GradientDrawable g = new GradientDrawable(); g.setColor(bg); g.setCornerRadius(dp(rad));
    if (stroke != 0) g.setStroke(dp(1), stroke); return g;
  }
  protected void onCreate(Bundle b) {
    super.onCreate(b);
    getWindow().setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE);
    boolean setupDone = BustaStore.isSetupDone(this), wiped = BustaStore.isWiped(this);
    boolean startLocked = wiped || setupDone;
    FrameLayout root = new FrameLayout(this);
    root.setBackgroundColor(0xFF0B0F14); root.setFitsSystemWindows(true);
    LinearLayout main = new LinearLayout(this);
    main.setOrientation(LinearLayout.HORIZONTAL); main.setLayoutParams(new FrameLayout.LayoutParams(-1, -1));
    LinearLayout rail = new LinearLayout(this);
    rail.setOrientation(LinearLayout.VERTICAL); rail.setBackgroundColor(0xFF0E141B);
    rail.setPadding(dp(6), dp(10), dp(6), dp(10)); rail.setLayoutParams(new LinearLayout.LayoutParams(dp(68), -1));
    TextView logo = new TextView(this);
    logo.setText("BZ"); logo.setTextColor(0xFF10B981); logo.setTextSize(18); logo.setTypeface(Typeface.DEFAULT_BOLD);
    logo.setGravity(Gravity.CENTER); logo.setPadding(0, dp(4), 0, dp(10)); rail.addView(logo);
    String[][] tabs = {{"AUTO","AUTO"},{"MULO","MULO"},{"BT","BT"},{"AUDIO","AUDIO"},{"OPZ","OPZ"}};
    for (String[] t : tabs) {
      TextView tb = new TextView(this);
      tb.setText(t[1]); tb.setGravity(Gravity.CENTER); tb.setTextSize(11); tb.setTypeface(Typeface.DEFAULT_BOLD);
      tb.setPadding(dp(2), dp(12), dp(2), dp(12));
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2); lp.setMargins(0, dp(3), 0, dp(3)); tb.setLayoutParams(lp);
      final String id = t[0]; tb.setOnClickListener(v -> selectChannel(id));
      railBtns.put(id, tb); rail.addView(tb);
    }
    View sp = new View(this); sp.setLayoutParams(new LinearLayout.LayoutParams(-1, 0, 1f)); rail.addView(sp);
    TextView hideBtn = new TextView(this);
    hideBtn.setText("CALC"); hideBtn.setGravity(Gravity.CENTER); hideBtn.setTextSize(11); hideBtn.setTypeface(Typeface.DEFAULT_BOLD);
    hideBtn.setTextColor(0xFFFCA5A5); hideBtn.setBackground(box(0xFF2B1418, 0xFF7F1D1D, 10)); hideBtn.setPadding(dp(2), dp(12), dp(2), dp(12));
    hideBtn.setOnClickListener(v -> lockToCalc());
    rail.addView(hideBtn);
    LinearLayout right = new LinearLayout(this); right.setOrientation(LinearLayout.VERTICAL); right.setLayoutParams(new LinearLayout.LayoutParams(0, -1, 1f));
    headerBox = new LinearLayout(this); headerBox.setOrientation(LinearLayout.VERTICAL); headerBox.setBackgroundColor(0xFF121821); headerBox.setPadding(dp(12), dp(10), dp(12), dp(10)); right.addView(headerBox);
    chatScroll = new ScrollView(this); chatScroll.setLayoutParams(new LinearLayout.LayoutParams(-1, 0, 1f));
    msgList = new LinearLayout(this); msgList.setOrientation(LinearLayout.VERTICAL); msgList.setPadding(dp(10), dp(10), dp(10), dp(10)); chatScroll.addView(msgList); right.addView(chatScroll);
    opzScroll = new ScrollView(this); opzScroll.setLayoutParams(new LinearLayout.LayoutParams(-1, 0, 1f)); opzScroll.setVisibility(View.GONE);
    opzBox = new LinearLayout(this); opzBox.setOrientation(LinearLayout.VERTICAL); opzBox.setPadding(dp(14), dp(14), dp(14), dp(14)); opzScroll.addView(opzBox); right.addView(opzScroll);
    composer = new LinearLayout(this); composer.setOrientation(LinearLayout.HORIZONTAL); composer.setGravity(Gravity.CENTER_VERTICAL); composer.setBackgroundColor(0xFF121821); composer.setPadding(dp(8), dp(8), dp(8), dp(8));
    msgInput = new EditText(this); msgInput.setHint("Messaggio (auto-ZIP + opaco)..."); msgInput.setHintTextColor(0xFF64748B); msgInput.setTextColor(0xFFE5E7EB);
    msgInput.setTextSize(14); msgInput.setBackground(box(0xFF0B0F14, 0xFF273244, 10)); msgInput.setPadding(dp(10), dp(8), dp(10), dp(8));
    msgInput.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1f)); hardenField(msgInput);
    byteCounter = new TextView(this); byteCounter.setText("0/202"); byteCounter.setTextColor(0xFF94A3B8); byteCounter.setTextSize(11); byteCounter.setPadding(dp(6), 0, dp(6), 0);
    msgInput.addTextChangedListener(new TextWatcher() {
      public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
      public void onTextChanged(CharSequence s, int a, int b, int c) {}
      public void afterTextChanged(Editable s) { updateByteCounter(); }
    });
    Button sendBtn = mkBtn("Invia", 0xFF10B981, 0xFF052E16); sendBtn.setOnClickListener(v -> sendCurrent());
    modeBtn = mkMiniBtn("AES", 0xFF132620, 0xFF10B981); LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(-2, -2); mlp.setMargins(0, 0, dp(6), 0); modeBtn.setLayoutParams(mlp); modeBtn.setOnClickListener(v -> { clearMode = !clearMode; updateModeUi(); updateByteCounter(); renderHeader(); });
    composer.addView(modeBtn); composer.addView(msgInput); composer.addView(byteCounter); composer.addView(sendBtn); right.addView(composer);
    main.addView(rail); main.addView(right);
    calcOverlay = buildCalc();
    setupOverlay = buildSetup();
    calcOverlay.setVisibility(startLocked ? View.VISIBLE : View.GONE);
    setupOverlay.setVisibility((!setupDone && !wiped) ? View.VISIBLE : View.GONE);
    root.addView(main); root.addView(calcOverlay); root.addView(setupOverlay);
    setContentView(root);
    clearMode = BustaStore.isDefaultClearMode(this); buildOpz(); selectChannel("AUTO"); renderMessages(); updateModeUi(); updateByteCounter(); resetIdleTimer();
    if (!setupDone && !wiped && !BustaStore.isLegalAccepted(this)) showLegalWarning(true);
  }
  protected void onPause() {
    super.onPause();
    lockHandler.removeCallbacks(lockTask);
    if (suppressNextPauseLock) return;
    if (isVaultUnlocked() && BustaStore.isSetupDone(this) && !BustaStore.isWiped(this) && BustaStore.isLockOnPause(this)) lockToCalc();
  }
  protected void onResume() {
    super.onResume();
    suppressNextPauseLock = false;
    if (isVaultUnlocked()) {
      boolean purged;
      synchronized (vaultLock) { purged = BustaStore.purgeExpired(vault) > 0; if (purged) saveActiveVault(); }
      if (purged) { renderHeader(); renderMessages(); }
    }
    resetIdleTimer();
  }
  private Button mkBtn(String txt, int bg, int fg) {
    Button b = new Button(this); b.setText(txt); b.setTextColor(fg); b.setTextSize(12); b.setAllCaps(false);
    b.setBackground(box(bg, 0, 8)); b.setPadding(dp(9), dp(6), dp(9), dp(6));
    b.setMinHeight(0); b.setMinimumHeight(0); b.setMinWidth(0); b.setMinimumWidth(0); return b;
  }
  private Button mkMiniBtn(String txt, int bg, int fg) {
    Button b = new Button(this); b.setText(txt); b.setTextColor(fg); b.setTextSize(11); b.setAllCaps(false);
    b.setBackground(box(bg, 0, 7)); b.setPadding(dp(6), dp(5), dp(6), dp(5));
    b.setMinHeight(0); b.setMinimumHeight(0); b.setMinWidth(0); b.setMinimumWidth(0); return b;
  }
  private LinearLayout buildSetup() {
    LinearLayout outer = new LinearLayout(this); outer.setOrientation(LinearLayout.VERTICAL); outer.setBackgroundColor(0xFF0B0F14); outer.setLayoutParams(new FrameLayout.LayoutParams(-1, -1));
    ScrollView sv = new ScrollView(this); sv.setLayoutParams(new LinearLayout.LayoutParams(-1, -1));
    LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL); box.setPadding(dp(20), dp(24), dp(20), dp(24)); sv.addView(box); outer.addView(sv);
    TextView t = new TextView(this); t.setText("BustaZero v0.6 · Primo Avvio"); t.setTextColor(0xFF10B981); t.setTextSize(20); t.setTypeface(Typeface.DEFAULT_BOLD); box.addView(t);
    TextView s = new TextView(this); s.setText("Vault blindato con PIN (PBKDF2 100k) + Android Keystore TEE. Nessuna chiave salvata in chiaro."); s.setTextColor(0xFF94A3B8); s.setTextSize(13); s.setPadding(0, dp(6), 0, dp(14)); box.addView(s);
    EditText eKey = addFieldTo(box, "Chiave stanza Principale (AES-256)", BustaCrypto.genPassphrase(), false);
    Button gen = mkBtn("Genera Nuova Chiave", 0xFF1E293B, 0xFF38BDF8);
    gen.setOnClickListener(v -> eKey.setText(BustaCrypto.genPassphrase())); box.addView(gen);
    EditText eUp = addFieldTo(box, "PIN Sblocco Calcolatrice (min 4 cifre)", "", true);
    EditText eDp = addFieldTo(box, "PIN Civetta / Vault finto (opzionale, diverso)", "", true);
    EditText ePp = addFieldTo(box, "PIN Panico Wipe irreversibile (diverso)", "", true);
    Button go = mkBtn("Attiva Vault Blindato", 0xFF10B981, 0xFF052E16);
    LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(-1, -2); gp.setMargins(0, dp(14), 0, 0); go.setLayoutParams(gp);
    go.setOnClickListener(v -> {
      String k = eKey.getText().toString().trim(), u = eUp.getText().toString().trim(), d = eDp.getText().toString().trim(), p = ePp.getText().toString().trim();
      if (k.length() < 6 || u.length() < 4 || p.length() < 4 || u.equals(p)) { Toast.makeText(this, "Chiave >=6 car., PIN >=4 cifre e diversi tra loro", Toast.LENGTH_LONG).show(); return; }
      if (!d.isEmpty() && (d.length() < 4 || d.equals(u) || d.equals(p))) { Toast.makeText(this, "PIN Civetta >=4 cifre e diverso dagli altri", Toast.LENGTH_LONG).show(); return; }
      try {
        BustaStore.UnlockResult ur = BustaStore.setup(this, u, p, d, k);
        decoyMode = false;
        synchronized (vaultLock) { BustaCrypto.wipe(activeVaultKey); activeVaultKey = ur.key; vault = ur.vault; }
        setupOverlay.setVisibility(View.GONE); calcOverlay.setVisibility(View.GONE);
        buildOpz(); renderHeader(); renderMessages(); updateByteCounter(); resetIdleTimer();
      } catch (Exception ex) { Toast.makeText(this, "Errore setup: " + ex.getMessage(), Toast.LENGTH_LONG).show(); }
    });
    box.addView(go); return outer;
  }
  private void selectChannel(String ch) {
    activeCh = ch;
    for (Map.Entry<String, TextView> e : railBtns.entrySet()) {
      boolean on = e.getKey().equals(ch);
      e.getValue().setTextColor(on ? 0xFF10B981 : 0xFF94A3B8);
      e.getValue().setBackground(box(on ? 0xFF132620 : 0xFF131A24, on ? 0xFF10B981 : 0xFF1E293B, 10));
    }
    boolean isOpz = "OPZ".equals(ch);
    chatScroll.setVisibility(isOpz ? View.GONE : View.VISIBLE);
    composer.setVisibility(isOpz ? View.GONE : View.VISIBLE);
    opzScroll.setVisibility(isOpz ? View.VISIBLE : View.GONE);
    if (isOpz) buildOpz();
    renderHeader();
  }
  private void showThreatsDialog(List<String> threats) {
    StringBuilder sb = new StringBuilder("Rilevati possibili rischi sul dispositivo:\n\n");
    for (String t : threats) sb.append("- ").append(t).append("\n");
    sb.append("\nI servizi di Accessibilita possono leggere il testo a schermo. Verifica nelle Impostazioni Android se li riconosci.");
    new AlertDialog.Builder(this).setTitle("Audit Sicurezza").setMessage(sb.toString()).setPositiveButton("OK", null).show();
  }
  private void renderHeader() {
    headerBox.removeAllViews(); muloStatus = null; audioStatus = null; btStatus = null; vuMeter = null;
    TextView title = new TextView(this); title.setTextColor(0xFFE5E7EB); title.setTextSize(15); title.setTypeface(Typeface.DEFAULT_BOLD);
    TextView sub = new TextView(this); sub.setTextColor(0xFF94A3B8); sub.setTextSize(12); sub.setPadding(0, dp(2), 0, dp(6));
    headerBox.addView(title); headerBox.addView(sub);
    LinearLayout row = new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL);
    String actName = vault.getActiveKey().name;
    if ("AUTO".equals(activeCh)) {
      title.setText("AUTO · Stanza [" + actName + "]");
      sub.setText("Buste: " + vault.entries.size() + " · " + (clearMode ? "OM CHIARO" : (vault.obfuscatePackets ? "Opaco" : "Raw")) + " · " + BustaStore.getSecurityBadge(this, decoyMode));
      final List<String> threats = isVaultUnlocked() ? SecGuard.auditThreats(this) : Collections.emptyList();
      if (!threats.isEmpty()) {
        TextView warn = new TextView(this);
        warn.setText("AVVISO ANTI-SPIA: " + threats.size() + " servizio/i rilevati (tocca)");
        warn.setTextColor(0xFFFCA5A5); warn.setTextSize(11); warn.setTypeface(Typeface.DEFAULT_BOLD);
        warn.setBackground(box(0xFF2B1418, 0xFFEF4444, 8)); warn.setPadding(dp(8), dp(5), dp(8), dp(5));
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(-1, -2); wlp.setMargins(0, 0, 0, dp(6)); warn.setLayoutParams(wlp);
        warn.setOnClickListener(v -> showThreatsDialog(threats));
        headerBox.addView(warn);
      }
      Button bRm = mkBtn("Stanza", 0xFF132620, 0xFF10B981); bRm.setOnClickListener(v -> showRoomPicker());
      Button bEc = mkBtn("ECDH", 0xFF1E293B, 0xFFC084FC);
      LinearLayout.LayoutParams lpe = new LinearLayout.LayoutParams(-2, -2); lpe.setMargins(dp(6), 0, 0, 0); bEc.setLayoutParams(lpe);
      bEc.setOnClickListener(v -> showEcdhDialog("", ""));
      Button imp = mkBtn("Importa", 0xFF1E293B, 0xFF38BDF8);
      LinearLayout.LayoutParams lpi = new LinearLayout.LayoutParams(-2, -2); lpi.setMargins(dp(6), 0, 0, 0); imp.setLayoutParams(lpi);
      imp.setOnClickListener(v -> showImportDialog("AUTO"));
      row.addView(bRm); row.addView(bEc); row.addView(imp);
    } else if ("MULO".equals(activeCh)) {
      title.setText("MULO · Wi-Fi P2P · Relay " + (vault.blindRelay ? "ON" : "OFF"));
      muloStatus = sub; sub.setText(muloInfo + (apkUrl.isEmpty() ? "" : "\nAPK: " + apkUrl));
      Button bm = mkBtn(mulo.isRunning() ? "Ferma Mulo" : "Avvia Mulo", mulo.isRunning() ? 0xFF7F1D1D : 0xFF10B981, mulo.isRunning() ? 0xFFFECACA : 0xFF052E16);
      bm.setOnClickListener(v -> { if (mulo.isRunning()) { mulo.stopMulo(); muloInfo = "Mulo fermo · 0 peer"; } else { mulo.startMulo(muloCb); } renderHeader(); });
      Button ba = mkBtn(mulo.isApkRunning() ? "Stop APK" : "Condividi APK", 0xFF1E293B, 0xFFF59E0B);
      LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(-2, -2); lp1.setMargins(dp(6), 0, 0, 0); ba.setLayoutParams(lp1);
      ba.setOnClickListener(v -> { if (mulo.isApkRunning()) { mulo.stopApkServer(); apkUrl = ""; } else { apkUrl = mulo.startApkServer(this, muloCb); Toast.makeText(this, "Apri da altro telefono: " + apkUrl, Toast.LENGTH_LONG).show(); } renderHeader(); });
      Button bi = mkBtn("Importa", 0xFF1E293B, 0xFF38BDF8);
      LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(-2, -2); lp2.setMargins(dp(6), 0, 0, 0); bi.setLayoutParams(lp2);
      bi.setOnClickListener(v -> showImportDialog("MULO"));
      row.addView(bm); row.addView(ba); row.addView(bi);
    } else if ("BT".equals(activeCh)) {
      title.setText("BT · RFCOMM · Relay " + (vault.blindRelay ? "ON" : "OFF"));
      btStatus = sub; sub.setText(btInfo);
      Button bs = mkBtn(bt.isListening() ? "Ferma BT" : "Avvia BT", bt.isListening() ? 0xFF7F1D1D : 0xFF10B981, bt.isListening() ? 0xFFFECACA : 0xFF052E16);
      bs.setOnClickListener(v -> {
        if (bt.isListening()) { stopBtAndPromptRadio(); }
        else ensureBtPerm(() -> { bt.startServer(this, btCb); renderHeader(); });
      });
      Button bp = mkBtn("Sync Peer", 0xFF1E293B, 0xFF38BDF8);
      LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(-2, -2); lp1.setMargins(dp(6), 0, 0, 0); bp.setLayoutParams(lp1);
      bp.setOnClickListener(v -> ensureBtPerm(this::showBtPeerDialog));
      Button bi = mkBtn("Importa", 0xFF1E293B, 0xFFF59E0B);
      LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(-2, -2); lp2.setMargins(dp(6), 0, 0, 0); bi.setLayoutParams(lp2);
      bi.setOnClickListener(v -> showImportDialog("BT"));
      row.addView(bs); row.addView(bp); row.addView(bi);
    } else if ("AUDIO".equals(activeCh)) {
      String spd = modem.isSlowMode() ? "31b" : "63b";
      title.setText("Modem FSK 2.0 · RS-FEC · " + spd);
      audioStatus = sub; sub.setText(modem.isListening() ? ("In ascolto FSK " + spd + " (RS-FEC + v0.2)...") : ("Pronto (RS-FEC + WAV · " + (modem.isSlowMode() ? "Lenta 31b" : "Std 63b") + ")"));
      vuMeter = new VuMeterView(this);
      LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(-1, dp(36)); vp.setMargins(0, 0, 0, dp(6)); vuMeter.setLayoutParams(vp);
      vuMeter.setRsBadge(lastRsBadge); headerBox.addView(vuMeter);
      Button tx = mkBtn("TX ultima", 0xFF10B981, 0xFF052E16);
      tx.setOnClickListener(v -> { if (vault.entries.isEmpty()) { Toast.makeText(this, "Scrivi prima un messaggio", Toast.LENGTH_SHORT).show(); return; } txEntry(vault.entries.get(vault.entries.size() - 1)); });
      listenBtn = mkBtn(modem.isListening() ? "Stop Mic" : "Ascolta", 0xFF1E293B, 0xFFF59E0B);
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2); lp.setMargins(dp(6), 0, 0, 0); listenBtn.setLayoutParams(lp);
      listenBtn.setOnClickListener(v -> toggleListen());
      Button mb = mkBtn(modem.isSlowMode() ? "Lenta 31b" : "Std 63b", modem.isSlowMode() ? 0xFF1E3A5F : 0xFF1E293B, 0xFF38BDF8);
      LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(-2, -2); lp2.setMargins(dp(6), 0, 0, 0); mb.setLayoutParams(lp2);
      mb.setOnClickListener(v -> { boolean was = modem.isListening(); if (was) modem.stopListening(); modem.setSlowMode(!modem.isSlowMode()); if (was) lockHandler.postDelayed(() -> { if (!modem.isListening()) modem.startListening(modemCb); renderHeader(); }, 150); renderHeader(); });
      row.addView(tx); row.addView(listenBtn); row.addView(mb);
      headerBox.addView(row);
      LinearLayout row2 = new LinearLayout(this); row2.setOrientation(LinearLayout.HORIZONTAL);
      LinearLayout.LayoutParams r2p = new LinearLayout.LayoutParams(-1, -2); r2p.setMargins(0, dp(6), 0, 0); row2.setLayoutParams(r2p);
      Button bSave = mkBtn("Salva WAV", 0xFF1E293B, 0xFF10B981);
      bSave.setOnClickListener(v -> { if (vault.entries.isEmpty()) { Toast.makeText(this, "Scrivi prima un messaggio", Toast.LENGTH_SHORT).show(); return; } BustaStore.Entry last = vault.entries.get(vault.entries.size() - 1); try { startExportWav(BustaCrypto.fromHex(last.hex), "busta_" + last.id); } catch (Exception ex) {} });
      Button bOpen = mkBtn("Apri WAV", 0xFF1E293B, 0xFF38BDF8);
      LinearLayout.LayoutParams lp3 = new LinearLayout.LayoutParams(-2, -2); lp3.setMargins(dp(6), 0, 0, 0); bOpen.setLayoutParams(lp3);
      bOpen.setOnClickListener(v -> startImportWav());
      row2.addView(bSave); row2.addView(bOpen); headerBox.addView(row2);
      return;
    } else {
      title.setText("Opzioni & Sicurezza · BustaZero v0.6");
      sub.setText("Vault: " + BustaStore.getSecurityBadge(this, decoyMode) + " · Opaco:" + (vault.obfuscatePackets ? "ON" : "OFF") + " · Icona:" + (isCalcIconEnabled() ? "Calc" : "BZ"));
    }
    if (row.getChildCount() > 0) headerBox.addView(row);
  }
  private void showRoomPicker() {
    String[] items = new String[vault.keys.size() + 2];
    for (int i = 0; i < vault.keys.size(); i++) {
      BustaStore.KeyProfile k = vault.keys.get(i);
      items[i] = (k.name.equals(vault.activeKeyName) ? "[ATTIVA] " : "") + k.name;
    }
    items[vault.keys.size()] = "+ Nuova Stanza / Chiave manuale";
    items[vault.keys.size() + 1] = "+ Scambio Chiavi ECDH (P-256)";
    new AlertDialog.Builder(this).setTitle("Seleziona Stanza / Contatto")
      .setItems(items, (d, which) -> {
        if (which < vault.keys.size()) {
          synchronized (vaultLock) { vault.activeKeyName = vault.keys.get(which).name; vault.getActivePass(); saveActiveVault(); }
          renderHeader(); buildOpz();
        } else if (which == vault.keys.size()) { showAddKeyDialog(null); }
        else { showEcdhDialog("", ""); }
      }).setNegativeButton("Chiudi", null).show();
  }
  private void showAddKeyDialog(final BustaStore.KeyProfile existing) {
    LinearLayout lay = new LinearLayout(this); lay.setOrientation(LinearLayout.VERTICAL); lay.setPadding(dp(16), dp(8), dp(16), dp(4));
    EditText eName = addFieldTo(lay, "Nome stanza o contatto", existing == null ? "" : existing.name, false);
    if (existing != null) eName.setEnabled(false);
    EditText eKey = addFieldTo(lay, "Chiave segreta AES-256", existing == null ? BustaCrypto.genPassphrase() : existing.pass, false);
    Button bGen = mkBtn("Genera chiave casuale", 0xFF1E293B, 0xFF38BDF8);
    bGen.setOnClickListener(v -> eKey.setText(BustaCrypto.genPassphrase())); lay.addView(bGen);
    new AlertDialog.Builder(this).setTitle(existing == null ? "Nuova Stanza / Contatto" : "Modifica Chiave").setView(lay)
      .setPositiveButton("Salva", (d, w) -> {
        String nm = eName.getText().toString().trim(), kp = eKey.getText().toString().trim();
        if (nm.isEmpty() || kp.length() < 6) { Toast.makeText(this, "Nome richiesto e chiave >=6 car.", Toast.LENGTH_LONG).show(); return; }
        synchronized (vaultLock) { vault.upsertKey(nm, kp, true); saveActiveVault(); }
        int dec = recheckRelays();
        renderHeader(); buildOpz(); renderMessages();
        Toast.makeText(this, "Stanza " + nm + " salvata" + (dec > 0 ? (" · decifrate " + dec + " relay") : ""), Toast.LENGTH_LONG).show();
      }).setNegativeButton("Annulla", null).show();
  }
  private void ensureEcdhPair() throws Exception {
    if (ecdhPair == null || ecdhMyPkt == null) {
      ecdhPair = EcdhHelper.generateKeyPair();
      ecdhMyPkt = EcdhHelper.packPub(ecdhPair.getPublic(), vault.getActiveKey().name, 2);
    }
  }
  private void showEcdhDialog(String prefillHex, String prefillName) {
    try {
      ensureEcdhPair();
      final byte[] myWire = ecdhWirePacket();
      final String myFp = EcdhHelper.fingerprint(ecdhPair.getPublic());
      final String myHex = BustaCrypto.toHex(myWire);
      ScrollView sv = new ScrollView(this);
      LinearLayout lay = new LinearLayout(this); lay.setOrientation(LinearLayout.VERTICAL); lay.setPadding(dp(16), dp(8), dp(16), dp(8)); sv.addView(lay);
      TextView tvInfo = new TextView(this);
      tvInfo.setText("Tua chiave pubblica P-256 · FP: " + myFp + " (" + myWire.length + "B" + (vault.obfuscatePackets ? " opaco" : "") + ")\nCondividi con QR, Stego Foto, Audio, WAV, HEX o Mulo/BT.");
      tvInfo.setTextColor(0xFF94A3B8); tvInfo.setTextSize(12); tvInfo.setPadding(0, 0, 0, dp(8)); lay.addView(tvInfo);
      LinearLayout r1 = new LinearLayout(this); r1.setOrientation(LinearLayout.HORIZONTAL);
      Button bCopy = mkMiniBtn("Copia HEX", 0xFF1E293B, 0xFFE5E7EB);
      bCopy.setOnClickListener(v -> { ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE); cm.setPrimaryClip(ClipData.newPlainText("BustaZero-ECDH", myHex)); Toast.makeText(this, "Pubkey ECDH copiata", Toast.LENGTH_SHORT).show(); });
      Button bQr = mkMiniBtn("QR/Foto", 0xFF1E293B, 0xFFC084FC); LinearLayout.LayoutParams m1 = new LinearLayout.LayoutParams(-2, -2); m1.setMargins(dp(5), 0, 0, 0); bQr.setLayoutParams(m1);
      bQr.setOnClickListener(v -> showQrDialog("QR Chiave Pubblica ECDH", myHex, "FP: " + myFp + " · P-256", "ecdh_" + myFp));
      Button bTx = mkMiniBtn("TX Audio", 0xFF1E293B, 0xFF10B981); LinearLayout.LayoutParams m2 = new LinearLayout.LayoutParams(-2, -2); m2.setMargins(dp(5), 0, 0, 0); bTx.setLayoutParams(m2);
      bTx.setOnClickListener(v -> { if (modem.isListening()) modem.stopListening(); modem.transmitAsync(myWire, modemCb); Toast.makeText(this, "TX Audio ECDH avviata", Toast.LENGTH_SHORT).show(); });
      Button bWav = mkMiniBtn("WAV", 0xFF1E293B, 0xFFF59E0B); LinearLayout.LayoutParams m3 = new LinearLayout.LayoutParams(-2, -2); m3.setMargins(dp(5), 0, 0, 0); bWav.setLayoutParams(m3);
      bWav.setOnClickListener(v -> startExportWav(myWire, "ecdh_" + myFp));
      r1.addView(bCopy); r1.addView(bQr); r1.addView(bTx); r1.addView(bWav); lay.addView(r1);
      LinearLayout r2 = new LinearLayout(this); r2.setOrientation(LinearLayout.HORIZONTAL); r2.setPadding(0, dp(6), 0, dp(6));
      Button bAnn = mkMiniBtn("Annuncia Mulo/BT: " + (ecdhAnnounce ? "ON" : "OFF"), ecdhAnnounce ? 0xFF132620 : 0xFF1E293B, ecdhAnnounce ? 0xFF10B981 : 0xFF94A3B8);
      bAnn.setOnClickListener(v -> { ecdhAnnounce = !ecdhAnnounce; bAnn.setText("Annuncia Mulo/BT: " + (ecdhAnnounce ? "ON" : "OFF")); bAnn.setTextColor(ecdhAnnounce ? 0xFF10B981 : 0xFF94A3B8); });
      Button bReg = mkMiniBtn("Nuova Coppia", 0xFF1E293B, 0xFF38BDF8); LinearLayout.LayoutParams m4 = new LinearLayout.LayoutParams(-2, -2); m4.setMargins(dp(6), 0, 0, 0); bReg.setLayoutParams(m4);
      bReg.setOnClickListener(v -> { ecdhPair = null; ecdhMyPkt = null; showEcdhDialog(prefillHex, prefillName); });
      r2.addView(bAnn); r2.addView(bReg); lay.addView(r2);
      EditText ePeer = addFieldTo(lay, "Chiave pubblica peer (HEX opaco o B2...)", prefillHex == null ? "" : prefillHex, false);
      EditText eRoom = addFieldTo(lay, "Nome nuova stanza/contatto", (prefillName != null && !prefillName.isEmpty()) ? prefillName : ("Contatto-" + (vault.keys.size() + 1)), false);
      new AlertDialog.Builder(this).setTitle("Scambio Chiavi ECDH P-256").setView(sv)
        .setPositiveButton("Deriva Chiave AES", (d, w) -> {
          try {
            String pHex = ePeer.getText().toString().trim(), rName = eRoom.getText().toString().trim();
            if (pHex.isEmpty() || rName.isEmpty()) { Toast.makeText(this, "Inserisci HEX peer e nome stanza", Toast.LENGTH_LONG).show(); return; }
            byte[] peerInner = BustaCrypto.deobfuscatePacket(BustaCrypto.fromHex(pHex));
            EcdhHelper.Packet ep = EcdhHelper.parse(peerInner);
            String shared = EcdhHelper.deriveSharedPass(ecdhPair.getPrivate(), ep.pubKey);
            String sas = EcdhHelper.sas(ecdhPair.getPublic(), ep.pubKey);
            ecdhAnnounce = false;
            synchronized (vaultLock) { vault.upsertKey(rName, shared, true); saveActiveVault(); }
            int dec = recheckRelays();
            renderHeader(); buildOpz(); renderMessages();
            new AlertDialog.Builder(this).setTitle("Chiave ECDH Attivata")
              .setMessage("Stanza: " + rName + "\nPeer FP: " + ep.fp + "\n\nCodice verifica SAS: " + sas + "\n\nVerifica a voce che sull altro telefono il SAS sia identico." + (dec > 0 ? ("\nDecifrate " + dec + " buste in relay.") : ""))
              .setPositiveButton("OK", null).show();
          } catch (Exception ex) { Toast.makeText(this, "Errore ECDH: " + ex.getMessage(), Toast.LENGTH_LONG).show(); }
        }).setNegativeButton("Chiudi", null).show();
    } catch (Exception ex) { Toast.makeText(this, "ECDH err: " + ex.getMessage(), Toast.LENGTH_LONG).show(); }
  }
  private int recheckRelays() {
    int dec = 0;
    synchronized (vaultLock) {
      for (BustaStore.Entry e : vault.entries) {
        if (!"RELAY".equals(e.status)) continue;
        try {
          byte[] wire = BustaCrypto.fromHex(e.hex);
          byte[] inner = BustaCrypto.deobfuscatePacket(wire);
          BustaStore.KeyProfile matched = findKeyAndDecrypt(inner, e, inner != wire);
          if (matched != null) dec++;
        } catch (Exception ignored) {}
      }
      if (dec > 0) saveActiveVault();
    }
    return dec;
  }
  private BustaStore.KeyProfile findKeyAndDecrypt(byte[] inner, BustaStore.Entry target, boolean wasObf) {
    BustaStore.KeyProfile act = vault.getActiveKey();
    List<BustaStore.KeyProfile> order = new ArrayList<>();
    if (act != null) order.add(act);
    for (BustaStore.KeyProfile k : vault.keys) if (k != act) order.add(k);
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
  private void ensureBtPerm(Runnable action) {
    if (Build.VERSION.SDK_INT >= 31 && checkSelfPermission("android.permission.BLUETOOTH_CONNECT") != PackageManager.PERMISSION_GRANTED) {
      pendingBtAction = action; suppressNextPauseLock = true;
      requestPermissions(new String[]{"android.permission.BLUETOOTH_CONNECT", "android.permission.BLUETOOTH_SCAN"}, REQ_PERM_BT);
      return;
    }
    if (!bt.isEnabled(this)) {
      pendingBtAction = action; suppressNextPauseLock = true;
      try { startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), REQ_ENABLE_BT); }
      catch (Exception ex) { suppressNextPauseLock = false; }
      return;
    }
    action.run();
  }
  private void stopBtAndPromptRadio() {
    bt.stopServer();
    boolean off = bt.tryDisable(this);
    btInfo = off ? "BT fermo (radio spenta)" : "BT fermo (server RFCOMM chiuso)";
    renderHeader();
    if (!off && bt.isEnabled(this)) {
      new AlertDialog.Builder(this).setTitle("Server BT fermato")
        .setMessage("Android 13+ blocca lo spegnimento automatico del Bluetooth. Vuoi aprire le impostazioni BT per spegnerlo?")
        .setPositiveButton("Apri BT", (d, w) -> { suppressNextPauseLock = true; try { startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)); } catch (Exception ex) { suppressNextPauseLock = false; } })
        .setNegativeButton("Lascia acceso", null).show();
    }
  }
  private void showBtPeerDialog() {
    List<BluetoothDevice> devs = bt.getPairedDevices(this);
    if (devs.isEmpty()) { btInfo = "Associa prima il telefono peer nelle impostazioni BT"; renderHeader(); return; }
    String[] labels = new String[devs.size()];
    for (int i = 0; i < devs.size(); i++) {
      String n = "Dispositivo"; try { String dn = devs.get(i).getName(); if (dn != null && !dn.isEmpty()) n = dn; } catch (Exception ignored) {}
      labels[i] = n + " (" + devs.get(i).getAddress() + ")";
    }
    new AlertDialog.Builder(this).setTitle("Sync Bluetooth con peer associato")
      .setItems(labels, (d, which) -> bt.syncWithDevice(this, devs.get(which), btCb))
      .setNegativeButton("Annulla", null).show();
  }
  private void showStegoExportPicker(final String hex, final String fileBase) {
    try {
      pendingStegoPkt = BustaCrypto.fromHex(hex);
      pendingStegoBase = fileBase;
    } catch (Exception ex) { Toast.makeText(this, "HEX non valido", Toast.LENGTH_SHORT).show(); return; }
    String[] opts = {"Scegli una tua foto (consigliato)", "Genera immagine casuale"};
    new AlertDialog.Builder(this).setTitle("Steganografia PNG (LSB)")
      .setItems(opts, (d, which) -> {
        if (which == 0) {
          suppressNextPauseLock = true;
          Intent it = new Intent(Intent.ACTION_OPEN_DOCUMENT);
          it.addCategory(Intent.CATEGORY_OPENABLE); it.setType("image/*");
          try { startActivityForResult(it, REQ_PICK_COVER); } catch (Exception ex) { suppressNextPauseLock = false; }
        } else {
          try {
            pendingStegoBmp = StegoPng.embed(StegoPng.generateCover(), pendingStegoPkt);
            launchSaveStegoPng();
          } catch (Exception ex) { Toast.makeText(this, "Errore stego: " + ex.getMessage(), Toast.LENGTH_LONG).show(); }
        }
      }).setNegativeButton("Annulla", null).show();
  }
  private void launchSaveStegoPng() {
    suppressNextPauseLock = true;
    Intent it = new Intent(Intent.ACTION_CREATE_DOCUMENT);
    it.addCategory(Intent.CATEGORY_OPENABLE); it.setType("image/png");
    it.putExtra(Intent.EXTRA_TITLE, "IMG_" + (System.currentTimeMillis() % 100000) + ".png");
    try { startActivityForResult(it, REQ_SAVE_STEGO); } catch (Exception ex) { suppressNextPauseLock = false; }
  }
  private void startImportStego() {
    suppressNextPauseLock = true;
    Intent it = new Intent(Intent.ACTION_OPEN_DOCUMENT);
    it.addCategory(Intent.CATEGORY_OPENABLE); it.setType("image/*");
    try { startActivityForResult(it, REQ_OPEN_STEGO); } catch (Exception ex) { suppressNextPauseLock = false; }
  }
  private void showQrDialog(String title, final String hex, String caption, final String fileBase) {
    try {
      QrEncoder.Result qr = QrEncoder.encode(hex);
      final Bitmap bmp = QrEncoder.toBitmap(qr, 680);
      LinearLayout lay = new LinearLayout(this); lay.setOrientation(LinearLayout.VERTICAL); lay.setGravity(Gravity.CENTER_HORIZONTAL); lay.setPadding(dp(16), dp(12), dp(16), dp(8));
      ImageView iv = new ImageView(this); iv.setImageBitmap(bmp); iv.setAdjustViewBounds(true);
      iv.setLayoutParams(new LinearLayout.LayoutParams(dp(260), dp(260)));
      TextView info = new TextView(this); info.setText(caption + " · QR v" + qr.version + " (" + qr.mode + ")\nStego Foto: invia sempre come File/Documento PNG");
      info.setTextColor(0xFF94A3B8); info.setTextSize(11); info.setGravity(Gravity.CENTER); info.setPadding(0, dp(10), 0, 0);
      lay.addView(iv); lay.addView(info);
      new AlertDialog.Builder(this).setTitle(title).setView(lay)
        .setPositiveButton("Salva QR", (d, w) -> {
          pendingQrBmp = bmp; suppressNextPauseLock = true;
          Intent it = new Intent(Intent.ACTION_CREATE_DOCUMENT);
          it.addCategory(Intent.CATEGORY_OPENABLE); it.setType("image/png");
          it.putExtra(Intent.EXTRA_TITLE, fileBase + "_qr.png");
          try { startActivityForResult(it, REQ_SAVE_PNG); } catch (Exception ex) { suppressNextPauseLock = false; }
        })
        .setNeutralButton("Stego Foto", (d, w) -> showStegoExportPicker(hex, fileBase))
        .setNegativeButton("Chiudi", null).show();
    } catch (Exception ex) { Toast.makeText(this, "Errore QR: " + ex.getMessage(), Toast.LENGTH_LONG).show(); }
  }
  private void startExportWav(byte[] pkt, String fileBase) {
    try {
      pendingWavPkt = pkt; suppressNextPauseLock = true;
      String spd = modem.isSlowMode() ? "31b" : "63b";
      Intent it = new Intent(Intent.ACTION_CREATE_DOCUMENT);
      it.addCategory(Intent.CATEGORY_OPENABLE);
      it.setType("audio/x-wav");
      it.putExtra(Intent.EXTRA_TITLE, fileBase + "_" + spd + ".wav");
      startActivityForResult(it, REQ_SAVE_WAV);
    } catch (Exception ex) { suppressNextPauseLock = false; Toast.makeText(this, "Errore WAV: " + ex.getMessage(), Toast.LENGTH_SHORT).show(); }
  }
  private void startImportWav() {
    suppressNextPauseLock = true;
    Intent it = new Intent(Intent.ACTION_OPEN_DOCUMENT);
    it.addCategory(Intent.CATEGORY_OPENABLE);
    it.setType("*/*");
    try { startActivityForResult(it, REQ_OPEN_WAV); } catch (Exception ex) { suppressNextPauseLock = false; }
  }
  protected void onActivityResult(int req, int res, Intent data) {
    super.onActivityResult(req, res, data);
    suppressNextPauseLock = false;
    if (req == REQ_ENABLE_BT) {
      Runnable a = pendingBtAction; pendingBtAction = null;
      if (res == RESULT_OK && a != null) a.run();
      else { btInfo = "Bluetooth non attivato"; renderHeader(); }
      return;
    }
    if (res != RESULT_OK || data == null || data.getData() == null) return;
    final Uri uri = data.getData();
    if (req == REQ_SAVE_WAV && pendingWavPkt != null) {
      final byte[] pkt = pendingWavPkt; final boolean slow = modem.isSlowMode();
      new Thread(() -> {
        try (OutputStream os = getContentResolver().openOutputStream(uri)) {
          if (os == null) throw new Exception("Impossibile aprire file");
          byte[] wav = AudioFskModem.encodeWav(pkt, slow);
          os.write(wav); os.flush();
          final int kb = Math.max(1, wav.length / 1024);
          runOnUiThread(() -> {
            if (audioStatus != null) audioStatus.setText("WAV esportato (" + kb + " KB · " + (slow ? "31b" : "63b") + ")");
            Toast.makeText(this, "WAV salvato (" + kb + " KB)", Toast.LENGTH_SHORT).show();
          });
        } catch (Exception ex) {
          runOnUiThread(() -> Toast.makeText(this, "Errore salvataggio WAV: " + ex.getMessage(), Toast.LENGTH_LONG).show());
        }
      }).start();
    } else if (req == REQ_SAVE_PNG && pendingQrBmp != null) {
      final Bitmap bmp = pendingQrBmp;
      new Thread(() -> {
        try (OutputStream os = getContentResolver().openOutputStream(uri)) {
          if (os == null) throw new Exception("Impossibile aprire file");
          bmp.compress(Bitmap.CompressFormat.PNG, 100, os); os.flush();
          runOnUiThread(() -> Toast.makeText(this, "QR PNG salvato", Toast.LENGTH_SHORT).show());
        } catch (Exception ex) {
          runOnUiThread(() -> Toast.makeText(this, "Errore PNG: " + ex.getMessage(), Toast.LENGTH_LONG).show());
        }
      }).start();
    } else if (req == REQ_PICK_COVER && pendingStegoPkt != null) {
      final byte[] pkt = pendingStegoPkt;
      new Thread(() -> {
        try (InputStream is = getContentResolver().openInputStream(uri)) {
          if (is == null) throw new Exception("Impossibile leggere foto");
          Bitmap cover = StegoPng.decodeForCover(is);
          Bitmap outBmp = StegoPng.embed(cover, pkt);
          cover.recycle();
          pendingStegoBmp = outBmp;
          runOnUiThread(this::launchSaveStegoPng);
        } catch (Exception ex) {
          runOnUiThread(() -> Toast.makeText(this, "Errore stego foto: " + ex.getMessage(), Toast.LENGTH_LONG).show());
        }
      }).start();
    } else if (req == REQ_SAVE_STEGO && pendingStegoBmp != null) {
      final Bitmap bmp = pendingStegoBmp; pendingStegoBmp = null;
      new Thread(() -> {
        try (OutputStream os = getContentResolver().openOutputStream(uri)) {
          if (os == null) throw new Exception("Impossibile salvare PNG");
          bmp.compress(Bitmap.CompressFormat.PNG, 100, os); os.flush();
          bmp.recycle();
          runOnUiThread(() -> Toast.makeText(this, "Foto Stego PNG salvata", Toast.LENGTH_SHORT).show());
        } catch (Exception ex) {
          runOnUiThread(() -> Toast.makeText(this, "Errore salvataggio stego: " + ex.getMessage(), Toast.LENGTH_LONG).show());
        }
      }).start();
    } else if (req == REQ_OPEN_STEGO) {
      new Thread(() -> {
        try (InputStream is = getContentResolver().openInputStream(uri)) {
          if (is == null) throw new Exception("Impossibile leggere PNG");
          final byte[] pkt = StegoPng.extract(is);
          runOnUiThread(() -> ingestPacket(pkt, "STEGO"));
        } catch (Exception ex) {
          runOnUiThread(() -> Toast.makeText(this, ex.getMessage(), Toast.LENGTH_LONG).show());
        }
      }).start();
    } else if (req == REQ_OPEN_WAV) {
      if (audioStatus != null) audioStatus.setText("Decodifica WAV in corso...");
      new Thread(() -> {
        try (InputStream is = getContentResolver().openInputStream(uri)) {
          if (is == null) throw new Exception("Impossibile leggere file");
          ByteArrayOutputStream baos = new ByteArrayOutputStream();
          byte[] buf = new byte[8192]; int n;
          while ((n = is.read(buf)) > 0) {
            if (baos.size() + n > 20 * 1024 * 1024) throw new Exception("File troppo grande (max 20MB)");
            baos.write(buf, 0, n);
          }
          final AudioFskModem.WavDecodeResult r = AudioFskModem.decodeWav(baos.toByteArray());
          runOnUiThread(() -> {
            if (r.pkt != null) {
              lastRsBadge = r.corrected >= 0 ? ("RS " + r.corrected + "/16 OK") : "v0.2 OK";
              if (vuMeter != null) vuMeter.setRsBadge(lastRsBadge);
              if (audioStatus != null) audioStatus.setText("WAV decodificato (" + r.mode + " · " + lastRsBadge + ")");
              ingestPacket(r.pkt, "WAV");
            } else {
              lastRsBadge = "WAV ERR";
              if (vuMeter != null) vuMeter.setRsBadge(lastRsBadge);
              if (audioStatus != null) audioStatus.setText(r.error);
              Toast.makeText(this, r.error, Toast.LENGTH_LONG).show();
            }
          });
        } catch (Exception ex) {
          runOnUiThread(() -> Toast.makeText(this, "Errore lettura WAV: " + ex.getMessage(), Toast.LENGTH_LONG).show());
        }
      }).start();
    }
  }
  private void toggleListen() {
    if (modem.isListening()) { modem.stopListening(); if (listenBtn != null) listenBtn.setText("Ascolta"); resetIdleTimer(); return; }
    if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { suppressNextPauseLock = true; requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_PERM_MIC); return; }
    modem.startListening(modemCb); if (listenBtn != null) listenBtn.setText("Stop Mic");
  }
  public void onRequestPermissionsResult(int req, String[] p, int[] r) {
    suppressNextPauseLock = false;
    if (req == REQ_PERM_MIC && r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED) toggleListen();
    else if (req == REQ_PERM_BT && r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED && pendingBtAction != null) { Runnable a = pendingBtAction; pendingBtAction = null; ensureBtPerm(a); }
  }
  private void txEntry(BustaStore.Entry e) {
    try { if (modem.isListening()) { modem.stopListening(); if (listenBtn != null) listenBtn.setText("Ascolta"); } modem.transmitAsync(BustaCrypto.fromHex(e.hex), modemCb); }
    catch (Exception ex) { Toast.makeText(this, "Errore HEX: " + ex.getMessage(), Toast.LENGTH_SHORT).show(); }
  }
  private void sendCurrent() {
    if (!isVaultUnlocked()) return;
    String txt = msgInput.getText().toString().trim(); if (txt.isEmpty()) return;
    try {
      BustaStore.Entry e = new BustaStore.Entry();
      byte[] wire;
      if (clearMode) {
        wire = BustaCrypto.packClear(txt, vault.defaultTtlHours);
        e.id = BustaCrypto.packetId(wire); e.text = txt; e.hex = BustaCrypto.toHex(wire);
        e.channel = activeCh; e.room = "OM-CHIARO"; e.status = "OM·TX";
      } else {
        BustaStore.KeyProfile act = vault.getActiveKey();
        boolean obf = vault.obfuscatePackets;
        wire = BustaCrypto.pack(txt, act.pass, vault.defaultTtlHours, obf);
        byte[] inner = BustaCrypto.deobfuscatePacket(wire);
        boolean z = (inner[0] == (byte) 0xB1);
        e.id = BustaCrypto.packetId(inner); e.text = txt; e.hex = BustaCrypto.toHex(wire);
        e.channel = activeCh; e.room = act.name;
        e.status = z ? (obf ? "CODA·ZO" : "CODA·Z") : (obf ? "CODA·O" : "CODA");
      }
      e.time = BustaStore.now(); e.incoming = false; e.bytes = wire.length;
      e.createdMs = System.currentTimeMillis(); e.ttlHours = vault.defaultTtlHours;
      synchronized (vaultLock) { vault.entries.add(e); saveActiveVault(); }
      msgInput.setText(""); renderHeader(); renderMessages();
    } catch (Exception ex) { Toast.makeText(this, ex.getMessage(), Toast.LENGTH_SHORT).show(); }
  }
  private void ingestPacket(byte[] wire, String ch) {
    if (!isVaultUnlocked()) return;
    byte[] inner = BustaCrypto.deobfuscatePacket(wire);
    boolean wasObf = (inner != wire);
    String id = BustaCrypto.packetId(inner);
    if (EcdhHelper.isEcdhPacket(inner)) {
      if (ecdhMyPkt != null && id.equals(BustaCrypto.packetId(ecdhMyPkt))) return;
      boolean autoCh = ch.startsWith("MULO") || ch.startsWith("BT");
      if (autoCh && !seenEcdhIds.add(id)) return;
      try {
        EcdhHelper.Packet ep = EcdhHelper.parse(inner);
        Toast.makeText(this, "Chiave ECDH ricevuta (" + ep.fp + ") da " + ch, Toast.LENGTH_LONG).show();
        showEcdhDialog(BustaCrypto.toHex(wire), ep.label);
      } catch (Exception ex) { Toast.makeText(this, "ECDH invalido: " + ex.getMessage(), Toast.LENGTH_SHORT).show(); }
      return;
    }
    if (BustaCrypto.isClearPacket(inner)) {
      try {
        String pt = BustaCrypto.unpackClear(inner);
        synchronized (vaultLock) {
          for (BustaStore.Entry x : vault.entries) if (id.equals(x.id)) { if (!ch.startsWith("MULO") && !ch.startsWith("BT")) Toast.makeText(this, "Busta OM " + id + " gia presente", Toast.LENGTH_SHORT).show(); return; }
          BustaStore.Entry e = new BustaStore.Entry();
          e.id = id; e.text = pt; e.hex = BustaCrypto.toHex(inner); e.channel = ch; e.room = "OM-CHIARO"; e.status = "OM·RX";
          e.time = BustaStore.now(); e.incoming = true; e.bytes = inner.length; e.createdMs = System.currentTimeMillis();
          e.ttlHours = Math.max(1, inner[1] & 0xFF);
          vault.entries.add(e); saveActiveVault();
        }
        renderHeader(); renderMessages();
        Toast.makeText(this, "Ricevuta busta OM in chiaro " + id + " (" + inner.length + "B)", Toast.LENGTH_SHORT).show();
      } catch (Exception ex) { Toast.makeText(this, "OM invalido: " + ex.getMessage(), Toast.LENGTH_SHORT).show(); }
      return;
    }
    boolean added = false;
    String roomLabel = "";
    synchronized (vaultLock) {
      for (BustaStore.Entry x : vault.entries) if (id.equals(x.id)) { if (!ch.startsWith("MULO") && !ch.startsWith("BT")) Toast.makeText(this, "Busta " + id + " gia presente", Toast.LENGTH_SHORT).show(); return; }
      BustaStore.Entry e = new BustaStore.Entry();
      e.id = id; e.hex = BustaCrypto.toHex(wire); e.channel = ch; e.time = BustaStore.now();
      e.incoming = true; e.bytes = wire.length; e.createdMs = System.currentTimeMillis();
      e.ttlHours = Math.max(1, inner.length > 1 ? (inner[1] & 0xFF) : 8);
      BustaStore.KeyProfile matched = findKeyAndDecrypt(inner, e, wasObf);
      if (matched != null) {
        roomLabel = matched.name; vault.entries.add(e); added = true;
      } else if (vault.blindRelay) {
        e.text = "[Busta cifrata · Mulo cieco DTN · TTL " + e.ttlHours + "h]";
        e.room = "RELAY"; e.status = "RELAY";
        vault.entries.add(e); BustaStore.purgeExpired(vault); added = true; roomLabel = "RELAY";
      }
      if (added) saveActiveVault();
    }
    if (added) {
      renderHeader(); renderMessages();
      Toast.makeText(this, "Ricevuta busta " + id + " [" + roomLabel + "] (" + wire.length + "B)", Toast.LENGTH_SHORT).show();
    } else {
      Toast.makeText(this, "Busta ignota scartata (Relay OFF)", Toast.LENGTH_SHORT).show();
    }
  }
  private void showImportDialog(String ch) {
    EditText et = new EditText(this); et.setHint("Incolla HEX (opaca, B0/B1, ECDH B2 o OM B3)..."); et.setTextColor(0xFFE5E7EB); hardenField(et);
    new AlertDialog.Builder(this).setTitle("Importa Busta / Chiave").setView(et)
      .setPositiveButton("Decifra HEX", (d, w) -> { try { ingestPacket(BustaCrypto.fromHex(et.getText().toString()), ch); } catch (Exception ex) { Toast.makeText(this, "HEX non valido", Toast.LENGTH_SHORT).show(); } })
      .setNeutralButton("Da Foto PNG", (d, w) -> startImportStego())
      .setNegativeButton("Annulla", null).show();
  }
  private void renderMessages() {
    msgList.removeAllViews();
    if (vault.entries.isEmpty()) {
      TextView emp = new TextView(this); emp.setText("Nessuna busta in coda. Scrivi sotto per generare una busta AES-256-GCM nella stanza [" + vault.getActiveKey().name + "].");
      emp.setTextColor(0xFF64748B); emp.setTextSize(13); emp.setPadding(dp(8), dp(24), dp(8), dp(8)); msgList.addView(emp); return;
    }
    for (BustaStore.Entry e : vault.entries) {
      boolean isRelay = "RELAY".equals(e.status);
      boolean isOm = e.status != null && e.status.startsWith("OM");
      LinearLayout card = new LinearLayout(this); card.setOrientation(LinearLayout.VERTICAL);
      int bg = isOm ? 0xFF2B1C0E : (isRelay ? 0xFF1F1B2E : (e.incoming ? 0xFF182230 : 0xFF102A22));
      int st = isOm ? 0xFFD97706 : (isRelay ? 0xFF5B21B6 : (e.incoming ? 0xFF2B3A4E : 0xFF1D4D3D));
      card.setBackground(box(bg, st, 12)); card.setPadding(dp(10), dp(8), dp(10), dp(8));
      LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2); clp.setMargins(e.incoming ? 0 : dp(16), dp(4), e.incoming ? dp(16) : 0, dp(4)); card.setLayoutParams(clp);
      String rm = (e.room == null || e.room.isEmpty()) ? "Principale" : e.room;
      TextView meta = new TextView(this); meta.setText((e.incoming ? "RX" : "TX") + " · [" + rm + "] · " + e.channel + " · " + e.bytes + "B · " + e.status + " · " + e.time); meta.setTextColor(isOm ? 0xFFFDBA74 : (isRelay ? 0xFFC4B5FD : 0xFF94A3B8)); meta.setTextSize(10);
      TextView body = new TextView(this); body.setText(e.text); body.setTextColor(0xFFE5E7EB); body.setTextSize(14); body.setPadding(0, dp(4), 0, dp(6));
      TextView hexView = new TextView(this); hexView.setText("ID:" + e.id + " | " + e.hex); hexView.setTypeface(Typeface.MONOSPACE); hexView.setTextColor(0xFF38BDF8); hexView.setTextSize(10);
      hexView.setBackground(box(0xFF0B0F14, 0xFF1E293B, 6)); hexView.setPadding(dp(6), dp(4), dp(6), dp(4)); hexView.setVisibility(View.GONE);
      LinearLayout act = new LinearLayout(this); act.setOrientation(LinearLayout.HORIZONTAL); act.setPadding(0, dp(4), 0, 0);
      Button bHex = mkMiniBtn("HEX", 0xFF1E293B, 0xFF38BDF8); bHex.setOnClickListener(v -> hexView.setVisibility(hexView.getVisibility() == View.GONE ? View.VISIBLE : View.GONE));
      Button bCopy = mkMiniBtn("Copia", 0xFF1E293B, 0xFFE5E7EB); LinearLayout.LayoutParams m1 = new LinearLayout.LayoutParams(-2, -2); m1.setMargins(dp(4), 0, 0, 0); bCopy.setLayoutParams(m1);
      bCopy.setOnClickListener(v -> { ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE); cm.setPrimaryClip(ClipData.newPlainText("BustaZero", e.hex)); Toast.makeText(this, "HEX copiato (" + e.bytes + "B)", Toast.LENGTH_SHORT).show(); });
      Button bQr = mkMiniBtn("QR", 0xFF1E293B, 0xFFC084FC); LinearLayout.LayoutParams mq = new LinearLayout.LayoutParams(-2, -2); mq.setMargins(dp(4), 0, 0, 0); bQr.setLayoutParams(mq);
      bQr.setOnClickListener(v -> showQrDialog("QR / Stego Busta", e.hex, "Busta " + e.id + " [" + rm + "] · " + e.bytes + "B", "busta_" + e.id));
      Button bTx = mkMiniBtn("TX", 0xFF1E293B, 0xFF10B981); LinearLayout.LayoutParams m2 = new LinearLayout.LayoutParams(-2, -2); m2.setMargins(dp(4), 0, 0, 0); bTx.setLayoutParams(m2);
      bTx.setOnClickListener(v -> { selectChannel("AUDIO"); txEntry(e); });
      Button bWav = mkMiniBtn("WAV", 0xFF1E293B, 0xFFF59E0B); LinearLayout.LayoutParams m3 = new LinearLayout.LayoutParams(-2, -2); m3.setMargins(dp(4), 0, 0, 0); bWav.setLayoutParams(m3);
      bWav.setOnClickListener(v -> { try { startExportWav(BustaCrypto.fromHex(e.hex), "busta_" + e.id); } catch (Exception ex) {} });
      act.addView(bHex); act.addView(bCopy); act.addView(bQr); act.addView(bTx); act.addView(bWav); card.addView(meta); card.addView(body); card.addView(hexView); card.addView(act); msgList.addView(card);
    }
    chatScroll.post(() -> chatScroll.fullScroll(View.FOCUS_DOWN));
  }
  private void addSectionTitle(LinearLayout parent, String txt) {
    TextView tv = new TextView(this); tv.setText(txt); tv.setTextColor(0xFF10B981); tv.setTextSize(13); tv.setTypeface(Typeface.DEFAULT_BOLD);
    tv.setPadding(0, dp(10), 0, dp(6)); parent.addView(tv);
  }
  private String fmtLockSec(int s) { if (s <= 0) return "OFF"; return (s < 60) ? (s + "s") : ((s / 60) + "m"); }
  private String fmtLocalExp(int h) { if (h <= 0) return "OFF"; return (h >= 24 && h % 24 == 0) ? ((h / 24) + "g") : (h + "h"); }
  private void buildOpz() {
    opzBox.removeAllViews();
    final List<String> threats = SecGuard.auditThreats(this);
    TextView secBox = new TextView(this);
    secBox.setText("Protezione: " + BustaStore.getSecurityBadge(this, decoyMode) + " · Anti-Spia: " + (threats.isEmpty() ? "OK" : (threats.size() + " avvisi (tocca)")));
    secBox.setTextColor(threats.isEmpty() ? 0xFF6EE7B7 : 0xFFFCA5A5); secBox.setTextSize(12); secBox.setTypeface(Typeface.DEFAULT_BOLD);
    secBox.setBackground(box(threats.isEmpty() ? 0xFF0E241E : 0xFF2B1418, threats.isEmpty() ? 0xFF10B981 : 0xFFEF4444, 8));
    secBox.setPadding(dp(10), dp(8), dp(10), dp(8));
    if (!threats.isEmpty()) secBox.setOnClickListener(v -> showThreatsDialog(threats));
    opzBox.addView(secBox);
    Button bLeg = mkMiniBtn("Avviso Legale & Normativa Radio", 0xFF1E293B, 0xFFF59E0B); LinearLayout.LayoutParams lglp = new LinearLayout.LayoutParams(-1, -2); lglp.setMargins(0, dp(6), 0, 0); bLeg.setLayoutParams(lglp); bLeg.setOnClickListener(v -> showLegalWarning(false)); opzBox.addView(bLeg);
    boolean defOm = decoyMode ? clearMode : BustaStore.isDefaultClearMode(this);
    Button bDefM = mkBtn("Predefinito avvio: " + (defOm ? "OM (In Chiaro)" : "AES-256 (Cifrato)"), defOm ? 0xFF7C2D12 : 0xFF132620, defOm ? 0xFFFDBA74 : 0xFF10B981);
    LinearLayout.LayoutParams dmlp = new LinearLayout.LayoutParams(-1, -2); dmlp.setMargins(0, dp(6), 0, 0); bDefM.setLayoutParams(dmlp);
    bDefM.setOnClickListener(v -> { boolean nxt = !(decoyMode ? clearMode : BustaStore.isDefaultClearMode(this)); if (!decoyMode) BustaStore.setDefaultClearMode(this, nxt); clearMode = nxt; updateModeUi(); updateByteCounter(); renderHeader(); buildOpz(); Toast.makeText(this, "Predefinito avvio: " + (nxt ? "OM (In Chiaro)" : "AES-256 (Cifrato)"), Toast.LENGTH_SHORT).show(); });
    opzBox.addView(bDefM);
    addSectionTitle(opzBox, "Offuscazione & Camuffamento");
    LinearLayout obfRow = new LinearLayout(this); obfRow.setOrientation(LinearLayout.HORIZONTAL);
    Button bObf = mkBtn("Pacchetti opachi: " + (vault.obfuscatePackets ? "ON" : "OFF"), vault.obfuscatePackets ? 0xFF132620 : 0xFF1E293B, vault.obfuscatePackets ? 0xFF10B981 : 0xFF94A3B8);
    bObf.setOnClickListener(v -> { synchronized (vaultLock) { vault.obfuscatePackets = !vault.obfuscatePackets; saveActiveVault(); } buildOpz(); renderHeader(); updateByteCounter(); });
    boolean calcIco = isCalcIconEnabled();
    Button bIco = mkBtn("Icona: " + (calcIco ? "Calcolatrice" : "BustaZero"), calcIco ? 0xFF1E3A5F : 0xFF1E293B, calcIco ? 0xFF38BDF8 : 0xFFE5E7EB);
    LinearLayout.LayoutParams lpi = new LinearLayout.LayoutParams(-2, -2); lpi.setMargins(dp(6), 0, 0, 0); bIco.setLayoutParams(lpi);
    bIco.setOnClickListener(v -> {
      if (decoyMode) return;
      final boolean nextCalc = !isCalcIconEnabled();
      new AlertDialog.Builder(this).setTitle("Cambia Icona Launcher")
        .setMessage("Impostare icona e nome nel launcher su " + (nextCalc ? "Calcolatrice" : "BustaZero") + "? Il launcher Android impiega qualche secondo ad aggiornarsi.")
        .setPositiveButton("Conferma", (d, w) -> { setCalcIcon(nextCalc); buildOpz(); renderHeader(); })
        .setNegativeButton("Annulla", null).show();
    });
    obfRow.addView(bObf); obfRow.addView(bIco); opzBox.addView(obfRow);
    addSectionTitle(opzBox, "Rubrica Chiavi (Stanze / Contatti)");
    for (final BustaStore.KeyProfile k : vault.keys) {
      boolean on = k.name.equals(vault.activeKeyName);
      LinearLayout kr = new LinearLayout(this); kr.setOrientation(LinearLayout.HORIZONTAL); kr.setGravity(Gravity.CENTER_VERTICAL);
      kr.setBackground(box(on ? 0xFF132620 : 0xFF121821, on ? 0xFF10B981 : 0xFF273244, 8)); kr.setPadding(dp(8), dp(6), dp(8), dp(6));
      LinearLayout.LayoutParams klp = new LinearLayout.LayoutParams(-1, -2); klp.setMargins(0, 0, 0, dp(6)); kr.setLayoutParams(klp);
      TextView kn = new TextView(this); kn.setText((on ? "* " : "") + k.name); kn.setTextColor(on ? 0xFF10B981 : 0xFFE5E7EB); kn.setTextSize(13); kn.setTypeface(Typeface.DEFAULT_BOLD);
      kn.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1f));
      Button bUse = mkMiniBtn(on ? "Attiva" : "Usa", on ? 0xFF064E3B : 0xFF1E293B, on ? 0xFF6EE7B7 : 0xFFE5E7EB);
      bUse.setOnClickListener(v -> { synchronized (vaultLock) { vault.activeKeyName = k.name; vault.getActivePass(); saveActiveVault(); } buildOpz(); renderHeader(); });
      Button bEd = mkMiniBtn("Mod", 0xFF1E293B, 0xFF38BDF8); LinearLayout.LayoutParams me = new LinearLayout.LayoutParams(-2, -2); me.setMargins(dp(4), 0, 0, 0); bEd.setLayoutParams(me);
      bEd.setOnClickListener(v -> showAddKeyDialog(k));
      kr.addView(kn); kr.addView(bUse); kr.addView(bEd);
      if (vault.keys.size() > 1) {
        Button bDel = mkMiniBtn("X", 0xFF2B1418, 0xFFFCA5A5); LinearLayout.LayoutParams md = new LinearLayout.LayoutParams(-2, -2); md.setMargins(dp(4), 0, 0, 0); bDel.setLayoutParams(md);
        bDel.setOnClickListener(v -> {
          synchronized (vaultLock) { vault.keys.remove(k); vault.getActivePass(); saveActiveVault(); }
          buildOpz(); renderHeader();
        });
        kr.addView(bDel);
      }
      opzBox.addView(kr);
    }
    LinearLayout kAct = new LinearLayout(this); kAct.setOrientation(LinearLayout.HORIZONTAL);
    Button bNewK = mkBtn("+ Nuova Chiave", 0xFF1E293B, 0xFF38BDF8); bNewK.setOnClickListener(v -> showAddKeyDialog(null));
    Button bEcdh = mkBtn("Scambio ECDH P-256", 0xFF1E293B, 0xFFC084FC); LinearLayout.LayoutParams lpe = new LinearLayout.LayoutParams(-2, -2); lpe.setMargins(dp(6), 0, 0, 0); bEcdh.setLayoutParams(lpe);
    bEcdh.setOnClickListener(v -> showEcdhDialog("", ""));
    kAct.addView(bNewK); kAct.addView(bEcdh); opzBox.addView(kAct);
    addSectionTitle(opzBox, "Mulo Cieco & Auto-Distruzione");
    LinearLayout dtnRow = new LinearLayout(this); dtnRow.setOrientation(LinearLayout.HORIZONTAL);
    Button bRel = mkBtn("Relay: " + (vault.blindRelay ? "ON" : "OFF"), vault.blindRelay ? 0xFF132620 : 0xFF1E293B, vault.blindRelay ? 0xFF10B981 : 0xFF94A3B8);
    bRel.setOnClickListener(v -> { synchronized (vaultLock) { vault.blindRelay = !vault.blindRelay; saveActiveVault(); } buildOpz(); renderHeader(); });
    Button bTtl = mkBtn("TTL: " + vault.defaultTtlHours + "h", 0xFF1E293B, 0xFFF59E0B); LinearLayout.LayoutParams lpt = new LinearLayout.LayoutParams(-2, -2); lpt.setMargins(dp(6), 0, 0, 0); bTtl.setLayoutParams(lpt);
    bTtl.setOnClickListener(v -> {
      int[] opts = {4, 8, 24, 72}; int next = opts[0];
      for (int i = 0; i < opts.length; i++) if (opts[i] == vault.defaultTtlHours) { next = opts[(i + 1) % opts.length]; break; }
      synchronized (vaultLock) { vault.defaultTtlHours = next; saveActiveVault(); }
      buildOpz(); renderHeader();
    });
    Button bExp = mkBtn("Chat: " + fmtLocalExp(vault.localExpireHours), 0xFF1E293B, 0xFF38BDF8); LinearLayout.LayoutParams lpx = new LinearLayout.LayoutParams(-2, -2); lpx.setMargins(dp(6), 0, 0, 0); bExp.setLayoutParams(lpx);
    bExp.setOnClickListener(v -> {
      int[] opts = {0, 1, 6, 24, 168}; int next = opts[0];
      for (int i = 0; i < opts.length; i++) if (opts[i] == vault.localExpireHours) { next = opts[(i + 1) % opts.length]; break; }
      synchronized (vaultLock) { vault.localExpireHours = next; BustaStore.purgeExpired(vault); saveActiveVault(); }
      buildOpz(); renderHeader(); renderMessages();
    });
    dtnRow.addView(bRel); dtnRow.addView(bTtl); dtnRow.addView(bExp); opzBox.addView(dtnRow);
    LinearLayout dtnRow2 = new LinearLayout(this); dtnRow2.setOrientation(LinearLayout.HORIZONTAL); dtnRow2.setPadding(0, dp(6), 0, 0);
    Button bPurge = mkMiniBtn("Pulisci scaduti", 0xFF1E293B, 0xFF94A3B8);
    bPurge.setOnClickListener(v -> {
      int rm; synchronized (vaultLock) { rm = BustaStore.purgeExpired(vault); if (rm > 0) saveActiveVault(); }
      renderHeader(); renderMessages(); Toast.makeText(this, "Rimossi " + rm + " elementi scaduti", Toast.LENGTH_SHORT).show();
    });
    Button bRetry = mkMiniBtn("Ritenta Decifratura", 0xFF1E293B, 0xFF10B981); LinearLayout.LayoutParams lpr = new LinearLayout.LayoutParams(-2, -2); lpr.setMargins(dp(6), 0, 0, 0); bRetry.setLayoutParams(lpr);
    bRetry.setOnClickListener(v -> { int d = recheckRelays(); renderHeader(); renderMessages(); Toast.makeText(this, "Decifrate " + d + " buste relay", Toast.LENGTH_SHORT).show(); });
    Button bClr = mkMiniBtn("Svuota chat", 0xFF2B1418, 0xFFFCA5A5); LinearLayout.LayoutParams lpc = new LinearLayout.LayoutParams(-2, -2); lpc.setMargins(dp(6), 0, 0, 0); bClr.setLayoutParams(lpc);
    bClr.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle("Svuota chat").setMessage("Elimina tutte le buste salvate mantenendo le chiavi?").setPositiveButton("Svuota", (d, w) -> { synchronized (vaultLock) { vault.entries.clear(); saveActiveVault(); } renderHeader(); renderMessages(); }).setNegativeButton("Annulla", null).show());
    dtnRow2.addView(bPurge); dtnRow2.addView(bRetry); dtnRow2.addView(bClr); opzBox.addView(dtnRow2);
    addSectionTitle(opzBox, "Auto-Lock Calcolatrice");
    boolean lpOn = BustaStore.isLockOnPause(this);
    int lkSec = BustaStore.getAutoLockSec(this);
    LinearLayout lkRow = new LinearLayout(this); lkRow.setOrientation(LinearLayout.HORIZONTAL);
    Button bLp = mkBtn("Blocco su Home: " + (lpOn ? "ON" : "OFF"), lpOn ? 0xFF132620 : 0xFF1E293B, lpOn ? 0xFF10B981 : 0xFF94A3B8);
    bLp.setOnClickListener(v -> { if (!decoyMode) BustaStore.setLockOnPause(this, !BustaStore.isLockOnPause(this)); buildOpz(); });
    Button bTo = mkBtn("Inattivita: " + fmtLockSec(lkSec), 0xFF1E293B, 0xFF38BDF8); LinearLayout.LayoutParams lpto = new LinearLayout.LayoutParams(-2, -2); lpto.setMargins(dp(6), 0, 0, 0); bTo.setLayoutParams(lpto);
    bTo.setOnClickListener(v -> {
      int[] opts = {0, 30, 60, 180, 300}; int next = opts[0];
      for (int i = 0; i < opts.length; i++) if (opts[i] == lkSec) { next = opts[(i + 1) % opts.length]; break; }
      if (!decoyMode) { BustaStore.setAutoLockSec(this, next); resetIdleTimer(); }
      buildOpz();
    });
    lkRow.addView(bLp); lkRow.addView(bTo); opzBox.addView(lkRow);
    addSectionTitle(opzBox, "Sicurezza & PIN");
    EditText eUpin = addFieldTo(opzBox, "Nuovo PIN Sblocco (vuoto = invariato)", "", true);
    String dLbl = (!decoyMode && BustaStore.hasDuressPin(this)) ? "Nuovo PIN Civetta (attivo · vuoto = invariato)" : "Nuovo PIN Civetta / Vault finto (vuoto = invariato)";
    EditText eDpin = addFieldTo(opzBox, dLbl, "", true);
    EditText ePpin = addFieldTo(opzBox, "Nuovo PIN Panico (vuoto = invariato)", "", true);
    LinearLayout pinRow = new LinearLayout(this); pinRow.setOrientation(LinearLayout.HORIZONTAL);
    Button save = mkBtn("Aggiorna PIN", 0xFF10B981, 0xFF052E16);
    save.setOnClickListener(v -> {
      try {
        String u = eUpin.getText().toString().trim(), d = eDpin.getText().toString().trim(), p = ePpin.getText().toString().trim();
        if (u.isEmpty() && d.isEmpty() && p.isEmpty()) return;
        if ((!u.isEmpty() && u.length() < 4) || (!d.isEmpty() && d.length() < 4) || (!p.isEmpty() && p.length() < 4)) { Toast.makeText(this, "Ogni PIN richiede almeno 4 cifre", Toast.LENGTH_SHORT).show(); return; }
        if ((!u.isEmpty() && (u.equals(p) || u.equals(d))) || (!p.isEmpty() && p.equals(d))) { Toast.makeText(this, "I PIN devono essere tutti diversi", Toast.LENGTH_SHORT).show(); return; }
        if (!decoyMode) BustaStore.updatePins(this, u, p, d, activeVaultKey);
        eUpin.setText(""); eDpin.setText(""); ePpin.setText(""); buildOpz();
        Toast.makeText(this, "PIN aggiornati e chiave re-wrapped", Toast.LENGTH_SHORT).show();
      } catch (Exception ex) { Toast.makeText(this, "Errore: " + ex.getMessage(), Toast.LENGTH_LONG).show(); }
    });
    pinRow.addView(save);
    if (!decoyMode && BustaStore.hasDuressPin(this)) {
      Button bClrD = mkBtn("Disattiva Civetta", 0xFF1E293B, 0xFFF59E0B); LinearLayout.LayoutParams lcd = new LinearLayout.LayoutParams(-2, -2); lcd.setMargins(dp(6), 0, 0, 0); bClrD.setLayoutParams(lcd);
      bClrD.setOnClickListener(v -> { BustaStore.clearDuressPin(this); buildOpz(); Toast.makeText(this, "PIN Civetta disattivato", Toast.LENGTH_SHORT).show(); });
      pinRow.addView(bClrD);
    }
    opzBox.addView(pinRow);
    Button wipe = mkBtn("Panic Wipe Irreversibile", 0xFF7F1D1D, 0xFFFECACA);
    LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(-1, -2); wp.setMargins(0, dp(14), 0, 0); wipe.setLayoutParams(wp);
    wipe.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle("Conferma Panic Wipe").setMessage("Distrugge chiavi TEE, vault e buste lasciando solo la calcolatrice inerte. Procedere?").setPositiveButton("DISTRUGGI", (d, w) -> doWipe(true)).setNegativeButton("Annulla", null).show());
    opzBox.addView(wipe);
  }
  private void doWipe(boolean lockForever) {
    lockHandler.removeCallbacks(lockTask);
    modem.stopAll(); mulo.stopAll(); bt.stopServer(); apkUrl = ""; ecdhPair = null; ecdhMyPkt = null; ecdhAnnounce = false; seenEcdhIds.clear();
    synchronized (vaultLock) { BustaCrypto.wipe(activeVaultKey); activeVaultKey = null; vault = new BustaStore.Vault(); }
    if (decoyMode && lockForever) { BustaStore.wipeDecoyOnly(this); }
    else if (lockForever) { BustaStore.hardLockWipe(this); }
    else { BustaStore.panicWipe(this); }
    decoyMode = false;
    renderHeader(); renderMessages(); buildOpz();
    calcExpr = "0"; calcOp = ""; calcPin = ""; calcReset = false; calcDisp.setText("0");
    calcOverlay.setVisibility(View.VISIBLE);
  }
  private EditText addFieldTo(LinearLayout parent, String label, String val, boolean num) {
    TextView tv = new TextView(this); tv.setText(label); tv.setTextColor(0xFF94A3B8); tv.setTextSize(12); tv.setPadding(0, dp(6), 0, dp(4));
    EditText et = new EditText(this); et.setText(val); et.setTextColor(0xFFE5E7EB); et.setTextSize(14); hardenField(et);
    if (num) et.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
    et.setBackground(box(0xFF121821, 0xFF273244, 8)); et.setPadding(dp(10), dp(8), dp(10), dp(8));
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2); lp.setMargins(0, 0, 0, dp(8)); et.setLayoutParams(lp);
    parent.addView(tv); parent.addView(et); return et;
  }
  private LinearLayout buildCalc() {
    LinearLayout c = new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL); c.setBackgroundColor(0xFF0A0A0A); c.setPadding(dp(14), dp(24), dp(14), dp(18)); c.setLayoutParams(new FrameLayout.LayoutParams(-1, -1));
    calcDisp = new TextView(this); calcDisp.setText("0"); calcDisp.setTextColor(0xFFFFFFFF); calcDisp.setTextSize(46); calcDisp.setGravity(Gravity.END | Gravity.BOTTOM);
    calcDisp.setLayoutParams(new LinearLayout.LayoutParams(-1, 0, 1.3f)); calcDisp.setPadding(dp(8), dp(12), dp(8), dp(16)); c.addView(calcDisp);
    String[][] rows = {{"AC","\u232B","%","\u00F7"},{"7","8","9","\u00D7"},{"4","5","6","\u2212"},{"1","2","3","+"},{"0",".","="}};
    for (int r = 0; r < rows.length; r++) {
      LinearLayout rl = new LinearLayout(this); rl.setOrientation(LinearLayout.HORIZONTAL); rl.setLayoutParams(new LinearLayout.LayoutParams(-1, 0, 1f));
      for (int j = 0; j < rows[r].length; j++) {
        final String k = rows[r][j]; Button b = new Button(this); b.setText(k); b.setTextSize(22); b.setAllCaps(false);
        boolean util = "AC".equals(k) || "\u232B".equals(k) || "%".equals(k);
        boolean op = "\u00F7".equals(k) || "\u00D7".equals(k) || "\u2212".equals(k) || "+".equals(k);
        boolean eq = "=".equals(k);
        int bg = eq ? 0xFFEA580C : (util ? 0xFF334155 : (op ? 0xFF273449 : 0xFF1E1E1E));
        int fg = eq ? 0xFFFFFFFF : (op ? 0xFFFB923C : 0xFFE5E7EB);
        b.setTextColor(fg); b.setBackground(box(bg, 0, 16));
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0, -1, (r == 4 && j == 0) ? 2f : 1f); bp.setMargins(dp(5), dp(5), dp(5), dp(5)); b.setLayoutParams(bp);
        b.setOnClickListener(v -> onCalcKey(k)); rl.addView(b);
      }
      c.addView(rl);
    }
    return c;
  }
  private void onCalcKey(String k) {
    if ("AC".equals(k)) { calcExpr = "0"; calcOp = ""; calcPin = ""; calcAcc = 0; calcReset = false; }
    else if ("\u232B".equals(k)) { calcExpr = calcExpr.length() > 1 ? calcExpr.substring(0, calcExpr.length() - 1) : "0"; if (calcPin.length() > 0) calcPin = calcPin.substring(0, calcPin.length() - 1); }
    else if ("%".equals(k)) {
      try { double res = Double.parseDouble(calcExpr) / 100.0; calcExpr = (res == (long) res) ? String.valueOf((long) res) : String.valueOf(res); } catch (Exception ignored) { calcExpr = "0"; }
      calcPin = ""; calcReset = true;
    } else if ("\u00F7".equals(k) || "\u00D7".equals(k) || "\u2212".equals(k) || "+".equals(k)) {
      try { calcAcc = Double.parseDouble(calcExpr); } catch (Exception ignored) { calcAcc = 0; }
      calcOp = k; calcPin = ""; calcReset = true;
    } else if ("=".equals(k)) {
      String pin = calcPin; calcPin = "";
      if (calcOp.isEmpty() && pin.length() >= 4 && BustaStore.isSetupDone(this) && !BustaStore.isWiped(this)) {
        if (!BustaStore.isCooldownActive(this)) {
          if (BustaStore.checkUnlockPin(this, pin)) { unlockWithPin(pin, false); return; }
          else if (BustaStore.checkDuressPin(this, pin)) { unlockWithPin(pin, true); return; }
          else if (BustaStore.checkPanicPin(this, pin)) { doWipe(false); return; }
          else { BustaStore.recordPinFail(this); }
        }
      } else if (!calcOp.isEmpty()) {
        try {
          double cur = Double.parseDouble(calcExpr), res = cur;
          if ("+".equals(calcOp)) res = calcAcc + cur; else if ("\u2212".equals(calcOp)) res = calcAcc - cur;
          else if ("\u00D7".equals(calcOp)) res = calcAcc * cur; else if ("\u00F7".equals(calcOp)) res = cur == 0 ? 0 : calcAcc / cur;
          calcExpr = (res == (long) res) ? String.valueOf((long) res) : String.valueOf(res);
        } catch (Exception ignored) { calcExpr = "0"; }
        calcOp = ""; calcReset = true;
      }
    } else {
      if (!".".equals(k)) calcPin += k;
      if (calcReset || ("0".equals(calcExpr) && !".".equals(k))) { calcExpr = k; calcReset = false; }
      else if (!".".equals(k) || !calcExpr.contains(".")) { calcExpr += k; }
    }
    calcDisp.setText(calcExpr);
  }
  protected void onDestroy() { lockHandler.removeCallbacks(lockTask); modem.stopAll(); mulo.stopAll(); bt.stopServer(); BustaCrypto.clearCache(); synchronized (vaultLock) { BustaCrypto.wipe(activeVaultKey); activeVaultKey = null; } super.onDestroy(); }
}
