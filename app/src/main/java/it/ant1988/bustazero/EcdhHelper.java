package it.ant1988.bustazero;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import javax.crypto.KeyAgreement;
public class EcdhHelper {
  public static class Packet {
    public String id, label, fp;
    public PublicKey pubKey;
  }
  public static KeyPair generateKeyPair() throws Exception {
    KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
    kpg.initialize(new ECGenParameterSpec("secp256r1"));
    return kpg.generateKeyPair();
  }
  public static boolean isEcdhPacket(byte[] pkt) {
    return pkt != null && pkt.length >= 40 && pkt.length <= BustaCrypto.MAX_BYTES && (pkt[0] & 0xFF) == 0xB2;
  }
  public static byte[] packPub(PublicKey pub, String label, int ttl) {
    byte[] spki = pub.getEncoded();
    byte[] nb = (label == null ? "" : label.trim()).getBytes(StandardCharsets.UTF_8);
    if (nb.length > 24) nb = Arrays.copyOf(nb, 24);
    byte[] id = BustaCrypto.randomBytes(4);
    byte[] out = new byte[7 + nb.length + spki.length];
    out[0] = (byte) 0xB2; out[1] = (byte) (ttl & 0xFF);
    System.arraycopy(id, 0, out, 2, 4);
    out[6] = (byte) nb.length;
    System.arraycopy(nb, 0, out, 7, nb.length);
    System.arraycopy(spki, 0, out, 7 + nb.length, spki.length);
    return out;
  }
  public static Packet parse(byte[] pkt) throws Exception {
    if (!isEcdhPacket(pkt)) throw new IllegalArgumentException(BustaStore.tr("Pacchetto ECDH non valido","Invalid ECDH packet"));
    int nLen = pkt[6] & 0xFF;
    if (nLen > 24 || 7 + nLen + 32 > pkt.length) throw new IllegalArgumentException(BustaStore.tr("Header ECDH corrotto","Corrupted ECDH header"));
    Packet p = new Packet();
    p.id = BustaCrypto.packetId(pkt);
    p.label = new String(pkt, 7, nLen, StandardCharsets.UTF_8).trim();
    if (p.label.isEmpty()) p.label = "Peer-" + p.id.substring(0, 4);
    byte[] spki = Arrays.copyOfRange(pkt, 7 + nLen, pkt.length);
    p.pubKey = KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(spki));
    p.fp = fingerprint(p.pubKey);
    return p;
  }
  public static String fingerprint(PublicKey pub) throws Exception {
    MessageDigest md = MessageDigest.getInstance("SHA-256");
    String h = BustaCrypto.toHex(md.digest(pub.getEncoded()));
    return h.substring(0, 4) + "-" + h.substring(4, 8);
  }
  public static String deriveSharedPass(PrivateKey myPriv, PublicKey peerPub) throws Exception {
    KeyAgreement ka = KeyAgreement.getInstance("ECDH");
    ka.init(myPriv);
    ka.doPhase(peerPub, true);
    byte[] secret = ka.generateSecret();
    MessageDigest md = MessageDigest.getInstance("SHA-256");
    md.update("BZ-ECDH-P256-V1".getBytes(StandardCharsets.UTF_8));
    byte[] digest = md.digest(secret);
    Arrays.fill(secret, (byte) 0);
    String h = BustaCrypto.toHex(digest);
    return "EC-" + h.substring(0, 8) + "-" + h.substring(8, 16) + "-" + h.substring(16, 24) + "-" + h.substring(24, 32);
  }
  public static String sas(PublicKey p1, PublicKey p2) throws Exception {
    byte[] a = p1.getEncoded(), b = p2.getEncoded();
    int cmp = 0;
    for (int i = 0; i < Math.min(a.length, b.length) && cmp == 0; i++) cmp = (a[i] & 0xFF) - (b[i] & 0xFF);
    if (cmp == 0) cmp = a.length - b.length;
    MessageDigest md = MessageDigest.getInstance("SHA-256");
    md.update("BZ-SAS-V1".getBytes(StandardCharsets.UTF_8));
    md.update(cmp <= 0 ? a : b); md.update(cmp <= 0 ? b : a);
    String h = BustaCrypto.toHex(md.digest());
    return h.substring(0, 4) + "-" + h.substring(4, 8);
  }
}
