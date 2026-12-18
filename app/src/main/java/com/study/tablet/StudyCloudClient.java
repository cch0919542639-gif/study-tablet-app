package com.study.tablet;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * 雲端白名單同步與受控 AI 教學輔助用戶端。
 * 僅允許連線管理員設定之 HTTPS 代理端點，不寫死任何金鑰或網址。
 */
public class StudyCloudClient {

    public static class Result {
        public final boolean ok;
        public final String message;
        public final JSONObject json;

        public Result(boolean ok, String message, JSONObject json) {
            this.ok = ok;
            this.message = message;
            this.json = json;
        }
    }

    public static boolean isValidHttpsEndpoint(String urlStr) {
        if (urlStr == null) return false;
        String trimmed = urlStr.trim();
        if (!trimmed.startsWith("https://") || trimmed.length() < 12) {
            return false;
        }
        try {
            URL url = new URL(trimmed);
            String host = url.getHost();
            return host != null && !host.isEmpty();
        } catch (Exception e) {
            return false;
        }
    }

    public static Result fetchCurriculum(String endpointUrl) {
        if (!isValidHttpsEndpoint(endpointUrl)) {
            return new Result(false, "尚未設定有效的 HTTPS 雲端代理網址", null);
        }
        HttpURLConnection conn = null;
        try {
            String trimmed = endpointUrl.trim();
            String targetUrl = trimmed.endsWith(".json")
                    ? trimmed
                    : trimmed + (trimmed.contains("?") ? "&" : "?") + "action=curriculum";
            URL url = new URL(targetUrl);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(30000);
            conn.setInstanceFollowRedirects(true);

            int code = conn.getResponseCode();
            String body = readStream(code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream());
            if (code < 200 || code >= 300) {
                return new Result(false, "同步失敗 (HTTP " + code + ")", null);
            }
            JSONObject json = new JSONObject(body);
            if (!json.optBoolean("ok", true)) {
                return new Result(false, json.optString("error", "雲端回傳錯誤"), null);
            }
            return new Result(true, "同步成功", json);
        } catch (Exception e) {
            return new Result(false, "無法連線雲端，請確認網路或改用離線教材 (" + e.getClass().getSimpleName() + ")", null);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    public static Result askAiTutor(String endpointUrl, String mode, String subject, String prompt) {
        if (!isValidHttpsEndpoint(endpointUrl)) {
            return new Result(false, "尚未設定 AI 雲端代理端點，目前僅提供離線字典與題庫。", null);
        }
        if (prompt == null || prompt.trim().isEmpty()) {
            return new Result(false, "請輸入問題或欲翻譯的內容。", null);
        }
        HttpURLConnection conn = null;
        try {
            URL url = new URL(endpointUrl.trim());
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(25000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");

            JSONObject payload = new JSONObject();
            payload.put("action", "ai_tutor");
            payload.put("mode", mode == null ? "study_qa" : mode);
            payload.put("subject", subject == null ? "綜合" : subject);
            payload.put("prompt", prompt.trim());

            byte[] out = payload.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(out);
            }

            int code = conn.getResponseCode();
            String body = readStream(code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream());
            if (code < 200 || code >= 300) {
                return new Result(false, "AI 服務暫時無法使用 (HTTP " + code + ")", null);
            }
            JSONObject json = new JSONObject(body);
            if (!json.optBoolean("ok", false)) {
                return new Result(false, json.optString("error", "AI 服務回傳錯誤"), null);
            }
            return new Result(true, json.optString("reply", ""), json);
        } catch (Exception e) {
            return new Result(false, "目前處於離線或網路異常狀態，請改用離線字典與離線解題庫。", null);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    public static Result fetchVersionInfo(String versionUrl) {
        if (!isValidHttpsEndpoint(versionUrl)) {
            return new Result(false, "尚未設定有效的 HTTPS 版本檢查網址", null);
        }
        HttpURLConnection conn = null;
        try {
            URL url = new URL(versionUrl.trim());
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(15000);
            conn.setInstanceFollowRedirects(true);
            int code = conn.getResponseCode();
            String body = readStream(code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream());
            if (code < 200 || code >= 300) {
                return new Result(false, "檢查更新失敗 (HTTP " + code + ")", null);
            }
            JSONObject json = new JSONObject(body);
            return new Result(true, "OK", json);
        } catch (Exception e) {
            return new Result(false, "無法檢查更新，請確認網路連線 (" + e.getClass().getSimpleName() + ")", null);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    public static Result downloadFile(String fileUrl, File destFile) {
        if (!isValidHttpsEndpoint(fileUrl)) {
            return new Result(false, "僅允許從 HTTPS 網址下載更新檔", null);
        }
        String currentUrl = fileUrl.trim();
        for (int hops = 0; hops < 6; hops++) {
            HttpURLConnection conn = null;
            try {
                URL url = new URL(currentUrl);
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(60000);
                conn.setInstanceFollowRedirects(false);
                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String next = conn.getHeaderField("Location");
                    if (!isValidHttpsEndpoint(next)) {
                        return new Result(false, "重新導向網址不安全，已中止下載", null);
                    }
                    currentUrl = next;
                    continue;
                }
                if (code < 200 || code >= 300) {
                    return new Result(false, "下載 APK 失敗 (HTTP " + code + ")", null);
                }
                try (InputStream is = conn.getInputStream();
                     FileOutputStream fos = new FileOutputStream(destFile)) {
                    byte[] buf = new byte[8192];
                    int len;
                    while ((len = is.read(buf)) != -1) {
                        fos.write(buf, 0, len);
                    }
                }
                if (!destFile.exists() || destFile.length() < 100000) {
                    return new Result(false, "下載檔案大小異常，請確認 GitHub Release 是否已上傳 APK", null);
                }
                return new Result(true, "下載完成", null);
            } catch (Exception e) {
                return new Result(false, "下載失敗 (" + e.getClass().getSimpleName() + ")", null);
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        return new Result(false, "下載重新導向次數過多", null);
    }

    private static String readStream(InputStream is) throws Exception {
        if (is == null) return "";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line);
            }
        }
        return sb.toString();
    }
}
