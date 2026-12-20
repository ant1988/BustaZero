package it.ant1988.bustazero;
import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothDevice;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.*;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
public class MainActivity extends Activity {
  private static final int REQ_PERM_MIC = 101, REQ_PERM_BT = 102, REQ_SAVE_WAV = 201, REQ_OPEN_WAV = 202, REQ_SAVE_PNG = 203;
  private final AudioFskModem modem = new AudioFskModem();
  private final MuloTransport mulo = new MuloTransport();
  private final BtTransport bt = new BtTransport();
  private BustaStore.Vault vault = new BustaStore.Vault();
  private String activeCh = "AUTO", muloInfo = "Mulo fermo · 0 peer", btInfo = "BT fermo · usa dispositivi associati", apkUrl = "", lastRsBadge = "RS --";
  private byte[] pendingWavPkt = null;
  private Bitmap pendingQrBmp = null;
  private Runnable pendingBtAction = null;
  private final Map<String, TextView> railBtns = new LinkedHashMap<>();
  private LinearLayout headerBox, msgList, composer, opzBox, calcOverlay, setupOverlay;
  private ScrollView chatScroll, opzScroll;
  private EditText msgInput;
  private TextView byteCounter, audioStatus, muloStatus, btStatus, calcDisp;
  private VuMeterView vuMeter;
  private Button listenBtn;
  private String calcExpr = "0", calcOp = "", calcPin = "";
  private double calcAcc = 0;
  private boolean calcReset = false;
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
    public void onTxDone() { runOnUiThread(() -> { if (audioStatus != null) audioStatus.setText("TX FSK completata"); }); }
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
  private List<byte[]> collectLocalPackets() {
    List<byte[]> out = new ArrayList<>();
    synchronized (vault) { for (BustaStore.Entry e : vault.entries) { try { out.add(BustaCrypto.fromHex(e.hex)); } catch (Exception ignored) {} } }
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
    if (BustaStore.isSetupDone(this) && !BustaStore.isWiped(this)) vault = BustaStore.loadVault(this);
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
    hideBtn.setOnClickListener(v -> { modem.stopAll(); mulo.stopAll(); bt.stopServer(); apkUrl = ""; calcExpr = "0"; calcOp = ""; calcPin = ""; calcReset = false; calcDisp.setText("0"); calcOverlay.setVisibility(View.VISIBLE); });
    rail.addView(hideBtn);
    LinearLayout right = new LinearLayout(this); right.setOrientation(LinearLayout.VERTICAL); right.setLayoutParams(new LinearLayout.LayoutParams(0, -1, 1f));
    headerBox = new LinearLayout(this); headerBox.setOrientation(LinearLayout.VERTICAL); headerBox.setBackgroundColor(0xFF121821); headerBox.setPadding(dp(12), dp(10), dp(12), dp(10)); right.addView(headerBox);
    chatScroll = new ScrollView(this); chatScroll.setLayoutParams(new LinearLayout.LayoutParams(-1, 0, 1f));
    msgList = new LinearLayout(this); msgList.setOrientation(LinearLayout.VERTICAL); msgList.setPadding(dp(10), dp(10), dp(10), dp(10)); chatScroll.addView(msgList); right.addView(chatScroll);
    opzScroll = new ScrollView(this); opzScroll.setLayoutParams(new LinearLayout.LayoutParams(-1, 0, 1f)); opzScroll.setVisibility(View.GONE);
    opzBox = new LinearLayout(this); opzBox.setOrientation(LinearLayout.VERTICAL); opzBox.setPadding(dp(14), dp(14), dp(14), dp(14)); opzScroll.addView(opzBox); right.addView(opzScroll);
    composer = new LinearLayout(this); composer.setOrientation(LinearLayout.HORIZONTAL); composer.setGravity(Gravity.CENTER_VERTICAL); composer.setBackgroundColor(0xFF121821); composer.setPadding(dp(8), dp(8), dp(8), dp(8));
    msgInput = new EditText(this); msgInput.setHint("Messaggio (auto-ZIP, max 216B)..."); msgInput.setHintTextColor(0xFF64748B); msgInput.setTextColor(0xFFE5E7EB);
    msgInput.setTextSize(14); msgInput.setBackground(box(0xFF0B0F14, 0xFF273244, 10)); msgInput.setPadding(dp(10), dp(8), dp(10), dp(8));
    msgInput.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1f));
    byteCounter = new TextView(this); byteCounter.setText("0/216"); byteCounter.setTextColor(0xFF94A3B8); byteCounter.setTextSize(11); byteCounter.setPadding(dp(6), 0, dp(6), 0);
    msgInput.addTextChangedListener(new TextWatcher() {
      public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
      public void onTextChanged(CharSequence s, int a, int b, int c) {}
      public void afterTextChanged(Editable s) {
        String txt = s.toString();
        int raw = txt.getBytes(StandardCharsets.UTF_8).length;
        int eff = BustaCrypto.packedPayloadLen(txt);
        boolean z = eff < raw;
        byteCounter.setText(eff + "/216" + (z ? "Z" : ""));
        byteCounter.setTextColor(eff > 216 ? 0xFFEF4444 : (z ? 0xFF10B981 : 0xFF94A3B8));
      }
    });
    Button sendBtn = mkBtn("Invia", 0xFF10B981, 0xFF052E16); sendBtn.setOnClickListener(v -> sendCurrent());
    composer.addView(msgInput); composer.addView(byteCounter); composer.addView(sendBtn); right.addView(composer);
    main.addView(rail); main.addView(right);
    calcOverlay = buildCalc();
    setupOverlay = buildSetup();
    calcOverlay.setVisibility(BustaStore.isWiped(this) ? View.VISIBLE : View.GONE);
    setupOverlay.setVisibility((!BustaStore.isSetupDone(this) && !BustaStore.isWiped(this)) ? View.VISIBLE : View.GONE);
    root.addView(main); root.addView(calcOverlay); root.addView(setupOverlay);
    setContentView(root);
    buildOpz(); selectChannel("AUTO"); renderMessages();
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
    LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL); box.setBackgroundColor(0xFF0B0F14); box.setPadding(dp(20), dp(28), dp(20), dp(20)); box.setLayoutParams(new FrameLayout.LayoutParams(-1, -1));
    TextView t = new TextView(this); t.setText("BustaZero v0.4 · Primo Avvio"); t.setTextColor(0xFF10B981); t.setTextSize(20); t.setTypeface(Typeface.DEFAULT_BOLD); box.addView(t);
    TextView s = new TextView(this); s.setText("Nessun PIN o chiave di default. Imposta i tuoi codici: vengono salvati solo come hash PBKDF2."); s.setTextColor(0xFF94A3B8); s.setTextSize(13); s.setPadding(0, dp(6), 0, dp(16)); box.addView(s);
    EditText eKey = addFieldTo(box, "Chiave condivisa AES-256", BustaCrypto.genPassphrase(), false);
    Button gen = mkBtn("Genera Nuova Chiave", 0xFF1E293B, 0xFF38BDF8);
    gen.setOnClickListener(v -> eKey.setText(BustaCrypto.genPassphrase())); box.addView(gen);
    EditText eUp = addFieldTo(box, "PIN Sblocco Calcolatrice (min 4 cifre)", "", true);
    EditText ePp = addFieldTo(box, "PIN Panico Wipe irreversibile (diverso)", "", true);
    Button go = mkBtn("Attiva Vault Cifrato", 0xFF10B981, 0xFF052E16);
    LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(-1, -2); gp.setMargins(0, dp(14), 0, 0); go.setLayoutParams(gp);
    go.setOnClickListener(v -> {
      String k = eKey.getText().toString().trim(), u = eUp.getText().toString().trim(), p = ePp.getText().toString().trim();
      if (k.length() < 6 || u.length() < 4 || p.length() < 4 || u.equals(p)) { Toast.makeText(this, "Chiave >=6 car., PIN >=4 cifre e diversi tra loro", Toast.LENGTH_LONG).show(); return; }
      try { BustaStore.setup(this, u, p, k); vault = BustaStore.loadVault(this); setupOverlay.setVisibility(View.GONE); buildOpz(); renderHeader(); renderMessages(); }
      catch (Exception ex) { Toast.makeText(this, "Errore setup: " + ex.getMessage(), Toast.LENGTH_LONG).show(); }
    });
    box.addView(go); return box;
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
  private void renderHeader() {
    headerBox.removeAllViews(); muloStatus = null; audioStatus = null; btStatus = null; vuMeter = null;
    TextView title = new TextView(this); title.setTextColor(0xFFE5E7EB); title.setTextSize(15); title.setTypeface(Typeface.DEFAULT_BOLD);
    TextView sub = new TextView(this); sub.setTextColor(0xFF94A3B8); sub.setTextSize(12); sub.setPadding(0, dp(2), 0, dp(6));
    headerBox.addView(title); headerBox.addView(sub);
    LinearLayout row = new LinearLayout(this); row.setOrientation(LinearLayout.HORIZONTAL);
    if ("AUTO".equals(activeCh)) {
      title.setText("Canale AUTO · Vault AES-256-GCM");
      sub.setText("Buste: " + vault.entries.size() + " · Mulo:" + (mulo.isRunning() ? "ON" : "OFF") + " · BT:" + (bt.isListening() ? "ON" : "OFF") + " · Auto-ZIP");
      Button imp = mkBtn("Importa HEX", 0xFF1E293B, 0xFF38BDF8); imp.setOnClickListener(v -> showImportDialog("AUTO")); row.addView(imp);
    } else if ("MULO".equals(activeCh)) {
      title.setText("Modulo MULO · Sync Wi-Fi / Hotspot P2P");
      muloStatus = sub; sub.setText(muloInfo + (apkUrl.isEmpty() ? "" : "\nAPK: " + apkUrl));
      Button bm = mkBtn(mulo.isRunning() ? "Ferma Mulo" : "Avvia Mulo", mulo.isRunning() ? 0xFF7F1D1D : 0xFF10B981, mulo.isRunning() ? 0xFFFECACA : 0xFF052E16);
      bm.setOnClickListener(v -> { if (mulo.isRunning()) { mulo.stopMulo(); muloInfo = "Mulo fermo · 0 peer"; } else { mulo.startMulo(muloCb); } renderHeader(); });
      Button ba = mkBtn(mulo.isApkRunning() ? "Stop APK" : "Condividi APK", 0xFF1E293B, 0xFFF59E0B);
      LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(-2, -2); lp1.setMargins(dp(6), 0, 0, 0); ba.setLayoutParams(lp1);
      ba.setOnClickListener(v -> { if (mulo.isApkRunning()) { mulo.stopApkServer(); apkUrl = ""; } else { apkUrl = mulo.startApkServer(this, muloCb); Toast.makeText(this, "Apri da altro telefono: " + apkUrl, Toast.LENGTH_LONG).show(); } renderHeader(); });
      Button bi = mkBtn("HEX", 0xFF1E293B, 0xFF38BDF8);
      LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(-2, -2); lp2.setMargins(dp(6), 0, 0, 0); bi.setLayoutParams(lp2);
      bi.setOnClickListener(v -> showImportDialog("MULO"));
      row.addView(bm); row.addView(ba); row.addView(bi);
    } else if ("BT".equals(activeCh)) {
      title.setText("Modulo BT · Sync Bluetooth RFCOMM");
      btStatus = sub; sub.setText(btInfo);
      Button bs = mkBtn(bt.isListening() ? "Ferma BT" : "Avvia BT", bt.isListening() ? 0xFF7F1D1D : 0xFF10B981, bt.isListening() ? 0xFFFECACA : 0xFF052E16);
      bs.setOnClickListener(v -> {
        if (bt.isListening()) { bt.stopServer(); btInfo = "BT fermo"; renderHeader(); }
        else ensureBtPerm(() -> { bt.startServer(this, btCb); renderHeader(); });
      });
      Button bp = mkBtn("Sync Peer", 0xFF1E293B, 0xFF38BDF8);
      LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(-2, -2); lp1.setMargins(dp(6), 0, 0, 0); bp.setLayoutParams(lp1);
      bp.setOnClickListener(v -> ensureBtPerm(this::showBtPeerDialog));
      Button bi = mkBtn("HEX", 0xFF1E293B, 0xFFF59E0B);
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
      mb.setOnClickListener(v -> { boolean was = modem.isListening(); if (was) modem.stopListening(); modem.setSlowMode(!modem.isSlowMode()); if (was) new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> { if (!modem.isListening()) modem.startListening(modemCb); renderHeader(); }, 150); renderHeader(); });
      row.addView(tx); row.addView(listenBtn); row.addView(mb);
      headerBox.addView(row);
      LinearLayout row2 = new LinearLayout(this); row2.setOrientation(LinearLayout.HORIZONTAL);
      LinearLayout.LayoutParams r2p = new LinearLayout.LayoutParams(-1, -2); r2p.setMargins(0, dp(6), 0, 0); row2.setLayoutParams(r2p);
      Button bSave = mkBtn("Salva WAV", 0xFF1E293B, 0xFF10B981);
      bSave.setOnClickListener(v -> { if (vault.entries.isEmpty()) { Toast.makeText(this, "Scrivi prima un messaggio", Toast.LENGTH_SHORT).show(); return; } startExportWav(vault.entries.get(vault.entries.size() - 1)); });
      Button bOpen = mkBtn("Apri WAV", 0xFF1E293B, 0xFF38BDF8);
      LinearLayout.LayoutParams lp3 = new LinearLayout.LayoutParams(-2, -2); lp3.setMargins(dp(6), 0, 0, 0); bOpen.setLayoutParams(lp3);
      bOpen.setOnClickListener(v -> startImportWav());
      row2.addView(bSave); row2.addView(bOpen); headerBox.addView(row2);
      return;
    } else {
      title.setText("Opzioni & Sicurezza · BustaZero v0.4-dev");
      sub.setText("AES-256-GCM · Deflate · BT RFCOMM · QR · FLAG_SECURE");
    }
    if (row.getChildCount() > 0) headerBox.addView(row);
  }
  private void ensureBtPerm(Runnable action) {
    if (Build.VERSION.SDK_INT >= 31 && checkSelfPermission("android.permission.BLUETOOTH_CONNECT") != PackageManager.PERMISSION_GRANTED) {
      pendingBtAction = action;
      requestPermissions(new String[]{"android.permission.BLUETOOTH_CONNECT", "android.permission.BLUETOOTH_SCAN"}, REQ_PERM_BT);
      return;
    }
    action.run();
  }
  private void showBtPeerDialog() {
    List<BluetoothDevice> devs = bt.getPairedDevices(this);
    if (devs.isEmpty()) { Toast.makeText(this, "Attiva BT e associa prima il telefono peer nelle impostazioni Android", Toast.LENGTH_LONG).show(); return; }
    String[] labels = new String[devs.size()];
    for (int i = 0; i < devs.size(); i++) {
      String n = "Dispositivo"; try { String dn = devs.get(i).getName(); if (dn != null && !dn.isEmpty()) n = dn; } catch (Exception ignored) {}
      labels[i] = n + " (" + devs.get(i).getAddress() + ")";
    }
    new AlertDialog.Builder(this).setTitle("Sync Bluetooth con peer associato")
      .setItems(labels, (d, which) -> bt.syncWithDevice(this, devs.get(which), btCb))
      .setNegativeButton("Annulla", null).show();
  }
  private void showQrDialog(BustaStore.Entry e) {
    try {
      QrEncoder.Result qr = QrEncoder.encode(e.hex);
      final Bitmap bmp = QrEncoder.toBitmap(qr, 680);
      LinearLayout lay = new LinearLayout(this); lay.setOrientation(LinearLayout.VERTICAL); lay.setGravity(Gravity.CENTER_HORIZONTAL); lay.setPadding(dp(16), dp(12), dp(16), dp(8));
      ImageView iv = new ImageView(this); iv.setImageBitmap(bmp); iv.setAdjustViewBounds(true);
      iv.setLayoutParams(new LinearLayout.LayoutParams(dp(260), dp(260)));
      TextView info = new TextView(this); info.setText("Busta " + e.id + " · " + e.bytes + "B · QR v" + qr.version + " (" + qr.mode + ")\nScansiona e incolla in Importa HEX");
      info.setTextColor(0xFF94A3B8); info.setTextSize(11); info.setGravity(Gravity.CENTER); info.setPadding(0, dp(10), 0, 0);
      lay.addView(iv); lay.addView(info);
      new AlertDialog.Builder(this).setTitle("QR Code Busta Cifrata").setView(lay)
        .setPositiveButton("Salva PNG", (d, w) -> {
          pendingQrBmp = bmp;
          Intent it = new Intent(Intent.ACTION_CREATE_DOCUMENT);
          it.addCategory(Intent.CATEGORY_OPENABLE); it.setType("image/png");
          it.putExtra(Intent.EXTRA_TITLE, "busta_" + e.id + "_qr.png");
          startActivityForResult(it, REQ_SAVE_PNG);
        })
        .setNegativeButton("Chiudi", null).show();
    } catch (Exception ex) { Toast.makeText(this, "Errore QR: " + ex.getMessage(), Toast.LENGTH_LONG).show(); }
  }
  private void startExportWav(BustaStore.Entry e) {
    try {
      pendingWavPkt = BustaCrypto.fromHex(e.hex);
      String spd = modem.isSlowMode() ? "31b" : "63b";
      Intent it = new Intent(Intent.ACTION_CREATE_DOCUMENT);
      it.addCategory(Intent.CATEGORY_OPENABLE);
      it.setType("audio/x-wav");
      it.putExtra(Intent.EXTRA_TITLE, "busta_" + e.id + "_" + spd + ".wav");
      startActivityForResult(it, REQ_SAVE_WAV);
    } catch (Exception ex) { Toast.makeText(this, "Errore WAV: " + ex.getMessage(), Toast.LENGTH_SHORT).show(); }
  }
  private void startImportWav() {
    Intent it = new Intent(Intent.ACTION_OPEN_DOCUMENT);
    it.addCategory(Intent.CATEGORY_OPENABLE);
    it.setType("*/*");
    startActivityForResult(it, REQ_OPEN_WAV);
  }
  protected void onActivityResult(int req, int res, Intent data) {
    super.onActivityResult(req, res, data);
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
    if (modem.isListening()) { modem.stopListening(); if (listenBtn != null) listenBtn.setText("Ascolta"); return; }
    if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_PERM_MIC); return; }
    modem.startListening(modemCb); if (listenBtn != null) listenBtn.setText("Stop Mic");
  }
  public void onRequestPermissionsResult(int req, String[] p, int[] r) {
    if (req == REQ_PERM_MIC && r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED) toggleListen();
    else if (req == REQ_PERM_BT && r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED && pendingBtAction != null) { Runnable a = pendingBtAction; pendingBtAction = null; a.run(); }
  }
  private void txEntry(BustaStore.Entry e) {
    try { if (modem.isListening()) { modem.stopListening(); if (listenBtn != null) listenBtn.setText("Ascolta"); } modem.transmitAsync(BustaCrypto.fromHex(e.hex), modemCb); }
    catch (Exception ex) { Toast.makeText(this, "Errore HEX: " + ex.getMessage(), Toast.LENGTH_SHORT).show(); }
  }
  private void sendCurrent() {
    String txt = msgInput.getText().toString().trim(); if (txt.isEmpty()) return;
    try {
      byte[] pkt = BustaCrypto.pack(txt, vault.pass, 8);
      BustaStore.Entry e = new BustaStore.Entry();
      e.id = BustaCrypto.packetId(pkt); e.text = txt; e.hex = BustaCrypto.toHex(pkt);
      e.channel = activeCh; e.status = (pkt[0] == (byte) 0xB1) ? "CODA·Z" : "CODA"; e.time = BustaStore.now(); e.incoming = false; e.bytes = pkt.length;
      synchronized (vault) { vault.entries.add(e); BustaStore.saveVault(this, vault); }
      msgInput.setText(""); renderHeader(); renderMessages();
    } catch (Exception ex) { Toast.makeText(this, ex.getMessage(), Toast.LENGTH_SHORT).show(); }
  }
  private void ingestPacket(byte[] pkt, String ch) {
    String id = BustaCrypto.packetId(pkt);
    synchronized (vault) {
      for (BustaStore.Entry x : vault.entries) if (id.equals(x.id)) { Toast.makeText(this, "Busta " + id + " gia presente", Toast.LENGTH_SHORT).show(); return; }
      BustaStore.Entry e = new BustaStore.Entry();
      e.id = id; e.hex = BustaCrypto.toHex(pkt); e.channel = ch; e.time = BustaStore.now(); e.incoming = true; e.bytes = pkt.length;
      try { e.text = BustaCrypto.unpack(pkt, vault.pass); e.status = (pkt[0] == (byte) 0xB1) ? "RX·Z" : "RX OK"; }
      catch (Exception ex) { e.text = "[Busta cifrata · inoltro cieco / chiave diversa]"; e.status = "RELAY"; }
      vault.entries.add(e); BustaStore.saveVault(this, vault);
    }
    renderHeader(); renderMessages();
    Toast.makeText(this, "Ricevuta busta " + id + " (" + pkt.length + "B)", Toast.LENGTH_SHORT).show();
  }
  private void showImportDialog(String ch) {
    EditText et = new EditText(this); et.setHint("Incolla HEX busta (B0/B1...)"); et.setTextColor(0xFFE5E7EB);
    new AlertDialog.Builder(this).setTitle("Importa Busta Cifrata").setView(et)
      .setPositiveButton("Decifra / Accoda", (d, w) -> { try { ingestPacket(BustaCrypto.fromHex(et.getText().toString()), ch); } catch (Exception ex) { Toast.makeText(this, "HEX non valido", Toast.LENGTH_SHORT).show(); } })
      .setNegativeButton("Annulla", null).show();
  }
  private void renderMessages() {
    msgList.removeAllViews();
    if (vault.entries.isEmpty()) {
      TextView emp = new TextView(this); emp.setText("Nessuna busta in coda. Scrivi sotto per generare una busta AES-256-GCM (max 250B, auto-ZIP).");
      emp.setTextColor(0xFF64748B); emp.setTextSize(13); emp.setPadding(dp(8), dp(24), dp(8), dp(8)); msgList.addView(emp); return;
    }
    for (BustaStore.Entry e : vault.entries) {
      LinearLayout card = new LinearLayout(this); card.setOrientation(LinearLayout.VERTICAL);
      card.setBackground(box(e.incoming ? 0xFF182230 : 0xFF102A22, e.incoming ? 0xFF2B3A4E : 0xFF1D4D3D, 12)); card.setPadding(dp(10), dp(8), dp(10), dp(8));
      LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2); clp.setMargins(e.incoming ? 0 : dp(16), dp(4), e.incoming ? dp(16) : 0, dp(4)); card.setLayoutParams(clp);
      TextView meta = new TextView(this); meta.setText((e.incoming ? "RX" : "TX") + " · " + e.channel + " · " + e.bytes + "/250B · " + e.status + " · " + e.time); meta.setTextColor(0xFF94A3B8); meta.setTextSize(10);
      TextView body = new TextView(this); body.setText(e.text); body.setTextColor(0xFFE5E7EB); body.setTextSize(14); body.setPadding(0, dp(4), 0, dp(6));
      TextView hexView = new TextView(this); hexView.setText("ID:" + e.id + " | " + e.hex); hexView.setTypeface(Typeface.MONOSPACE); hexView.setTextColor(0xFF38BDF8); hexView.setTextSize(10);
      hexView.setBackground(box(0xFF0B0F14, 0xFF1E293B, 6)); hexView.setPadding(dp(6), dp(4), dp(6), dp(4)); hexView.setVisibility(View.GONE);
      LinearLayout act = new LinearLayout(this); act.setOrientation(LinearLayout.HORIZONTAL); act.setPadding(0, dp(4), 0, 0);
      Button bHex = mkMiniBtn("HEX", 0xFF1E293B, 0xFF38BDF8); bHex.setOnClickListener(v -> hexView.setVisibility(hexView.getVisibility() == View.GONE ? View.VISIBLE : View.GONE));
      Button bCopy = mkMiniBtn("Copia", 0xFF1E293B, 0xFFE5E7EB); LinearLayout.LayoutParams m1 = new LinearLayout.LayoutParams(-2, -2); m1.setMargins(dp(4), 0, 0, 0); bCopy.setLayoutParams(m1);
      bCopy.setOnClickListener(v -> { ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE); cm.setPrimaryClip(ClipData.newPlainText("BustaZero", e.hex)); Toast.makeText(this, "HEX copiato (" + e.bytes + "B)", Toast.LENGTH_SHORT).show(); });
      Button bQr = mkMiniBtn("QR", 0xFF1E293B, 0xFFC084FC); LinearLayout.LayoutParams mq = new LinearLayout.LayoutParams(-2, -2); mq.setMargins(dp(4), 0, 0, 0); bQr.setLayoutParams(mq);
      bQr.setOnClickListener(v -> showQrDialog(e));
      Button bTx = mkMiniBtn("TX", 0xFF1E293B, 0xFF10B981); LinearLayout.LayoutParams m2 = new LinearLayout.LayoutParams(-2, -2); m2.setMargins(dp(4), 0, 0, 0); bTx.setLayoutParams(m2);
      bTx.setOnClickListener(v -> { selectChannel("AUDIO"); txEntry(e); });
      Button bWav = mkMiniBtn("WAV", 0xFF1E293B, 0xFFF59E0B); LinearLayout.LayoutParams m3 = new LinearLayout.LayoutParams(-2, -2); m3.setMargins(dp(4), 0, 0, 0); bWav.setLayoutParams(m3);
      bWav.setOnClickListener(v -> startExportWav(e));
      act.addView(bHex); act.addView(bCopy); act.addView(bQr); act.addView(bTx); act.addView(bWav); card.addView(meta); card.addView(body); card.addView(hexView); card.addView(act); msgList.addView(card);
    }
    chatScroll.post(() -> chatScroll.fullScroll(View.FOCUS_DOWN));
  }
  private void buildOpz() {
    opzBox.removeAllViews();
    EditText ePass = addFieldTo(opzBox, "Chiave condivisa AES-256", vault.pass, false);
    EditText eUpin = addFieldTo(opzBox, "Nuovo PIN Sblocco (vuoto = invariato)", "", true);
    EditText ePpin = addFieldTo(opzBox, "Nuovo PIN Panico (vuoto = invariato)", "", true);
    Button save = mkBtn("Salva Configurazione", 0xFF10B981, 0xFF052E16);
    save.setOnClickListener(v -> {
      try {
        String np = ePass.getText().toString().trim(), u = eUpin.getText().toString().trim(), p = ePpin.getText().toString().trim();
        if (np.length() >= 6) { synchronized (vault) { vault.pass = np; BustaStore.saveVault(this, vault); } }
        if (!u.isEmpty() || !p.isEmpty()) {
          if ((!u.isEmpty() && u.length() < 4) || (!p.isEmpty() && p.length() < 4) || (!u.isEmpty() && u.equals(p))) { Toast.makeText(this, "PIN >=4 cifre e diversi", Toast.LENGTH_SHORT).show(); return; }
          BustaStore.updatePins(this, u, p);
        }
        eUpin.setText(""); ePpin.setText(""); Toast.makeText(this, "Salvato nel vault cifrato", Toast.LENGTH_SHORT).show();
      } catch (Exception ex) { Toast.makeText(this, "Errore: " + ex.getMessage(), Toast.LENGTH_SHORT).show(); }
    });
    Button wipe = mkBtn("Panic Wipe Irreversibile", 0xFF7F1D1D, 0xFFFECACA);
    LinearLayout.LayoutParams wp = new LinearLayout.LayoutParams(-1, -2); wp.setMargins(0, dp(14), 0, 0); wipe.setLayoutParams(wp);
    wipe.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle("Conferma Panic Wipe").setMessage("Distrugge chiavi e buste e lascia solo la calcolatrice inerte. Procedere?").setPositiveButton("DISTRUGGI", (d, w) -> doWipe(true)).setNegativeButton("Annulla", null).show());
    opzBox.addView(save); opzBox.addView(wipe);
  }
  private void doWipe(boolean lockForever) {
    modem.stopAll(); mulo.stopAll(); bt.stopServer(); apkUrl = "";
    if (lockForever) {
      BustaStore.hardLockWipe(this);
      synchronized (vault) { vault.pass = ""; vault.entries.clear(); }
    } else {
      BustaStore.panicWipe(this);
      BustaStore.Vault nv = BustaStore.loadVault(this);
      synchronized (vault) { vault.pass = nv.pass; vault.entries.clear(); }
    }
    renderHeader(); renderMessages(); buildOpz();
    calcExpr = "0"; calcOp = ""; calcPin = ""; calcReset = false; calcDisp.setText("0");
    calcOverlay.setVisibility(View.VISIBLE);
  }
  private EditText addFieldTo(LinearLayout parent, String label, String val, boolean num) {
    TextView tv = new TextView(this); tv.setText(label); tv.setTextColor(0xFF94A3B8); tv.setTextSize(12); tv.setPadding(0, dp(6), 0, dp(4));
    EditText et = new EditText(this); et.setText(val); et.setTextColor(0xFFE5E7EB); et.setTextSize(14);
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
      if (BustaStore.checkUnlockPin(this, pin)) { calcExpr = "0"; calcOp = ""; calcReset = false; calcOverlay.setVisibility(View.GONE); }
      else if (BustaStore.checkPanicPin(this, pin)) { doWipe(false); }
      else if (!calcOp.isEmpty()) {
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
  protected void onDestroy() { modem.stopAll(); mulo.stopAll(); bt.stopServer(); super.onDestroy(); }
}
