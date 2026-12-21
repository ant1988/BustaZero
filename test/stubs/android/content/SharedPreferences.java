package android.content;
public interface SharedPreferences {
  boolean getBoolean(String k, boolean d);
  String getString(String k, String d);
  int getInt(String k, int d);
  long getLong(String k, long d);
  Editor edit();
  interface Editor {
    Editor putBoolean(String k, boolean v);
    Editor putString(String k, String v);
    Editor putInt(String k, int v);
    Editor putLong(String k, long v);
    Editor remove(String k);
    Editor clear();
    boolean commit();
  }
}
