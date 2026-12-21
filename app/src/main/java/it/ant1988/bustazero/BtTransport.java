package it.ant1988.bustazero;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
public class BtTransport {
  public interface Listener {
    void onBtStatus(String msg);
    void onBtPacket(byte[] pkt, String peerName);
    List<byte[]> getLocalPackets();
  }
  public static final UUID BZ_UUID = UUID.fromString("8a4d2b10-6c3e-4f91-9b2a-7e5c1a8d4f02");
  private volatile boolean listening = false;
  private BluetoothServerSocket srvSock;
  public boolean isListening() { return listening; }
  public boolean isEnabled(Context ctx) { BluetoothAdapter ad = adapter(ctx); return ad != null && ad.isEnabled(); }
  public boolean tryDisable(Context ctx) { try { BluetoothAdapter ad = adapter(ctx); return ad != null && (!ad.isEnabled() || ad.disable()); } catch (SecurityException ignored) { return false; } }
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
  public void startServer(final Context ctx, final Listener cb) {
    if (listening) return;
    final BluetoothAdapter ad = adapter(ctx);
    if (ad == null) { cb.onBtStatus(BustaStore.tr("Bluetooth non presente sul dispositivo","Bluetooth not available on device")); return; }
    if (!ad.isEnabled()) { cb.onBtStatus(BustaStore.tr("Attiva prima il Bluetooth di sistema","Enable system Bluetooth first")); return; }
    listening = true;
    new Thread(() -> {
      try {
        srvSock = ad.listenUsingRfcommWithServiceRecord("SerialPortService", BZ_UUID);
        cb.onBtStatus(BustaStore.tr("BT RFCOMM in ascolto (","BT RFCOMM listening (") + ad.getName() + ")...");
        while (listening) {
          final BluetoothSocket s = srvSock.accept();
          new Thread(() -> handleServerClient(s, cb)).start();
        }
      } catch (SecurityException se) {
        cb.onBtStatus(BustaStore.tr("Permesso Bluetooth negato","Bluetooth permission denied"));
      } catch (Exception e) {
        if (listening) cb.onBtStatus("BT server err: " + e.getMessage());
      } finally {
        listening = false;
        try { if (srvSock != null) srvSock.close(); } catch (Exception ignored) {}
        srvSock = null;
      }
    }).start();
  }
  public void stopServer() {
    listening = false;
    try { if (srvSock != null) srvSock.close(); } catch (Exception ignored) {}
    srvSock = null;
  }
  private void handleServerClient(BluetoothSocket s, Listener cb) {
    String name = "BT";
    try { String dn = s.getRemoteDevice().getName(); if (dn != null && !dn.isEmpty()) name = dn; } catch (Exception ignored) {}
    try {
      DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream()));
      DataOutputStream out = new DataOutputStream(new BufferedOutputStream(s.getOutputStream()));
      int rx = 0, tx = 0;
      while (true) {
        int len = in.readUnsignedShort();
        if (len == 0) break;
        if (len < 34 || len > 250) break;
        byte[] pkt = new byte[len]; in.readFully(pkt);
        cb.onBtPacket(pkt, name); rx++;
      }
      for (byte[] p : cb.getLocalPackets()) { out.writeShort(p.length); out.write(p); tx++; }
      out.writeShort(0); out.flush();
      cb.onBtStatus(BustaStore.tr("Sync BT OK con ","BT sync OK with ") + name + " (RX " + rx + " · TX " + tx + ")");
    } catch (Exception e) {
      cb.onBtStatus("BT RX err (" + name + "): " + e.getMessage());
    } finally { try { s.close(); } catch (Exception ignored) {} }
  }
  public void syncWithDevice(final Context ctx, final BluetoothDevice dev, final Listener cb) {
    new Thread(() -> {
      String name = "BT";
      try { String dn = dev.getName(); if (dn != null && !dn.isEmpty()) name = dn; } catch (Exception ignored) {}
      BluetoothSocket s = null;
      try {
        BluetoothAdapter ad = adapter(ctx);
        if (ad != null) { try { ad.cancelDiscovery(); } catch (Exception ignored) {} }
        cb.onBtStatus(BustaStore.tr("Connessione RFCOMM a ","RFCOMM connecting to ") + name + "...");
        s = dev.createRfcommSocketToServiceRecord(BZ_UUID);
        s.connect();
        DataOutputStream out = new DataOutputStream(new BufferedOutputStream(s.getOutputStream()));
        DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream()));
        int tx = 0, rx = 0;
        for (byte[] p : cb.getLocalPackets()) { out.writeShort(p.length); out.write(p); tx++; }
        out.writeShort(0); out.flush();
        while (true) {
          int len = in.readUnsignedShort();
          if (len == 0) break;
          if (len < 34 || len > 250) break;
          byte[] pkt = new byte[len]; in.readFully(pkt);
          cb.onBtPacket(pkt, name); rx++;
        }
        cb.onBtStatus(BustaStore.tr("Sync BT OK con ","BT sync OK with ") + name + " (TX " + tx + " · RX " + rx + ")");
      } catch (SecurityException se) {
        cb.onBtStatus(BustaStore.tr("Permesso Bluetooth negato","Bluetooth permission denied"));
      } catch (Exception e) {
        cb.onBtStatus(BustaStore.tr("Sync BT fallito (","BT sync failed (") + name + "): " + e.getMessage());
      } finally { try { if (s != null) s.close(); } catch (Exception ignored) {} }
    }).start();
  }
}
