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
import android.media.AudioManager;
import android.media.ToneGenerator;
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
  private static final int REQ_PERM_MIC = 101, REQ_PERM_BT = 102, REQ_SAVE_WAV = 201, REQ_OPEN_WAV = 202, REQ_SAVE_PNG = 203, REQ_ENABLE_BT = 204, REQ_PICK_COVER = 205, REQ_SAVE_STEGO = 206, REQ_OPEN_STEGO = 207, REQ_INSTALL_PERM = 208;
  private final AudioFskModem modem = new AudioFskModem();
  private final MuloTransport mulo = new MuloTransport();
  private final BtTransport bt = new BtTransport();
  private final Object vaultLock = new Object();
  private final Handler lockHandler = new Handler(Looper.getMainLooper());
  private BustaStore.Vault vault = new BustaStore.Vault();
  private byte[] activeVaultKey = null;
  private boolean decoyMode = false, suppressNextPauseLock = false, clearMode = true;
  private String activeCh = "AUTO", muloInfo = BustaStore.tr("Mulo fermo · 0 peer","Mulo stopped · 0 peers"), btInfo = BustaStore.tr("BT fermo · usa dispositivi associati","BT stopped · use paired devices"), apkUrl = "", lastRsBadge = "RS --";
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
  private volatile boolean appResumed = false;
  private volatile boolean updateBusy = false;
  private boolean pendingInstallApk = false;
  private ScrollView chatScroll, opzScroll;
  private EditText msgInput;
  private TextView byteCounter, audioStatus, muloStatus, btStatus, calcDisp;
  private VuMeterView vuMeter;
  private Button listenBtn, modeBtn; private TextView langBtn;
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
    public void onTxDone() { runOnUiThread(() -> { if (audioStatus != null) audioStatus.setText(tr("TX FSK completata","FSK TX complete")); resetIdleTimer(); }); }
  };
  private final java.util.concurrent.ExecutorService rxExec = java.util.concurrent.Executors.newSingleThreadExecutor();
  private final MuloTransport.Listener muloCb = new MuloTransport.Listener() {
    public void onMuloStatus(String s) { muloInfo = s; runOnUiThread(() -> { if (muloStatus != null) muloStatus.setText(muloInfo + (apkUrl.isEmpty() ? "" : "\nAPK: " + apkUrl)); }); }
    public void onPeerUpdate(int count, String info) { muloInfo = BustaStore.tr("Mulo attivo (","Mulo active (") + count + " peer) · " + info; runOnUiThread(() -> { if (muloStatus != null) muloStatus.setText(muloInfo + (apkUrl.isEmpty() ? "" : "\nAPK: " + apkUrl)); }); }
    public void onPacketReceived(byte[] pkt, String fromIp) { ingestPacketAsync(pkt, "MULO:" + fromIp); }
    public List<byte[]> getLocalPackets() { return collectLocalPackets(); }
  };
  private final BtTransport.Listener btCb = new BtTransport.Listener() {
    public void onBtStatus(String s) { btInfo = s; runOnUiThread(() -> { if (btStatus != null) btStatus.setText(btInfo); }); }
    public void onBtPacket(byte[] pkt, String peer) { ingestPacketAsync(pkt, "BT:" + peer); }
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
  private boolean isEn() { return "en".equals(BustaStore.getLang(this)); }
  private String tr(String it, String en) { return isEn() ? en : it; }
  private String trRoom(String r) { return "Principale".equals(r) ? tr("Principale","Main") : r; }
  private String flipInfo(String s) { if (s == null) return null; String[][] mp = {{"Mulo fermo · 0 peer","Mulo stopped · 0 peers"},{"Mulo attivo (beacon opaco) · IP ","Mulo active (opaque beacon) · IP "},{"Nessun peer vicino","No nearby peers"},{"Mulo attivo (","Mulo active ("},{"BT fermo · usa dispositivi associati","BT stopped · use paired devices"},{"BT fermo (radio spenta)","BT stopped (radio off)"},{"BT fermo (server RFCOMM chiuso)","BT stopped (RFCOMM server closed)"},{"BT RFCOMM in ascolto (","BT RFCOMM listening ("},{"Pronto (RS-FEC + WAV · ","Ready (RS-FEC + WAV · "},{"Lenta 31b","Slow 31b"},{"Ascolto fermo","Listening stopped"},{"In ascolto FSK ","Listening FSK "}}; for (String[] p : mp) s = isEn() ? s.replace(p[0], p[1]) : s.replace(p[1], p[0]); return s; }
  private Button sendBtn;
  private void updateLangUi() { if (langBtn != null) langBtn.setText(isEn() ? "EN" : "IT"); if (sendBtn != null) sendBtn.setText(tr("Invia","Send")); if (railBtns != null && railBtns.get("OPZ") != null) railBtns.get("OPZ").setText(isEn() ? "OPT" : "OPZ"); muloInfo = flipInfo(muloInfo); btInfo = flipInfo(btInfo); updateModeUi(); }
  private void updateModeUi() {
    if (modeBtn != null) {
      modeBtn.setText(clearMode ? "OM" : "AES");
      modeBtn.setBackground(box(clearMode ? 0xFF7C2D12 : 0xFF132620, clearMode ? 0xFFF97316 : 0xFF10B981, 8));
      modeBtn.setTextColor(clearMode ? 0xFFFDBA74 : 0xFF10B981);
    }
    if (msgInput != null) msgInput.setHint(clearMode ? tr("IN CHIARO OM (non cifrato, max 240B)...","OM CLEAR-TEXT (unencrypted, max 240B)...") : tr("Messaggio AES-256 (auto-ZIP + opaco)...","AES-256 message (auto-ZIP + opaque)..."));
  }
  private void showLegalWarning(final boolean blocking) {
    String txt = isEn() ? ("BustaZero is open-source software (GPLv3) with no servers or accounts, designed for offline resilience, privacy and technical experimentation.\n\n- By default the app starts in OM (Clear-Text) mode to comply with amateur radio regulations.\n- You can enable AES-256 encryption via the OM/AES button or set it as default in OPT, under your sole responsibility.\n- Encryption is prohibited on amateur radio (OM) and PMR446 bands: use AES only on permitted channels (local audio/WAV, Wi-Fi, Bluetooth, QR/PNG or free ISM bands).\n- The user is solely responsible for complying with applicable laws; the developers disclaim all liability.") : ("BustaZero e software open-source (GPLv3) senza server ne account, pensato per resilienza offline, privacy e sperimentazione tecnica.\n\n- Di default l app parte in modalita OM (In Chiaro) per rispettare le norme radioamatoriali.\n- Puoi attivare la cifratura AES-256 dal tasto OM/AES o impostarla come predefinita in OPZ, sotto tua esclusiva responsabilita.\n- Sulle bande radioamatoriali (OM) e PMR446 la cifratura e vietata: usa AES solo su canali consentiti (audio/WAV locale, Wi-Fi, Bluetooth, QR/PNG o bande ISM libere).\n- L utente e l unico responsabile del rispetto delle leggi vigenti; gli sviluppatori declinano ogni responsabilita.");
    AlertDialog.Builder b = new AlertDialog.Builder(this).setTitle(tr("WARNING · Avviso Legale","WARNING · Legal Notice")).setMessage(txt).setCancelable(!blocking)
      .setPositiveButton(blocking ? tr("Sono consapevole e accetto","I understand and accept") : tr("Chiudi","Close"), (d, w) -> { if (blocking) BustaStore.setLegalAccepted(this, true); });
    if (blocking) b.setNegativeButton(tr("Esci","Exit"), (d, w) -> { if (isVaultUnlocked()) lockToCalc(); finishAffinity(); });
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
  private void saveActiveVault() throws java.io.IOException {
    if (activeVaultKey == null) throw new java.io.IOException(tr("Vault bloccato","Vault locked"));
    BustaStore.saveVault(this, vault, activeVaultKey, decoyMode);
  }
  private boolean saveActiveVaultSafe() {
    try { saveActiveVault(); return true; }
    catch (Exception ex) { runOnUiThread(() -> Toast.makeText(this, tr("Errore salvataggio vault: ","Vault save error: ") + ex.getMessage(), Toast.LENGTH_LONG).show()); return false; }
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
      clearMode = BustaStore.isDefaultClearMode(this); selectChannel("AUTO"); renderMessages(); buildOpz(); updateLangUi(); updateModeUi(); updateByteCounter(); resetIdleTimer();
      if (!asDecoy && !BustaStore.isLegalAccepted(this)) showLegalWarning(true);
    } catch (Exception ex) {
      Toast.makeText(this, BustaStore.tr("Errore sblocco vault: ","Vault unlock error: ") + ex.getMessage(), Toast.LENGTH_LONG).show();
    }
  }
  private byte[] ecdhWirePacket() {
    if (ecdhMyPkt == null) return null;
    return vault.obfuscatePackets ? BustaCrypto.obfuscatePacket(ecdhMyPkt) : ecdhMyPkt;
  }
  private MessageService msgService() { return new MessageService(vault, vaultLock, this::saveActiveVault, System::currentTimeMillis); }
  private List<byte[]> collectLocalPackets() {
    if (activeVaultKey == null) return new ArrayList<>();
    MessageService.CollectResult cr = msgService().collectOutgoingPackets();
    if (ecdhAnnounce && ecdhMyPkt != null) cr.packets.add(ecdhWirePacket());
    if (cr.purged) runOnUiThread(() -> { renderHeader(); renderMessages(); });
    return cr.packets;
  }
  private int dp(int v) { return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()); }
  private GradientDrawable box(int bg, int stroke, int rad) {
    GradientDrawable g = new GradientDrawable(); g.setColor(bg); g.setCornerRadius(dp(rad));
    if (stroke != 0) g.setStroke(dp(1), stroke); return g;
  }
  protected void onCreate(Bundle b) {
    super.onCreate(b); BustaStore.getLang(this); muloInfo = flipInfo(muloInfo); btInfo = flipInfo(btInfo);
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
    langBtn = new TextView(this);
    langBtn.setText(isEn() ? "EN" : "IT"); langBtn.setGravity(Gravity.CENTER); langBtn.setTextSize(11); langBtn.setTypeface(Typeface.DEFAULT_BOLD);
    langBtn.setTextColor(0xFF7DD3FC); langBtn.setBackground(box(0xFF1E293B, 0xFF0284C7, 10)); langBtn.setPadding(dp(2), dp(10), dp(2), dp(10));
    LinearLayout.LayoutParams lgl = new LinearLayout.LayoutParams(-1, -2); lgl.setMargins(0, 0, 0, dp(6)); langBtn.setLayoutParams(lgl);
    langBtn.setOnClickListener(v -> { BustaStore.setLang(this, isEn() ? "it" : "en"); updateLangUi(); updateModeUi(); renderHeader(); buildOpz(); renderMessages(); Toast.makeText(this, isEn() ? "Language: English" : "Lingua: Italiano", Toast.LENGTH_SHORT).show(); });
    rail.addView(langBtn);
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
    msgInput = new EditText(this); msgInput.setHint(tr("Messaggio (auto-ZIP + opaco)...","Message (auto-ZIP + opaque)...")); msgInput.setHintTextColor(0xFF64748B); msgInput.setTextColor(0xFFE5E7EB);
    msgInput.setTextSize(14); msgInput.setBackground(box(0xFF0B0F14, 0xFF273244, 10)); msgInput.setPadding(dp(10), dp(8), dp(10), dp(8));
    msgInput.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1f)); hardenField(msgInput);
    byteCounter = new TextView(this); byteCounter.setText("0/202"); byteCounter.setTextColor(0xFF94A3B8); byteCounter.setTextSize(11); byteCounter.setPadding(dp(6), 0, dp(6), 0);
    msgInput.addTextChangedListener(new TextWatcher() {
      public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
      public void onTextChanged(CharSequence s, int a, int b, int c) {}
      public void afterTextChanged(Editable s) { updateByteCounter(); }
    });
    sendBtn = mkBtn(tr("Invia","Send"), 0xFF10B981, 0xFF052E16); sendBtn.setOnClickListener(v -> sendCurrent());
    modeBtn = mkMiniBtn("AES", 0xFF132620, 0xFF10B981); LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(-2, -2); mlp.setMargins(0, 0, dp(6), 0); modeBtn.setLayoutParams(mlp); modeBtn.setOnClickListener(v -> { clearMode = !clearMode; updateLangUi(); updateModeUi(); updateByteCounter(); renderHeader(); renderMessages(); Toast.makeText(this, clearMode ? tr("Modalita: OM (In Chiaro)","Mode: OM (Clear-Text)") : tr("Modalita: AES-256 (Cifrato)","Mode: AES-256 (Encrypted)"), Toast.LENGTH_SHORT).show(); });
    composer.addView(modeBtn); composer.addView(msgInput); composer.addView(byteCounter); composer.addView(sendBtn); right.addView(composer);
    main.addView(rail); main.addView(right);
    calcOverlay = buildCalc();
    setupOverlay = buildSetup();
    calcOverlay.setVisibility(startLocked ? View.VISIBLE : View.GONE);
    setupOverlay.setVisibility((!setupDone && !wiped) ? View.VISIBLE : View.GONE);
    root.addView(main); root.addView(calcOverlay); root.addView(setupOverlay);
    setContentView(root);
    AppUpdater.cleanupCache(this); clearMode = BustaStore.isDefaultClearMode(this); buildOpz(); selectChannel("AUTO"); renderMessages(); updateLangUi(); updateModeUi(); updateByteCounter(); resetIdleTimer();
    if (!setupDone && !wiped && !BustaStore.isLegalAccepted(this)) showLegalWarning(true);
  }
  protected void onPause() {
    super.onPause();
    appResumed = false;
    lockHandler.removeCallbacks(lockTask);
    if (suppressNextPauseLock) return;
    if (isVaultUnlocked() && BustaStore.isSetupDone(this) && !BustaStore.isWiped(this) && BustaStore.isLockOnPause(this)) lockToCalc();
  }
  protected void onResume() {
    super.onResume();
    appResumed = true;
    suppressNextPauseLock = false;
    if (isVaultUnlocked()) {
      boolean purged;
      synchronized (vaultLock) { purged = BustaStore.purgeExpired(vault) > 0; if (purged) { try { saveActiveVault(); } catch (Exception ignored) {} } }
      if (purged) { renderHeader(); renderMessages(); }
    }
    if (pendingInstallApk) {
      pendingInstallApk = false;
      if (isVaultUnlocked() && new java.io.File(getCacheDir(), ApkProvider.FILE_NAME).isFile()) {
        if (getPackageManager().canRequestPackageInstalls()) {
          lockHandler.postDelayed(() -> { if (appResumed && isVaultUnlocked()) launchApkInstaller(); }, 250);
        } else {
          Toast.makeText(this, tr("Permesso non attivo: se l'hai abilitato, riapri l'app e ripremi Aggiorna App.","Permission not active: if enabled, reopen app and tap Update App again."), Toast.LENGTH_LONG).show();
        }
      }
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
    TextView t = new TextView(this); t.setText("BustaZero v" + AppUpdater.getCurrentVersionName(this) + tr(" · Primo Avvio"," · First Setup")); t.setTextColor(0xFF10B981); t.setTextSize(20); t.setTypeface(Typeface.DEFAULT_BOLD); box.addView(t);
    TextView s = new TextView(this); s.setText(tr("Vault blindato con PIN (PBKDF2 100k) + Android Keystore TEE. Nessuna chiave salvata in chiaro.","PIN-hardened vault (PBKDF2 100k) + Android Keystore TEE. No plaintext keys stored.")); s.setTextColor(0xFF94A3B8); s.setTextSize(13); s.setPadding(0, dp(6), 0, dp(14)); box.addView(s);
    EditText eKey = addFieldTo(box, tr("Chiave stanza Principale (AES-256)","Main room key (AES-256)"), BustaCrypto.genPassphrase(), false);
    Button gen = mkBtn(tr("Genera Nuova Chiave","Generate New Key"), 0xFF1E293B, 0xFF38BDF8);
    gen.setOnClickListener(v -> eKey.setText(BustaCrypto.genPassphrase())); box.addView(gen);
    EditText eUp = addFieldTo(box, tr("PIN Sblocco Calcolatrice (min 4 cifre)","Calculator Unlock PIN (min 4 digits)"), "", true);
    EditText eDp = addFieldTo(box, tr("PIN Civetta / Vault finto (opzionale, diverso)","Decoy PIN / Fake vault (optional, different)"), "", true);
    EditText ePp = addFieldTo(box, tr("PIN Panico Wipe irreversibile (diverso)","Irreversible Panic Wipe PIN (different)"), "", true);
    Button go = mkBtn(tr("Attiva Vault Blindato","Enable Hardened Vault"), 0xFF10B981, 0xFF052E16);
    LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(-1, -2); gp.setMargins(0, dp(14), 0, 0); go.setLayoutParams(gp);
    go.setOnClickListener(v -> {
      String k = eKey.getText().toString().trim(), u = eUp.getText().toString().trim(), d = eDp.getText().toString().trim(), p = ePp.getText().toString().trim();
      if (k.length() < 6 || u.length() < 4 || p.length() < 4 || u.equals(p)) { Toast.makeText(this, tr("Chiave >=6 car., PIN >=4 cifre e diversi tra loro","Key >=6 chars, PIN >=4 digits and different"), Toast.LENGTH_LONG).show(); return; }
      if (!d.isEmpty() && (d.length() < 4 || d.equals(u) || d.equals(p))) { Toast.makeText(this, BustaStore.tr("PIN Civetta >=4 cifre e diverso dagli altri","Decoy PIN >=4 digits and different"), Toast.LENGTH_LONG).show(); return; }
      try {
        BustaStore.UnlockResult ur = BustaStore.setup(this, u, p, d, k);
        decoyMode = false;
        synchronized (vaultLock) { BustaCrypto.wipe(activeVaultKey); activeVaultKey = ur.key; vault = ur.vault; }
        setupOverlay.setVisibility(View.GONE); calcOverlay.setVisibility(View.GONE);
        buildOpz(); renderHeader(); renderMessages(); updateByteCounter(); resetIdleTimer();
      } catch (Exception ex) { Toast.makeText(this, BustaStore.tr("Errore setup: ","Setup error: ") + ex.getMessage(), Toast.LENGTH_LONG).show(); }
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
    StringBuilder sb = new StringBuilder(BustaStore.tr("Rilevati possibili rischi sul dispositivo:\n\n","Possible device risks detected:\n\n"));
    for (String t : threats) sb.append("- ").append(t).append("\n");
    sb.append(BustaStore.tr("\nI servizi di Accessibilita possono leggere il testo a schermo. Verifica nelle Impostazioni Android se li riconosci.","\nAccessibility services can read on-screen text. Check Android Settings if you recognize them."));
    new AlertDialog.Builder(this).setTitle(tr("Audit Sicurezza","Security Audit")).setMessage(sb.toString()).setPositiveButton("OK", null).show();
  }
  private void renderHeader() {
    headerBox.removeAllViews(); muloStatus = null; audioStatus = null; btStatus = null; vuMeter = null;
    TextView title = new TextView(this); title.setTextColor(0xFFE5E7EB); title.setTextSize(15); title.setTypeface(Typeface.DEFAULT_BOLD);
    TextView sub = new TextView(this); sub.setTextColor(0xFF94A3B8); sub.setTextSize(12); sub.setPadding(0, dp(2), 0, dp(6));
    headerBox.addView(title); headerBox.addView(sub);
    LinearLayout row = new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL);
    String actName; int entryCnt; boolean obfOn, relayOn;
    synchronized (vaultLock) { actName = vault.getActiveKey().name; entryCnt = vault.entries.size(); obfOn = vault.obfuscatePackets; relayOn = vault.blindRelay; }
    if ("AUTO".equals(activeCh)) {
      title.setText(tr("AUTO · Stanza [","AUTO · Room [") + trRoom(actName) + "]");
      sub.setText(tr("Buste: ","Envelopes: ") + entryCnt + " · " + (clearMode ? tr("OM CHIARO","OM CLEAR") : (obfOn ? tr("Opaco","Opaque") : "Raw")) + " · " + BustaStore.getSecurityBadge(this, decoyMode));
      final List<String> threats = isVaultUnlocked() ? SecGuard.auditThreats(this) : Collections.emptyList();
      if (!threats.isEmpty()) {
        TextView warn = new TextView(this);
        warn.setText(tr("AVVISO ANTI-SPIA: ","ANTI-SPY WARNING: ") + threats.size() + BustaStore.tr(" servizio/i rilevati (tocca)"," service(s) detected (tap)"));
        warn.setTextColor(0xFFFCA5A5); warn.setTextSize(11); warn.setTypeface(Typeface.DEFAULT_BOLD);
        warn.setBackground(box(0xFF2B1418, 0xFFEF4444, 8)); warn.setPadding(dp(8), dp(5), dp(8), dp(5));
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(-1, -2); wlp.setMargins(0, 0, 0, dp(6)); warn.setLayoutParams(wlp);
        warn.setOnClickListener(v -> showThreatsDialog(threats));
        headerBox.addView(warn);
      }
      Button bRm = mkBtn(tr("Stanza","Room"), 0xFF132620, 0xFF10B981); bRm.setOnClickListener(v -> showRoomPicker());
      Button bEc = mkBtn("ECDH", 0xFF1E293B, 0xFFC084FC);
      LinearLayout.LayoutParams lpe = new LinearLayout.LayoutParams(-2, -2); lpe.setMargins(dp(6), 0, 0, 0); bEc.setLayoutParams(lpe);
      bEc.setOnClickListener(v -> showEcdhDialog("", ""));
      Button imp = mkBtn(tr("Importa","Import"), 0xFF1E293B, 0xFF38BDF8);
      LinearLayout.LayoutParams lpi = new LinearLayout.LayoutParams(-2, -2); lpi.setMargins(dp(6), 0, 0, 0); imp.setLayoutParams(lpi);
      imp.setOnClickListener(v -> showImportDialog("AUTO"));
      row.addView(bRm); row.addView(bEc); row.addView(imp);
    } else if ("MULO".equals(activeCh)) {
      title.setText("MULO · Wi-Fi P2P · Relay " + (relayOn ? "ON" : "OFF"));
      muloStatus = sub; sub.setText(muloInfo + (apkUrl.isEmpty() ? "" : "\nAPK: " + apkUrl));
      Button bm = mkBtn(mulo.isRunning() ? tr("Ferma Mulo","Stop Mulo") : tr("Avvia Mulo","Start Mulo"), mulo.isRunning() ? 0xFF7F1D1D : 0xFF10B981, mulo.isRunning() ? 0xFFFECACA : 0xFF052E16);
      bm.setOnClickListener(v -> { if (mulo.isRunning()) { mulo.stopMulo(); muloInfo = BustaStore.tr("Mulo fermo · 0 peer","Mulo stopped · 0 peers"); } else { mulo.startMulo(muloCb); } renderHeader(); });
      Button ba = mkBtn(mulo.isApkRunning() ? "Stop APK" : tr("Condividi APK","Share APK"), 0xFF1E293B, 0xFFF59E0B);
      LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(-2, -2); lp1.setMargins(dp(6), 0, 0, 0); ba.setLayoutParams(lp1);
      ba.setOnClickListener(v -> { if (mulo.isApkRunning()) { mulo.stopApkServer(); apkUrl = ""; } else { apkUrl = mulo.startApkServer(this, muloCb); Toast.makeText(this, tr("Apri da altro telefono: ","Open from another phone: ") + apkUrl, Toast.LENGTH_LONG).show(); } renderHeader(); });
      Button bi = mkBtn(tr("Importa","Import"), 0xFF1E293B, 0xFF38BDF8);
      LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(-2, -2); lp2.setMargins(dp(6), 0, 0, 0); bi.setLayoutParams(lp2);
      bi.setOnClickListener(v -> showImportDialog("MULO"));
      row.addView(bm); row.addView(ba); row.addView(bi);
    } else if ("BT".equals(activeCh)) {
      title.setText("BT · RFCOMM · Relay " + (relayOn ? "ON" : "OFF"));
      btStatus = sub; sub.setText(btInfo);
      Button bs = mkBtn(bt.isListening() ? tr("Ferma BT","Stop BT") : tr("Avvia BT","Start BT"), bt.isListening() ? 0xFF7F1D1D : 0xFF10B981, bt.isListening() ? 0xFFFECACA : 0xFF052E16);
      bs.setOnClickListener(v -> {
        if (bt.isListening()) { stopBtAndPromptRadio(); }
        else ensureBtPerm(() -> { bt.startServer(this, btCb); renderHeader(); });
      });
      Button bp = mkBtn("Sync Peer", 0xFF1E293B, 0xFF38BDF8);
      LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(-2, -2); lp1.setMargins(dp(6), 0, 0, 0); bp.setLayoutParams(lp1);
      bp.setOnClickListener(v -> ensureBtPerm(this::showBtPeerDialog));
      Button bi = mkBtn(tr("Importa","Import"), 0xFF1E293B, 0xFFF59E0B);
      LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(-2, -2); lp2.setMargins(dp(6), 0, 0, 0); bi.setLayoutParams(lp2);
      bi.setOnClickListener(v -> showImportDialog("BT"));
      row.addView(bs); row.addView(bp); row.addView(bi);
    } else if ("AUDIO".equals(activeCh)) {
      String spd = modem.isSlowMode() ? "31b" : "63b";
      title.setText("Modem FSK 2.0 · RS-FEC · " + spd);
      audioStatus = sub; sub.setText(modem.isListening() ? (BustaStore.tr("In ascolto FSK ","Listening FSK ") + spd + " (RS-FEC + v0.2)...") : (BustaStore.tr("Pronto (RS-FEC + WAV · ","Ready (RS-FEC + WAV · ") + (modem.isSlowMode() ? BustaStore.tr("Lenta 31b","Slow 31b") : "Std 63b") + ")"));
      vuMeter = new VuMeterView(this);
      LinearLayout.LayoutParams vp = new LinearLayout.LayoutParams(-1, dp(36)); vp.setMargins(0, 0, 0, dp(6)); vuMeter.setLayoutParams(vp);
      vuMeter.setRsBadge(lastRsBadge); headerBox.addView(vuMeter);
      Button tx = mkBtn(tr("TX ultima","TX last"), 0xFF10B981, 0xFF052E16);
      tx.setOnClickListener(v -> { BustaStore.Entry last = null; synchronized (vaultLock) { if (!vault.entries.isEmpty()) last = vault.entries.get(vault.entries.size() - 1).copy(); } if (last == null) { Toast.makeText(this, BustaStore.tr("Scrivi prima un messaggio","Type a message first"), Toast.LENGTH_SHORT).show(); return; } txEntry(last); });
      listenBtn = mkBtn(modem.isListening() ? "Stop Mic" : tr("Ascolta","Listen"), 0xFF1E293B, 0xFFF59E0B);
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2); lp.setMargins(dp(6), 0, 0, 0); listenBtn.setLayoutParams(lp);
      listenBtn.setOnClickListener(v -> toggleListen());
      Button mb = mkBtn(modem.isSlowMode() ? BustaStore.tr("Lenta 31b","Slow 31b") : "Std 63b", modem.isSlowMode() ? 0xFF1E3A5F : 0xFF1E293B, 0xFF38BDF8);
      LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(-2, -2); lp2.setMargins(dp(6), 0, 0, 0); mb.setLayoutParams(lp2);
      mb.setOnClickListener(v -> { boolean was = modem.isListening(); if (was) modem.stopListening(); modem.setSlowMode(!modem.isSlowMode()); if (was) lockHandler.postDelayed(() -> { if (!modem.isListening()) modem.startListening(modemCb); renderHeader(); }, 150); renderHeader(); });
      row.addView(tx); row.addView(listenBtn); row.addView(mb);
      headerBox.addView(row);
      LinearLayout row2 = new LinearLayout(this); row2.setOrientation(LinearLayout.HORIZONTAL);
      LinearLayout.LayoutParams r2p = new LinearLayout.LayoutParams(-1, -2); r2p.setMargins(0, dp(6), 0, 0); row2.setLayoutParams(r2p);
      Button bSave = mkBtn(tr("Salva WAV","Save WAV"), 0xFF1E293B, 0xFF10B981);
      bSave.setOnClickListener(v -> { BustaStore.Entry last = null; synchronized (vaultLock) { if (!vault.entries.isEmpty()) last = vault.entries.get(vault.entries.size() - 1).copy(); } if (last == null) { Toast.makeText(this, BustaStore.tr("Scrivi prima un messaggio","Type a message first"), Toast.LENGTH_SHORT).show(); return; } try { startExportWav(BustaCrypto.fromHex(last.hex), "busta_" + last.id); } catch (Exception ex) {} });
      Button bOpen = mkBtn(tr("Apri WAV","Open WAV"), 0xFF1E293B, 0xFF38BDF8);
      LinearLayout.LayoutParams lp3 = new LinearLayout.LayoutParams(-2, -2); lp3.setMargins(dp(6), 0, 0, 0); bOpen.setLayoutParams(lp3);
      bOpen.setOnClickListener(v -> startImportWav());
      row2.addView(bSave); row2.addView(bOpen); headerBox.addView(row2);
      return;
    } else {
      title.setText(tr("Opzioni & Sicurezza · BustaZero v","Options & Security · BustaZero v") + AppUpdater.getCurrentVersionName(this));
      sub.setText("Vault: " + BustaStore.getSecurityBadge(this, decoyMode) + BustaStore.tr(" · Opaco:"," · Opaque:") + (obfOn ? "ON" : "OFF") + BustaStore.tr(" · Icona:"," · Icon:") + (isCalcIconEnabled() ? "Calc" : "BZ"));
    }
    if (row.getChildCount() > 0) headerBox.addView(row);
  }
  private void showRoomPicker() {
    String[] items = new String[vault.keys.size() + 2];
    for (int i = 0; i < vault.keys.size(); i++) {
      BustaStore.KeyProfile k = vault.keys.get(i);
      items[i] = (k.name.equals(vault.activeKeyName) ? BustaStore.tr("[ATTIVA] ","[ACTIVE] ") : "") + trRoom(k.name);
    }
    items[vault.keys.size()] = BustaStore.tr("+ Nuova Stanza / Chiave manuale","+ New Room / Manual Key");
    items[vault.keys.size() + 1] = BustaStore.tr("+ Scambio Chiavi ECDH (P-256)","+ ECDH Key Exchange (P-256)");
    new AlertDialog.Builder(this).setTitle(tr("Seleziona Stanza / Contatto","Select Room / Contact"))
      .setItems(items, (d, which) -> {
        if (which < vault.keys.size()) {
          synchronized (vaultLock) { vault.activeKeyName = vault.keys.get(which).name; vault.getActivePass(); saveActiveVaultSafe(); }
          renderHeader(); buildOpz();
        } else if (which == vault.keys.size()) { showAddKeyDialog(null); }
        else { showEcdhDialog("", ""); }
      }).setNegativeButton(tr("Chiudi","Close"), null).show();
  }
  private void showAddKeyDialog(final BustaStore.KeyProfile existing) {
    LinearLayout lay = new LinearLayout(this); lay.setOrientation(LinearLayout.VERTICAL); lay.setPadding(dp(16), dp(8), dp(16), dp(4));
    EditText eName = addFieldTo(lay, tr("Nome stanza o contatto","Room or contact name"), existing == null ? "" : existing.name, false);
    if (existing != null) eName.setEnabled(false);
    EditText eKey = addFieldTo(lay, tr("Chiave segreta AES-256","Secret AES-256 key"), existing == null ? BustaCrypto.genPassphrase() : existing.pass, false);
    Button bGen = mkBtn(tr("Genera chiave casuale","Generate random key"), 0xFF1E293B, 0xFF38BDF8);
    bGen.setOnClickListener(v -> eKey.setText(BustaCrypto.genPassphrase())); lay.addView(bGen);
    new AlertDialog.Builder(this).setTitle(existing == null ? BustaStore.tr("Nuova Stanza / Contatto","New Room / Contact") : BustaStore.tr("Modifica Chiave","Edit Key")).setView(lay)
      .setPositiveButton(tr("Salva","Save"), (d, w) -> {
        String nm = eName.getText().toString().trim(), kp = eKey.getText().toString().trim();
        if (nm.isEmpty() || kp.length() < 6) { Toast.makeText(this, BustaStore.tr("Nome richiesto e chiave >=6 car.","Name required and key >=6 chars"), Toast.LENGTH_LONG).show(); return; }
        synchronized (vaultLock) { vault.upsertKey(nm, kp, true); saveActiveVaultSafe(); }
        int dec = recheckRelays();
        renderHeader(); buildOpz(); renderMessages();
        Toast.makeText(this, tr("Stanza ","Room ") + nm + BustaStore.tr(" salvata"," saved") + (dec > 0 ? (BustaStore.tr(" · decifrate "," · decrypted ") + dec + " relay") : ""), Toast.LENGTH_LONG).show();
      }).setNegativeButton(tr("Annulla","Cancel"), null).show();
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
      tvInfo.setText(tr("Tua chiave pubblica P-256 · FP: ","Your P-256 public key · FP: ") + myFp + " (" + myWire.length + "B" + (vault.obfuscatePackets ? BustaStore.tr(" opaco"," opaque") : "") + ")\nCondividi con QR, Stego Foto, Audio, WAV, HEX o Mulo/BT.");
      tvInfo.setTextColor(0xFF94A3B8); tvInfo.setTextSize(12); tvInfo.setPadding(0, 0, 0, dp(8)); lay.addView(tvInfo);
      LinearLayout r1 = new LinearLayout(this); r1.setOrientation(LinearLayout.HORIZONTAL);
      Button bCopy = mkMiniBtn(tr("Copia HEX","Copy HEX"), 0xFF1E293B, 0xFFE5E7EB);
      bCopy.setOnClickListener(v -> { ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE); cm.setPrimaryClip(ClipData.newPlainText("BustaZero-ECDH", myHex)); Toast.makeText(this, BustaStore.tr("Pubkey ECDH copiata","ECDH pubkey copied"), Toast.LENGTH_SHORT).show(); });
      Button bQr = mkMiniBtn(tr("QR/Foto","QR/Photo"), 0xFF1E293B, 0xFFC084FC); LinearLayout.LayoutParams m1 = new LinearLayout.LayoutParams(-2, -2); m1.setMargins(dp(5), 0, 0, 0); bQr.setLayoutParams(m1);
      bQr.setOnClickListener(v -> showQrDialog(BustaStore.tr("QR Chiave Pubblica ECDH","ECDH Public Key QR"), myHex, "FP: " + myFp + " · P-256", "ecdh_" + myFp));
      Button bTx = mkMiniBtn("TX Audio", 0xFF1E293B, 0xFF10B981); LinearLayout.LayoutParams m2 = new LinearLayout.LayoutParams(-2, -2); m2.setMargins(dp(5), 0, 0, 0); bTx.setLayoutParams(m2);
      bTx.setOnClickListener(v -> { if (modem.isListening()) modem.stopListening(); modem.transmitAsync(myWire, modemCb); Toast.makeText(this, BustaStore.tr("TX Audio ECDH avviata","ECDH Audio TX started"), Toast.LENGTH_SHORT).show(); });
      Button bWav = mkMiniBtn("WAV", 0xFF1E293B, 0xFFF59E0B); LinearLayout.LayoutParams m3 = new LinearLayout.LayoutParams(-2, -2); m3.setMargins(dp(5), 0, 0, 0); bWav.setLayoutParams(m3);
      bWav.setOnClickListener(v -> startExportWav(myWire, "ecdh_" + myFp));
      r1.addView(bCopy); r1.addView(bQr); r1.addView(bTx); r1.addView(bWav); lay.addView(r1);
      LinearLayout r2 = new LinearLayout(this); r2.setOrientation(LinearLayout.HORIZONTAL); r2.setPadding(0, dp(6), 0, dp(6));
      Button bAnn = mkMiniBtn(tr("Annuncia Mulo/BT: ","Announce Mulo/BT: ") + (ecdhAnnounce ? "ON" : "OFF"), ecdhAnnounce ? 0xFF132620 : 0xFF1E293B, ecdhAnnounce ? 0xFF10B981 : 0xFF94A3B8);
      bAnn.setOnClickListener(v -> { ecdhAnnounce = !ecdhAnnounce; bAnn.setText(tr("Annuncia Mulo/BT: ","Announce Mulo/BT: ") + (ecdhAnnounce ? "ON" : "OFF")); bAnn.setTextColor(ecdhAnnounce ? 0xFF10B981 : 0xFF94A3B8); });
      Button bReg = mkMiniBtn(tr("Nuova Coppia","New Keypair"), 0xFF1E293B, 0xFF38BDF8); LinearLayout.LayoutParams m4 = new LinearLayout.LayoutParams(-2, -2); m4.setMargins(dp(6), 0, 0, 0); bReg.setLayoutParams(m4);
      bReg.setOnClickListener(v -> { ecdhPair = null; ecdhMyPkt = null; showEcdhDialog(prefillHex, prefillName); });
      r2.addView(bAnn); r2.addView(bReg); lay.addView(r2);
      EditText ePeer = addFieldTo(lay, tr("Chiave pubblica peer (HEX opaco o B2...)","Peer public key (opaque HEX or B2...)"), prefillHex == null ? "" : prefillHex, false);
      EditText eRoom = addFieldTo(lay, tr("Nome nuova stanza/contatto","New room/contact name"), (prefillName != null && !prefillName.isEmpty()) ? prefillName : (BustaStore.tr("Contatto-","Contact-") + (vault.keys.size() + 1)), false);
      new AlertDialog.Builder(this).setTitle(tr("Scambio Chiavi ECDH P-256","ECDH P-256 Key Exchange")).setView(sv)
        .setPositiveButton(tr("Deriva Chiave AES","Derive AES Key"), (d, w) -> {
          try {
            String pHex = ePeer.getText().toString().trim(), rName = eRoom.getText().toString().trim();
            if (pHex.isEmpty() || rName.isEmpty()) { Toast.makeText(this, BustaStore.tr("Inserisci HEX peer e nome stanza","Enter peer HEX and room name"), Toast.LENGTH_LONG).show(); return; }
            byte[] peerInner = BustaCrypto.deobfuscatePacket(BustaCrypto.fromHex(pHex));
            EcdhHelper.Packet ep = EcdhHelper.parse(peerInner);
            String shared = EcdhHelper.deriveSharedPass(ecdhPair.getPrivate(), ep.pubKey);
            String sas = EcdhHelper.sas(ecdhPair.getPublic(), ep.pubKey);
            ecdhAnnounce = false;
            synchronized (vaultLock) { vault.upsertKey(rName, shared, true); saveActiveVaultSafe(); }
            int dec = recheckRelays();
            renderHeader(); buildOpz(); renderMessages();
            new AlertDialog.Builder(this).setTitle(tr("Chiave ECDH Attivata","ECDH Key Activated"))
              .setMessage(tr("Stanza: ","Room: ") + rName + "\nPeer FP: " + ep.fp + BustaStore.tr("\n\nCodice verifica SAS: ","\n\nSAS verification code: ") + sas + BustaStore.tr("\n\nVerifica a voce che sull altro telefono il SAS sia identico.","\n\nVerify aloud that the SAS matches on the other phone.") + (dec > 0 ? (BustaStore.tr("\nDecifrate ","\nDecrypted ") + dec + BustaStore.tr(" buste in relay."," envelopes in relay.")) : ""))
              .setPositiveButton("OK", null).show();
          } catch (Exception ex) { Toast.makeText(this, BustaStore.tr("Errore ECDH: ","ECDH error: ") + ex.getMessage(), Toast.LENGTH_LONG).show(); }
        }).setNegativeButton(tr("Chiudi","Close"), null).show();
    } catch (Exception ex) { Toast.makeText(this, "ECDH err: " + ex.getMessage(), Toast.LENGTH_LONG).show(); }
  }
  private int recheckRelays() { return msgService().recheckRelays(); }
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
    btInfo = off ? BustaStore.tr("BT fermo (radio spenta)","BT stopped (radio off)") : BustaStore.tr("BT fermo (server RFCOMM chiuso)","BT stopped (RFCOMM server closed)");
    renderHeader();
    if (!off && bt.isEnabled(this)) {
      new AlertDialog.Builder(this).setTitle(tr("Server BT fermato","BT server stopped"))
        .setMessage(tr("Android 13+ blocca lo spegnimento automatico del Bluetooth. Vuoi aprire le impostazioni BT per spegnerlo?","Android 13+ blocks automatic Bluetooth turn-off. Open BT settings to turn it off?"))
        .setPositiveButton(tr("Apri BT","Open BT"), (d, w) -> { suppressNextPauseLock = true; try { startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)); } catch (Exception ex) { suppressNextPauseLock = false; } })
        .setNegativeButton(tr("Lascia acceso","Keep on"), null).show();
    }
  }
  private void showBtPeerDialog() {
    List<BluetoothDevice> devs = bt.getPairedDevices(this);
    if (devs.isEmpty()) { btInfo = BustaStore.tr("Associa prima il telefono peer nelle impostazioni BT","Pair the peer phone in BT settings first"); renderHeader(); return; }
    String[] labels = new String[devs.size()];
    for (int i = 0; i < devs.size(); i++) {
      String n = BustaStore.tr("Dispositivo","Device"); try { String dn = devs.get(i).getName(); if (dn != null && !dn.isEmpty()) n = dn; } catch (Exception ignored) {}
      labels[i] = n + " (" + devs.get(i).getAddress() + ")";
    }
    new AlertDialog.Builder(this).setTitle(tr("Sync Bluetooth con peer associato","Bluetooth sync with paired peer"))
      .setItems(labels, (d, which) -> bt.syncWithDevice(this, devs.get(which), btCb))
      .setNegativeButton(tr("Annulla","Cancel"), null).show();
  }
  private void showStegoExportPicker(final String hex, final String fileBase) {
    try {
      pendingStegoPkt = BustaCrypto.fromHex(hex);
      pendingStegoBase = fileBase;
    } catch (Exception ex) { Toast.makeText(this, BustaStore.tr("HEX non valido","Invalid HEX"), Toast.LENGTH_SHORT).show(); return; }
    String[] opts = {BustaStore.tr("Scegli una tua foto (consigliato)","Choose your own photo (recommended)"), BustaStore.tr("Genera immagine casuale","Generate random image")};
    new AlertDialog.Builder(this).setTitle(tr("Steganografia PNG (LSB)","PNG Steganography (LSB)"))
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
          } catch (Exception ex) { Toast.makeText(this, BustaStore.tr("Errore stego: ","Stego error: ") + ex.getMessage(), Toast.LENGTH_LONG).show(); }
        }
      }).setNegativeButton(tr("Annulla","Cancel"), null).show();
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
      TextView info = new TextView(this); info.setText(caption + " · QR v" + qr.version + " (" + qr.mode + BustaStore.tr(")\nStego Foto: invia sempre come File/Documento PNG",")\nStego Photo: always send as PNG File/Document"));
      info.setTextColor(0xFF94A3B8); info.setTextSize(11); info.setGravity(Gravity.CENTER); info.setPadding(0, dp(10), 0, 0);
      lay.addView(iv); lay.addView(info);
      new AlertDialog.Builder(this).setTitle(title).setView(lay)
        .setPositiveButton(tr("Salva QR","Save QR"), (d, w) -> {
          pendingQrBmp = bmp; suppressNextPauseLock = true;
          Intent it = new Intent(Intent.ACTION_CREATE_DOCUMENT);
          it.addCategory(Intent.CATEGORY_OPENABLE); it.setType("image/png");
          it.putExtra(Intent.EXTRA_TITLE, fileBase + "_qr.png");
          try { startActivityForResult(it, REQ_SAVE_PNG); } catch (Exception ex) { suppressNextPauseLock = false; }
        })
        .setNeutralButton(tr("Stego Foto","Stego Photo"), (d, w) -> showStegoExportPicker(hex, fileBase))
        .setNegativeButton(tr("Chiudi","Close"), null).show();
    } catch (Exception ex) { Toast.makeText(this, BustaStore.tr("Errore QR: ","QR error: ") + ex.getMessage(), Toast.LENGTH_LONG).show(); }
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
    } catch (Exception ex) { suppressNextPauseLock = false; Toast.makeText(this, BustaStore.tr("Errore WAV: ","WAV error: ") + ex.getMessage(), Toast.LENGTH_SHORT).show(); }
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
      else { btInfo = BustaStore.tr("Bluetooth non attivato","Bluetooth not enabled"); renderHeader(); }
      return;
    }
    if (res != RESULT_OK || data == null || data.getData() == null) return;
    final Uri uri = data.getData();
    if (req == REQ_SAVE_WAV && pendingWavPkt != null) {
      final byte[] pkt = pendingWavPkt; final boolean slow = modem.isSlowMode();
      new Thread(() -> {
        try (OutputStream os = getContentResolver().openOutputStream(uri)) {
          if (os == null) throw new Exception(BustaStore.tr("Impossibile aprire file","Unable to open file"));
          byte[] wav = AudioFskModem.encodeWav(pkt, slow);
          os.write(wav); os.flush();
          final int kb = Math.max(1, wav.length / 1024);
          runOnUiThread(() -> {
            if (audioStatus != null) audioStatus.setText(tr("WAV esportato (","WAV exported (") + kb + " KB · " + (slow ? "31b" : "63b") + ")");
            Toast.makeText(this, BustaStore.tr("WAV salvato (","WAV saved (") + kb + " KB)", Toast.LENGTH_SHORT).show();
          });
        } catch (Exception ex) {
          runOnUiThread(() -> Toast.makeText(this, BustaStore.tr("Errore salvataggio WAV: ","WAV save error: ") + ex.getMessage(), Toast.LENGTH_LONG).show());
        }
      }).start();
    } else if (req == REQ_SAVE_PNG && pendingQrBmp != null) {
      final Bitmap bmp = pendingQrBmp;
      new Thread(() -> {
        try (OutputStream os = getContentResolver().openOutputStream(uri)) {
          if (os == null) throw new Exception(BustaStore.tr("Impossibile aprire file","Unable to open file"));
          bmp.compress(Bitmap.CompressFormat.PNG, 100, os); os.flush();
          runOnUiThread(() -> Toast.makeText(this, BustaStore.tr("QR PNG salvato","QR PNG saved"), Toast.LENGTH_SHORT).show());
        } catch (Exception ex) {
          runOnUiThread(() -> Toast.makeText(this, BustaStore.tr("Errore PNG: ","PNG error: ") + ex.getMessage(), Toast.LENGTH_LONG).show());
        }
      }).start();
    } else if (req == REQ_PICK_COVER && pendingStegoPkt != null) {
      final byte[] pkt = pendingStegoPkt;
      new Thread(() -> {
        try (InputStream is = getContentResolver().openInputStream(uri)) {
          if (is == null) throw new Exception(BustaStore.tr("Impossibile leggere foto","Unable to read photo"));
          Bitmap cover = StegoPng.decodeForCover(is);
          Bitmap outBmp = StegoPng.embed(cover, pkt);
          cover.recycle();
          pendingStegoBmp = outBmp;
          runOnUiThread(this::launchSaveStegoPng);
        } catch (Exception ex) {
          runOnUiThread(() -> Toast.makeText(this, BustaStore.tr("Errore stego foto: ","Stego photo error: ") + ex.getMessage(), Toast.LENGTH_LONG).show());
        }
      }).start();
    } else if (req == REQ_SAVE_STEGO && pendingStegoBmp != null) {
      final Bitmap bmp = pendingStegoBmp; pendingStegoBmp = null;
      new Thread(() -> {
        try (OutputStream os = getContentResolver().openOutputStream(uri)) {
          if (os == null) throw new Exception(BustaStore.tr("Impossibile salvare PNG","Unable to save PNG"));
          bmp.compress(Bitmap.CompressFormat.PNG, 100, os); os.flush();
          bmp.recycle();
          runOnUiThread(() -> Toast.makeText(this, BustaStore.tr("Foto Stego PNG salvata","Stego PNG photo saved"), Toast.LENGTH_SHORT).show());
        } catch (Exception ex) {
          runOnUiThread(() -> Toast.makeText(this, BustaStore.tr("Errore salvataggio stego: ","Stego save error: ") + ex.getMessage(), Toast.LENGTH_LONG).show());
        }
      }).start();
    } else if (req == REQ_OPEN_STEGO) {
      new Thread(() -> {
        try (InputStream is = getContentResolver().openInputStream(uri)) {
          if (is == null) throw new Exception(BustaStore.tr("Impossibile leggere PNG","Unable to read PNG"));
          final byte[] pkt = StegoPng.extract(is);
          runOnUiThread(() -> ingestPacket(pkt, "STEGO"));
        } catch (Exception ex) {
          runOnUiThread(() -> Toast.makeText(this, ex.getMessage(), Toast.LENGTH_LONG).show());
        }
      }).start();
    } else if (req == REQ_OPEN_WAV) {
      if (audioStatus != null) audioStatus.setText(tr("Decodifica WAV in corso...","Decoding WAV..."));
      new Thread(() -> {
        try (InputStream is = getContentResolver().openInputStream(uri)) {
          if (is == null) throw new Exception(BustaStore.tr("Impossibile leggere file","Unable to read file"));
          ByteArrayOutputStream baos = new ByteArrayOutputStream();
          byte[] buf = new byte[8192]; int n;
          while ((n = is.read(buf)) > 0) {
            if (baos.size() + n > 20 * 1024 * 1024) throw new Exception(BustaStore.tr("File troppo grande (max 20MB)","File too large (max 20MB)"));
            baos.write(buf, 0, n);
          }
          final AudioFskModem.WavDecodeResult r = AudioFskModem.decodeWav(baos.toByteArray());
          runOnUiThread(() -> {
            if (r.pkt != null) {
              lastRsBadge = r.corrected >= 0 ? ("RS " + r.corrected + "/16 OK") : "v0.2 OK";
              if (vuMeter != null) vuMeter.setRsBadge(lastRsBadge);
              if (audioStatus != null) audioStatus.setText(tr("WAV decodificato (","WAV decoded (") + r.mode + " · " + lastRsBadge + ")");
              ingestPacket(r.pkt, "WAV");
            } else {
              lastRsBadge = "WAV ERR";
              if (vuMeter != null) vuMeter.setRsBadge(lastRsBadge);
              if (audioStatus != null) audioStatus.setText(r.error);
              Toast.makeText(this, r.error, Toast.LENGTH_LONG).show();
            }
          });
        } catch (Exception ex) {
          runOnUiThread(() -> Toast.makeText(this, BustaStore.tr("Errore lettura WAV: ","WAV read error: ") + ex.getMessage(), Toast.LENGTH_LONG).show());
        }
      }).start();
    }
  }
  private void toggleListen() {
    if (modem.isListening()) { modem.stopListening(); if (listenBtn != null) listenBtn.setText(tr("Ascolta","Listen")); resetIdleTimer(); return; }
    if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { suppressNextPauseLock = true; requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_PERM_MIC); return; }
    modem.startListening(modemCb); if (listenBtn != null) listenBtn.setText("Stop Mic");
  }
  public void onRequestPermissionsResult(int req, String[] p, int[] r) {
    suppressNextPauseLock = false;
    if (req == REQ_PERM_MIC && r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED) toggleListen();
    else if (req == REQ_PERM_BT && r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED && pendingBtAction != null) { Runnable a = pendingBtAction; pendingBtAction = null; ensureBtPerm(a); }
  }
  private void txEntry(BustaStore.Entry e) {
    try { if (modem.isListening()) { modem.stopListening(); if (listenBtn != null) listenBtn.setText(tr("Ascolta","Listen")); } modem.transmitAsync(BustaCrypto.fromHex(e.hex), modemCb); }
    catch (Exception ex) { Toast.makeText(this, BustaStore.tr("Errore HEX: ","HEX error: ") + ex.getMessage(), Toast.LENGTH_SHORT).show(); }
  }
  private void sendCurrent() {
    if (!isVaultUnlocked()) return;
    String txt = msgInput.getText().toString().trim(); if (txt.isEmpty()) return;
    MessageService.SendResult sr = msgService().send(txt, activeCh, clearMode);
    if (sr.ok) { msgInput.setText(""); renderHeader(); renderMessages(); playMsgTone(false); }
    else if (sr.error != null && !sr.error.isEmpty()) Toast.makeText(this, sr.error, Toast.LENGTH_LONG).show();
  }
  private void ingestPacketAsync(final byte[] wire, final String ch) {
    final byte[] openKey = activeVaultKey;
    if (openKey == null || !isVaultUnlocked()) return;
    rxExec.execute(() -> {
      if (activeVaultKey != openKey) return;
      MessageService.ReceiveResult r = msgService().receive(wire, ch);
      runOnUiThread(() -> { if (activeVaultKey == openKey && isVaultUnlocked()) applyReceiveResult(wire, ch, r); });
    });
  }
  private void ingestPacket(byte[] wire, String ch) {
    if (!isVaultUnlocked()) return;
    applyReceiveResult(wire, ch, msgService().receive(wire, ch));
  }
  private void applyReceiveResult(byte[] wire, String ch, MessageService.ReceiveResult r) {
    boolean autoCh = ch != null && (ch.startsWith("MULO") || ch.startsWith("BT"));
    if (r.status == MessageService.Status.ECDH) {
      if (ecdhMyPkt != null && r.id.equals(BustaCrypto.packetId(ecdhMyPkt))) return;
      if (autoCh && !seenEcdhIds.add(r.id)) return;
      Toast.makeText(this, BustaStore.tr("Chiave ECDH ricevuta (","ECDH key received (") + r.ecdhFp + BustaStore.tr(") da ",") from ") + ch, Toast.LENGTH_LONG).show();
      showEcdhDialog(BustaCrypto.toHex(wire), r.ecdhLabel);
    } else if (r.status == MessageService.Status.ACCEPTED) {
      renderHeader(); renderMessages();
      if (!"RELAY".equals(r.roomLabel)) playMsgTone(true);
      if (r.isClear) Toast.makeText(this, BustaStore.tr("Ricevuta busta OM in chiaro ","Clear-text OM envelope received ") + r.id + " (" + r.wireBytes + "B)", Toast.LENGTH_SHORT).show();
      else Toast.makeText(this, BustaStore.tr("Ricevuta busta ","Envelope received ") + r.id + " [" + r.roomLabel + "] (" + r.wireBytes + "B)", Toast.LENGTH_SHORT).show();
    } else if (r.status == MessageService.Status.DUPLICATE) {
      if (!autoCh) Toast.makeText(this, (r.isClear ? BustaStore.tr("Busta OM ","OM Envelope ") : BustaStore.tr("Busta ","Envelope ")) + r.id + BustaStore.tr(" gia presente"," already exists"), Toast.LENGTH_SHORT).show();
    } else if (r.status == MessageService.Status.DROPPED_RELAY_OFF) {
      Toast.makeText(this, tr("Busta ignota scartata (Relay OFF)","Unknown envelope dropped (Relay OFF)"), Toast.LENGTH_SHORT).show();
    } else if (r.status == MessageService.Status.SAVE_FAILED) {
      Toast.makeText(this, tr("Errore salvataggio vault: ","Vault save error: ") + r.error, Toast.LENGTH_LONG).show();
    } else if (r.status == MessageService.Status.INVALID) {
      Toast.makeText(this, tr("Pacchetto invalido: ","Invalid packet: ") + r.error, Toast.LENGTH_SHORT).show();
    }
  }
  private void showImportDialog(String ch) {
    EditText et = new EditText(this); et.setHint(tr("Incolla HEX (opaca, B0/B1, ECDH B2 o OM B3)...","Paste HEX (opaque, B0/B1, ECDH B2 or OM B3)...")); et.setTextColor(0xFFE5E7EB); hardenField(et);
    new AlertDialog.Builder(this).setTitle(tr("Importa Busta / Chiave","Import Envelope / Key")).setView(et)
      .setPositiveButton(tr("Decifra HEX","Decrypt HEX"), (d, w) -> { try { ingestPacket(BustaCrypto.fromHex(et.getText().toString()), ch); } catch (Exception ex) { Toast.makeText(this, BustaStore.tr("HEX non valido","Invalid HEX"), Toast.LENGTH_SHORT).show(); } })
      .setNeutralButton(tr("Da Foto PNG","From PNG Photo"), (d, w) -> startImportStego())
      .setNegativeButton(tr("Annulla","Cancel"), null).show();
  }
  private void renderMessages() {
    msgList.removeAllViews();
    List<BustaStore.Entry> snap = new ArrayList<>();
    String actRoom;
    synchronized (vaultLock) { actRoom = vault.getActiveKey().name; for (BustaStore.Entry e : vault.entries) snap.add(e.copy()); }
    if (snap.isEmpty()) {
      TextView emp = new TextView(this); emp.setText(clearMode ? tr("Nessuna busta in coda. Scrivi sotto per generare un messaggio in chiaro OM (non cifrato).","No envelopes queued. Type below to create an OM clear-text message (unencrypted).") : (tr("Nessuna busta in coda. Scrivi sotto per generare una busta AES-256-GCM nella stanza [","No envelopes queued. Type below to create an AES-256-GCM envelope in room [") + trRoom(actRoom) + "]."));
      emp.setTextColor(0xFF64748B); emp.setTextSize(13); emp.setPadding(dp(8), dp(24), dp(8), dp(8)); msgList.addView(emp); return;
    }
    for (BustaStore.Entry e : snap) {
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
      Button bCopy = mkMiniBtn(tr("Copia","Copy"), 0xFF1E293B, 0xFFE5E7EB); LinearLayout.LayoutParams m1 = new LinearLayout.LayoutParams(-2, -2); m1.setMargins(dp(4), 0, 0, 0); bCopy.setLayoutParams(m1);
      bCopy.setOnClickListener(v -> { ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE); cm.setPrimaryClip(ClipData.newPlainText("BustaZero", e.hex)); Toast.makeText(this, BustaStore.tr("HEX copiato (","HEX copied (") + e.bytes + "B)", Toast.LENGTH_SHORT).show(); });
      Button bQr = mkMiniBtn("QR", 0xFF1E293B, 0xFFC084FC); LinearLayout.LayoutParams mq = new LinearLayout.LayoutParams(-2, -2); mq.setMargins(dp(4), 0, 0, 0); bQr.setLayoutParams(mq);
      bQr.setOnClickListener(v -> showQrDialog(BustaStore.tr("QR / Stego Busta","QR / Stego Envelope"), e.hex, BustaStore.tr("Busta ","Envelope ") + e.id + " [" + rm + "] · " + e.bytes + "B", "busta_" + e.id));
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
    secBox.setText(tr("Protezione: ","Protection: ") + BustaStore.getSecurityBadge(this, decoyMode) + tr(" · Anti-Spia: "," · Anti-Spy: ") + (threats.isEmpty() ? "OK" : (threats.size() + BustaStore.tr(" avvisi (tocca)"," alerts (tap)"))));
    secBox.setTextColor(threats.isEmpty() ? 0xFF6EE7B7 : 0xFFFCA5A5); secBox.setTextSize(12); secBox.setTypeface(Typeface.DEFAULT_BOLD);
    secBox.setBackground(box(threats.isEmpty() ? 0xFF0E241E : 0xFF2B1418, threats.isEmpty() ? 0xFF10B981 : 0xFFEF4444, 8));
    secBox.setPadding(dp(10), dp(8), dp(10), dp(8));
    if (!threats.isEmpty()) secBox.setOnClickListener(v -> showThreatsDialog(threats));
    opzBox.addView(secBox);
    Button bLeg = mkMiniBtn(tr("Avviso Legale & Normativa Radio","Legal Notice & Radio Compliance"), 0xFF1E293B, 0xFFF59E0B); LinearLayout.LayoutParams lglp = new LinearLayout.LayoutParams(-1, -2); lglp.setMargins(0, dp(6), 0, 0); bLeg.setLayoutParams(lglp); bLeg.setOnClickListener(v -> showLegalWarning(false)); opzBox.addView(bLeg);
    boolean defOm = decoyMode ? clearMode : BustaStore.isDefaultClearMode(this);
    Button bDefM = mkBtn(tr("Predefinito avvio: ","Startup default: ") + (defOm ? tr("OM (In Chiaro)","OM (Clear-Text)") : tr("AES-256 (Cifrato)","AES-256 (Encrypted)")), defOm ? 0xFF7C2D12 : 0xFF132620, defOm ? 0xFFFDBA74 : 0xFF10B981);
    LinearLayout.LayoutParams dmlp = new LinearLayout.LayoutParams(-1, -2); dmlp.setMargins(0, dp(6), 0, 0); bDefM.setLayoutParams(dmlp);
    bDefM.setOnClickListener(v -> { boolean nxt = !(decoyMode ? clearMode : BustaStore.isDefaultClearMode(this)); if (!decoyMode) BustaStore.setDefaultClearMode(this, nxt); clearMode = nxt; updateLangUi(); updateModeUi(); updateByteCounter(); renderHeader(); renderMessages(); buildOpz(); Toast.makeText(this, tr("Predefinito avvio: ","Startup default: ") + (nxt ? tr("OM (In Chiaro)","OM (Clear-Text)") : tr("AES-256 (Cifrato)","AES-256 (Encrypted)")), Toast.LENGTH_SHORT).show(); });
    opzBox.addView(bDefM);
    addSectionTitle(opzBox, tr("Offuscazione & Camuffamento","Obfuscation & Stealth"));
    LinearLayout obfRow = new LinearLayout(this); obfRow.setOrientation(LinearLayout.HORIZONTAL);
    Button bObf = mkBtn(tr("Pacchetti opachi: ","Opaque packets: ") + (vault.obfuscatePackets ? "ON" : "OFF"), vault.obfuscatePackets ? 0xFF132620 : 0xFF1E293B, vault.obfuscatePackets ? 0xFF10B981 : 0xFF94A3B8);
    bObf.setOnClickListener(v -> { synchronized (vaultLock) { vault.obfuscatePackets = !vault.obfuscatePackets; saveActiveVaultSafe(); } buildOpz(); renderHeader(); updateByteCounter(); });
    boolean calcIco = isCalcIconEnabled();
    Button bIco = mkBtn(tr("Icona: ","Icon: ") + (calcIco ? tr("Calcolatrice","Calculator") : "BustaZero"), calcIco ? 0xFF1E3A5F : 0xFF1E293B, calcIco ? 0xFF38BDF8 : 0xFFE5E7EB);
    LinearLayout.LayoutParams lpi = new LinearLayout.LayoutParams(-2, -2); lpi.setMargins(dp(6), 0, 0, 0); bIco.setLayoutParams(lpi);
    bIco.setOnClickListener(v -> {
      if (decoyMode) return;
      final boolean nextCalc = !isCalcIconEnabled();
      new AlertDialog.Builder(this).setTitle(tr("Cambia Icona Launcher","Change Launcher Icon"))
        .setMessage(tr("Impostare icona e nome nel launcher su ","Set launcher icon and name to ") + (nextCalc ? tr("Calcolatrice","Calculator") : "BustaZero") + tr("? Il launcher Android impiega qualche secondo ad aggiornarsi.","? The Android launcher takes a few seconds to update."))
        .setPositiveButton(tr("Conferma","Confirm"), (d, w) -> { setCalcIcon(nextCalc); buildOpz(); renderHeader(); })
        .setNegativeButton(tr("Annulla","Cancel"), null).show();
    });
    obfRow.addView(bObf); obfRow.addView(bIco); opzBox.addView(obfRow);
    addSectionTitle(opzBox, tr("Rubrica Chiavi (Stanze / Contatti)","Keybook (Rooms / Contacts)"));
    List<BustaStore.KeyProfile> kSnap; String actK;
    synchronized (vaultLock) { kSnap = new ArrayList<>(vault.keys); actK = vault.activeKeyName; }
    for (final BustaStore.KeyProfile k : kSnap) {
      boolean on = k.name.equals(actK);
      LinearLayout kr = new LinearLayout(this); kr.setOrientation(LinearLayout.HORIZONTAL); kr.setGravity(Gravity.CENTER_VERTICAL);
      kr.setBackground(box(on ? 0xFF132620 : 0xFF121821, on ? 0xFF10B981 : 0xFF273244, 8)); kr.setPadding(dp(8), dp(6), dp(8), dp(6));
      LinearLayout.LayoutParams klp = new LinearLayout.LayoutParams(-1, -2); klp.setMargins(0, 0, 0, dp(6)); kr.setLayoutParams(klp);
      TextView kn = new TextView(this); kn.setText((on ? "* " : "") + trRoom(k.name)); kn.setTextColor(on ? 0xFF10B981 : 0xFFE5E7EB); kn.setTextSize(13); kn.setTypeface(Typeface.DEFAULT_BOLD);
      kn.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1f));
      Button bUse = mkMiniBtn(on ? tr("Attiva","Activate") : BustaStore.tr("Usa","Use"), on ? 0xFF064E3B : 0xFF1E293B, on ? 0xFF6EE7B7 : 0xFFE5E7EB);
      bUse.setOnClickListener(v -> { synchronized (vaultLock) { vault.activeKeyName = k.name; vault.getActivePass(); saveActiveVaultSafe(); } buildOpz(); renderHeader(); });
      Button bEd = mkMiniBtn(BustaStore.tr("Mod","Edit"), 0xFF1E293B, 0xFF38BDF8); LinearLayout.LayoutParams me = new LinearLayout.LayoutParams(-2, -2); me.setMargins(dp(4), 0, 0, 0); bEd.setLayoutParams(me);
      bEd.setOnClickListener(v -> showAddKeyDialog(k));
      kr.addView(kn); kr.addView(bUse); kr.addView(bEd);
      if (kSnap.size() > 1) {
        Button bDel = mkMiniBtn("X", 0xFF2B1418, 0xFFFCA5A5); LinearLayout.LayoutParams md = new LinearLayout.LayoutParams(-2, -2); md.setMargins(dp(4), 0, 0, 0); bDel.setLayoutParams(md);
        bDel.setOnClickListener(v -> {
          synchronized (vaultLock) { vault.keys.remove(k); vault.getActivePass(); saveActiveVaultSafe(); }
          buildOpz(); renderHeader();
        });
        kr.addView(bDel);
      }
      opzBox.addView(kr);
    }
    LinearLayout kAct = new LinearLayout(this); kAct.setOrientation(LinearLayout.HORIZONTAL);
    Button bNewK = mkBtn(tr("+ Nuova Chiave","+ New Key"), 0xFF1E293B, 0xFF38BDF8); bNewK.setOnClickListener(v -> showAddKeyDialog(null));
    Button bEcdh = mkBtn(tr("Scambio ECDH P-256","ECDH P-256 Exchange"), 0xFF1E293B, 0xFFC084FC); LinearLayout.LayoutParams lpe = new LinearLayout.LayoutParams(-2, -2); lpe.setMargins(dp(6), 0, 0, 0); bEcdh.setLayoutParams(lpe);
    bEcdh.setOnClickListener(v -> showEcdhDialog("", ""));
    kAct.addView(bNewK); kAct.addView(bEcdh); opzBox.addView(kAct);
    addSectionTitle(opzBox, tr("Mulo Cieco & Auto-Distruzione","Blind Mulo & Auto-Expire"));
    LinearLayout dtnRow = new LinearLayout(this); dtnRow.setOrientation(LinearLayout.HORIZONTAL);
    Button bRel = mkBtn("Relay: " + (vault.blindRelay ? "ON" : "OFF"), vault.blindRelay ? 0xFF132620 : 0xFF1E293B, vault.blindRelay ? 0xFF10B981 : 0xFF94A3B8);
    bRel.setOnClickListener(v -> { synchronized (vaultLock) { vault.blindRelay = !vault.blindRelay; saveActiveVaultSafe(); } buildOpz(); renderHeader(); });
    Button bTtl = mkBtn("TTL: " + vault.defaultTtlHours + "h", 0xFF1E293B, 0xFFF59E0B); LinearLayout.LayoutParams lpt = new LinearLayout.LayoutParams(-2, -2); lpt.setMargins(dp(6), 0, 0, 0); bTtl.setLayoutParams(lpt);
    bTtl.setOnClickListener(v -> {
      int[] opts = {4, 8, 24, 72}; int next = opts[0];
      for (int i = 0; i < opts.length; i++) if (opts[i] == vault.defaultTtlHours) { next = opts[(i + 1) % opts.length]; break; }
      synchronized (vaultLock) { vault.defaultTtlHours = next; saveActiveVaultSafe(); }
      buildOpz(); renderHeader();
    });
    Button bExp = mkBtn("Chat: " + fmtLocalExp(vault.localExpireHours), 0xFF1E293B, 0xFF38BDF8); LinearLayout.LayoutParams lpx = new LinearLayout.LayoutParams(-2, -2); lpx.setMargins(dp(6), 0, 0, 0); bExp.setLayoutParams(lpx);
    bExp.setOnClickListener(v -> {
      int[] opts = {0, 1, 6, 24, 168}; int next = opts[0];
      for (int i = 0; i < opts.length; i++) if (opts[i] == vault.localExpireHours) { next = opts[(i + 1) % opts.length]; break; }
      synchronized (vaultLock) { vault.localExpireHours = next; BustaStore.purgeExpired(vault); saveActiveVaultSafe(); }
      buildOpz(); renderHeader(); renderMessages();
    });
    dtnRow.addView(bRel); dtnRow.addView(bTtl); dtnRow.addView(bExp); opzBox.addView(dtnRow);
    LinearLayout dtnRow2 = new LinearLayout(this); dtnRow2.setOrientation(LinearLayout.HORIZONTAL); dtnRow2.setPadding(0, dp(6), 0, 0);
    Button bPurge = mkMiniBtn(tr("Pulisci scaduti","Clean expired"), 0xFF1E293B, 0xFF94A3B8);
    bPurge.setOnClickListener(v -> {
      int rm; synchronized (vaultLock) { rm = BustaStore.purgeExpired(vault); if (rm > 0) saveActiveVaultSafe(); }
      renderHeader(); renderMessages(); Toast.makeText(this, tr("Rimossi ","Removed ") + rm + tr(" elementi scaduti"," expired items"), Toast.LENGTH_SHORT).show();
    });
    Button bRetry = mkMiniBtn(tr("Ritenta Decifratura","Retry Decryption"), 0xFF1E293B, 0xFF10B981); LinearLayout.LayoutParams lpr = new LinearLayout.LayoutParams(-2, -2); lpr.setMargins(dp(6), 0, 0, 0); bRetry.setLayoutParams(lpr);
    bRetry.setOnClickListener(v -> { int d = recheckRelays(); renderHeader(); renderMessages(); Toast.makeText(this, tr("Decifrate ","Decrypted ") + d + tr(" buste relay"," relay envelopes"), Toast.LENGTH_SHORT).show(); });
    Button bClr = mkMiniBtn(tr("Svuota chat","Clear chat"), 0xFF2B1418, 0xFFFCA5A5); LinearLayout.LayoutParams lpc = new LinearLayout.LayoutParams(-2, -2); lpc.setMargins(dp(6), 0, 0, 0); bClr.setLayoutParams(lpc);
    bClr.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle(tr("Svuota chat","Clear chat")).setMessage(tr("Elimina tutte le buste salvate mantenendo le chiavi?","Delete all saved envelopes while keeping keys?")).setPositiveButton(tr("Svuota","Clear"), (d, w) -> { synchronized (vaultLock) { vault.entries.clear(); saveActiveVaultSafe(); } renderHeader(); renderMessages(); }).setNegativeButton(tr("Annulla","Cancel"), null).show());
    dtnRow2.addView(bPurge); dtnRow2.addView(bRetry); dtnRow2.addView(bClr); opzBox.addView(dtnRow2);
    addSectionTitle(opzBox, tr("Auto-Lock Calcolatrice","Calculator Auto-Lock"));
    boolean lpOn = BustaStore.isLockOnPause(this);
    int lkSec = BustaStore.getAutoLockSec(this);
    LinearLayout lkRow = new LinearLayout(this); lkRow.setOrientation(LinearLayout.HORIZONTAL);
    Button bLp = mkBtn(tr("Blocco su Home: ","Lock on Home: ") + (lpOn ? "ON" : "OFF"), lpOn ? 0xFF132620 : 0xFF1E293B, lpOn ? 0xFF10B981 : 0xFF94A3B8);
    bLp.setOnClickListener(v -> { if (!decoyMode) BustaStore.setLockOnPause(this, !BustaStore.isLockOnPause(this)); buildOpz(); });
    Button bTo = mkBtn(tr("Inattivita: ","Inactivity: ") + fmtLockSec(lkSec), 0xFF1E293B, 0xFF38BDF8); LinearLayout.LayoutParams lpto = new LinearLayout.LayoutParams(-2, -2); lpto.setMargins(dp(6), 0, 0, 0); bTo.setLayoutParams(lpto);
    bTo.setOnClickListener(v -> {
      int[] opts = {0, 30, 60, 180, 300}; int next = opts[0];
      for (int i = 0; i < opts.length; i++) if (opts[i] == lkSec) { next = opts[(i + 1) % opts.length]; break; }
      if (!decoyMode) { BustaStore.setAutoLockSec(this, next); resetIdleTimer(); }
      buildOpz();
    });
    lkRow.addView(bLp); lkRow.addView(bTo); opzBox.addView(lkRow);
    addSectionTitle(opzBox, tr("Suoni Messaggi","Message Sounds"));
    boolean sndTx = BustaStore.isSoundTx(this), sndRx = BustaStore.isSoundRx(this);
    LinearLayout sndRow = new LinearLayout(this); sndRow.setOrientation(LinearLayout.HORIZONTAL);
    Button bSndTx = mkBtn(tr("Invio: ","Send: ") + (sndTx ? "ON" : "OFF"), sndTx ? 0xFF132620 : 0xFF1E293B, sndTx ? 0xFF10B981 : 0xFF94A3B8);
    bSndTx.setOnClickListener(v -> { boolean nxt = !BustaStore.isSoundTx(this); if (!decoyMode) BustaStore.setSoundTx(this, nxt); buildOpz(); if (nxt && !decoyMode) playMsgTone(false); });
    Button bSndRx = mkBtn(tr("Ricezione: ","Receive: ") + (sndRx ? "ON" : "OFF"), sndRx ? 0xFF132620 : 0xFF1E293B, sndRx ? 0xFF10B981 : 0xFF94A3B8);
    LinearLayout.LayoutParams lsr = new LinearLayout.LayoutParams(-2, -2); lsr.setMargins(dp(6), 0, 0, 0); bSndRx.setLayoutParams(lsr);
    bSndRx.setOnClickListener(v -> { boolean nxt = !BustaStore.isSoundRx(this); if (!decoyMode) BustaStore.setSoundRx(this, nxt); buildOpz(); if (nxt && !decoyMode) playMsgTone(true); });
    sndRow.addView(bSndTx); sndRow.addView(bSndRx); opzBox.addView(sndRow);
    addSectionTitle(opzBox, tr("App & Aggiornamenti","App & Updates"));
    Button bUpd = mkBtn(tr("Aggiorna App (v","Update App (v") + AppUpdater.getCurrentVersionName(this) + ")", 0xFF1E3A5F, 0xFF38BDF8);
    bUpd.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
    bUpd.setOnClickListener(v -> checkAppUpdate());
    opzBox.addView(bUpd);
    addSectionTitle(opzBox, tr("Sicurezza & PIN","Security & PIN"));
    EditText eUpin = addFieldTo(opzBox, tr("Nuovo PIN Sblocco (vuoto = invariato)","New Unlock PIN (empty = unchanged)"), "", true);
    String dLbl = (!decoyMode && BustaStore.hasDuressPin(this)) ? tr("Nuovo PIN Civetta (attivo · vuoto = invariato)","New Decoy PIN (active · empty = unchanged)") : tr("Nuovo PIN Civetta / Vault finto (vuoto = invariato)","New Decoy PIN / Fake vault (empty = unchanged)");
    EditText eDpin = addFieldTo(opzBox, dLbl, "", true);
    EditText ePpin = addFieldTo(opzBox, tr("Nuovo PIN Panico (vuoto = invariato)","New Panic PIN (empty = unchanged)"), "", true);
    LinearLayout pinRow = new LinearLayout(this); pinRow.setOrientation(LinearLayout.HORIZONTAL);
    Button save = mkBtn(tr("Aggiorna PIN","Update PIN"), 0xFF10B981, 0xFF052E16);
    save.setOnClickListener(v -> {
      try {
        String u = eUpin.getText().toString().trim(), d = eDpin.getText().toString().trim(), p = ePpin.getText().toString().trim();
        if (u.isEmpty() && d.isEmpty() && p.isEmpty()) return;
        if ((!u.isEmpty() && u.length() < 4) || (!d.isEmpty() && d.length() < 4) || (!p.isEmpty() && p.length() < 4)) { Toast.makeText(this, tr("Ogni PIN richiede almeno 4 cifre","Each PIN requires at least 4 digits"), Toast.LENGTH_SHORT).show(); return; }
        if ((!u.isEmpty() && (u.equals(p) || u.equals(d))) || (!p.isEmpty() && p.equals(d))) { Toast.makeText(this, tr("I PIN devono essere tutti diversi","All PINs must be different"), Toast.LENGTH_SHORT).show(); return; }
        if (!decoyMode) BustaStore.updatePins(this, u, p, d, activeVaultKey);
        eUpin.setText(""); eDpin.setText(""); ePpin.setText(""); buildOpz();
        Toast.makeText(this, tr("PIN aggiornati e chiave re-wrapped","PINs updated and key re-wrapped"), Toast.LENGTH_SHORT).show();
      } catch (Exception ex) { Toast.makeText(this, tr("Errore: ","Error: ") + ex.getMessage(), Toast.LENGTH_LONG).show(); }
    });
    pinRow.addView(save);
    if (!decoyMode && BustaStore.hasDuressPin(this)) {
      Button bClrD = mkBtn(tr("Disattiva Civetta","Disable Decoy"), 0xFF1E293B, 0xFFF59E0B); LinearLayout.LayoutParams lcd = new LinearLayout.LayoutParams(-2, -2); lcd.setMargins(dp(6), 0, 0, 0); bClrD.setLayoutParams(lcd);
      bClrD.setOnClickListener(v -> { BustaStore.clearDuressPin(this); buildOpz(); Toast.makeText(this, tr("PIN Civetta disattivato","Decoy PIN disabled"), Toast.LENGTH_SHORT).show(); });
      pinRow.addView(bClrD);
    }
    opzBox.addView(pinRow);
    Button wipe = mkBtn(tr("Panic Wipe Irreversibile","Irreversible Panic Wipe"), 0xFF7F1D1D, 0xFFFECACA);
    LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(-1, -2); wp.setMargins(0, dp(14), 0, 0); wipe.setLayoutParams(wp);
    wipe.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle(tr("Conferma Panic Wipe","Confirm Panic Wipe")).setMessage(tr("Distrugge chiavi TEE, vault e buste lasciando solo la calcolatrice inerte. Procedere?","Destroys TEE keys, vault and envelopes leaving only an inert calculator. Proceed?")).setPositiveButton(tr("DISTRUGGI","DESTROY"), (d, w) -> doWipe(true)).setNegativeButton(tr("Annulla","Cancel"), null).show());
    opzBox.addView(wipe);
  }
  private void playMsgTone(boolean rx) {
    if (!appResumed || !isVaultUnlocked()) return;
    if (rx ? !BustaStore.isSoundRx(this) : !BustaStore.isSoundTx(this)) return;
    try {
      final ToneGenerator tg = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 75);
      int tone = rx ? ToneGenerator.TONE_PROP_BEEP2 : ToneGenerator.TONE_PROP_ACK;
      int ms = rx ? 180 : 90;
      tg.startTone(tone, ms);
      lockHandler.postDelayed(() -> { try { tg.release(); } catch (Throwable ignored) {} }, ms + 120);
    } catch (Throwable ignored) {}
  }
  private void checkAppUpdate() {
    if (updateBusy) { Toast.makeText(this, tr("Controllo gia in corso...","Check already running..."), Toast.LENGTH_SHORT).show(); return; }
    updateBusy = true;
    final boolean enLang = isEn();
    final long curCode = AppUpdater.getCurrentVersionCode(this);
    final String curName = AppUpdater.getCurrentVersionName(this);
    Toast.makeText(this, tr("Controllo repo in corso...","Checking repo..."), Toast.LENGTH_SHORT).show();
    new Thread(() -> {
      try {
        final AppUpdater.ReleaseInfo info = AppUpdater.fetchLatest(enLang);
        runOnUiThread(() -> {
          updateBusy = false;
          if (!isVaultUnlocked()) return;
          if (info.versionCode <= curCode) { Toast.makeText(this, tr("Gia aggiornato: v","Already up to date: v") + curName + " (" + curCode + ")", Toast.LENGTH_LONG).show(); return; }
          StringBuilder sb = new StringBuilder();
          sb.append(tr("Attuale: v","Current: v")).append(curName).append(" (").append(curCode).append(")\n");
          sb.append(tr("Nuova: v","New: v")).append(info.versionName).append(" (").append(info.versionCode).append(")");
          if (info.size > 0) sb.append(" · ").append((info.size + 1023) / 1024).append(" KB");
          if (!info.whatsNew.isEmpty()) sb.append("\n\n").append(info.whatsNew);
          new AlertDialog.Builder(this).setTitle(tr("Aggiornamento disponibile","Update available")).setMessage(sb.toString()).setPositiveButton(tr("Scarica e installa","Download & install"), (d, w) -> downloadAndInstallUpdate(info)).setNegativeButton(tr("Annulla","Cancel"), null).show();
        });
      } catch (final Exception ex) {
        runOnUiThread(() -> { updateBusy = false; Toast.makeText(this, tr("Errore controllo: ","Update check error: ") + ex.getMessage(), Toast.LENGTH_LONG).show(); });
      }
    }).start();
  }
  private void downloadAndInstallUpdate(final AppUpdater.ReleaseInfo info) {
    if (updateBusy) return;
    updateBusy = true;
    Toast.makeText(this, tr("Download e verifica SHA-256...","Downloading & verifying SHA-256..."), Toast.LENGTH_SHORT).show();
    new Thread(() -> {
      try {
        AppUpdater.downloadAndVerify(this, info);
        runOnUiThread(() -> { updateBusy = false; if (isVaultUnlocked()) launchApkInstaller(); });
      } catch (final Exception ex) {
        runOnUiThread(() -> { updateBusy = false; Toast.makeText(this, tr("Errore download/verifica: ","Download/verify error: ") + ex.getMessage(), Toast.LENGTH_LONG).show(); });
      }
    }).start();
  }
  private void launchApkInstaller() {
    try {
      if (!getPackageManager().canRequestPackageInstalls()) {
        new AlertDialog.Builder(this).setTitle(tr("Permesso installazione","Install permission")).setMessage(tr("Abilita Installa app sconosciute per BustaZero e torna indietro: l'installazione ripartira da sola (se Android/MIUI riavvia l'app, riaprila e premi di nuovo Aggiorna App).","Enable Install unknown apps for BustaZero and go back: installation will resume automatically (if Android/MIUI restarts the app, reopen it and tap Update App again).")).setPositiveButton(tr("Apri impostazioni","Open settings"), (d, w) -> { pendingInstallApk = true; suppressNextPauseLock = true; try { startActivityForResult(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())), REQ_INSTALL_PERM); } catch (Exception ex) { pendingInstallApk = false; suppressNextPauseLock = false; Toast.makeText(this, tr("Errore impostazioni: ","Settings error: ") + ex.getMessage(), Toast.LENGTH_LONG).show(); } }).setNegativeButton(tr("Annulla","Cancel"), null).show();
        return;
      }
      Uri uri = Uri.parse("content://" + ApkProvider.AUTHORITY + "/" + ApkProvider.FILE_NAME);
      Intent in = new Intent(Intent.ACTION_VIEW);
      in.setDataAndType(uri, "application/vnd.android.package-archive");
      in.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
      suppressNextPauseLock = true;
      startActivity(in);
    } catch (Exception ex) { suppressNextPauseLock = false; Toast.makeText(this, tr("Errore avvio installer: ","Installer error: ") + ex.getMessage(), Toast.LENGTH_LONG).show(); }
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
