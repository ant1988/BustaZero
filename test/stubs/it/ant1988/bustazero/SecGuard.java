package it.ant1988.bustazero;
public class SecGuard {
  public static final String ALIAS_MAIN = "bz_hw_wrap_v1";
  public static final String ALIAS_DECOY = "bz_hw_decoy_v1";
  public static byte[] teeEncrypt(String a, byte[] p) throws Exception { throw new UnsupportedOperationException("No TEE in JVM"); }
  public static byte[] teeDecrypt(String a, byte[] b) throws Exception { throw new UnsupportedOperationException("No TEE in JVM"); }
  public static void deleteKey(String a) {}
}
