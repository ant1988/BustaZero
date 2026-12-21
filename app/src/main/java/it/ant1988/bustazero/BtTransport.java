package it.ant1988.bustazero;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
public class BtTransport {
  public interface Listener {
    void onBtStatus(String msg);
    void onBtPacket(byte[] pkt, String peerName);
    List<byte[]> getLocalPackets();
  }
  public static final UUID BZ_UUID = UUID.fromString("8a4d2b10-6c3e-4f91-9b2a-7e5c1a8d4f02");
  private final AtomicInteger btSession = new AtomicInteger(0);
  private final Set<BluetoothSocket> activeSockets = Collections.newSetFromMap(new ConcurrentHashMap<BluetoothSocket, Boolean>());
  private volatile boolean listening = false;
  private volatile BluetoothServerSocket srvSock;
  private volatile ExecutorService btExec;
  public boolean isListening() { return listening; }
  public boolean isEnabled(Context ctx) { BluetoothAdapter ad = adapter(ctx); return ad != null && ad.isEnabled(); }
  public boolean tryDisable(Context ctx) { try { BluetoothAdapter ad = adapter(ctx); return ad != null && (!ad.isEnabled() || ad.disable()); } catch (SecurityException ignored) { return false; } }
  private static void closeQuiet(Closeable c) { if (c != null) try { c.close(); } catch (Exception ignored) {} }
  private synchronized ExecutorService ensureExec() {
    if (btExec == null || btExec.isShutdown()) btExec = new ThreadPoolExecutor(1, 4, 10L, TimeUnit.SECONDS, new ArrayBlockingQueue<Runnable>(8));
    return btExec;
  }
  private static BluetoothAdapter adapter(Context ctx) {
    BluetoothManager bm = (BluetoothManager) ctx.getSystemService(Context.BLUETOOTH_SERVICE);
    return (bm != null) ? bm.getAdapter() : BluetoothAdapter.getDefaultAdapter();
  }
  public List<BluetoothDevice> getPairedDevices(Context ctx) {
    List<BluetoothDevice> out = new ArrayList<>();
    try {
      BluetoothAdapter ad = adapter(ctx);
      if (ad == null || !ad.isEnabled()) return out;
      Set<BluetoothDevice> bonded = ad.getBondedDevices();
      if (bonded != null) out.addAll(bonded);
    } catch (SecurityException ignored) {}
    return out;
  }
  public synchronized void startServer(final Context ctx, final Listener cb) {
    if (listening) return;
    final BluetoothAdapter ad = adapter(ctx);
    if (ad == null) { cb.onBtStatus(BustaStore.tr("Bluetooth non presente sul dispositivo","Bluetooth not available on device")); return; }
    if (!ad.isEnabled()) { cb.onBtStatus(BustaStore.tr("Attiva prima il Bluetooth di sistema","Enable system Bluetooth first")); return; }
    listening = true;
    final int sid = btSession.incrementAndGet();
    final ExecutorService ex = ensureExec();
    new Thread(() -> {
      BluetoothServerSocket srv = null;
      try {
        srv = ad.listenUsingRfcommWithServiceRecord("SerialPortService", BZ_UUID);
        synchronized (this) { if (!listening || btSession.get() != sid) { closeQuiet(srv); return; } srvSock = srv; }
        cb.onBtStatus(BustaStore.tr("BT RFCOMM in ascolto (","BT RFCOMM listening (") + ad.getName() + ")...");
        while (listening && btSession.get() == sid) {
          final BluetoothSocket s = srv.accept();
          if (!listening || btSession.get() != sid) { closeQuiet(s); break; }
          try { ex.execute(() -> handleServerClient(s, cb, sid)); }
          catch (RejectedExecutionException re) { closeQuiet(s); }
        }
      } catch (SecurityException se) {
        if (btSession.get() == sid) cb.onBtStatus(BustaStore.tr("Permesso Bluetooth negato","Bluetooth permission denied"));
      } catch (Exception e) {
        if (listening && btSession.get() == sid) cb.onBtStatus("BT server err: " + e.getMessage());
      } finally {
        closeQuiet(srv);
        synchronized (this) { if (btSession.get() == sid) { listening = false; srvSock = null; } }
      }
    }).start();
  }
  public synchronized void stopServer() {
    listening = false;
    btSession.incrementAndGet();
    closeQuiet(srvSock); srvSock = null;
    for (BluetoothSocket s : new ArrayList<>(activeSockets)) closeQuiet(s);
    activeSockets.clear();
    if (btExec != null) { btExec.shutdownNow(); btExec = null; }
  }
  private void handleServerClient(BluetoothSocket s, Listener cb, int sid) {
    activeSockets.add(s);
    if (!listening || btSession.get() != sid) { activeSockets.remove(s); closeQuiet(s); return; }
    String name = "BT";
    try { String dn = s.getRemoteDevice().getName(); if (dn != null && !dn.isEmpty()) name = dn; } catch (Exception ignored) {}
    try {
      DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream()));
      DataOutputStream out = new DataOutputStream(new BufferedOutputStream(s.getOutputStream()));
      int rx = 0, tx = 0;
      while (listening && btSession.get() == sid) {
        int len = in.readUnsignedShort();
        if (len == 0 || len < 34 || len > 250) break;
        byte[] pkt = new byte[len]; in.readFully(pkt);
        if (!listening || btSession.get() != sid) return;
        cb.onBtPacket(pkt, name); rx++;
      }
      if (!listening || btSession.get() != sid) return;
      for (byte[] p : cb.getLocalPackets()) { if (!listening || btSession.get() != sid) return; out.writeShort(p.length); out.write(p); tx++; }
      out.writeShort(0); out.flush();
      if (listening && btSession.get() == sid) cb.onBtStatus(BustaStore.tr("Sync BT OK con ","BT sync OK with ") + name + " (RX " + rx + " · TX " + tx + ")");
    } catch (Exception e) {
      if (listening && btSession.get() == sid) cb.onBtStatus("BT RX err (" + name + "): " + e.getMessage());
    } finally { activeSockets.remove(s); closeQuiet(s); }
  }
  public void syncWithDevice(final Context ctx, final BluetoothDevice dev, final Listener cb) {
    final int sid = btSession.get();
    final ExecutorService ex = ensureExec();
    try {
      ex.execute(() -> {
        String name = "BT";
        try { String dn = dev.getName(); if (dn != null && !dn.isEmpty()) name = dn; } catch (Exception ignored) {}
        BluetoothSocket s = null;
        try {
          if (btSession.get() != sid) return;
          BluetoothAdapter ad = adapter(ctx);
          if (ad != null) { try { ad.cancelDiscovery(); } catch (Exception ignored) {} }
          cb.onBtStatus(BustaStore.tr("Connessione RFCOMM a ","RFCOMM connecting to ") + name + "...");
          s = dev.createRfcommSocketToServiceRecord(BZ_UUID);
          activeSockets.add(s);
          if (btSession.get() != sid) return;
          s.connect();
          DataOutputStream out = new DataOutputStream(new BufferedOutputStream(s.getOutputStream()));
          DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream()));
          int tx = 0, rx = 0;
          for (byte[] p : cb.getLocalPackets()) { if (btSession.get() != sid) return; out.writeShort(p.length); out.write(p); tx++; }
          out.writeShort(0); out.flush();
          while (btSession.get() == sid) {
            int len = in.readUnsignedShort();
            if (len == 0 || len < 34 || len > 250) break;
            byte[] pkt = new byte[len]; in.readFully(pkt);
            if (btSession.get() != sid) return;
            cb.onBtPacket(pkt, name); rx++;
          }
          if (btSession.get() == sid) cb.onBtStatus(BustaStore.tr("Sync BT OK con ","BT sync OK with ") + name + " (TX " + tx + " · RX " + rx + ")");
        } catch (SecurityException se) {
          if (btSession.get() == sid) cb.onBtStatus(BustaStore.tr("Permesso Bluetooth negato","Bluetooth permission denied"));
        } catch (Exception e) {
          if (btSession.get() == sid) cb.onBtStatus(BustaStore.tr("Sync BT fallito (","BT sync failed (") + name + "): " + e.getMessage());
        } finally { if (s != null) { activeSockets.remove(s); closeQuiet(s); } }
      });
    } catch (RejectedExecutionException ignored) {}
  }
}
