package it.ant1988.bustazero;
import android.content.Context;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
public class MuloTransport {
  public interface Listener {
    void onMuloStatus(String s);
    void onPeerUpdate(int count, String info);
    void onPacketReceived(byte[] pkt, String fromIp);
    List<byte[]> getLocalPackets();
  }
  public static final int UDP_PORT = 45888;
  public static final int TCP_PORT = 45889;
  public static final int HTTP_PORT = 8088;
  private static final byte[] BCN_TAG = "BZ-MULO-V2".getBytes(StandardCharsets.UTF_8);
  private final byte[] nodeIdBytes = BustaCrypto.randomBytes(4);
  private final String nodeId = BustaCrypto.toHex(nodeIdBytes);
  private final ConcurrentHashMap<String, Long> peers = new ConcurrentHashMap<>();
  private final ConcurrentHashMap<String, Long> lastSync = new ConcurrentHashMap<>();
  private final AtomicInteger muloSession = new AtomicInteger(0), apkSession = new AtomicInteger(0);
  private final Set<Socket> activeMuloSockets = Collections.newSetFromMap(new ConcurrentHashMap<Socket, Boolean>());
  private final Set<Socket> activeApkSockets = Collections.newSetFromMap(new ConcurrentHashMap<Socket, Boolean>());
  private volatile boolean running = false, apkRunning = false;
  private volatile ServerSocket tcpSrv, apkSrv;
  private volatile DatagramSocket udpSock;
  private volatile ExecutorService muloExec, apkExec;
  public boolean isRunning() { return running; }
  public boolean isApkRunning() { return apkRunning; }
  public void stopAll() { stopMulo(); stopApkServer(); }
  private static void closeQuiet(Closeable c) { if (c != null) try { c.close(); } catch (Exception ignored) {} }
  private static void closeAllSockets(Set<Socket> set) { for (Socket s : new ArrayList<>(set)) closeQuiet(s); set.clear(); }
  private byte[] buildOpaqueBeacon() throws Exception {
    byte[] r = BustaCrypto.randomBytes(8);
    MessageDigest md = MessageDigest.getInstance("SHA-256");
    md.update(r); md.update(BCN_TAG);
    byte[] h = md.digest();
    byte[] out = new byte[16];
    System.arraycopy(r, 0, out, 0, 8);
    for (int i = 0; i < 4; i++) out[8 + i] = (byte) (nodeIdBytes[i] ^ h[i]);
    System.arraycopy(h, 4, out, 12, 4);
    return out;
  }
  private String parseBeacon(byte[] data, int len) {
    if (len == 16) {
      try {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        md.update(data, 0, 8); md.update(BCN_TAG);
        byte[] h = md.digest();
        boolean ok = true;
        for (int i = 0; i < 4; i++) if (data[12 + i] != h[4 + i]) { ok = false; break; }
        if (ok) {
          byte[] rid = new byte[4];
          for (int i = 0; i < 4; i++) rid[i] = (byte) (data[8 + i] ^ h[i]);
          return BustaCrypto.toHex(rid);
        }
      } catch (Exception ignored) {}
    }
    String msg = new String(data, 0, len, StandardCharsets.UTF_8).trim();
    return msg.startsWith("BZ2:") ? msg.substring(4) : null;
  }
  public static String getLocalIp() {
    String fallback = "127.0.0.1";
    try {
      Enumeration<NetworkInterface> nics = NetworkInterface.getNetworkInterfaces();
      while (nics != null && nics.hasMoreElements()) {
        NetworkInterface ni = nics.nextElement();
        if (!ni.isUp() || ni.isLoopback()) continue;
        String nm = ni.getName().toLowerCase(Locale.US);
        Enumeration<InetAddress> addrs = ni.getInetAddresses();
        while (addrs.hasMoreElements()) {
          InetAddress a = addrs.nextElement();
          if (a instanceof Inet4Address && !a.isLoopbackAddress()) {
            String ip = a.getHostAddress();
            if (nm.startsWith("wlan") || nm.startsWith("ap") || nm.startsWith("swlan") || nm.startsWith("eth")) return ip;
            if (!nm.startsWith("wg") && !nm.startsWith("tun")) fallback = ip;
          }
        }
      }
    } catch (Exception ignored) {}
    return fallback;
  }
  public synchronized void startMulo(final Listener cb) {
    if (running) return;
    running = true; peers.clear(); lastSync.clear();
    final int sid = muloSession.incrementAndGet();
    final ExecutorService ex = new ThreadPoolExecutor(2, 8, 10L, TimeUnit.SECONDS, new ArrayBlockingQueue<Runnable>(16));
    muloExec = ex;
    cb.onMuloStatus(BustaStore.tr("Mulo attivo (beacon opaco) · IP ","Mulo active (opaque beacon) · IP ") + getLocalIp() + " · ID " + nodeId);
    new Thread(() -> runTcpServer(cb, sid, ex)).start();
    new Thread(() -> runUdpListener(cb, sid, ex)).start();
    new Thread(() -> runUdpBeacon(cb, sid)).start();
  }
  public synchronized void stopMulo() {
    running = false;
    muloSession.incrementAndGet();
    closeQuiet(tcpSrv); tcpSrv = null;
    closeQuiet(udpSock); udpSock = null;
    closeAllSockets(activeMuloSockets);
    if (muloExec != null) { muloExec.shutdownNow(); muloExec = null; }
    peers.clear(); lastSync.clear();
  }
  private boolean activeMulo(int sid) { return running && muloSession.get() == sid; }
  private void runTcpServer(Listener cb, int sid, ExecutorService ex) {
    ServerSocket srv = null;
    try {
      srv = new ServerSocket(); srv.setReuseAddress(true); srv.bind(new InetSocketAddress(TCP_PORT));
      synchronized (this) { if (!activeMulo(sid)) { closeQuiet(srv); return; } tcpSrv = srv; }
      while (activeMulo(sid)) {
        final Socket s = srv.accept();
        if (!activeMulo(sid)) { closeQuiet(s); break; }
        try { ex.execute(() -> handleTcp(s, cb, sid)); }
        catch (RejectedExecutionException re) { closeQuiet(s); }
      }
    } catch (Exception e) { if (activeMulo(sid)) cb.onMuloStatus("TCP err: " + e.getMessage()); }
    finally { closeQuiet(srv); }
  }
  private void handleTcp(Socket s, Listener cb, int sid) {
    activeMuloSockets.add(s);
    if (!activeMulo(sid)) { activeMuloSockets.remove(s); closeQuiet(s); return; }
    try {
      s.setSoTimeout(6000);
      String ip = s.getInetAddress().getHostAddress();
      DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream()));
      DataOutputStream out = new DataOutputStream(new BufferedOutputStream(s.getOutputStream()));
      while (activeMulo(sid)) {
        int len = in.readUnsignedShort();
        if (len == 0 || len < 34 || len > 250) break;
        byte[] pkt = new byte[len]; in.readFully(pkt);
        if (!activeMulo(sid)) return;
        cb.onPacketReceived(pkt, ip);
      }
      if (!activeMulo(sid)) return;
      for (byte[] p : cb.getLocalPackets()) { if (!activeMulo(sid)) return; out.writeShort(p.length); out.write(p); }
      out.writeShort(0); out.flush();
    } catch (Exception ignored) {} finally { activeMuloSockets.remove(s); closeQuiet(s); }
  }
  private void syncWithPeer(String ip, Listener cb, int sid) {
    if (!activeMulo(sid)) return;
    Socket s = new Socket();
    activeMuloSockets.add(s);
    if (!activeMulo(sid)) { activeMuloSockets.remove(s); closeQuiet(s); return; }
    try {
      s.connect(new InetSocketAddress(ip, TCP_PORT), 3000);
      s.setSoTimeout(6000);
      DataOutputStream out = new DataOutputStream(new BufferedOutputStream(s.getOutputStream()));
      DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream()));
      for (byte[] p : cb.getLocalPackets()) { if (!activeMulo(sid)) return; out.writeShort(p.length); out.write(p); }
      out.writeShort(0); out.flush();
      while (activeMulo(sid)) {
        int len = in.readUnsignedShort();
        if (len == 0 || len < 34 || len > 250) break;
        byte[] pkt = new byte[len]; in.readFully(pkt);
        if (!activeMulo(sid)) return;
        cb.onPacketReceived(pkt, ip);
      }
    } catch (Exception ignored) {} finally { activeMuloSockets.remove(s); closeQuiet(s); }
  }
  private void runUdpListener(Listener cb, int sid, ExecutorService ex) {
    DatagramSocket us = null;
    try {
      us = new DatagramSocket(null); us.setReuseAddress(true); us.setBroadcast(true);
      us.bind(new InetSocketAddress(UDP_PORT));
      synchronized (this) { if (!activeMulo(sid)) { closeQuiet(us); return; } udpSock = us; }
      byte[] buf = new byte[128];
      while (activeMulo(sid)) {
        DatagramPacket dp = new DatagramPacket(buf, buf.length);
        us.receive(dp);
        if (!activeMulo(sid)) break;
        String rid = parseBeacon(dp.getData(), dp.getLength());
        if (rid == null || nodeId.equals(rid)) continue;
        String ip = dp.getAddress().getHostAddress();
        long now = System.currentTimeMillis();
        peers.put(ip, now);
        if (activeMulo(sid)) cb.onPeerUpdate(peers.size(), "Peer: " + peers.keySet());
        Long prev = lastSync.get(ip);
        if (prev == null || now - prev > 8000) {
          lastSync.put(ip, now);
          try { ex.execute(() -> syncWithPeer(ip, cb, sid)); } catch (RejectedExecutionException ignored) {}
        }
      }
    } catch (Exception e) { if (activeMulo(sid)) cb.onMuloStatus("UDP err: " + e.getMessage()); }
    finally { closeQuiet(us); }
  }
  private void runUdpBeacon(Listener cb, int sid) {
    while (activeMulo(sid)) {
      try (DatagramSocket ds = new DatagramSocket()) {
        byte[] payload = buildOpaqueBeacon();
        ds.setBroadcast(true);
        Set<InetAddress> targets = new HashSet<>();
        targets.add(InetAddress.getByName("255.255.255.255"));
        Enumeration<NetworkInterface> nics = NetworkInterface.getNetworkInterfaces();
        while (nics != null && nics.hasMoreElements()) {
          NetworkInterface ni = nics.nextElement();
          if (!ni.isUp() || ni.isLoopback()) continue;
          for (InterfaceAddress ia : ni.getInterfaceAddresses()) if (ia.getBroadcast() != null) targets.add(ia.getBroadcast());
        }
        for (InetAddress t : targets) { if (!activeMulo(sid)) break; try { ds.send(new DatagramPacket(payload, payload.length, t, UDP_PORT)); } catch (Exception ignored) {} }
      } catch (Exception ignored) {}
      long now = System.currentTimeMillis();
      boolean chg = peers.entrySet().removeIf(e -> now - e.getValue() > 15000);
      if (chg && activeMulo(sid)) cb.onPeerUpdate(peers.size(), peers.isEmpty() ? BustaStore.tr("Nessun peer vicino","No nearby peers") : "Peer: " + peers.keySet());
      try { Thread.sleep(3000); } catch (InterruptedException ignored) { break; }
    }
  }
  private boolean activeApk(int sid) { return apkRunning && apkSession.get() == sid; }
  public synchronized String startApkServer(final Context ctx, final Listener cb) {
    String url = "http://" + getLocalIp() + ":" + HTTP_PORT + "/app-update.apk";
    if (apkRunning) return url;
    apkRunning = true;
    final int sid = apkSession.incrementAndGet();
    final ExecutorService ex = new ThreadPoolExecutor(1, 4, 10L, TimeUnit.SECONDS, new ArrayBlockingQueue<Runnable>(8));
    apkExec = ex;
    new Thread(() -> {
      ServerSocket srv = null;
      try {
        File apk = new File(ctx.getApplicationInfo().sourceDir);
        srv = new ServerSocket(); srv.setReuseAddress(true); srv.bind(new InetSocketAddress(HTTP_PORT));
        synchronized (this) { if (!activeApk(sid)) { closeQuiet(srv); return; } apkSrv = srv; }
        while (activeApk(sid)) {
          final Socket s = srv.accept();
          if (!activeApk(sid)) { closeQuiet(s); break; }
          try {
            ex.execute(() -> {
              activeApkSockets.add(s);
              if (!activeApk(sid)) { activeApkSockets.remove(s); closeQuiet(s); return; }
              try (BufferedReader br = new BufferedReader(new InputStreamReader(s.getInputStream())); OutputStream out = s.getOutputStream(); FileInputStream fis = new FileInputStream(apk)) {
                s.setSoTimeout(8000);
                br.readLine();
                String hdr = "HTTP/1.1 200 OK\r\nContent-Type: application/vnd.android.package-archive\r\nContent-Disposition: attachment; filename=\"app-update.apk\"\r\nContent-Length: " + apk.length() + "\r\nConnection: close\r\n\r\n";
                out.write(hdr.getBytes(StandardCharsets.US_ASCII));
                byte[] buf = new byte[8192]; int n;
                while (activeApk(sid) && (n = fis.read(buf)) > 0) out.write(buf, 0, n);
                out.flush();
              } catch (Exception ignored) {} finally { activeApkSockets.remove(s); closeQuiet(s); }
            });
          } catch (RejectedExecutionException re) { closeQuiet(s); }
        }
      } catch (Exception e) { if (activeApk(sid)) cb.onMuloStatus("APK server err: " + e.getMessage()); }
      finally { closeQuiet(srv); }
    }).start();
    return url;
  }
  public synchronized void stopApkServer() {
    apkRunning = false;
    apkSession.incrementAndGet();
    closeQuiet(apkSrv); apkSrv = null;
    closeAllSockets(activeApkSockets);
    if (apkExec != null) { apkExec.shutdownNow(); apkExec = null; }
  }
}
