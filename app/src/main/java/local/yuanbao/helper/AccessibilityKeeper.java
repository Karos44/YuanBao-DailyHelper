package local.yuanbao.helper;

import android.content.ContentResolver;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Optional accessibility auto-recovery backed by WRITE_SECURE_SETTINGS (via one-time Shizuku or Root grant). */
public final class AccessibilityKeeper {
    static final String PERMISSION = "android.permission.WRITE_SECURE_SETTINGS";
    static final String SERVICE_CLASS = "local.yuanbao.helper.TaskService";
    private static long lastAttemptMs;

    private static boolean matchesEntry(String entry, String pkg, String cls) {
        if (entry == null || entry.isEmpty()) return false;
        String full = pkg + "/" + cls;
        String shortName = cls.startsWith(pkg + ".") ? pkg + "/" + cls.substring(pkg.length()) : full;
        return entry.equals(full) || entry.equals(shortName);
    }

    public static boolean containsService(String existing, String pkg, String cls) {
        if (existing == null || existing.isEmpty()) return false;
        for (String part : existing.split(":")) {
            if (matchesEntry(part.trim(), pkg, cls)) return true;
        }
        return false;
    }

    public static String removeService(String existing, String pkg, String cls) {
        if (existing == null || existing.isEmpty()) return "";
        List<String> kept = new ArrayList<>();
        for (String part : existing.split(":")) {
            String trimmed = part.trim();
            if (trimmed.isEmpty() || matchesEntry(trimmed, pkg, cls)) continue;
            kept.add(trimmed);
        }
        return joinColon(kept);
    }

    public static String addService(String existing, String pkg, String cls) {
        List<String> kept = new ArrayList<>();
        if (existing != null && !existing.isEmpty()) {
            for (String part : existing.split(":")) {
                String trimmed = part.trim();
                if (trimmed.isEmpty() || matchesEntry(trimmed, pkg, cls)) continue;
                kept.add(trimmed);
            }
        }
        kept.add(pkg + "/" + cls);
        return joinColon(kept);
    }

    private static String joinColon(List<String> parts) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) sb.append(':');
            sb.append(parts.get(i));
        }
        return sb.toString();
    }

    static boolean hasSecurePermission(Context c) {
        try {
            return c.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable ignored) {
            return false;
        }
    }

    static synchronized boolean tryAutoEnable(Context c) {
        if (!hasSecurePermission(c) || TaskService.current != null) return false;
        long now = SystemClock.uptimeMillis();
        if (lastAttemptMs > 0 && now - lastAttemptMs < 4000) return false;
        lastAttemptMs = now;
        try {
            ContentResolver cr = c.getContentResolver();
            String pkg = c.getPackageName();
            String existing = Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (containsService(existing, pkg, SERVICE_CLASS)) {
                Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                        removeService(existing, pkg, SERVICE_CLASS));
                try { Thread.sleep(150); } catch (InterruptedException ignored) {}
            }
            Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                    addService(existing, pkg, SERVICE_CLASS));
            Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1);
            State.log(c, "无障碍自动恢复：已通过系统安全权限尝试重新拉起无障碍服务");
            return true;
        } catch (Throwable t) {
            State.log(c, "无障碍自动恢复失败：" + (t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage()));
            return false;
        }
    }

    static void tryAutoEnableAsync(Context c, Runnable onDone) {
        final Context app = c.getApplicationContext();
        Thread t = new Thread(() -> {
            tryAutoEnable(app);
            long end = SystemClock.uptimeMillis() + 1800;
            while (TaskService.current == null && SystemClock.uptimeMillis() < end) {
                try { Thread.sleep(250); } catch (InterruptedException ignored) { break; }
            }
            if (onDone != null) new Handler(Looper.getMainLooper()).post(onDone);
        }, "acc-keeper");
        t.setDaemon(true);
        t.start();
    }

    static boolean grantViaRoot(Context c, StringBuilder err) {
        try {
            Process p = new ProcessBuilder("su", "-c", "pm grant " + c.getPackageName() + " " + PERMISSION)
                    .redirectErrorStream(true)
                    .start();
            boolean finished = p.waitFor(10, TimeUnit.SECONDS);
            if (!finished) {
                p.destroyForcibly();
                if (err != null) err.append("Root 授权超时，请确认授权弹窗已点击允许");
                return false;
            }
            if (hasSecurePermission(c)) {
                State.log(c, "无障碍自动恢复：已通过 Root 获得永久授权");
                tryAutoEnable(c);
                return true;
            }
            if (err != null) err.append("未检测到 Root 权限或授权被拒绝");
            return false;
        } catch (Throwable t) {
            if (err != null) err.append("未检测到 Root 权限或授权被拒绝");
            return false;
        }
    }

    static boolean grantViaShizuku(Context c, StringBuilder err) {
        try {
            int code = ShizukuBridge.runCommand(new String[]{"pm", "grant", c.getPackageName(), PERMISSION});
            if (hasSecurePermission(c)) {
                State.log(c, "无障碍自动恢复：已通过 Shizuku 获得永久授权");
                tryAutoEnable(c);
                return true;
            }
            if (err != null) err.append("Shizuku 命令执行失败（退出码 ").append(code).append("）");
            return false;
        } catch (Throwable t) {
            if (err != null) {
                err.append(t.getMessage() == null ? "Shizuku 授权失败" : t.getMessage());
            }
            return false;
        }
    }
}
