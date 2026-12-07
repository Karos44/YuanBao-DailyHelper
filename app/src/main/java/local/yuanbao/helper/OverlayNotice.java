package local.yuanbao.helper;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.os.*;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;
import java.util.*;

/**
 * Scheme-B Edge-Docked Frutiger Aero live-log floating console:
 * - Starts docked as a slim, zero-obstruction opaque tab on the right screen edge (draggable vertically).
 * - Tap the edge tab to expand into the opaque Aero live-log panel + instant Stop button.
 * - Auto-expands on urgent auth alerts (QQ/WeChat manual confirmation) and re-docks once cleared.
 */
final class OverlayNotice {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static WindowManager wmRef;
    private static FrameLayout rootView;
    private static View edgeTabView, panelView;
    private static WindowManager.LayoutParams currentLp;
    private static TextView titleTv, alertTv, logTv;
    private static boolean expanded;
    private static int savedY = -1;
    private static final Deque<String> recentLines = new ArrayDeque<>();

    static boolean hasPermission(Context c) {
        return Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(c);
    }

    /** Opaque Frutiger Aero pearl-aqua panel drawable (fully opaque). */
    private static final class OpaqueAeroCard extends Drawable {
        private final float radius;
        private final boolean leftRoundOnly;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rf = new RectF();

        OpaqueAeroCard(float r, boolean leftRoundOnly) {
            this.radius = r;
            this.leftRoundOnly = leftRoundOnly;
        }

        @Override public void draw(Canvas c) {
            Rect b = getBounds();
            if (b.width() <= 0 || b.height() <= 0) return;
            rf.set(b.left + 2f, b.top + 2f, leftRoundOnly ? b.right : b.right - 2f, b.bottom - 3f);

            float[] radii = leftRoundOnly
                ? new float[]{radius, radius, 0, 0, 0, 0, radius, radius}
                : new float[]{radius, radius, radius, radius, radius, radius, radius, radius};

            Path bodyPath = new Path();
            bodyPath.addRoundRect(rf, radii, Path.Direction.CW);

            // Soft drop shadow
            p.setStyle(Paint.Style.FILL);
            p.setShader(null);
            p.setColor(0x3C05232C);
            c.save();
            c.translate(-1f, 3f);
            c.drawPath(bodyPath, p);
            c.restore();

            // Fully opaque pearl-ice Aero gradient
            p.setAlpha(255);
            p.setShader(new LinearGradient(0, rf.top, 0, rf.bottom,
                new int[]{0xFFF4FBFC, 0xFFE2F1F5, 0xFFCDE5EC},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
            c.drawPath(bodyPath, p);

            // Top gloss highlight
            c.save();
            c.clipPath(bodyPath);
            p.setShader(new LinearGradient(0, rf.top, 0, rf.top + rf.height() * 0.32f,
                new int[]{0xAAFFFFFF, 0x00FFFFFF}, null, Shader.TileMode.CLAMP));
            c.drawRect(rf.left, rf.top, rf.right, rf.top + rf.height() * 0.32f, p);
            c.restore();

            // Crisp border
            p.setShader(null);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1.6f);
            p.setColor(0xFF5D8996);
            c.drawPath(bodyPath, p);
        }
        @Override public void setAlpha(int a) {}
        @Override public void setColorFilter(ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.OPAQUE; }
    }

    static void showLiveConsole(Context c, String initialTitle, Runnable onStop) {
        synchronized (recentLines) {
            recentLines.clear();
        }
        if (!hasPermission(c)) return;
        MAIN.post(() -> {
            dismissNow(c);
            try {
                WindowManager wm = c.getSystemService(WindowManager.class);
                if (wm == null) return;
                wmRef = wm;
                expanded = false;
                Typeface cn = AeroUi.loadFont(c, "fonts/noto_sans_sc.ttf", 500, Typeface.SANS_SERIF);
                Typeface cnB = AeroUi.loadFont(c, "fonts/noto_sans_sc.ttf", 700, Typeface.DEFAULT_BOLD);
                int dp6 = AeroUi.dpi(c, 6), dp8 = AeroUi.dpi(c, 8), dp10 = AeroUi.dpi(c, 10);

                rootView = new FrameLayout(c);

                // 1. Slim edge-docked ear tab (default: zero obstruction)
                LinearLayout tab = new LinearLayout(c);
                tab.setOrientation(LinearLayout.VERTICAL);
                tab.setGravity(Gravity.CENTER);
                tab.setBackground(new OpaqueAeroCard(AeroUi.dpi(c, 14), true));
                tab.setPadding(AeroUi.dpi(c, 4), dp8, AeroUi.dpi(c, 2), dp8);

                TextView dot = new TextView(c);
                dot.setText("●");
                dot.setTextSize(TypedValue.COMPLEX_UNIT_SP, 8f);
                dot.setTextColor(0xFF0E9F6E);
                dot.setGravity(Gravity.CENTER);
                tab.addView(dot);

                TextView arrow = new TextView(c);
                arrow.setText("‹");
                arrow.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
                arrow.setTextColor(0xFF184550);
                arrow.setTypeface(cnB);
                arrow.setIncludeFontPadding(false);
                arrow.setGravity(Gravity.CENTER);
                tab.addView(arrow);

                edgeTabView = tab;
                int tabW = AeroUi.dpi(c, 30), tabH = AeroUi.dpi(c, 68);
                if (Build.VERSION.SDK_INT >= 29) {
                    tab.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
                        if (r > l && b > t) {
                            v.setSystemGestureExclusionRects(Collections.singletonList(new Rect(0, 0, r - l, b - t)));
                        }
                    });
                }
                rootView.addView(tab, new FrameLayout.LayoutParams(tabW, tabH));

                // 2. Expanded opaque Aero live-log panel
                LinearLayout card = new LinearLayout(c);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setPadding(dp10, dp8, dp10, dp10);
                card.setBackground(new OpaqueAeroCard(AeroUi.dpi(c, 16), false));
                card.setVisibility(View.GONE);

                LinearLayout header = new LinearLayout(c);
                header.setOrientation(LinearLayout.HORIZONTAL);
                header.setGravity(Gravity.CENTER_VERTICAL);

                TextView hDot = new TextView(c);
                hDot.setText("●");
                hDot.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
                hDot.setTextColor(0xFF0E9F6E);
                hDot.setPadding(0, 0, AeroUi.dpi(c, 5), 0);
                header.addView(hDot);

                titleTv = new TextView(c);
                titleTv.setText(initialTitle == null || initialTitle.isEmpty() ? "元宝助手 · 运行中" : initialTitle);
                titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                titleTv.setTextColor(0xFF102E36);
                titleTv.setTypeface(cnB);
                titleTv.setIncludeFontPadding(false);
                titleTv.setSingleLine(true);
                header.addView(titleTv, new LinearLayout.LayoutParams(0, -2, 1));

                TextView dockBtn = new TextView(c);
                dockBtn.setText("›");
                dockBtn.setGravity(Gravity.CENTER);
                dockBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
                dockBtn.setTextColor(0xFF2B525E);
                dockBtn.setTypeface(cnB);
                dockBtn.setIncludeFontPadding(false);
                dockBtn.setBackground(new AeroUi.GlassDrawable(AeroUi.dpi(c, 8), true));
                dockBtn.setOnClickListener(v -> setExpanded(c, false));
                header.addView(dockBtn, new LinearLayout.LayoutParams(AeroUi.dpi(c, 26), AeroUi.dpi(c, 22)));
                card.addView(header, new LinearLayout.LayoutParams(-1, -2));

                alertTv = new TextView(c);
                alertTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                alertTv.setTextColor(0xFF8C1D18);
                alertTv.setTypeface(cnB);
                alertTv.setPadding(dp8, dp6, dp8, dp6);
                alertTv.setBackground(new AeroUi.GlassDrawable(AeroUi.dpi(c, 10), true));
                alertTv.setVisibility(View.GONE);
                LinearLayout.LayoutParams alertLp = new LinearLayout.LayoutParams(-1, -2);
                alertLp.topMargin = dp6;
                card.addView(alertTv, alertLp);

                logTv = new TextView(c);
                logTv.setText("正在准备任务…");
                logTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
                logTv.setTextColor(0xFF1C3F49);
                logTv.setTypeface(cn);
                logTv.setLineSpacing(AeroUi.dpi(c, 2), 1f);
                logTv.setPadding(dp8, dp6, dp8, dp6);
                logTv.setBackground(new AeroUi.GlassDrawable(AeroUi.dpi(c, 10), true));
                LinearLayout.LayoutParams logLp = new LinearLayout.LayoutParams(-1, -2);
                logLp.topMargin = dp6;
                card.addView(logTv, logLp);

                AeroUi.GelButton stopBtn = new AeroUi.GelButton(c, "终止运行", AeroUi.GelButton.STYLE_STOP, cnB).setTextSp(12.5f);
                stopBtn.setOnClickListener(v -> {
                    if (onStop != null) onStop.run();
                    dismissNow(c);
                });
                LinearLayout.LayoutParams stopLp = new LinearLayout.LayoutParams(-1, AeroUi.dpi(c, 34));
                stopLp.topMargin = dp8;
                card.addView(stopBtn, stopLp);

                panelView = card;
                rootView.addView(card, new FrameLayout.LayoutParams(AeroUi.dpi(c, 214), -2));

                int type = Build.VERSION.SDK_INT >= 26
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;
                int screenH = c.getResources().getDisplayMetrics().heightPixels;
                int defaultY = savedY >= 0 ? savedY : Math.round(screenH * 0.28f);

                WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    type,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT
                );
                lp.gravity = Gravity.TOP | Gravity.END;
                lp.x = 0;
                lp.y = defaultY;

                // Edge tab: vertical drag to reposition, tap to expand
                final int[] startY = {0};
                final float[] downRawY = {0f};
                final boolean[] moved = {false};
                int slop = AeroUi.dpi(c, 8);
                tab.setOnTouchListener((v, e) -> {
                    if (currentLp == null || rootView == null) return false;
                    switch (e.getActionMasked()) {
                        case MotionEvent.ACTION_DOWN:
                            startY[0] = currentLp.y;
                            downRawY[0] = e.getRawY();
                            moved[0] = false;
                            return true;
                        case MotionEvent.ACTION_MOVE:
                            float dy = e.getRawY() - downRawY[0];
                            if (Math.abs(dy) > slop) moved[0] = true;
                            if (moved[0]) {
                                currentLp.y = Math.max(AeroUi.dpi(c, 36), Math.min(screenH - AeroUi.dpi(c, 120), startY[0] + Math.round(dy)));
                                savedY = currentLp.y;
                                try { wm.updateViewLayout(rootView, currentLp); } catch (Exception ignored) {}
                            }
                            return true;
                        case MotionEvent.ACTION_UP:
                            if (!moved[0]) setExpanded(c, true);
                            return true;
                    }
                    return false;
                });

                // Expanded panel header: free drag anywhere on screen
                final int[] pInitX = {0}, pInitY = {0};
                final float[] pDownX = {0f}, pDownY = {0f};
                header.setOnTouchListener((v, e) -> {
                    if (currentLp == null || rootView == null) return false;
                    switch (e.getActionMasked()) {
                        case MotionEvent.ACTION_DOWN:
                            pInitX[0] = currentLp.x;
                            pInitY[0] = currentLp.y;
                            pDownX[0] = e.getRawX();
                            pDownY[0] = e.getRawY();
                            return true;
                        case MotionEvent.ACTION_MOVE:
                            currentLp.x = Math.max(0, pInitX[0] + Math.round(pDownX[0] - e.getRawX()));
                            currentLp.y = Math.max(AeroUi.dpi(c, 28), pInitY[0] + Math.round(e.getRawY() - pDownY[0]));
                            savedY = currentLp.y;
                            try { wm.updateViewLayout(rootView, currentLp); } catch (Exception ignored) {}
                            return true;
                    }
                    return false;
                });

                wm.addView(rootView, lp);
                currentLp = lp;
                refreshLogText();
            } catch (Exception ignored) {
            }
        });
    }

    private static void setExpanded(Context c, boolean exp) {
        expanded = exp;
        if (edgeTabView != null) edgeTabView.setVisibility(exp ? View.GONE : View.VISIBLE);
        if (panelView != null) panelView.setVisibility(exp ? View.VISIBLE : View.GONE);
        if (currentLp != null && rootView != null && wmRef != null) {
            currentLp.x = exp ? AeroUi.dpi(c, 8) : 0;
            try { wmRef.updateViewLayout(rootView, currentLp); } catch (Exception ignored) {}
        }
        if (exp) refreshLogText();
    }

    static void appendLog(String line) {
        if (line == null || line.trim().isEmpty()) return;
        synchronized (recentLines) {
            recentLines.addLast(line.trim());
            while (recentLines.size() > 6) recentLines.removeFirst();
        }
        MAIN.post(OverlayNotice::refreshLogText);
    }

    private static void refreshLogText() {
        if (logTv == null) return;
        StringBuilder sb = new StringBuilder();
        synchronized (recentLines) {
            for (String s : recentLines) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(s.length() > 36 ? s.substring(0, 36) + "…" : s);
            }
        }
        if (sb.length() > 0) logTv.setText(sb.toString());
    }

    /** Auto-expands the edge tab into the alert banner when manual QQ/WeChat confirmation is needed. */
    static void show(Context c, String title, String message, Runnable onStop) {
        if (!hasPermission(c)) {
            State.notify(c, title + "：" + message, true);
            return;
        }
        if (rootView == null) {
            showLiveConsole(c, title, onStop);
        }
        MAIN.post(() -> {
            setExpanded(c, true);
            if (titleTv != null && title != null) titleTv.setText(title);
            if (alertTv != null) {
                alertTv.setText(message);
                alertTv.setVisibility(View.VISIBLE);
            }
        });
    }

    static void clearAlert() {
        MAIN.post(() -> {
            if (alertTv != null) alertTv.setVisibility(View.GONE);
            if (titleTv != null) titleTv.setText("元宝助手 · 运行中");
            if (rootView != null && rootView.getContext() != null) {
                setExpanded(rootView.getContext(), false);
            }
        });
    }

    static void dismiss(Context c) {
        MAIN.post(() -> dismissNow(c));
    }

    private static void dismissNow(Context c) {
        if (rootView == null) return;
        try {
            WindowManager wm = c.getSystemService(WindowManager.class);
            if (wm != null) wm.removeViewImmediate(rootView);
        } catch (Exception ignored) {
        } finally {
            rootView = null;
            edgeTabView = null;
            panelView = null;
            currentLp = null;
            wmRef = null;
            titleTv = null;
            alertTv = null;
            logTv = null;
        }
    }
}
