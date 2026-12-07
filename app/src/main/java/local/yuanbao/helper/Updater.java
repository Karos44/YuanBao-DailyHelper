package local.yuanbao.helper;

import android.content.*;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.*;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import org.json.JSONArray;
import org.json.JSONObject;

/** Lightweight GitHub Releases updater with background check and domestic mirror fallback. */
public final class Updater {
    public static final String REPO = "Karos44/YuanBao-DailyHelper";
    public static final String API_URL = "https://api.github.com/repos/" + REPO + "/releases/latest";
    public static final String RELEASES_PAGE = "https://github.com/" + REPO + "/releases";
    private static final String[] MIRROR_PREFIXES = { "", "https://gh-proxy.com/" };

    public static final class ReleaseInfo {
        public final String tag;
        public final String notes;
        public final String htmlUrl;
        public final String apkUrl;
        public final boolean hasUpdate;

        public ReleaseInfo(String tag, String notes, String htmlUrl, String apkUrl, boolean hasUpdate) {
            this.tag = tag;
            this.notes = notes;
            this.htmlUrl = htmlUrl;
            this.apkUrl = apkUrl;
            this.hasUpdate = hasUpdate;
        }
    }

    public interface CheckCallback {
        void onResult(ReleaseInfo info, String error);
    }

    public interface DownloadCallback {
        void onProgress(int percent);
        void onDone(boolean ok, String error);
    }

    public static String currentVersion(Context c) {
        try {
            PackageInfo pi = c.getPackageManager().getPackageInfo(c.getPackageName(), 0);
            return pi.versionName == null ? "0.0.0" : pi.versionName;
        } catch (Exception e) {
            return "0.0.0";
        }
    }

    /** Semantic version comparison: returns true if remoteTag (e.g. "v0.9.1") is strictly newer than localVer ("0.9.0"). */
    public static boolean isNewer(String remoteTag, String localVer) {
        int[] r = parseSemver(remoteTag);
        int[] l = parseSemver(localVer);
        for (int i = 0; i < 3; i++) {
            if (r[i] != l[i]) return r[i] > l[i];
        }
        return false;
    }

    private static int[] parseSemver(String raw) {
        int[] out = {0, 0, 0};
        if (raw == null) return out;
        String clean = raw.trim();
        if (clean.startsWith("v") || clean.startsWith("V")) clean = clean.substring(1);
        int dash = clean.indexOf('-');
        if (dash > 0) clean = clean.substring(0, dash);
        String[] parts = clean.split("\\.");
        for (int i = 0; i < Math.min(3, parts.length); i++) {
            try { out[i] = Integer.parseInt(parts[i].replaceAll("[^0-9]", "")); } catch (Exception ignored) {}
        }
        return out;
    }

    public static void checkAsync(Context c, boolean silent, CheckCallback cb) {
        if (silent) {
            String today = State.day();
            if (today.equals(State.prefs(c).getString("update_checked_day", ""))) return;
            State.prefs(c).edit().putString("update_checked_day", today).apply();
        }
        final String localVer = currentVersion(c);
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(API_URL).openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(6000);
                conn.setReadTimeout(8000);
                conn.setRequestProperty("Accept", "application/vnd.github+json");
                conn.setRequestProperty("User-Agent", "YuanBao-DailyHelper/" + localVer);
                int code = conn.getResponseCode();
                if (code == 404) {
                    main.post(() -> cb.onResult(new ReleaseInfo(localVer, "", RELEASES_PAGE, "", false), null));
                    return;
                }
                if (code != 200) {
                    final String err = "GitHub 响应状态码：" + code;
                    main.post(() -> cb.onResult(null, err));
                    return;
                }
                StringBuilder sb = new StringBuilder();
                try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), "UTF-8"))) {
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                }
                JSONObject obj = new JSONObject(sb.toString());
                String tag = obj.optString("tag_name", "").trim();
                String body = obj.optString("body", "").trim();
                String html = obj.optString("html_url", RELEASES_PAGE);
                String apkUrl = "";
                JSONArray assets = obj.optJSONArray("assets");
                if (assets != null) {
                    for (int i = 0; i < assets.length(); i++) {
                        JSONObject a = assets.optJSONObject(i);
                        if (a == null) continue;
                        String name = a.optString("name", "");
                        if (name.toLowerCase(java.util.Locale.ROOT).endsWith(".apk")) {
                            apkUrl = a.optString("browser_download_url", "");
                            break;
                        }
                    }
                }
                boolean newer = !tag.isEmpty() && isNewer(tag, localVer);
                ReleaseInfo info = new ReleaseInfo(tag, body, html, apkUrl, newer);
                main.post(() -> cb.onResult(info, null));
            } catch (Exception e) {
                final String err = "暂无法连接 GitHub（可稍后重试或开代理）";
                main.post(() -> cb.onResult(null, err));
            } finally {
                if (conn != null) conn.disconnect();
            }
        }, "yuanbao-update-check").start();
    }

    public static void downloadAndInstall(Context c, String apkUrl, DownloadCallback cb) {
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            File outFile = ApkFileProvider.updateApkFile(c);
            Exception lastErr = null;
            for (String prefix : MIRROR_PREFIXES) {
                HttpURLConnection conn = null;
                try {
                    String target = prefix.isEmpty() ? apkUrl : (prefix + apkUrl);
                    conn = (HttpURLConnection) new URL(target).openConnection();
                    conn.setInstanceFollowRedirects(true);
                    conn.setConnectTimeout(8000);
                    conn.setReadTimeout(20000);
                    conn.setRequestProperty("User-Agent", "YuanBao-DailyHelper");
                    if (conn.getResponseCode() != 200) throw new IOException("HTTP " + conn.getResponseCode());
                    long total = conn.getContentLengthLong();
                    try (InputStream in = conn.getInputStream(); FileOutputStream fos = new FileOutputStream(outFile)) {
                        byte[] buf = new byte[8192];
                        long read = 0;
                        int n;
                        int lastPct = -1;
                        while ((n = in.read(buf)) > 0) {
                            fos.write(buf, 0, n);
                            read += n;
                            if (total > 0) {
                                int pct = (int) Math.min(100, (read * 100) / total);
                                if (pct != lastPct) {
                                    lastPct = pct;
                                    final int pVal = pct;
                                    main.post(() -> cb.onProgress(pVal));
                                }
                            }
                        }
                    }
                    if (outFile.length() < 100_000) throw new IOException("安装包不完整");
                    main.post(() -> {
                        cb.onDone(true, null);
                        launchInstaller(c);
                    });
                    return;
                } catch (Exception e) {
                    lastErr = e;
                    if (outFile.exists()) outFile.delete();
                } finally {
                    if (conn != null) conn.disconnect();
                }
            }
            final String msg = lastErr != null ? lastErr.getMessage() : "下载失败";
            main.post(() -> cb.onDone(false, msg));
        }, "yuanbao-update-dl").start();
    }

    public static void launchInstaller(Context c) {
        try {
            Uri uri = ApkFileProvider.uriForUpdateApk();
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(uri, "application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            c.startActivity(i);
        } catch (Exception e) {
            android.widget.Toast.makeText(c, "无法拉起安装器，请点浏览器下载", android.widget.Toast.LENGTH_LONG).show();
        }
    }
}
