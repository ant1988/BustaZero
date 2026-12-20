package it.ant1988.bustazero;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.view.View;
public class VuMeterView extends View {
  private final Paint bgP = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint barP = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final Paint txtP = new Paint(Paint.ANTI_ALIAS_FLAG);
  private final RectF rect = new RectF();
  private int level = 0, peak = 0, toneHz = 0;
  private boolean lock = false;
  private String rsBadge = "RS --";
  public VuMeterView(Context c) {
    super(c);
    txtP.setTypeface(Typeface.MONOSPACE);
    txtP.setFakeBoldText(true);
  }
  public void updateSignal(int pct, boolean locked, int hz) {
    level = Math.max(0, Math.min(100, pct));
    peak = (level >= peak) ? level : Math.max(level, peak - 2);
    lock = locked;
    toneHz = locked ? hz : 0;
    invalidate();
  }
  public void setRsBadge(String badge) {
    rsBadge = (badge == null || badge.isEmpty()) ? "RS --" : badge;
    invalidate();
  }
  protected void onDraw(Canvas c) {
    int w = getWidth(), h = getHeight();
    if (w <= 0 || h <= 0) return;
    float d = getResources().getDisplayMetrics().density;
    bgP.setColor(0xFF0B0F14);
    rect.set(0, 0, w, h);
    c.drawRoundRect(rect, 8 * d, 8 * d, bgP);
    bgP.setStyle(Paint.Style.STROKE);
    bgP.setStrokeWidth(d);
    bgP.setColor(lock ? 0xFF10B981 : 0xFF1E293B);
    c.drawRoundRect(rect, 8 * d, 8 * d, bgP);
    bgP.setStyle(Paint.Style.FILL);
    float pad = 6 * d, infoW = 108 * d;
    float barW = Math.max(40 * d, w - pad * 3 - infoW);
    int segs = 20;
    float gap = 2 * d, sw = (barW - gap * (segs - 1)) / segs;
    float top = pad, bot = h - pad;
    int lit = (level * segs + 50) / 100, pkSeg = (peak * segs) / 100;
    for (int i = 0; i < segs; i++) {
      float x = pad + i * (sw + gap);
      boolean on = i < lit, isPk = peak > 4 && i == Math.min(segs - 1, pkSeg);
      int col = i < 13 ? 0xFF10B981 : (i < 17 ? 0xFFF59E0B : 0xFFEF4444);
      barP.setColor(isPk ? 0xFF38BDF8 : (on ? col : 0xFF1A2433));
      rect.set(x, top, x + sw, bot);
      c.drawRoundRect(rect, 2 * d, 2 * d, barP);
    }
    txtP.setTextSize(9.5f * d);
    float tx = pad * 2 + barW;
    txtP.setColor(lock ? (toneHz == 2200 ? 0xFF10B981 : 0xFF38BDF8) : 0xFF64748B);
    c.drawText(lock ? (toneHz + "Hz") : "NO SIG", tx, h * 0.43f, txtP);
    txtP.setColor(rsBadge.contains("ERR") ? 0xFFEF4444 : 0xFF94A3B8);
    c.drawText(rsBadge, tx, h * 0.82f, txtP);
  }
}
