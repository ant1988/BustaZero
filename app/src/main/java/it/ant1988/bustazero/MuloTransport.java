package it.ant1988.bustazero;
import android.content.Context;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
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
  private final String nodeId = BustaCrypto.toHex(BustaCrypto.randomBytes(4));
  private final ConcurrentHashMap<String, Long> peers = new ConcurrentHashMap<>();
  private final ConcurrentHashMap<String, Long> lastSync = new ConcurrentHashMap<>();
  private volatile boolean running = false, apkRunning = false;
  private ServerSocket tcpSrv, apkSrv;
  private DatagramSocket udpSock;
  public boolean isRunning() { return running; }
  public boolean isApkRunning() { return apkRunning; }
  public void stopAll() { stopMulo(); stopApkServer(); }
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
  public void startMulo(final Listener cb) {
    if (running) return;
    running = true; peers.clear(); lastSync.clear();
    cb.onMuloStatus("Mulo attivo · IP " + getLocalIp() + " · ID " + nodeId);
    new Thread(() -> runTcpServer(cb)).start();
    new Thread(() -> runUdpListener(cb)).start();
    new Thread(() -> runUdpBeacon(cb)).start();
  }
  public void stopMulo() {
    running = false;
    try { if (tcpSrv != null) tcpSrv.close(); } catch (Exception ignored) {}
    try { if (udpSock != null) udpSock.close(); } catch (Exception ignored) {}
    peers.clear();
  }
  private void runTcpServer(Listener cb) {
    try {
      tcpSrv = new ServerSocket(); tcpSrv.setReuseAddress(true); tcpSrv.bind(new InetSocketAddress(TCP_PORT));
      while (running) {
        final Socket s = tcpSrv.accept();
        new Thread(() -> handleTcp(s, cb)).start();
      }
    } catch (Exception e) { if (running) cb.onMuloStatus("TCP err: " + e.getMessage()); }
  }
  private void handleTcp(Socket s, Listener cb) {
    try {
      s.setSoTimeout(6000);
      String ip = s.getInetAddress().getHostAddress();
      DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream()));
      DataOutputStream out = new DataOutputStream(new BufferedOutputStream(s.getOutputStream()));
      while (true) {
        int len = in.readUnsignedShort();
        if (len == 0) break;
        if (len < 34 || len > 250) break;
        byte[] pkt = new byte[len]; in.readFully(pkt);
        cb.onPacketReceived(pkt, ip);
      }
      for (byte[] p : cb.getLocalPackets()) { out.writeShort(p.length); out.write(p); }
      out.writeShort(0); out.flush();
    } catch (Exception ignored) {} finally { try { s.close(); } catch (Exception ignored) {} }
  }
  private void syncWithPeer(String ip, Listener cb) {
    try (Socket s = new Socket()) {
      s.connect(new InetSocketAddress(ip, TCP_PORT), 3000);
      s.setSoTimeout(6000);
      DataOutputStream out = new DataOutputStream(new BufferedOutputStream(s.getOutputStream()));
      DataInputStream in = new DataInputStream(new BufferedInputStream(s.getInputStream()));
      for (byte[] p : cb.getLocalPackets()) { out.writeShort(p.length); out.write(p); }
      out.writeShort(0); out.flush();
      while (true) {
        int len = in.readUnsignedShort();
        if (len == 0) break;
        if (len < 34 || len > 250) break;
        byte[] pkt = new byte[len]; in.readFully(pkt);
        cb.onPacketReceived(pkt, ip);
      }
    } catch (Exception ignored) {}
  }
  private void runUdpListener(Listener cb) {
    try {
      udpSock = new DatagramSocket(null); udpSock.setReuseAddress(true); udpSock.setBroadcast(true);
      udpSock.bind(new InetSocketAddress(UDP_PORT));
      byte[] buf = new byte[128];
      while (running) {
        DatagramPacket dp = new DatagramPacket(buf, buf.length);
        udpSock.receive(dp);
        String msg = new String(dp.getData(), 0, dp.getLength(), StandardCharsets.UTF_8).trim();
        if (!msg.startsWith("BZ2:")) continue;
        String rid = msg.substring(4);
        if (nodeId.equals(rid)) continue;
        String ip = dp.getAddress().getHostAddress();
        long now = System.currentTimeMillis();
        peers.put(ip, now);
        cb.onPeerUpdate(peers.size(), "Peer: " + peers.keySet());
        Long prev = lastSync.get(ip);
        if (prev == null || now - prev > 8000) {
          lastSync.put(ip, now);
          new Thread(() -> syncWithPeer(ip, cb)).start();
        }
      }
    } catch (Exception e) { if (running) cb.onMuloStatus("UDP err: " + e.getMessage()); }
  }
  private void runUdpBeacon(Listener cb) {
    byte[] payload = ("BZ2:" + nodeId).getBytes(StandardCharsets.UTF_8);
    while (running) {
      try (DatagramSocket ds = new DatagramSocket()) {
        ds.setBroadcast(true);
        Set<InetAddress> targets = new HashSet<>();
        targets.add(InetAddress.getByName("255.255.255.255"));
        Enumeration<NetworkInterface> nics = NetworkInterface.getNetworkInterfaces();
        while (nics != null && nics.hasMoreElements()) {
          NetworkInterface ni = nics.nextElement();
          if (!ni.isUp() || ni.isLoopback()) continue;
          for (InterfaceAddress ia : ni.getInterfaceAddresses()) if (ia.getBroadcast() != null) targets.add(ia.getBroadcast());
        }
        for (InetAddress t : targets) { try { ds.send(new DatagramPacket(payload, payload.length, t, UDP_PORT)); } catch (Exception ignored) {} }
      } catch (Exception ignored) {}
      long now = System.currentTimeMillis();
      boolean chg = peers.entrySet().removeIf(e -> now - e.getValue() > 15000);
      if (chg) cb.onPeerUpdate(peers.size(), peers.isEmpty() ? "Nessun peer vicino" : "Peer: " + peers.keySet());
      try { Thread.sleep(3000); } catch (InterruptedException ignored) { break; }
    }
  }
  public String startApkServer(final Context ctx, final Listener cb) {
    String url = "http://" + getLocalIp() + ":" + HTTP_PORT + "/BustaZero-v0.4.apk";
    if (apkRunning) return url;
    apkRunning = true;
    new Thread(() -> {
      try {
        File apk = new File(ctx.getApplicationInfo().sourceDir);
        apkSrv = new ServerSocket(); apkSrv.setReuseAddress(true); apkSrv.bind(new InetSocketAddress(HTTP_PORT));
        while (apkRunning) {
          final Socket s = apkSrv.accept();
          new Thread(() -> {
            try (BufferedReader br = new BufferedReader(new InputStreamReader(s.getInputStream())); OutputStream out = s.getOutputStream(); FileInputStream fis = new FileInputStream(apk)) {
              br.readLine();
              String hdr = "HTTP/1.1 200 OK\r\nContent-Type: application/vnd.android.package-archive\r\nContent-Disposition: attachment; filename=\"BustaZero-v0.4.apk\"\r\nContent-Length: " + apk.length() + "\r\nConnection: close\r\n\r\n";
              out.write(hdr.getBytes(StandardCharsets.US_ASCII));
              byte[] buf = new byte[8192]; int n;
              while ((n = fis.read(buf)) > 0) out.write(buf, 0, n);
              out.flush();
            } catch (Exception ignored) {} finally { try { s.close(); } catch (Exception ignored) {} }
          }).start();
        }
      } catch (Exception e) { if (apkRunning) cb.onMuloStatus("APK server err: " + e.getMessage()); }
    }).start();
    return url;
  }
  public void stopApkServer() {
    apkRunning = false;
    try { if (apkSrv != null) apkSrv.close(); } catch (Exception ignored) {}
  }
}
