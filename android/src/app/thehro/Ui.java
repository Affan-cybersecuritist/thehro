package app.thehro;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Small helpers to build screens in code. Large type, high contrast, made for older eyes. */
final class Ui {
  static final int INK = Color.parseColor("#1B2A4A"), PAPER = Color.parseColor("#F2F4F6"),
      AMBER = Color.parseColor("#F2A900"), GREEN = Color.parseColor("#1E7A4F"), RED = Color.parseColor("#A8261D"),
      MUTED = Color.parseColor("#55607A"), WHITE = Color.WHITE, LINE = Color.parseColor("#D5DAE2");

  final Activity a;
  Ui(Activity a) { this.a = a; }

  int dp(float v) { return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, a.getResources().getDisplayMetrics()); }

  LinearLayout column(int bg) {
    LinearLayout l = new LinearLayout(a);
    l.setOrientation(LinearLayout.VERTICAL);
    l.setPadding(dp(22), dp(28), dp(22), dp(28));
    l.setBackgroundColor(bg);
    return l;
  }

  TextView text(LinearLayout parent, String s, float sp, int color, boolean bold) {
    TextView t = new TextView(a);
    t.setText(s);
    t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
    t.setTextColor(color);
    t.setLineSpacing(0, 1.18f);
    if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
    lp.bottomMargin = dp(10);
    parent.addView(t, lp);
    return t;
  }

  TextView h1(LinearLayout p, String s, int color) { return text(p, s, 30, color, true); }
  TextView body(LinearLayout p, String s, int color) { return text(p, s, 18, color, false); }

  Button button(LinearLayout parent, String label, int bg, int fg, View.OnClickListener on) {
    Button b = new Button(a);
    b.setText(label);
    b.setAllCaps(false);
    b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19);
    b.setTextColor(fg);
    b.setTypeface(Typeface.DEFAULT_BOLD);
    GradientDrawable d = new GradientDrawable();
    d.setColor(bg);
    d.setCornerRadius(dp(14));
    if (bg == WHITE || bg == PAPER) d.setStroke(dp(2), fg);
    b.setBackground(d);
    b.setMinHeight(dp(58));
    b.setPadding(dp(16), dp(10), dp(16), dp(10));
    b.setOnClickListener(on);
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
    lp.topMargin = dp(6); lp.bottomMargin = dp(6);
    parent.addView(b, lp);
    return b;
  }

  LinearLayout card(LinearLayout parent, int bg) {
    LinearLayout c = new LinearLayout(a);
    c.setOrientation(LinearLayout.VERTICAL);
    c.setPadding(dp(16), dp(14), dp(16), dp(8));
    GradientDrawable d = new GradientDrawable();
    d.setColor(bg);
    d.setCornerRadius(dp(16));
    if (bg == WHITE) d.setStroke(dp(1), LINE);
    c.setBackground(d);
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
    lp.topMargin = dp(8); lp.bottomMargin = dp(12);
    parent.addView(c, lp);
    return c;
  }

  EditText field(LinearLayout parent, String label, String hint, String value, int inputType) {
    text(parent, label, 16, MUTED, true);
    EditText e = new EditText(a);
    e.setHint(hint);
    e.setText(value == null ? "" : value);
    e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
    e.setInputType(inputType);
    e.setSingleLine(inputType != (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE));
    e.setTextColor(INK);
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
    lp.bottomMargin = dp(12);
    parent.addView(e, lp);
    return e;
  }

  TextView bigClock(LinearLayout parent, int color) {
    TextView t = text(parent, "", 64, color, true);
    t.setGravity(Gravity.START);
    t.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
    return t;
  }
}
