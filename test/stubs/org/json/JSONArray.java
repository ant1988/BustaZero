package org.json;
import java.util.*;
public class JSONArray {
  final List<Object> a = new ArrayList<>();
  public JSONArray put(Object v) { a.add(v); return this; }
  public int length() { return a.size(); }
  public JSONObject getJSONObject(int i) throws JSONException { Object v = a.get(i); if (!(v instanceof JSONObject)) throw new JSONException("Not object at " + i); return (JSONObject) v; }
  public String toString() {
    StringBuilder sb = new StringBuilder("[");
    for (int i = 0; i < a.size(); i++) { if (i > 0) sb.append(","); sb.append(JSONObject.valToStr(a.get(i))); }
    return sb.append("]").toString();
  }
}
