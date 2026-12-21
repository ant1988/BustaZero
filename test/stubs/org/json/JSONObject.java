package org.json;
import java.util.*;
public class JSONObject {
  final LinkedHashMap<String, Object> m = new LinkedHashMap<>();
  public JSONObject() {}
  public JSONObject(String s) throws JSONException {
    Parser p = new Parser(s); Object v = p.val(); p.ws();
    if (!(v instanceof JSONObject) || p.i != s.length()) throw new JSONException("Invalid JSON");
    m.putAll(((JSONObject) v).m);
  }
  public JSONObject put(String k, Object v) { m.put(k, v); return this; }
  public JSONObject put(String k, boolean v) { m.put(k, v); return this; }
  public JSONObject put(String k, int v) { m.put(k, v); return this; }
  public JSONObject put(String k, long v) { m.put(k, v); return this; }
  public String optString(String k) { return optString(k, ""); }
  public String optString(String k, String d) { Object v = m.get(k); return v == null ? d : String.valueOf(v); }
  public boolean optBoolean(String k) { return optBoolean(k, false); }
  public boolean optBoolean(String k, boolean d) { Object v = m.get(k); return v instanceof Boolean ? (Boolean) v : d; }
  public int optInt(String k) { return optInt(k, 0); }
  public int optInt(String k, int d) { Object v = m.get(k); return v instanceof Number ? ((Number) v).intValue() : d; }
  public long optLong(String k, long d) { Object v = m.get(k); return v instanceof Number ? ((Number) v).longValue() : d; }
  public JSONArray optJSONArray(String k) { Object v = m.get(k); return v instanceof JSONArray ? (JSONArray) v : null; }
  static String quote(String s) {
    StringBuilder sb = new StringBuilder("\"");
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if (c == 34) sb.append("\\\""); else if (c == 92) sb.append("\\\\");
      else if (c == 10) sb.append("\\n"); else if (c == 13) sb.append("\\r"); else if (c == 9) sb.append("\\t");
      else if (c < 32) sb.append(String.format("\\u%04x", (int) c)); else sb.append(c);
    }
    return sb.append("\"").toString();
  }
  static String valToStr(Object v) {
    if (v == null) return "null";
    if (v instanceof String) return quote((String) v);
    return String.valueOf(v);
  }
  public String toString() {
    StringBuilder sb = new StringBuilder("{"); boolean f = true;
    for (Map.Entry<String, Object> e : m.entrySet()) {
      if (!f) sb.append(","); f = false;
      sb.append(quote(e.getKey())).append(":").append(valToStr(e.getValue()));
    }
    return sb.append("}").toString();
  }
  static class Parser {
    final String s; int i = 0;
    Parser(String s) { this.s = s; }
    void ws() { while (i < s.length() && s.charAt(i) <= 32) i++; }
    char ch() throws JSONException { if (i >= s.length()) throw new JSONException("EOF"); return s.charAt(i); }
    Object val() throws JSONException {
      ws(); char c = ch();
      if (c == 123) return obj(); if (c == 91) return arr(); if (c == 34) return str();
      if (s.startsWith("true", i)) { i += 4; return Boolean.TRUE; }
      if (s.startsWith("false", i)) { i += 5; return Boolean.FALSE; }
      if (s.startsWith("null", i)) { i += 4; return null; }
      int st = i; if (c == 45) i++;
      while (i < s.length() && s.charAt(i) >= 48 && s.charAt(i) <= 57) i++;
      boolean fl = false;
      if (i < s.length() && s.charAt(i) == 46) { fl = true; i++; while (i < s.length() && s.charAt(i) >= 48 && s.charAt(i) <= 57) i++; }
      if (i < s.length() && (s.charAt(i) == 101 || s.charAt(i) == 69)) { fl = true; i++; if (i < s.length() && (s.charAt(i) == 43 || s.charAt(i) == 45)) i++; while (i < s.length() && s.charAt(i) >= 48 && s.charAt(i) <= 57) i++; }
      String num = s.substring(st, i);
      if (num.isEmpty()) throw new JSONException("Bad token at " + i);
      return fl ? Double.valueOf(num) : Long.valueOf(num);
    }
    JSONObject obj() throws JSONException {
      JSONObject o = new JSONObject(); i++; ws();
      if (ch() == 125) { i++; return o; }
      while (true) {
        ws(); String k = str(); ws(); if (ch() != 58) throw new JSONException("Expected :"); i++;
        o.put(k, val()); ws(); char c = ch(); if (c == 125) { i++; return o; }
        if (c != 44) throw new JSONException("Expected ,"); i++;
      }
    }
    JSONArray arr() throws JSONException {
      JSONArray a = new JSONArray(); i++; ws();
      if (ch() == 93) { i++; return a; }
      while (true) {
        a.put(val()); ws(); char c = ch(); if (c == 93) { i++; return a; }
        if (c != 44) throw new JSONException("Expected ,"); i++;
      }
    }
    String str() throws JSONException {
      if (ch() != 34) throw new JSONException("Expected quote"); i++;
      StringBuilder sb = new StringBuilder();
      while (i < s.length()) {
        char c = s.charAt(i++);
        if (c == 34) return sb.toString();
        if (c == 92) {
          char e = s.charAt(i++);
          if (e == 34 || e == 92 || e == 47) sb.append(e);
          else if (e == 110) sb.append((char) 10); else if (e == 114) sb.append((char) 13);
          else if (e == 116) sb.append((char) 9); else if (e == 98) sb.append((char) 8); else if (e == 102) sb.append((char) 12);
          else if (e == 117) { sb.append((char) Integer.parseInt(s.substring(i, i + 4), 16)); i += 4; }
          else sb.append(e);
        } else sb.append(c);
      }
      throw new JSONException("Unterminated string");
    }
  }
}
